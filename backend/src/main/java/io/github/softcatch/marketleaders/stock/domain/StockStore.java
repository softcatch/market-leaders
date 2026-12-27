package io.github.softcatch.marketleaders.stock.domain;

import java.util.List;
import java.util.Set;

public interface StockStore {

    /** 더 나중 목록에서 확인한 종목은 바꾸지 않는다. */
    void saveAll(List<Stock> stocks);

    /** 상장종목 목록에서 한 번이라도 확인한 종목코드. */
    Set<String> findListedCodes();
}
