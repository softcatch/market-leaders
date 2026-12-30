package io.github.softcatch.marketleaders.sector.domain;

import java.time.LocalDate;
import java.util.List;

public interface SectorListStore {

    record Category(long id, String name) {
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
}
