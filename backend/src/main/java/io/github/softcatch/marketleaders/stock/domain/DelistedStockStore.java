package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;
import java.util.Set;

public interface DelistedStockStore {

    /** date에 유효한 종류가 UNKNOWN인 종목코드. 그날까지 이력이 없는 종목은 넣지 않는다. */
    Set<String> findDelistedCodesOn(LocalDate date);
}
