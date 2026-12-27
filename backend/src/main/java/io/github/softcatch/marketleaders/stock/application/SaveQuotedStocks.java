package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.Stock;
import io.github.softcatch.marketleaders.stock.domain.StockStore;
import io.github.softcatch.marketleaders.stock.domain.StockType;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** 시세에 나온 종목 가운데 목록에 없는 것만 저장한다. 그날 시세보다 먼저, 부르는 쪽의 트랜잭션에서 부른다. */
@Service
public class SaveQuotedStocks {

    private final StockStore stocks;

    SaveQuotedStocks(StockStore stocks) {
        this.stocks = stocks;
    }

    /** @param market KOSPI 또는 KOSDAQ */
    public record Quoted(String code, String isin, String name, String market) {
    }

    /** @param quoted 비어 있으면 아무것도 하지 않는다 */
    public void save(LocalDate tradeDate, List<Quoted> quoted) {
        if (quoted.isEmpty()) {
            return;
        }
        stocks.saveUnlisted(tradeDate, quoted.stream().map(q -> new Stock(q.code(), q.isin(), q.name(), q.market(),
                StockType.classifyUnlisted(q.code()), null)).toList());
    }
}
