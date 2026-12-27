package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Optional;

/** 직전 20거래일 평균 대비 기준일 거래량. */
public final class VolumeRatio {

    private static final int DAYS = 20;

    private VolumeRatio() {
    }

    /** 수정 거래량을 받는다. */
    public static Optional<BigDecimal> at(List<BigDecimal> volumes, int t) {
        if (t < DAYS) {
            return Optional.empty();
        }
        BigDecimal average = volumes.subList(t - DAYS, t).stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(DAYS), MathContext.DECIMAL64);
        if (average.signum() == 0) {
            return Optional.empty();
        }
        return Optional.of(volumes.get(t).divide(average, MathContext.DECIMAL64));
    }
}
