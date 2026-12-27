package io.github.softcatch.marketleaders.price.domain;

import java.util.List;

public interface DailyPriceStore {

    /** 이미 있는 종목과 날짜는 모든 값을 덮어쓴다. */
    void saveAll(List<DailyPrice> prices);
}
