package io.github.softcatch.marketleaders.price.domain;

import java.time.LocalDate;

/** 종목과 날짜의 짝. */
public record StockDay(String code, LocalDate date) {
}
