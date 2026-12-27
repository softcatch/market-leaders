package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 52주 신고가 여부와 신고가까지 남은 거리(%). */
public record NewHigh(boolean broken, BigDecimal gapPct) {

    private static final int DAYS = 252;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 수정 고가와 수정 종가를 받는다. 거래가 없던 날의 고가는 null이다. */
    public static Optional<NewHigh> at(List<BigDecimal> highs, List<BigDecimal> closes, int t) {
        // 고가만 비면 거래정지일이고, 종가까지 비면 상장 전이라 252거래일이 안 된다.
        if (t < DAYS || closes.get(t - DAYS) == null) {
            return Optional.empty();
        }
        BigDecimal high = highs.get(t);
        return highs.subList(t - DAYS, t).stream()
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .map(previousHigh -> new NewHigh(
                        high != null && high.compareTo(previousHigh) > 0,
                        gapPct(previousHigh, closes.get(t))));
    }

    private static BigDecimal gapPct(BigDecimal previousHigh, BigDecimal close) {
        return previousHigh.subtract(close).max(BigDecimal.ZERO)
                .multiply(HUNDRED)
                .divide(previousHigh, MathContext.DECIMAL64);
    }
}
