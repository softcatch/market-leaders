package io.github.softcatch.marketleaders.indicator.domain;

import java.time.LocalDate;
import java.util.List;

public interface GroupStockStore {

    /**
     * date에 시세가 있는 모든 종목. 서비스 대상이 아닌 종목도 있다.
     *
     * @param previousDate date의 바로 앞 거래일. 첫 거래일이면 null
     */
    List<GroupStock> findOn(LocalDate date, LocalDate previousDate);
}
