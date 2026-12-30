package io.github.softcatch.marketleaders.sector.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface SectorListStore {

    record Category(long id, String name) {
    }

    /** 거래일 하루의 그룹 지수와 비교 지수. 고른 시장에 종목이 없던 날은 indexValue가 null이다. */
    record Point(LocalDate date, BigDecimal indexValue, BigDecimal benchmarkValue) {
    }

    /** 대분류 전부. 번호순이다. */
    List<Category> findCategories();

    /**
     * date에 고른 시장의 종목이 있는 산업군. 순위 순이고 순위가 없으면 맨 뒤이며, 순위가 같으면 이름순이다.
     *
     * @param categoryId     null이면 전체
     * @param rankChangeDays 몇 거래일 전의 순위와 비교할지
     */
    List<ListedSector> find(LocalDate date, String market, Integer categoryId, int rankChangeDays);

    /** 주소에 적힌 그대로의 번호로 찾는다. 없거나 형식이 틀리면 null. */
    Long findId(String id);

    /** date에 산업군 값이 없으면 null. */
    SectorDetail findDetail(long id, LocalDate date, String market, int rankChangeDays);

    /** from과 to를 모두 포함해, 공개됐고 산업군 값이 있는 날짜만 오름차순으로 돌려준다. */
    List<Point> findPoints(long id, String market, String benchmark, LocalDate from, LocalDate to);
}
