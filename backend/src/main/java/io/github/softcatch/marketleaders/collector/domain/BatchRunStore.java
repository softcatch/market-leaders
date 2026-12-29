package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.util.List;

/** 지표 계산을 끝낸 날짜와 공개 여부. */
public interface BatchRunStore {

    /** 공개된 가장 나중 날짜. 없으면 null. */
    LocalDate findLatestPublished();

    /** 공개된 가장 나중 날짜보다 뒤에 보류된 날짜. 매일 처리를 멈추게 한다. 없으면 null. */
    LocalDate findHeld();

    /** date보다 뒤의 공개했거나 보류한 날짜의 검사. 날짜, 검사 이름 오름차순이다. date가 null이면 전부. */
    List<QualityCheck> findChecksAfter(LocalDate date);

    /** 지표를 저장한 트랜잭션 안에서 부른다. 이미 있는 날짜면 덮어쓰지 않고 실패한다. */
    void finish(LocalDate date, boolean published);
}
