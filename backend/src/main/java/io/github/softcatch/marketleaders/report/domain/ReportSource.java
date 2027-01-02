package io.github.softcatch.marketleaders.report.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 보고서의 출처. 끝까지 받지 못하거나 deadline(System.nanoTime 기준)을 넘기면 모두 REPORT-002를 던진다. */
public interface ReportSource {

    /** 상장회사의 종목코드와 회사 번호. */
    Map<String, String> fetchCorpCodes(long deadline);

    /** until까지 접수된 사업, 반기, 분기보고서. 정정 전 접수본도 모두 준다. */
    List<Report> fetchReports(String corpCode, LocalDate until, long deadline);

    /** "사업의 내용"의 조각. 본문이 없는 접수본이면 빈 목록이다. */
    List<Section> fetchSections(String receiptNo, long deadline);
}
