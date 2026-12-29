package io.github.softcatch.marketleaders.indicator.domain;

import java.time.LocalDate;
import java.util.List;

public interface DailyIndicatorStore {

    /** date의 행을 모두 지우고 새로 넣는다. 실패하면 이전 값이 남도록 부르는 쪽의 트랜잭션에서 부른다. */
    void replace(LocalDate date, List<StockIndicator> indicators);
}
