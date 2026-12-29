package io.github.softcatch.marketleaders.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** 예외를 공통 실패 응답으로 바꾼다. 404와 405 같은 Spring 기본 오류는 상위 클래스가 정한 상태 코드를 지킨다. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler
    ResponseEntity<Object> handleApi(ApiException e, WebRequest request) {
        return failure(e, e.errorCode, new HttpHeaders(), request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handleUnexpected(Exception e, WebRequest request) {
        return failure(e, ErrorCode.COMMON_002, new HttpHeaders(), request);
    }

    /** Spring이 만든 본문에는 받은 주소와 값이 들어가므로 쓰지 않는다. 정한 코드가 없는 404, 405 등은 본문을 비운다. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            return failure(e, ErrorCode.COMMON_002, headers, request);
        }
        if (status.isSameCodeAs(HttpStatus.BAD_REQUEST)) {
            return failure(e, ErrorCode.COMMON_001, headers, request);
        }
        return super.handleExceptionInternal(e, null, headers, status, request);
    }

    private ResponseEntity<Object> failure(Exception e, ErrorCode code, HttpHeaders headers, WebRequest request) {
        if (code == ErrorCode.COMMON_002) {
            log.error("예상하지 못한 예외", e);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        Failure body = new Failure(false, new Failure.Detail(code.code(), code.message));
        return super.handleExceptionInternal(e, body, headers, code.status, request);
    }

    record Failure(boolean success, Detail error) {

        record Detail(String code, String message) {
        }
    }
}
