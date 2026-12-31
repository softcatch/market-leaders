package io.github.softcatch.marketleaders.price.infra;

import io.github.softcatch.marketleaders.price.domain.DailyPrice;
import io.github.softcatch.marketleaders.price.domain.PriceAdjustment;
import io.github.softcatch.marketleaders.price.domain.PriceAdjustmentStore;
import io.github.softcatch.marketleaders.price.domain.StockDay;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface PriceAdjustmentMapper extends PriceAdjustmentStore {

    @Override
    List<StockDay> refresh();

    @Override
    List<DailyPrice> findPrices(@Param("codes") List<String> codes, @Param("from") LocalDate from,
            @Param("to") LocalDate to);

    @Override
    List<PriceAdjustment> findAdjustments(@Param("codes") List<String> codes, @Param("from") LocalDate from,
            @Param("asOf") LocalDate asOf);
}
