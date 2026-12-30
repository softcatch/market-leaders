package io.github.softcatch.marketleaders.common;

import jakarta.servlet.ServletException;
import java.time.Clock;
import java.time.ZonedDateTime;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** 예외를 공통 실패 응답으로 바꾼다. 404와 405 같은 Spring 기본 오류는 상위 클래스가 정한 상태 코드를 지킨다. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ApplicationEventPublisher events;
    private final Clock clock;

    ApiExceptionHandler(ApplicationEventPublisher events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    @ExceptionHandler
    ResponseEntity<Object> handleApi(ApiException e, WebRequest request) {
        return failure(e, e.errorCode, request);
    }

    /** 퍼센트 인코딩이 깨진 요청이다. 예외 문구에 받은 값이 들어 있으므로 로그에 남기지 않는다. */
    @ExceptionHandler
    ResponseEntity<Object> handleInvalidParameter(InvalidParameterException e, WebRequest request) {
        return failure(e, ErrorCode.COMMON_001, request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handleUnexpected(Exception e, WebRequest request) {
        return failure(e, ErrorCode.COMMON_002, request);
    }

    /** Spring이 만든 본문에는 받은 주소와 값이 들어가므로 쓰지 않는다. 정한 코드가 없는 404, 405 등은 본문을 비운다. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            return failure(e, ErrorCode.COMMON_002, request);
        }
        if (status.isSameCodeAs(HttpStatus.BAD_REQUEST)) {
            return failure(e, ErrorCode.COMMON_001, request);
        }
        // 상위 클래스에 null을 넘기면 받은 주소가 든 본문을 다시 채운다.
        return new ResponseEntity<>(headers, status);
    }

    private ResponseEntity<Object> failure(Exception e, ErrorCode code, WebRequest request) {
        if (code == ErrorCode.COMMON_002) {
            log.error("예상하지 못한 예외", e);
            publish(e, request);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Failure body = new Failure(false, new Failure.Detail(code.code(), code.message));
        return super.handleExceptionInternal(e, body, headers, code.status, request);
    }

    /** 알림 쪽이 실패해도 응답은 바꾸지 않는다. 스레드를 시작하지 못하면 Error가 나므로 함께 잡는다. */
    private void publish(Exception e, WebRequest request) {
        try {
            Object pattern = request.getAttribute(
                    HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, WebRequest.SCOPE_REQUEST);
            String endpoint = pattern == null
                    ? null : ((ServletWebRequest) request).getHttpMethod() + " " + pattern;
            // Spring은 컨트롤러가 던진 Error를 ServletException으로 감싼다.
            Throwable thrown = e instanceof ServletException && e.getCause() instanceof Error error ? error : e;
            events.publishEvent(new ServerErrorOccurred(
                    ZonedDateTime.now(clock), endpoint, thrown.getClass().getSimpleName()));
        } catch (RuntimeException | Error failure) {
            log.warn("서버 오류 알림을 맡기지 못했다: {}", failure.getClass().getSimpleName());
        }
    }

    record Failure(boolean success, Detail error) {

        record Detail(String code, String message) {
        }
    }
}
