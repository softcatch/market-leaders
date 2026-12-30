package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;

/** 계산과 검사를 끝낸 날짜. published가 false면 보류됐다. */
public record BatchRun(LocalDate tradeDate, boolean published) {
}
