package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;
import java.util.List;

public interface StockListStore {

    /** date의 목록에서 조건에 맞는 전체 종목 수. */
    int count(LocalDate date, StockListCondition condition);

    /** date의 목록에서 조건에 맞는 종목을 정렬해 offset개를 건너뛰고 pageSize개까지 준다. 페이지를 나누지 않는 조건이면 전부 준다. */
    List<ListedStockQuote> find(LocalDate date, StockListCondition condition, int pageSize, long offset);
}
