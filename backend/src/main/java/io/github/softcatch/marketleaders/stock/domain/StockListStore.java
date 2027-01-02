package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;
import java.util.List;

public interface StockListStore {

    /** date의 목록에서 조건에 맞는 전체 종목 수. */
    int count(LocalDate date, StockListCondition condition);

    /** date의 목록에서 조건에 맞는 종목을 정렬해 offset개를 건너뛰고 pageSize개까지 준다. 페이지를 나누지 않는 조건이면 전부 준다. */
    List<ListedStockQuote> find(LocalDate date, StockListCondition condition, int pageSize, long offset);

    /**
     * date의 목록에서 minRs와 screen의 조건에 모두 맞는 종목코드. 시장과 산업군은 거르지 않는다. date 뒤의 시세는 읽지 않는다.
     *
     * @param mergedCodes 스팩과 합병한 종목. mergedDates와 순서와 길이가 같고, 합병한 날보다 앞선 봉은 없는 것으로 본다
     */
    List<String> findCodesByBars(LocalDate date, StockListCondition condition, String[] mergedCodes,
            String[] mergedDates);
}
