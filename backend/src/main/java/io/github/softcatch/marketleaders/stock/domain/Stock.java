package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;

public record Stock(String code, String isin, String name, String market, StockType type, LocalDate lastListedOn) {
}
