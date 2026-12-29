package io.github.softcatch.marketleaders.price.application;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import io.github.softcatch.marketleaders.price.domain.AdjustedPrice;
import io.github.softcatch.marketleaders.price.domain.DailyPrice;
import io.github.softcatch.marketleaders.price.domain.PriceAdjustment;
import io.github.softcatch.marketleaders.price.domain.PriceAdjustmentStore;
import io.github.softcatch.marketleaders.stock.application.FindMergerDates;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/** 수정주가를 읽는 유일한 곳. */
@Service
public class FindAdjustedPrices {

    private final PriceAdjustmentStore store;
    private final FindMergerDates mergerDates;

    FindAdjustedPrices(PriceAdjustmentStore store, FindMergerDates mergerDates) {
        this.store = store;
        this.mergerDates = mergerDates;
    }

    /**
     * from과 to를 모두 포함한다. 스팩과 합병한 종목은 합병한 날부터 준다.
     * 합병한 날은 {@link FindMergerDates#on}으로 찾으므로 asOf의 STOCK_TYPE_HISTORY 완료 기록이 있을 때만 부른다.
     *
     * @param asOf 기준 날짜. 이날까지의 기준가 변경과 합병만 반영한다. to보다 앞일 수 없다
     * @return 종목코드별 날짜 오름차순 수정주가. 구간에 시세가 없거나 모두 합병 전인 종목은 없다
     */
    public Map<String, List<AdjustedPrice>> find(List<String> codes, LocalDate from, LocalDate to, LocalDate asOf) {
        if (asOf.isBefore(to)) {
            throw new IllegalArgumentException("기준 날짜(" + asOf + ")가 종료일(" + to + ")보다 앞이다");
        }
        if (codes.isEmpty()) {
            return Map.of();
        }
        Map<String, List<PriceAdjustment>> adjustments = store.findAdjustments(codes, from, asOf).stream()
                .collect(groupingBy(PriceAdjustment::code));
        Map<String, LocalDate> mergers = mergerDates.on(codes, asOf);
        Map<String, List<AdjustedPrice>> adjusted = new HashMap<>();
        store.findPrices(codes, from, to).stream()
                .filter(price -> !price.tradeDate().isBefore(mergers.getOrDefault(price.code(), from)))
                .collect(groupingBy(DailyPrice::code))
                .forEach((code, prices) -> adjusted.put(code,
                        AdjustedPrice.adjust(prices, adjustments.getOrDefault(code, List.of()))));
        return adjusted;
    }

    /** 같은 거래일로 맞춘 한 종목의 수정주가와 수정 거래량. 시세가 없는 날은 네 값이 모두 null이다. */
    public record Series(List<BigDecimal> highs, List<BigDecimal> lows, List<BigDecimal> closes,
                         List<BigDecimal> volumes) {
    }

    /**
     * 마지막 거래일을 기준 날짜로 {@link #find}를 불러 거래일마다 값 하나씩으로 맞춘다.
     *
     * @param tradingDays 빠진 날이 없는 거래일 오름차순
     */
    public Map<String, Series> findSeries(List<String> codes, List<LocalDate> tradingDays) {
        LocalDate last = tradingDays.getLast();
        Map<String, Series> series = new HashMap<>();
        find(codes, tradingDays.getFirst(), last, last).forEach((code, prices) -> {
            Map<LocalDate, AdjustedPrice> byDate = prices.stream().collect(toMap(AdjustedPrice::tradeDate, identity()));
            series.put(code, new Series(align(tradingDays, byDate, AdjustedPrice::highPrice),
                    align(tradingDays, byDate, AdjustedPrice::lowPrice),
                    align(tradingDays, byDate, AdjustedPrice::closePrice),
                    align(tradingDays, byDate, AdjustedPrice::volume)));
        });
        return series;
    }

    private static List<BigDecimal> align(List<LocalDate> tradingDays, Map<LocalDate, AdjustedPrice> byDate,
            Function<AdjustedPrice, BigDecimal> value) {
        return tradingDays.stream().map(byDate::get).map(price -> price == null ? null : value.apply(price)).toList();
    }
}
