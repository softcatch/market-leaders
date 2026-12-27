package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.StockStore;
import java.util.Set;
import org.springframework.stereotype.Service;

/** RS, 신고가, 산업군 계산에 쓰는 서비스 대상 종목을 찾는다. 다른 기능은 기준을 복사하지 않고 이것을 부른다. */
@Service
public class FindServiceStocks {

    private final StockStore stocks;

    FindServiceStocks(StockStore stocks) {
        this.stocks = stocks;
    }

    public Set<String> codes() {
        return stocks.findServiceCodes();
    }
}
