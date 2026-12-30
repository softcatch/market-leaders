package io.github.softcatch.marketleaders.indicator.infra;

import io.github.softcatch.marketleaders.indicator.domain.DailyIndicatorStore;
import io.github.softcatch.marketleaders.indicator.domain.StockIndicator;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface DailyIndicatorMapper extends DailyIndicatorStore {

    /** 한 행에 매개변수가 10개라 문장 하나에 10,000개다. PostgreSQL의 상한은 65,535개다. */
    int ROWS_PER_STATEMENT = 1000;

    @Override
    default void replace(LocalDate date, List<StockIndicator> indicators) {
        deleteOn(date);
        insertInChunks(date, indicators, Set.of());
    }

    /** 저장된 행이 없는 종목은 새로 들어가므로, 넣기 전과 뒤의 행 수가 모두 같아야 종목이 같다. */
    @Override
    default boolean update(LocalDate date, List<StockIndicator> indicators, Set<String> items) {
        int before = countOn(date);
        insertInChunks(date, indicators, items);
        return before == indicators.size() && countOn(date) == indicators.size();
    }

    private void insertInChunks(LocalDate date, List<StockIndicator> indicators, Set<String> items) {
        for (int i = 0; i < indicators.size(); i += ROWS_PER_STATEMENT) {
            insertAll(date, indicators.subList(i, Math.min(i + ROWS_PER_STATEMENT, indicators.size())), items);
        }
    }

    int countOn(LocalDate date);

    void deleteOn(LocalDate date);

    /** @param items 이미 있는 행에서 바꿀 항목. 비어 있으면 이미 있는 행에서 실패한다 */
    void insertAll(@Param("date") LocalDate date, @Param("indicators") List<StockIndicator> indicators,
            @Param("items") Set<String> items);
}
