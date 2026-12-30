package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;

/** 그룹 값을 구할 때 쓰는 한 종목의 하루. continued는 전 거래일에도 시세가 있었는지이고, 구하지 못한 종목 지표는 null이다. */
public record GroupStock(String code, String market, BigDecimal closePrice, BigDecimal basePrice, long volume,
        BigDecimal marketCap, boolean continued, Integer rs, Boolean newHigh, BigDecimal volumeRatio,
        Boolean aboveMa50) {

    public GroupStock asFirstDay() {
        return new GroupStock(code, market, closePrice, basePrice, volume, marketCap, false, rs, newHigh, volumeRatio,
                aboveMa50);
    }
}
