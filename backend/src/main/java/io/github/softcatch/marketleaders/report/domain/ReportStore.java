package io.github.softcatch.marketleaders.report.domain;

import java.time.OffsetDateTime;
import java.util.List;

public interface ReportStore {

    /** 회사 번호를 모르는 종목이면 null. */
    Company findCompany(String stockCode);

    /** 앱이 다루는 종목만 넣는다. 두 배열은 길이와 순서가 같다. */
    void saveCompanies(String[] stockCodes, String[] corpCodes);

    void markReportsChecked(String stockCode, OffsetDateTime at);

    /** 이미 있는 접수번호는 그대로 둔다. */
    void saveReports(List<Report> reports);

    /** 화면의 목록. 같은 기간은 본문이 없는 접수본을 뺀 가장 최근 것 하나이고, 최근 것부터다. */
    List<Report> findReports(String corpCode);

    /** 그 접수본과, 같은 기간에 먼저 접수된 것들. 최근 것부터다. 그 회사의 접수번호가 아니면 빈 목록이다. */
    List<Report> findUpTo(String corpCode, String receiptNo);

    /** {@link Report#hasBody}와 같다. */
    Boolean hasBody(String receiptNo);

    /** @return 이미 받은 것으로 표시돼 있으면 false */
    boolean markBodyFetched(String receiptNo, OffsetDateTime at);

    void saveSections(String receiptNo, List<Section> sections);

    /** 순서대로. html은 읽지 않는다. */
    List<Section> findSectionTitles(String receiptNo);

    /** 없는 순서면 null. */
    Section findSection(String receiptNo, int seq);
}
