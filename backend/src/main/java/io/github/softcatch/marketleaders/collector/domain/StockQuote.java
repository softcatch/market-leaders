package io.github.softcatch.marketleaders.collector.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 하루 시세. 거래가 없는 날은 출처가 준 대로 시가, 고가, 저가가 0이다. */
public record StockQuote(LocalDate tradeDate, String code, String isin, String name, Market market,
        BigDecimal openPrice, BigDecimal highPrice, BigDecimal lowPrice, BigDecimal closePrice, BigDecimal priceChange,
        long volume, long tradingValue, long listedShares, long marketCap) {
}
