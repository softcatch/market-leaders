package io.github.softcatch.marketleaders.common;

import org.springframework.http.HttpStatus;

/** 화면에 주는 오류 코드와 문구. 문구에는 받은 값이나 원인을 넣지 않는다. */
public enum ErrorCode {
    DATE_001(HttpStatus.BAD_REQUEST, "고를 수 없는 날짜입니다."),
    DATE_002(HttpStatus.BAD_REQUEST, "아직 계산이 끝나지 않은 날짜입니다."),
    STOCK_001(HttpStatus.NOT_FOUND, "볼 수 없는 종목입니다."),
    SECTOR_001(HttpStatus.NOT_FOUND, "볼 수 없는 산업군입니다."),
    REPORT_001(HttpStatus.NOT_FOUND, "볼 수 없는 보고서입니다."),
    REPORT_002(HttpStatus.SERVICE_UNAVAILABLE, "지금은 DART에서 보고서를 받을 수 없습니다."),
    COMMON_001(HttpStatus.BAD_REQUEST, "요청한 값이 올바르지 않습니다."),
    COMMON_002(HttpStatus.INTERNAL_SERVER_ERROR, "서버에 문제가 생겼습니다.");

    final HttpStatus status;
    final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    String code() {
        return name().replace('_', '-');
    }
}
