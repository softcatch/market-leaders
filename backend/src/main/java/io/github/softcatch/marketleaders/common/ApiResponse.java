package io.github.softcatch.marketleaders.common;

import java.time.LocalDate;

/** 조회 API의 성공 응답. asOf는 실제로 쓴 기준 날짜다. */
public record ApiResponse<T>(boolean success, LocalDate asOf, T data) {

    public ApiResponse(LocalDate asOf, T data) {
        this(true, asOf, data);
    }
}
