package io.github.softcatch.marketleaders.price.application;

import io.github.softcatch.marketleaders.price.domain.DailyPrice;
import io.github.softcatch.marketleaders.price.domain.DailyPriceStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** 하루치 시세를 저장한다. 종목이 먼저 저장돼 있어야 한다. 부르는 쪽의 트랜잭션에 들어간다. */
@Service
public class SaveDailyPrices {

    private final DailyPriceStore prices;

    SaveDailyPrices(DailyPriceStore prices) {
        this.prices = prices;
    }

    /** @param market 그날의 시장. KOSPI 또는 KOSDAQ */
    public record Quote(String code, String market, BigDecimal openPrice, BigDecimal highPrice, BigDecimal lowPrice,
            BigDecimal closePrice, BigDecimal priceChange, long volume, long tradingValue, long listedShares,
            long marketCap) {
    }

    /** @param quotes 비어 있으면 아무것도 하지 않는다 */
    public void save(LocalDate tradeDate, List<Quote> quotes) {
        if (quotes.isEmpty()) {
            return;
        }
        prices.saveAll(quotes.stream().map(q -> new DailyPrice(q.code(), tradeDate, q.market(), q.openPrice(),
                q.highPrice(), q.lowPrice(), q.closePrice(), q.priceChange(), q.volume(), q.tradingValue(),
                q.listedShares(), q.marketCap())).toList());
    }
}
