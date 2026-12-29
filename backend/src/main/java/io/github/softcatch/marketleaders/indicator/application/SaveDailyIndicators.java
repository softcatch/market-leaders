package io.github.softcatch.marketleaders.indicator.application;

import static java.util.stream.Collectors.toSet;

import io.github.softcatch.marketleaders.collector.application.CalculateCollectedDate;
import io.github.softcatch.marketleaders.indicator.domain.DailyIndicatorStore;
import io.github.softcatch.marketleaders.indicator.domain.RelativeStrength;
import io.github.softcatch.marketleaders.indicator.domain.StockIndicator;
import io.github.softcatch.marketleaders.price.application.FindAdjustedPrices;
import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 날짜 하나의 종목 지표를 계산해 저장한다. 다시 실행하면 그 날짜를 통째로 바꾼다. */
@Service
public class SaveDailyIndicators {

    /** 하루를 계산할 때 읽는 거래일 수. 계산할 날짜를 포함한다. */
    public static final int TRADING_DAYS = StockIndicator.DAYS;

    /** 한 번에 읽는 종목 수. 전 종목의 시세를 한꺼번에 메모리에 올리지 않는다. */
    private static final int STOCKS_PER_READ = 100;

    private final CalculateCollectedDate collectedDate;
    private final FindServiceStocks serviceStocks;
    private final FindAdjustedPrices prices;
    private final DailyIndicatorStore store;

    SaveDailyIndicators(CalculateCollectedDate collectedDate, FindServiceStocks serviceStocks,
            FindAdjustedPrices prices, DailyIndicatorStore store) {
        this.collectedDate = collectedDate;
        this.serviceStocks = serviceStocks;
        this.prices = prices;
        this.store = store;
    }

    public void run(LocalDate date) {
        run(date, () -> { });
    }

    /** @param afterSave 지표를 저장한 트랜잭션 안에서 이어서 부른다. 예외를 던지면 지표도 되돌려진다 */
    public void run(LocalDate date, Runnable afterSave) {
        run(date, EnumSet.allOf(IndicatorItem.class), afterSave);
    }

    /** @param items 바꿀 항목. 전부면 그 날짜를 통째로 바꾸고, 일부면 이미 저장한 날짜의 그 열만 바꾼다 */
    public void run(LocalDate date, Set<IndicatorItem> items, Runnable afterSave) {
        collectedDate.run(date, tradingDays -> calculate(date, tradingDays), indicators -> {
            if (items.size() == IndicatorItem.values().length) {
                store.replace(date, indicators);
            } else if (!store.update(date, indicators, items.stream().map(Enum::name).collect(toSet()))) {
                throw new IllegalStateException(date + "은 대상 종목이 저장된 것과 달라 일부 항목만 바꿀 수 없다. 전체 항목을 다시 계산한다");
            }
            afterSave.run();
        });
    }

    private List<StockIndicator> calculate(LocalDate date, List<LocalDate> tradingDays) {
        List<LocalDate> days = tradingDays.subList(
                Math.max(0, tradingDays.size() - StockIndicator.DAYS), tradingDays.size());
        List<String> codes = serviceStocks.on(date);
        List<StockIndicator> indicators = new ArrayList<>();
        for (int i = 0; i < codes.size(); i += STOCKS_PER_READ) {
            prices.findSeries(codes.subList(i, Math.min(i + STOCKS_PER_READ, codes.size())), days)
                    .forEach((code, series) -> {
                        if (series.closes().getLast() != null) { // 그날 시세가 있는 종목만 순위에 넣는다.
                            indicators.add(StockIndicator.of(code, series.highs(), series.lows(), series.closes(),
                                    series.volumes()));
                        }
                    });
        }
        return withRatings(indicators);
    }

    /** RS 순위는 나눠 읽은 묶음이 아니라 전 종목의 점수로 매긴다. */
    private static List<StockIndicator> withRatings(List<StockIndicator> indicators) {
        Map<String, BigDecimal> scores = new HashMap<>();
        for (StockIndicator indicator : indicators) {
            if (indicator.rsScore() != null) {
                scores.put(indicator.stockCode(), indicator.rsScore());
            }
        }
        Map<String, Integer> ratings = RelativeStrength.ratings(scores);
        return indicators.stream().map(indicator -> indicator.withRsRating(ratings.get(indicator.stockCode()))).toList();
    }
}
