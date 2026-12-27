package io.github.softcatch.marketleaders.collector.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

public record IndexQuote(Market market, LocalDate tradeDate, BigDecimal closeValue) {
}
