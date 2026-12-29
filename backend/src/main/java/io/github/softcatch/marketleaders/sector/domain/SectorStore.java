package io.github.softcatch.marketleaders.sector.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SectorStore {

    /** 종목 지표가 저장된 날짜 오름차순. */
    List<LocalDate> findIndicatorDates();

    int countTradingDays(LocalDate to);

    Set<String> findStockCodes();

    /** 종목 종류 이력이 바뀐 날짜. 서비스 대상은 이 날짜에만 바뀐다. */
    List<LocalDate> findTypeChangeDates();

    /** 지금 트랜잭션이 remaining 안에 끝나지 않으면 DB가 연결을 끊어 되돌린다. */
    void limitTransaction(Duration remaining);

    /**
     * sector_daily를 비우고 분류를 table로 바꾼다. DB에 없는 종목은 넣지 않는다.
     *
     * @return 산업군 이름별 번호. 전에 있던 이름의 번호는 그대로다
     */
    Map<String, Long> replaceTable(SectorTable table);

    void saveDays(LocalDate date, List<SectorDay> days);
}
