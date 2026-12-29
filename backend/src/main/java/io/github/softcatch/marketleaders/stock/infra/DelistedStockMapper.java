package io.github.softcatch.marketleaders.stock.infra;

import io.github.softcatch.marketleaders.stock.domain.DelistedStockStore;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface DelistedStockMapper extends DelistedStockStore {
}
