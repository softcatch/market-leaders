package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;

/** 공개했거나 보류한 날짜의 검사 하나. passed가 false면 이 검사 때문에 보류됐다. */
public record QualityCheck(LocalDate tradeDate, boolean published, String name, int failedCount, boolean passed) {
}
