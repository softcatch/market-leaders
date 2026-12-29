package io.github.softcatch.marketleaders.quality.domain;

import java.time.LocalDate;

public interface DailyQualityStore {

    /** date의 검사 네 개를 실행해 저장한다. 이미 저장한 날짜면 실패한다. */
    void check(LocalDate date, int missingStockLimit);

    /** 저장한 검사가 모두 공개를 막지 않는지. */
    boolean isPassed(LocalDate date);
}
