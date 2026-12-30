package io.github.softcatch.marketleaders.sector.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.sector.domain.ListedSector;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore.Category;
import io.github.softcatch.marketleaders.sector.domain.SectorStore;
import io.github.softcatch.marketleaders.stock.application.FindDelistedStocks;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 산업군 목록과 대분류 목록을 찾는다. 읽는 사이에 전체 계산이 커밋돼도 섞이지 않게 한 시점의 데이터만 읽는다. */
@Service
public class FindSectorList {

    private final FindTradingDates tradingDates;
    private final FindDelistedStocks delistedStocks;
    private final SectorStore days;
    private final SectorListStore sectors;

    FindSectorList(FindTradingDates tradingDates, FindDelistedStocks delistedStocks, SectorStore days,
            SectorListStore sectors) {
        this.tradingDates = tradingDates;
        this.delistedStocks = delistedStocks;
        this.days = days;
        this.sectors = sectors;
    }

    /**
     * @param date           요청에서 받은 그대로. 생략했으면 null
     * @param categoryId     null이면 전체
     * @param rankChangeDays 몇 거래일 전의 순위와 비교할지
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SectorList find(String date, String market, Integer categoryId, int rankChangeDays) {
        LocalDate asOf = tradingDates.resolve(date);
        // 빈 목록으로 답하면 화면이 해당하는 산업군이 없다고 안내한다.
        if (!days.hasDays(asOf)) {
            throw new ApiException(ErrorCode.DATE_002);
        }
        return new SectorList(asOf, sectors.find(asOf, market, categoryId, rankChangeDays),
                delistedStocks.on(tradingDates.latest()));
    }

    /** 산업군 값이 없는 날짜여도 답한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CategoryList categories() {
        return new CategoryList(tradingDates.latest(), sectors.findCategories());
    }

    /** delistedCodes는 대표 종목이 아닌 종목도 담은, 지금 상장폐지된 종목 전부다. */
    public record SectorList(LocalDate asOf, List<ListedSector> sectors, Set<String> delistedCodes) {
    }

    public record CategoryList(LocalDate asOf, List<Category> categories) {
    }
}
