package io.github.softcatch.marketleaders.collector.infra;

import io.github.softcatch.marketleaders.collector.domain.BatchAttemptStore;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface BatchAttemptMapper extends BatchAttemptStore {
}
