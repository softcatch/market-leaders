package io.github.softcatch.marketleaders.report.domain;

import java.time.OffsetDateTime;

/** @param reportsCheckedAt 보고서 목록을 끝까지 받은 마지막 시각. 받은 적이 없으면 null */
public record Company(String corpCode, OffsetDateTime reportsCheckedAt) {
}
