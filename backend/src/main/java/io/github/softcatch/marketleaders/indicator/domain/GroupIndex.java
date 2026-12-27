package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 그룹 지수와 날짜별 시세가 있는 종목 수. 첫 종가가 생기기 전의 지수는 {@code null}이다. */
public record GroupIndex(List<BigDecimal> values, List<Integer> stockCounts) {

    /** 종목별 수정 종가(같은 거래일로 맞춘 오름차순)로 지수를 만든다. */
    public static GroupIndex of(List<List<BigDecimal>> closes) {
        List<BigDecimal> values = new ArrayList<>();
        List<Integer> stockCounts = new ArrayList<>();
        int days = closes.isEmpty() ? 0 : closes.getFirst().size();
        BigDecimal value = null;
        for (int t = 0; t < days; t++) {
            int stockCount = 0;
            int changeCount = 0;
            BigDecimal changeSum = BigDecimal.ZERO;
            for (List<BigDecimal> stock : closes) {
                BigDecimal close = stock.get(t);
                if (close == null) {
                    continue;
                }
                stockCount++;
                BigDecimal previous = t == 0 ? null : stock.get(t - 1);
                if (previous != null) {
                    changeCount++;
                    changeSum = changeSum.add(close.divide(previous, MathContext.DECIMAL64).subtract(BigDecimal.ONE));
                }
            }
            if (value == null && stockCount > 0) {
                value = new BigDecimal("100");
            } else if (changeCount > 0) {
                BigDecimal change = changeSum.divide(BigDecimal.valueOf(changeCount), MathContext.DECIMAL64);
                value = value.multiply(BigDecimal.ONE.add(change), MathContext.DECIMAL64);
            }
            values.add(value);
            stockCounts.add(stockCount);
        }
        return new GroupIndex(values, stockCounts);
    }

    /** {@code t}번째 날의 RS 점수. 그날 시세가 있는 종목이 3개 미만이면 비어 있다. */
    public Optional<BigDecimal> score(int t) {
        return stockCounts.get(t) < 3 ? Optional.empty() : RelativeStrength.score(values, t);
    }
}
