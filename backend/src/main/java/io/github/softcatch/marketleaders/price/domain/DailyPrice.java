package io.github.softcatch.marketleaders.price.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 한 종목의 하루 시세. 0은 가격이 아니라서 시가, 고가, 저가가 0이면 null로 바꾼다. */
public record DailyPrice(String code, LocalDate tradeDate, String market,
        BigDecimal openPrice, BigDecimal highPrice, BigDecimal lowPrice, BigDecimal closePrice, BigDecimal priceChange,
        long volume, long tradingValue, long listedShares, long marketCap) {

    public DailyPrice {
        openPrice = zeroToNull(openPrice);
        highPrice = zeroToNull(highPrice);
        lowPrice = zeroToNull(lowPrice);
    }

    private static BigDecimal zeroToNull(BigDecimal price) {
        return price == null || price.signum() == 0 ? null : price;
    }
}
