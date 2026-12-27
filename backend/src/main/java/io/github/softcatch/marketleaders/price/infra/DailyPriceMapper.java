package io.github.softcatch.marketleaders.price.infra;

import io.github.softcatch.marketleaders.price.domain.DailyPrice;
import io.github.softcatch.marketleaders.price.domain.DailyPriceStore;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface DailyPriceMapper extends DailyPriceStore {

    /** 하루치는 최대 5,000행, 12열이라 매개변수가 최대 60,000개다. PostgreSQL의 상한은 65,535개다. */
    @Override
    void saveAll(@Param("prices") List<DailyPrice> prices);
}
