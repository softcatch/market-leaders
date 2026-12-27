package io.github.softcatch.marketleaders.stock.domain;

import java.util.Set;

public enum StockType {
    COMMON, PREFERRED, SPAC, REIT, FUND, UNKNOWN;

    /** 출처에 펀드를 알려주는 항목이 없어 직접 적는다. 맥쿼리인프라, KB발해인프라, 맵스리얼티. */
    private static final Set<String> FUND_CODES = Set.of("088980", "415640", "094800");

    /** 법인명 때문에 펀드로 잘못 걸린 일반 회사. Set.of("종목코드")처럼 적고 회사 이름을 여기에 남긴다. */
    private static final Set<String> NOT_FUND_CODES = Set.of();

    /** 종목명으로 구분하지 않는다. "메리츠"가 리츠로 걸린다. */
    public static StockType classify(String stockCode, String corporationName) {
        if (isListedFund(stockCode)) {
            return FUND;
        }
        if (!stockCode.endsWith("0")) {
            return PREFERRED;
        }
        if (corporationName.contains("기업인수목적")) {
            return SPAC;
        }
        if (corporationName.contains("부동산투자회사")) { // "투자회사"보다 먼저 본다.
            return REIT;
        }
        boolean fundName = corporationName.contains("투자회사") || corporationName.contains("투융자회사");
        return fundName && !NOT_FUND_CODES.contains(stockCode) ? FUND : COMMON;
    }

    /** 목록에 없어 법인명을 모르는 종목. 목록에 나오면 {@link #classify}로 다시 정한다. */
    public static StockType classifyUnlisted(String stockCode) {
        return stockCode.endsWith("0") ? UNKNOWN : PREFERRED;
    }

    /** 법인명과 관계없이 펀드로 적어 둔 종목. */
    public static boolean isListedFund(String stockCode) {
        return FUND_CODES.contains(stockCode);
    }
}
