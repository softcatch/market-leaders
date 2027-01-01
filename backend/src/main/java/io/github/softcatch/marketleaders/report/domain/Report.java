package io.github.softcatch.marketleaders.report.domain;

import java.time.LocalDate;

/**
 * DART에 접수된 정기보고서.
 *
 * @param periodMonth 기준 연월의 1일
 * @param title       [기재정정] 같은 머리말도 그대로인 DART의 보고서 이름
 * @param hasBody     "사업의 내용"이 저장돼 있으면 true, 없다고 확인했으면 false, 아직 받지 않았으면 null
 */
public record Report(String receiptNo, String corpCode, Type type, LocalDate periodMonth, String title,
        LocalDate receivedDate, Boolean hasBody) {

    public enum Type { ANNUAL, HALF, QUARTER }
}
