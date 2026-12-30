package io.github.softcatch.marketleaders.common;

/** 정해 둔 오류 코드로 답할 때 던진다. */
public class ApiException extends RuntimeException {

    final ErrorCode errorCode;

    public ApiException(ErrorCode errorCode) {
        super(errorCode.code());
        this.errorCode = errorCode;
    }
}
