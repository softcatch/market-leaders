package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListStore;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 기준 날짜의 종목 목록을 찾는다. */
@Service
public class FindStockList {

    private static final int PAGE_SIZE = 50;

    private final FindTradingDates tradingDates;
    private final FindDelistedStocks delistedStocks;
    private final StockListStore stocks;

    FindStockList(FindTradingDates tradingDates, FindDelistedStocks delistedStocks, StockListStore stocks) {
        this.tradingDates = tradingDates;
        this.delistedStocks = delistedStocks;
        this.stocks = stocks;
    }

    /**
     * 조회하는 사이에 배치가 결과를 바꿔도 날짜, 개수, 목록이 서로 맞도록 한 시점의 데이터만 읽는다.
     *
     * @param date 요청에서 받은 그대로. 생략했으면 null
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockList find(String date, StockListCondition condition) {
        LocalDate asOf = tradingDates.resolve(date);
        int totalCount = stocks.count(asOf, condition);
        int totalPages = condition.codes() == null ? Math.ceilDiv(totalCount, PAGE_SIZE) : Math.min(totalCount, 1);
        long offset = (condition.page() - 1L) * PAGE_SIZE;
        return new StockList(asOf, totalCount, totalPages, stocks.find(asOf, condition, PAGE_SIZE, offset),
                delistedStocks.on(tradingDates.latest()));
    }

    /** delistedCodes는 목록에 없는 종목도 담은, 지금 상장폐지된 종목 전부다. */
    public record StockList(LocalDate asOf, int totalCount, int totalPages, List<ListedStockQuote> stocks,
            Set<String> delistedCodes) {
    }
}
