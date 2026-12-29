package io.github.softcatch.marketleaders.price.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 차트의 봉 하나. 가격은 소수 둘째 자리, 거래량은 정수로 반올림한 값이다.
 * 기간 내내 거래가 없으면 시가, 고가, 저가, 최고가일, 최저가일이 null이다.
 *
 * @param date 봉의 첫 거래일
 */
public record Candle(LocalDate date, BigDecimal openPrice, BigDecimal highPrice, BigDecimal lowPrice,
        BigDecimal closePrice, BigDecimal volume, LocalDate highDate, LocalDate lowDate) {

    /** prices와 결과 모두 날짜 오름차순이다. */
    public static List<Candle> group(List<AdjustedPrice> prices, CandleInterval interval) {
        Map<LocalDate, List<AdjustedPrice>> periods = new LinkedHashMap<>();
        for (AdjustedPrice price : prices) {
            periods.computeIfAbsent(interval.startOf(price.tradeDate()), start -> new ArrayList<>()).add(price);
        }
        return periods.values().stream().map(Candle::of).toList();
    }

    /**
     * date가 from 이후인 봉과 그 앞의 warmup개를 준다. from 이후인 봉이 없으면 빈 목록이다.
     *
     * @param candles 날짜 오름차순
     */
    public static List<Candle> from(List<Candle> candles, LocalDate from, int warmup) {
        for (int i = 0; i < candles.size(); i++) {
            if (!candles.get(i).date.isBefore(from)) {
                return candles.subList(Math.max(0, i - warmup), candles.size());
            }
        }
        return List.of();
    }

    /** 비교와 합은 반올림하기 전의 값으로 한다. 최고가와 최저가가 여러 날이면 가장 이른 날이다. */
    private static Candle of(List<AdjustedPrice> days) {
        AdjustedPrice open = null;
        AdjustedPrice high = null;
        AdjustedPrice low = null;
        BigDecimal volume = BigDecimal.ZERO;
        for (AdjustedPrice day : days) {
            volume = volume.add(day.volume());
            if (day.openPrice() == null) {
                continue;
            }
            if (open == null) {
                open = day;
            }
            if (high == null || day.highPrice().compareTo(high.highPrice()) > 0) {
                high = day;
            }
            if (low == null || day.lowPrice().compareTo(low.lowPrice()) < 0) {
                low = day;
            }
        }
        LocalDate date = days.getFirst().tradeDate();
        BigDecimal close = price(days.getLast().closePrice());
        BigDecimal totalVolume = volume.setScale(0, RoundingMode.HALF_UP);
        if (open == null) {
            return new Candle(date, null, null, null, close, totalVolume, null, null);
        }
        return new Candle(date, price(open.openPrice()), price(high.highPrice()), price(low.lowPrice()), close,
                totalVolume, high.tradeDate(), low.tradeDate());
    }

    private static BigDecimal price(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
