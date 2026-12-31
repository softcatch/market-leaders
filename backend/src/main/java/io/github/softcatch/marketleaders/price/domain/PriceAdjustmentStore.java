package io.github.softcatch.marketleaders.price.domain;

import java.time.LocalDate;
import java.util.List;

public interface PriceAdjustmentStore {

    /**
     * 전체 시세에서 기준가 변경을 다시 찾아 달라진 행만 추가, 수정, 삭제한다.
     *
     * @return 바뀐 행의 종목과 날짜
     */
    List<StockDay> refresh();

    /** 고치지 않은 원본 시세. from과 to를 모두 포함하고 종목, 날짜 오름차순이다. */
    List<DailyPrice> findPrices(List<String> codes, LocalDate from, LocalDate to);

    /** from보다 뒤이고 asOf까지인 기준가 변경. 종목 오름차순, 날짜 내림차순이다. */
    List<PriceAdjustment> findAdjustments(List<String> codes, LocalDate from, LocalDate asOf);
}
