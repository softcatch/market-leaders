package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;

/** @param lastListedOn 목록에서 마지막으로 확인한 날. 목록에 한 번도 없던 종목은 null */
public record Stock(String code, String isin, String name, String market, StockType type, LocalDate lastListedOn) {
}
