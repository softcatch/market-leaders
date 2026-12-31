package io.github.softcatch.marketleaders.price.infra;

import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import io.github.softcatch.marketleaders.price.domain.PriceBarStore;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface PriceBarMapper extends PriceBarStore {

    @Override
    int fill(@Param("interval") CandleInterval interval, @Param("asOf") LocalDate asOf);

    @Override
    int rebuildPeriod(@Param("interval") CandleInterval interval, @Param("date") LocalDate date,
            @Param("asOf") LocalDate asOf);

    @Override
    int rebuildDays(@Param("interval") CandleInterval interval, @Param("codes") String[] codes,
            @Param("dates") LocalDate[] dates, @Param("asOf") LocalDate asOf);

    @Override
    int rebuildStocks(@Param("interval") CandleInterval interval, @Param("codes") String[] codes,
            @Param("asOf") LocalDate asOf);

    @Override
    List<Difference> findDifferences(@Param("interval") CandleInterval interval, @Param("asOf") LocalDate asOf);
}
