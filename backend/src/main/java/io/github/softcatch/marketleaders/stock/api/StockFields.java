package io.github.softcatch.marketleaders.stock.api;

import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** 종목 목록, 주도주 보드, 종목 상세의 종목 공통 필드. 산업군이 없는 종목은 sector가 null이다. */
record StockFields(String code, String name, String market, Sector sector, BigDecimal closePrice,
        BigDecimal changeRate, Integer rs, boolean isDelisted, BigDecimal volumeRatio) {

    static StockFields of(ListedStockQuote stock, boolean isDelisted) {
        return new StockFields(stock.code(), stock.name(), stock.market(),
                stock.sectorId() == null ? null : new Sector(stock.sectorId(), stock.sectorName()), stock.closePrice(),
                round(stock.changeRate()), stock.rs(), isDelisted, round(stock.volumeRatio()));
    }

    /** 응답의 비율과 배율은 소수 둘째 자리까지다. */
    static BigDecimal round(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    record Sector(long id, String name) {
    }
}
