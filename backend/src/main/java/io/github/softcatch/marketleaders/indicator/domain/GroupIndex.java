package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 그룹 지수와 날짜별 시세가 있는 종목 수. 종목이 없는 날의 지수는 {@code null}이다. */
public record GroupIndex(List<BigDecimal> values, List<Integer> stockCounts) {

    private static final int SCALE = 10;

    /** 한 종목의 하루. 등락률은 직전 종가가 아니라 기준가로 구한다. */
    public record Day(BigDecimal close, BigDecimal basePrice, long volume) {
    }

    /** 종목별 하루(같은 거래일로 맞춘 오름차순, 시세가 없는 날은 null)로 지수를 만든다. */
    public static GroupIndex of(List<List<Day>> stocks) {
        List<BigDecimal> values = new ArrayList<>();
        List<Integer> stockCounts = new ArrayList<>();
        int days = stocks.isEmpty() ? 0 : stocks.getFirst().size();
        BigDecimal last = null;
        for (int i = 0; i < days; i++) {
            int t = i;
            int stockCount = (int) stocks.stream().filter(stock -> stock.get(t) != null).count();
            last = next(last, stockCount, stocks.stream()
                    .filter(stock -> t > 0 && stock.get(t - 1) != null)
                    .map(stock -> stock.get(t)).filter(Objects::nonNull).toList());
            values.add(stockCount == 0 ? null : last);
            stockCounts.add(stockCount);
        }
        return new GroupIndex(values, stockCounts);
    }

    /**
     * 하루를 이은 지수. 종목이 없거나 평균에 넣을 종목이 없으면 last 그대로다.
     *
     * @param last 마지막 지수. 아직 없으면 null
     * @param stockCount 그날 시세가 있는 종목 수
     * @param continued 그중 전 거래일에도 시세가 있던 종목. 상장 첫날과 합병 첫날인 종목은 넣지 않는다
     */
    public static BigDecimal next(BigDecimal last, int stockCount, List<Day> continued) {
        if (last == null) {
            return stockCount == 0 ? null : new BigDecimal("100");
        }
        List<Day> traded = continued.stream().filter(day -> day.volume() > 0).toList();
        if (traded.isEmpty()) {
            return last;
        }
        BigDecimal ratioSum = traded.stream()
                .map(day -> day.close().divide(day.basePrice(), MathContext.DECIMAL64))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return last.multiply(ratioSum).divide(BigDecimal.valueOf(traded.size()), SCALE, RoundingMode.HALF_UP);
    }

    /** {@code t}번째 날의 RS 점수. 그날 시세가 있는 종목이 3개 미만이면 비어 있다. */
    public Optional<BigDecimal> score(int t) {
        List<BigDecimal> filled = new ArrayList<>();
        for (BigDecimal value : values.subList(0, t + 1)) {
            filled.add(value == null && !filled.isEmpty() ? filled.getLast() : value);
        }
        return score(filled, stockCounts.get(t));
    }

    /**
     * 마지막 날의 RS 점수.
     *
     * @param filled 거래일마다 하나씩인 지수. 종목이 없는 날은 그 전의 마지막 지수이고, 첫 지수보다 앞은 null이다
     */
    public static Optional<BigDecimal> score(List<BigDecimal> filled, int stockCount) {
        return stockCount < 3 ? Optional.empty() : RelativeStrength.score(filled, filled.size() - 1);
    }
}
