package io.github.softcatch.marketleaders.common;

import java.time.ZonedDateTime;

/**
 * 500으로 답한 오류. 운영자 알림에 쓰므로 예외 메시지, 받은 주소와 값을 넣지 않는다.
 *
 * @param at        발생 시각(한국 시간)
 * @param endpoint  HTTP 메서드와 주소 형식. 알 수 없으면 null이다.
 * @param exception 예외 클래스 이름
 */
public record ServerErrorOccurred(ZonedDateTime at, String endpoint, String exception) {
}
