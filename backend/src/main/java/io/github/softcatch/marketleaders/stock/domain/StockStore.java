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

    /**
     * 하루치 목록에서 종류나 법인명이 바뀐 종목만 이력에 남긴다. 목록에서 빠진 종목은 UNKNOWN이 된다.
     * 같은 트랜잭션에서 {@link #saveAll}을 먼저 부르고, {@link #hasTypeHistoryAfter}가 false일 때만 부른다.
     * 세 배열은 길이와 순서가 같다.
     */
    void saveTypeHistory(LocalDate date, String[] codes, String[] types, String[] corporationNames);

    /** date보다 뒤 날짜의 이력이 있는지. date 당일은 세지 않는다. */
    boolean hasTypeHistoryAfter(LocalDate date);

    /** date 당일의 종류로 고른 서비스 대상 종목코드. */
    List<String> findServiceCodesOn(LocalDate date);

    /** UNKNOWN을 뺀 직전 종류가 SPAC이고 새 종류가 SPAC이 아닌 날 중 asOf까지의 가장 최근 날. 그런 날이 없는 종목은 없다. */
    List<MergerDate> findMergerDates(String[] codes, LocalDate asOf);
}
