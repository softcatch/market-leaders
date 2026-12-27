package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.util.List;

public interface MarketIndexStore {

    /** 이미 있는 날짜는 덮어쓴다. */
    void saveAll(List<IndexQuote> quotes);

    /** from과 to를 모두 포함해, 저장된 거래일을 오름차순으로 돌려준다. */
    List<LocalDate> findDates(LocalDate from, LocalDate to);

    /** 저장된 가장 나중 날짜. 없으면 null. */
    LocalDate findLatestDate();
}
