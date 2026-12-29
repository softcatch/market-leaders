package io.github.softcatch.marketleaders.stock.infra;

import io.github.softcatch.marketleaders.stock.domain.StockListStore;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface StockListMapper extends StockListStore {
}
