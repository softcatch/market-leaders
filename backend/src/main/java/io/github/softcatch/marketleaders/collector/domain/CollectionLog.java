package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Set;

/** 끝까지 받아 저장한 자료와 날짜. */
public interface CollectionLog {

    Set<LocalDate> findCompletedDates(Dataset dataset);

    /** 시세를 마지막으로 받은 시각. 없으면 null. */
    OffsetDateTime findLatestQuoteCompletion();

    /**
     * until까지의 기준가 변경이 지금 시세와 맞는지. 시세를 받고 기준가 변경을 갱신하기 전에 수집이 멈췄으면 false다.
     * 전체 시세를 읽어 몇 초 걸린다.
     */
    boolean isPriceAdjustmentRefreshed(LocalDate until);

    /** 자료를 저장한 트랜잭션 안에서 부른다. */
    void complete(Dataset dataset, LocalDate date, int received, int saved, OffsetDateTime completedAt);
}
