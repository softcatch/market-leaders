package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Set;

/** 끝까지 받아 저장한 자료와 날짜. */
public interface CollectionLog {

    Set<LocalDate> findCompletedDates(Dataset dataset);

    /** 자료를 저장한 트랜잭션 안에서 부른다. */
    void complete(Dataset dataset, LocalDate date, int received, int saved, OffsetDateTime completedAt);
}
