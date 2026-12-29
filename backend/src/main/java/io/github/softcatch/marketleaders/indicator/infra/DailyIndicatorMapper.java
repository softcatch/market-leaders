package io.github.softcatch.marketleaders.indicator.infra;

import io.github.softcatch.marketleaders.indicator.domain.DailyIndicatorStore;
import io.github.softcatch.marketleaders.indicator.domain.StockIndicator;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface DailyIndicatorMapper extends DailyIndicatorStore {

    /** 한 행에 매개변수가 10개라 문장 하나에 10,000개다. PostgreSQL의 상한은 65,535개다. */
    int ROWS_PER_STATEMENT = 1000;

    @Override
    default void replace(LocalDate date, List<StockIndicator> indicators) {
        deleteOn(date);
        for (int i = 0; i < indicators.size(); i += ROWS_PER_STATEMENT) {
            insertAll(date, indicators.subList(i, Math.min(i + ROWS_PER_STATEMENT, indicators.size())));
        }
    }

    void deleteOn(LocalDate date);

    void insertAll(@Param("date") LocalDate date, @Param("indicators") List<StockIndicator> indicators);
}
