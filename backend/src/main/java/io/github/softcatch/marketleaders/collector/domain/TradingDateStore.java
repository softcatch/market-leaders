package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.util.List;

/** 조회 API가 쓰는 공개된 날짜와 거래일. */
public interface TradingDateStore {

    /** 공개된 날짜 전부. 오름차순이다. */
    List<LocalDate> findPublished();

    /** 공개 여부와 관계없이 date와 같거나 앞선 가장 가까운 거래일. 없으면 null. */
    LocalDate findTradingDateUntil(LocalDate date);
}
