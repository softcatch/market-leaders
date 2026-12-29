package io.github.softcatch.marketleaders.sector.api;

import io.github.softcatch.marketleaders.sector.application.RebuildSectors;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** 산업군 전체 계산 명령. --calculate가 없으면 미리보기만 한다. 예외가 나면 앱이 0이 아닌 종료 코드로 끝난다. */
@Component
@Profile("sector")
class SectorCommand implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SectorCommand.class);
    private static final Duration LIMIT = Duration.ofMinutes(5);

    private final RebuildSectors sectors;
    private final Resource table;

    SectorCommand(RebuildSectors sectors, @Value("classpath:sector/stock-sectors.csv") Resource table) {
        this.sectors = sectors;
        this.table = table;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (!table.exists()) {
            throw new IllegalStateException("산업군 분류표가 없다. 종목코드,대분류,산업군 세 열의 CSV를"
                    + " backend/src/main/resources/sector/stock-sectors.csv에 두고 다시 실행한다");
        }
        String csv = table.getContentAsString(StandardCharsets.UTF_8);
        // --calculate=false처럼 값을 붙이면 계산하지 않는다.
        if (List.of().equals(args.getOptionValues("calculate"))) {
            log.info("산업군 전체 계산을 끝냈다. 걸린 시간 {}초", sectors.run(csv, LIMIT).toSeconds());
            return;
        }
        RebuildSectors.Preview preview = sectors.preview(csv);
        log.info("분류표에는 있지만 DB에 없는 종목 {}개: {}", preview.unknownStocks().size(), preview.unknownStocks());
        log.info("서비스 대상이거나 대상이었는데 분류표에 없는 종목 {}개: {}", preview.unclassifiedStocks().size(),
                preview.unclassifiedStocks());
        log.info("산업군 {}개, 날짜 {}일, 예상 시간 {}초. DB는 바꾸지 않았다. 계산하려면 --calculate를 붙인다",
                preview.sectorCount(), preview.dateCount(), preview.estimated().toSeconds());
    }
}
