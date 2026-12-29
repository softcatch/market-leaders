package io.github.softcatch.marketleaders.indicator.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public interface DailyIndicatorStore {

    /** date의 행을 모두 지우고 새로 넣는다. 실패하면 이전 값이 남도록 부르는 쪽의 트랜잭션에서 부른다. */
    void replace(LocalDate date, List<StockIndicator> indicators);

    /**
     * 고른 항목의 열만 바꾼다. 부르는 쪽의 트랜잭션에서 부른다.
     *
     * @return 저장된 종목이 indicators와 같은지. false면 일부만 바꿀 수 없으므로 부르는 쪽이 되돌려야 한다
     */
    boolean update(LocalDate date, List<StockIndicator> indicators, Set<String> items);
}
