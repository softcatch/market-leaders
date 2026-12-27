package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public interface StockStore {

    /** 더 나중 목록에서 확인한 종목은 바꾸지 않는다. */
    void saveAll(List<Stock> stocks);

    /** listedOn 목록을 저장해도 새로 펀드가 되지 않는 종목코드. 이미 펀드이거나 더 나중 목록에서 확인했다. */
    Set<String> findFundOrNewerCodes(LocalDate listedOn);
}
