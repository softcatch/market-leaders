package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public interface StockStore {

    /** 더 나중 목록에서 확인한 종목은 바꾸지 않는다. */
    void saveAll(List<Stock> stocks);

    /**
     * 목록에 없는 종목만 넣거나 바꾼다. 목록에서 확인한 종목과 tradeDate보다 나중 시세가 있는 종목은 그대로 둔다.
     */
    void saveUnlisted(LocalDate tradeDate, List<Stock> stocks);

    /** listedOn 목록을 저장해도 새로 펀드가 되지 않는 종목코드. 이미 펀드이거나 더 나중 목록에서 확인했다. */
    Set<String> findFundOrNewerCodes(LocalDate listedOn);

    /** 목록에 없어 종류를 모르는 종목의 마지막 시세 날짜. 중복 없이 오래된 날부터. 우선주와 해외 기업은 뺀다. */
    List<LocalDate> findMissingLastTradeDates();

    /** 서비스 대상 종목코드. 상장폐지된 종목도 들어 있다. */
    Set<String> findServiceCodes();
}
