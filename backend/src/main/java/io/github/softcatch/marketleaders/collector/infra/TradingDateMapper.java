package io.github.softcatch.marketleaders.collector.infra;

import io.github.softcatch.marketleaders.collector.domain.TradingDateStore;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface TradingDateMapper extends TradingDateStore {
}
