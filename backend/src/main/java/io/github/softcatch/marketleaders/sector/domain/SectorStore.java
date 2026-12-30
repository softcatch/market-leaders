package io.github.softcatch.marketleaders.sector.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SectorStore {

    /** 분류표에 있는 종목. sectorId가 null이면 확인했지만 미정이다. */
    record StockSector(String stockCode, Long sectorId) {
    }

    /** 산업군 하나, 시장 범위 하나의 하루 지수. */
    record PastIndex(long sectorId, String marketScope, BigDecimal indexValue) {
    }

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

    /** date의 바로 앞 거래일. 없으면 null. */
    LocalDate findPreviousTradingDay(LocalDate date);

    boolean hasDays(LocalDate date);

    List<StockSector> findStockSectors();

    /**
     * to로 끝나는 days거래일의 지수. to에 값이 있는 산업군과 시장 범위마다 날짜 오름차순이고 길이가 모두 같다.
     * 첫 날짜에 종목이 없었으면 그 전의 마지막 지수이고, 나머지 날짜에 종목이 없었으면 null이다.
     */
    List<PastIndex> findPastIndexes(LocalDate to, int days);

    void saveDays(LocalDate date, List<SectorDay> days);
}
