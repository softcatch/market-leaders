package io.github.softcatch.marketleaders.collector.infra;

import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface MarketIndexMapper extends MarketIndexStore {

    /** PostgreSQL은 문장 하나에 매개변수를 65,535개까지 받는다. */
    int ROWS_PER_STATEMENT = 1000;

    @Override
    default void saveAll(List<IndexQuote> quotes) {
        for (int i = 0; i < quotes.size(); i += ROWS_PER_STATEMENT) {
            upsert(quotes.subList(i, Math.min(i + ROWS_PER_STATEMENT, quotes.size())));
        }
    }

    void upsert(@Param("quotes") List<IndexQuote> quotes);
}
