package io.github.softcatch.marketleaders.price.application;

import io.github.softcatch.marketleaders.price.domain.AdjustedPrice;
import io.github.softcatch.marketleaders.price.domain.Candle;
import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import io.github.softcatch.marketleaders.stock.application.FindStockDetail;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 공개된 최근 날짜를 기준으로 한 종목의 차트 시세를 만든다. */
@Service
public class FindStockCandles {

    private final FindStockDetail stockDetail;
    private final FindAdjustedPrices adjustedPrices;

    FindStockCandles(FindStockDetail stockDetail, FindAdjustedPrices adjustedPrices) {
        this.stockDetail = stockDetail;
        this.adjustedPrices = adjustedPrices;
    }

    /**
     * 볼 수 없는 종목의 기준은 종목 상세와 같다.
     *
     * @param from null이면 가장 오래된 봉부터 주고 warmup은 쓰지 않는다
     * @param to null이거나 최근 기준일보다 뒤면 최근 기준일까지다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockCandles find(String code, CandleInterval interval, LocalDate from, LocalDate to, int warmup) {
        LocalDate asOf = stockDetail.find(code).asOf();
        LocalDate last = to == null || to.isAfter(asOf) ? asOf : to;
        // from부터 읽으면 from이 들어 있는 주·월·연봉이 잘리므로 처음부터 읽는다.
        List<AdjustedPrice> prices = adjustedPrices.find(List.of(code), LocalDate.EPOCH, last, asOf)
                .getOrDefault(code, List.of());
        List<Candle> candles = Candle.group(prices, interval);
        return new StockCandles(asOf, from == null ? candles : Candle.from(candles, from, warmup));
    }

    public record StockCandles(LocalDate asOf, List<Candle> candles) {
    }
}
