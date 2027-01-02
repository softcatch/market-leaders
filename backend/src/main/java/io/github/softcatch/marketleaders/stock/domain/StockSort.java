package io.github.softcatch.marketleaders.stock.domain;

import java.util.Arrays;
import java.util.Optional;

/** 종목 목록을 정렬할 수 있는 열. 상수 이름이 그대로 SQL의 열 이름이 되므로 StockListMapper.xml의 별칭과 같아야 한다. */
public enum StockSort {
    RS("rs"),
    CHANGE_RATE("changeRate"),
    TRADING_VALUE("tradingValue"),
    VOLUME("volume"),
    VOLUME_RATIO("volumeRatio"),
    MARKET_CAP("marketCap"),
    MARKET("market"),
    NAME("name"),
    SECTOR("sector"),
    CLOSE_PRICE("closePrice"),
    HIGH_GAP_PCT("highGapPct");

    private final String parameter;

    StockSort(String parameter) {
        this.parameter = parameter;
    }

    /** 요청의 sort 값으로 찾는다. 허용하지 않은 값이면 비어 있다. */
    public static Optional<StockSort> of(String parameter) {
        return Arrays.stream(values()).filter(sort -> sort.parameter.equals(parameter)).findFirst();
    }

    /** 방향을 생략했을 때 오름차순인지. */
    public boolean ascendingByDefault() {
        return this == NAME || this == SECTOR || this == MARKET || this == HIGH_GAP_PCT;
    }
}
