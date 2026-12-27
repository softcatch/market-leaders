package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;

public record ListedStock(LocalDate baseDate, String code, String isin, String name, Market market,
        String corporationName) {
}
