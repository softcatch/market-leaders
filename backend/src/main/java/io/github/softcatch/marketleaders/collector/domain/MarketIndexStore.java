package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.util.List;

public interface MarketIndexStore {

    /** 이미 있는 날짜는 덮어쓴다. */
    void saveAll(List<IndexQuote> quotes);

    /** 저장된 가장 나중 날짜. 없으면 null. */
    LocalDate findLatestDate();
}
