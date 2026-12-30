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

    /** min부터 max까지의 정수만 받는다. */
    public static int integer(String value, int min, int max) {
        try {
            int number = Integer.parseInt(value);
            if (number >= min && number <= max) {
                return number;
            }
        } catch (NumberFormatException e) {
            // 범위를 벗어난 값과 똑같이 답한다.
        }
        throw new ApiException(ErrorCode.COMMON_001);
    }

    /** yes면 true, no면 false이고 둘 다 아니면 거절한다. */
    public static boolean oneOf(String value, String yes, String no) {
        if (!value.equals(yes) && !value.equals(no)) {
            throw new ApiException(ErrorCode.COMMON_001);
        }
        return value.equals(yes);
    }
}
