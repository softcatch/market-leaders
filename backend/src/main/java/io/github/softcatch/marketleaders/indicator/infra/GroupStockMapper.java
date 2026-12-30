package io.github.softcatch.marketleaders.indicator.infra;

import io.github.softcatch.marketleaders.indicator.domain.GroupStock;
import io.github.softcatch.marketleaders.indicator.domain.GroupStockStore;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface GroupStockMapper extends GroupStockStore {

    @Override
    List<GroupStock> findOn(@Param("date") LocalDate date, @Param("previousDate") LocalDate previousDate);
}
