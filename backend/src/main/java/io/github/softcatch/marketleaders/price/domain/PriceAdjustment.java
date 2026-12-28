package io.github.softcatch.marketleaders.price.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 기준가가 직전 종가와 다른 날. 이날보다 앞선 가격에 basePrice / prevClose를 곱한다. */
public record PriceAdjustment(String code, LocalDate tradeDate, BigDecimal basePrice, BigDecimal prevClose) {
}
