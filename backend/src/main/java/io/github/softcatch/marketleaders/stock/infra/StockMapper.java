package io.github.softcatch.marketleaders.stock.infra;

import io.github.softcatch.marketleaders.stock.domain.Stock;
import io.github.softcatch.marketleaders.stock.domain.StockStore;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface StockMapper extends StockStore {

    /** 하루치는 최대 5,000행이라 매개변수가 PostgreSQL의 상한 65,535개보다 적다. */
    @Override
    void saveAll(@Param("stocks") List<Stock> stocks);

    @Override
    void saveUnlisted(@Param("tradeDate") LocalDate tradeDate, @Param("stocks") List<Stock> stocks);
}
