package io.github.softcatch.marketleaders.stock.domain;

import java.math.BigDecimal;

/** 종목 목록의 한 줄. 비율과 배율은 반올림하기 전의 값이다. 구할 수 없는 지표는 null이다. */
public record ListedStockQuote(String code, String name, String market, BigDecimal closePrice, BigDecimal changeRate,
        Integer rs, BigDecimal volumeRatio, long volume, long tradingValue, BigDecimal marketCap, Boolean isNewHigh) {
}
