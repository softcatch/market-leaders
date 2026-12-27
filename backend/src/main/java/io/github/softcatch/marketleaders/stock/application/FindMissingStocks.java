package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.StockStore;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** 상장종목 목록에 한 번도 없어 종류를 모르는 종목을 찾는다. */
@Service
public class FindMissingStocks {

    private final StockStore stocks;

    FindMissingStocks(StockStore stocks) {
        this.stocks = stocks;
    }

    /** 그 종목들의 마지막 시세 날짜. 중복 없이 오래된 날부터. */
    public List<LocalDate> lastTradeDates() {
        return stocks.findMissingLastTradeDates();
    }
}
