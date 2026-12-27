package io.github.softcatch.marketleaders.stock.domain;

import java.util.Set;

public enum StockType {
    COMMON, PREFERRED, SPAC, REIT, FUND, UNKNOWN;

    /** 출처에 펀드를 알려주는 항목이 없어 직접 적는다. 맥쿼리인프라, KB발해인프라, 맵스리얼티. */
    private static final Set<String> FUND_CODES = Set.of("088980", "415640", "094800");

    /** 종목명으로 구분하지 않는다. "메리츠"가 리츠로 걸린다. */
    public static StockType classify(String stockCode, String corporationName) {
        if (FUND_CODES.contains(stockCode)) {
            return FUND;
        }
        if (!stockCode.endsWith("0")) {
            return PREFERRED;
        }
        if (corporationName.contains("기업인수목적")) {
            return SPAC;
        }
        return corporationName.contains("부동산투자회사") ? REIT : COMMON;
    }

    /** 펀드 목록에 새로 적어야 할 수 있는 종목. 사람이 확인한다. */
    public static boolean mayBeNewFund(String stockCode, String corporationName) {
        StockType type = classify(stockCode, corporationName);
        return type != FUND && type != REIT
                && (corporationName.contains("투자회사") || corporationName.contains("투융자회사"));
    }
}
