package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.DelistedStockStore;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 응답의 isDelisted를 판단한다. 다른 기능은 기준을 복사하지 않고 이것을 부른다. */
@Service
public class FindDelistedStocks {

    private final DelistedStockStore stocks;

    FindDelistedStocks(DelistedStockStore stocks) {
        this.stocks = stocks;
    }

    /** 상장폐지된 종목코드. 화면에서 고른 날짜가 아니라 공개된 최근 날짜를 넘긴다. */
    public Set<String> on(LocalDate latestPublishedDate) {
        return stocks.findDelistedCodesOn(latestPublishedDate);
    }
}
