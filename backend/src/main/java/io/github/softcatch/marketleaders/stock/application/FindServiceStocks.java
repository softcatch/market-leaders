package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.StockStore;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** RS, 신고가, 산업군 계산에 쓰는 서비스 대상 종목을 찾는다. 다른 기능은 기준을 복사하지 않고 이것을 부른다. */
@Service
public class FindServiceStocks {

    private final StockStore stocks;

    FindServiceStocks(StockStore stocks) {
        this.stocks = stocks;
    }

    /**
     * 지금 종류가 아니라 date 당일의 종류로 고른다. 이력을 아직 받지 않은 날짜면 오류 없이 마지막으로 아는 종류로 답하므로,
     * date의 STOCK_TYPE_HISTORY 완료 기록이 있을 때만 부른다.
     */
    public List<String> on(LocalDate date) {
        return stocks.findServiceCodesOn(date);
    }
}
