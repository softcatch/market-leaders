package io.github.softcatch.marketleaders.stock.domain;

import java.math.BigDecimal;

/** 종목 목록, 주도주 보드, 종목 상세가 함께 쓰는 하루치 종목. 비율과 배율은 반올림하기 전의 값이다. 구할 수 없는 값은 null이다. 산업군이 없으면 sectorId와 sectorName이 null이다. 기준가가 0이면 changeRate도 null이다. */
public record ListedStockQuote(String code, String name, String market, Long sectorId, String sectorName,
        BigDecimal closePrice, BigDecimal changeRate, Integer rs, BigDecimal volumeRatio, long volume, long tradingValue,
        BigDecimal marketCap, Boolean isNewHigh, BigDecimal priceChange, BigDecimal lowPrice, BigDecimal highPrice,
        BigDecimal highGapPct, BigDecimal low52w, BigDecimal high52w) {
}
