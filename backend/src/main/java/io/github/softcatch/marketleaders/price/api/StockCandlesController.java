package io.github.softcatch.marketleaders.price.api;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.price.application.FindStockCandles;
import io.github.softcatch.marketleaders.price.application.FindStockCandles.StockCandles;
import io.github.softcatch.marketleaders.price.domain.Candle;
import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StockCandlesController {

    private static final int DEFAULT_WARMUP = 120;
    private static final int MAX_WARMUP = 300;

    private final FindStockCandles stockCandles;

    StockCandlesController(FindStockCandles stockCandles) {
        this.stockCandles = stockCandles;
    }

    /** 모두 문자열로 받는다. 이름만 있고 값이 빈 요청은 생략이 아니라 오류다. */
    @GetMapping("/api/stocks/{code}/candles")
    ApiResponse<Candles> candles(
            @PathVariable String code,
            @RequestParam(required = false) String interval,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String warmup) {
        StockCandles found = stockCandles.find(code,
                interval == null ? CandleInterval.DAY : interval(interval),
                from == null ? null : RequestValues.date(from),
                to == null ? null : RequestValues.date(to),
                warmup == null ? DEFAULT_WARMUP : RequestValues.integer(warmup, 0, MAX_WARMUP));
        return new ApiResponse<>(found.asOf(), new Candles(found.candles()));
    }

    private static CandleInterval interval(String value) {
        return switch (value) {
            case "day" -> CandleInterval.DAY;
            case "week" -> CandleInterval.WEEK;
            case "month" -> CandleInterval.MONTH;
            case "year" -> CandleInterval.YEAR;
            default -> throw new ApiException(ErrorCode.COMMON_001);
        };
    }

    record Candles(List<Candle> candles) {
    }
}
