package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListStore;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 공개된 최근 날짜의 종목 하나를 찾는다. */
@Service
public class FindStockDetail {

    private final FindTradingDates tradingDates;
    private final FindDelistedStocks delistedStocks;
    private final StockListStore stocks;

    FindStockDetail(FindTradingDates tradingDates, FindDelistedStocks delistedStocks, StockListStore stocks) {
        this.tradingDates = tradingDates;
        this.delistedStocks = delistedStocks;
        this.stocks = stocks;
    }

    /** 상장폐지된 종목, 서비스 대상이 아닌 종목, 없는 종목코드는 구분하지 않고 STOCK-001이다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockDetail find(String code) {
        LocalDate asOf = tradingDates.latest();
        StockListCondition condition =
                new StockListCondition("ALL", null, null, false, new String[] {code}, StockSort.RS, false, 1, null);
        List<ListedStockQuote> found = stocks.find(asOf, condition, 1, 0);
        if (found.isEmpty() || delistedStocks.on(asOf).contains(code)) {
            throw new ApiException(ErrorCode.STOCK_001);
        }
        return new StockDetail(asOf, found.getFirst());
    }

    public record StockDetail(LocalDate asOf, ListedStockQuote stock) {
    }
}
