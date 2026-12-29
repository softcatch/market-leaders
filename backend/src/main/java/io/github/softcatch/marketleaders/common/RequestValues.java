package io.github.softcatch.marketleaders.common;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

/** 여러 조회 API가 함께 받는 값의 검증. */
public final class RequestValues {

    private static final Set<String> MARKETS = Set.of("ALL", "KOSPI", "KOSDAQ");

    private RequestValues() {
    }

    /** YYYY-MM-DD만 받는다. 생략할 수 있는 값이면 부르는 쪽이 null을 먼저 처리한다. */
    public static LocalDate date(String value) {
        // LocalDate.parse는 +12025-01-01처럼 부호가 붙은 연도도 받는다.
        if (value.length() != "YYYY-MM-DD".length()) {
            throw new ApiException(ErrorCode.DATE_001);
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ApiException(ErrorCode.DATE_001);
        }
    }

    /** 생략하면 ALL이다. 빈 문자열은 생략이 아니다. */
    public static String market(String value) {
        if (value == null) {
            return "ALL";
        }
        if (!MARKETS.contains(value)) {
            throw new ApiException(ErrorCode.COMMON_001);
        }
        return value;
    }
}
