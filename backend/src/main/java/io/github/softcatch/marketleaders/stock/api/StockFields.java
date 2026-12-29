package io.github.softcatch.marketleaders.stock.api;

import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** 종목 목록, 주도주 보드, 종목 상세의 종목 공통 필드. sector는 산업군을 연결하기 전까지 항상 null이다. */
record StockFields(String code, String name, String market, Object sector, BigDecimal closePrice,
        BigDecimal changeRate, Integer rs, boolean isDelisted, BigDecimal volumeRatio) {

    static StockFields of(ListedStockQuote stock, boolean isDelisted) {
        return new StockFields(stock.code(), stock.name(), stock.market(), null, stock.closePrice(),
                round(stock.changeRate()), stock.rs(), isDelisted, round(stock.volumeRatio()));
    }

    /** 응답의 비율과 배율은 소수 둘째 자리까지다. */
    static BigDecimal round(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }
}
