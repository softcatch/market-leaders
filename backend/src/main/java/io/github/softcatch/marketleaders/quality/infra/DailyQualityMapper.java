package io.github.softcatch.marketleaders.quality.infra;

import io.github.softcatch.marketleaders.quality.domain.DailyQualityStore;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface DailyQualityMapper extends DailyQualityStore {
}
