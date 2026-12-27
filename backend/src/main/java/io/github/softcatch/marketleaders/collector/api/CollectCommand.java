package io.github.softcatch.marketleaders.collector.api;

import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 수집 명령. 예외가 나면 앱이 0이 아닌 종료 코드로 끝난다. */
@Component
@Profile("collect")
class CollectCommand implements ApplicationRunner {

    private final CollectMarketData collect;

    CollectCommand(CollectMarketData collect) {
        this.collect = collect;
    }

    @Override
    public void run(ApplicationArguments args) {
        collect.run(date(args, "from"), date(args, "to"));
    }

    private static LocalDate date(ApplicationArguments args, String name) {
        List<String> values = args.getOptionValues(name);
        if (values == null || values.size() != 1) {
            throw new IllegalArgumentException("--" + name + "=yyyy-MM-dd를 한 번 넣는다");
        }
        try {
            return LocalDate.parse(values.getFirst());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("--" + name + "은 yyyy-MM-dd 형식의 날짜여야 한다: " + values.getFirst(), e);
        }
    }
}
