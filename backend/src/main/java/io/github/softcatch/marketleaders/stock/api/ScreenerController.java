package io.github.softcatch.marketleaders.stock.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.stock.api.StockListController.Stocks;
import io.github.softcatch.marketleaders.stock.application.FindStockList;
import io.github.softcatch.marketleaders.stock.domain.BarInterval;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import java.math.BigDecimal;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ScreenerController {

    private static final Set<Integer> AVERAGES = Set.of(5, 20, 60, 120);
    private static final BigDecimal MAX_DECIMAL = BigDecimal.valueOf(1_000_000);
    private static final int MAX_SCALE = 4;

    private final FindStockList stockList;

    ScreenerController(FindStockList stockList) {
        this.stockList = stockList;
    }

    /** 모르는 필드와 JSON 타입이 다른 값은 application.yaml의 Jackson 설정이 거절한다. */
    @PostMapping(path = "/api/screener", consumes = MediaType.APPLICATION_JSON_VALUE)
    ApiResponse<Stocks> screen(@RequestBody Conditions request) {
        StockSort sort = request.sort == null ? StockSort.RS
                : StockSort.of(request.sort).orElseThrow(() -> new ApiException(ErrorCode.COMMON_001));
        ScreenCondition screen = new ScreenCondition(
                candle(request.candle),
                volume(request.volume),
                change(request.change),
                streak(request.bullishStreak),
                streak(request.risingStreak),
                psychology(request.psychology),
                aboveMa50(request.aboveMa50),
                daysWithin(request.minRsWithin, request.minRs),
                range(request.maxGap, 0, 100),
                daysWithin(request.maxGapWithin, request.maxGap),
                goldenCross(request.goldenCross));
        StockListCondition condition = new StockListCondition(
                RequestValues.market(request.market),
                range(request.sectorId, 1, Integer.MAX_VALUE),
                range(request.minRs, 1, 99),
                false,
                null,
                sort,
                request.dir == null ? sort.ascendingByDefault() : RequestValues.oneOf(request.dir, "asc", "desc"),
                request.page == null ? 1 : range(request.page, 1, Integer.MAX_VALUE),
                screen);
        return StockListController.response(stockList.find(request.date, condition, null, false));
    }

    private static ScreenCondition.Candle candle(Candle request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        int within = within(request.within, interval);
        return new ScreenCondition.Candle(interval, within, isBullish(required(request.type)),
                minCount(request.minCount, within));
    }

    private static ScreenCondition.Volume volume(Volume request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        int within = within(request.within, interval);
        int average = required(request.average);
        requireAverage(average, interval);
        BigDecimal minRatio = decimal(request.minRatio);
        require(minRatio.signum() > 0);
        return new ScreenCondition.Volume(interval, within, average, minRatio,
                request.candle == null ? null : isBullish(request.candle), minCount(request.minCount, within));
    }

    private static ScreenCondition.Change change(Change request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        int within = within(request.within, interval);
        return new ScreenCondition.Change(interval, within, decimal(request.minRate),
                minCount(request.minCount, within));
    }

    private static ScreenCondition.Streak streak(Streak request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        return new ScreenCondition.Streak(interval, withinOrOne(request.within, interval),
                required(range(request.min, 2, 20)));
    }

    private static ScreenCondition.Psychology psychology(Psychology request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        Integer min = range(request.min, 0, 100);
        Integer max = range(request.max, 0, 100);
        require(min != null || max != null);
        require(min == null || max == null || min <= max);
        return new ScreenCondition.Psychology(interval, withinOrOne(request.within, interval), min, max);
    }

    /** 50은 평균 기간을 고를 수 없던 예전 요청을 위해 여기서만 받는다. */
    private static ScreenCondition.AboveMa50 aboveMa50(AboveMa50 request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        int average = request.average == null ? 50 : request.average;
        if (average != 50) {
            requireAverage(average, interval);
        }
        return new ScreenCondition.AboveMa50(interval, withinOrOne(request.within, interval), average);
    }

    private static ScreenCondition.GoldenCross goldenCross(GoldenCross request) {
        if (request == null) {
            return null;
        }
        BarInterval interval = interval(request.interval);
        int shortAverage = required(request.shortAverage);
        int longAverage = required(request.longAverage);
        requireAverage(shortAverage, interval);
        requireAverage(longAverage, interval);
        require(shortAverage < longAverage);
        Integer min = range(request.min, 1, maxWithin(interval));
        Integer max = range(request.max, 1, maxWithin(interval));
        require(min == null || max == null || min <= max);
        return new ScreenCondition.GoldenCross(interval, shortAverage, longAverage, min, max);
    }

    private static void requireAverage(int average, BarInterval interval) {
        require(AVERAGES.contains(average) && !(interval == BarInterval.MONTH && average == 120));
    }

    private static BarInterval interval(String value) {
        return switch (value) {
            case null -> BarInterval.DAY;
            case "day" -> BarInterval.DAY;
            case "week" -> BarInterval.WEEK;
            case "month" -> BarInterval.MONTH;
            default -> throw new ApiException(ErrorCode.COMMON_001);
        };
    }

    private static int within(Integer value, BarInterval interval) {
        return required(range(value, 1, maxWithin(interval)));
    }

    private static int withinOrOne(Integer value, BarInterval interval) {
        return value == null ? 1 : within(value, interval);
    }

    /** 기준값(condition) 없이 기간만 보내면 거절한다. */
    private static int daysWithin(Integer value, Integer condition) {
        require(value == null || condition != null);
        return withinOrOne(value, BarInterval.DAY);
    }

    private static int maxWithin(BarInterval interval) {
        return switch (interval) {
            case DAY -> 250;
            case WEEK -> 52;
            case MONTH -> 12;
        };
    }

    private static int minCount(Integer value, int within) {
        return value == null ? 1 : range(value, 1, within);
    }

    private static boolean isBullish(String value) {
        return RequestValues.oneOf(value, "bullish", "bearish");
    }

    /** 1e1000000처럼 짧게 써도 자릿수가 아주 긴 수는 DB에 보내면 오류나 큰 부하가 되므로 크기와 소수 자릿수를 막는다. */
    private static BigDecimal decimal(BigDecimal value) {
        require(value != null && value.scale() <= MAX_SCALE && value.abs().compareTo(MAX_DECIMAL) <= 0);
        return value;
    }

    private static <T> T required(T value) {
        require(value != null);
        return value;
    }

    /** 생략한 값은 null 그대로다. */
    private static Integer range(Integer value, int min, int max) {
        require(value == null || value >= min && value <= max);
        return value;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new ApiException(ErrorCode.COMMON_001);
        }
    }

    record Conditions(String date, String market, Integer sectorId, Candle candle, Volume volume, Change change,
            Streak bullishStreak, Streak risingStreak, Psychology psychology, AboveMa50 aboveMa50, Integer minRs,
            Integer minRsWithin, Integer maxGap, Integer maxGapWithin, GoldenCross goldenCross, String sort,
            String dir, Integer page) {
    }

    record Candle(String interval, Integer within, String type, Integer minCount) {
    }

    record Volume(String interval, Integer within, Integer average, BigDecimal minRatio, String candle,
            Integer minCount) {
    }

    record Change(String interval, Integer within, BigDecimal minRate, Integer minCount) {
    }

    record Streak(String interval, Integer within, Integer min) {
    }

    record Psychology(String interval, Integer within, Integer min, Integer max) {
    }

    record AboveMa50(String interval, Integer within, Integer average) {
    }

    /** short와 long은 자바 예약어라 이름을 따로 정한다. */
    record GoldenCross(String interval, @JsonProperty("short") Integer shortAverage,
            @JsonProperty("long") Integer longAverage, Integer min, Integer max) {
    }
}
