package io.github.softcatch.marketleaders.report.application;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.report.domain.Company;
import io.github.softcatch.marketleaders.report.domain.Report;
import io.github.softcatch.marketleaders.report.domain.ReportSource;
import io.github.softcatch.marketleaders.report.domain.ReportStore;
import io.github.softcatch.marketleaders.report.domain.Section;
import io.github.softcatch.marketleaders.stock.application.FindStockDetail;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 종목의 보고서를 찾는다. 저장한 것을 먼저 쓰고, 없을 때만 DART에서 받아 저장한다.
 *
 * <p>DART를 기다리는 동안 DB 연결을 쥐지 않도록 메서드에 @Transactional을 붙이지 않는다.
 */
@Service
public class FindReports {

    /** 이보다 많이 기다리면 바로 REPORT-002로 답한다. DART가 느려도 다른 API가 쓸 스레드를 남긴다. */
    private static final int MAX_WAITING = 10;

    private final FindStockDetail stocks;
    private final ReportSource dart;
    private final ReportStore store;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration timeout;
    /** 같은 것을 두 번 받지 않고 큰 본문을 한 번에 하나만 펼치도록, DART에서 받는 일은 앱마다 한 번에 하나만 한다. */
    private final ReentrantLock dartLock = new ReentrantLock();
    /** 회사 번호 전체를 받은 날. 앱을 다시 켜면 그날 한 번 더 받을 수 있다. */
    private volatile LocalDate corpCodesFetchedOn;

    FindReports(FindStockDetail stocks, ReportSource dart, ReportStore store, TransactionTemplate transaction,
            Clock clock, @Value("${market-leaders.dart.timeout}") Duration timeout) {
        this.stocks = stocks;
        this.dart = dart;
        this.store = store;
        this.transaction = transaction;
        this.clock = clock;
        this.timeout = timeout;
    }

    /** 최근 것부터. 오늘 확인하지 않았으면 목록을 다시 받고, 받지 못하면 저장한 목록을 준다. */
    public List<Report> list(String stockCode) {
        stocks.find(stockCode);
        Company company = store.findCompany(stockCode);
        if (!isCheckedToday(company)) {
            try {
                refresh(stockCode, deadline());
            } catch (ApiException e) {
                if (company == null || company.reportsCheckedAt() == null) {
                    throw e;
                }
            }
            company = store.findCompany(stockCode);
        }
        return company == null ? List.of() : store.findReports(company.corpCode());
    }

    /** 본문이 없는 접수본이면 같은 기간의 직전 접수본을 준다. */
    public OpenedReport open(String stockCode, String receiptNo) {
        Report report = openReport(stockCode, receiptNo);
        return new OpenedReport(report, store.findSectionTitles(report.receiptNo()));
    }

    public Section section(String stockCode, String receiptNo, int seq) {
        Section section = store.findSection(openReport(stockCode, receiptNo).receiptNo(), seq);
        if (section == null) {
            throw new ApiException(ErrorCode.REPORT_001);
        }
        return section;
    }

    private Report openReport(String stockCode, String receiptNo) {
        stocks.find(stockCode);
        if (!receiptNo.matches("[0-9]{14}")) {
            throw new ApiException(ErrorCode.REPORT_001);
        }
        long deadline = deadline();
        List<Report> reports = findUpTo(stockCode, receiptNo);
        if (reports.isEmpty() && !isCheckedToday(store.findCompany(stockCode))) {
            refresh(stockCode, deadline);
            reports = findUpTo(stockCode, receiptNo);
        }
        for (Report report : reports) {
            if (report.hasBody() == null ? fetchBody(report.receiptNo(), deadline) : report.hasBody()) {
                return report;
            }
        }
        throw new ApiException(ErrorCode.REPORT_001);
    }

    private List<Report> findUpTo(String stockCode, String receiptNo) {
        Company company = store.findCompany(stockCode);
        return company == null ? List.of() : store.findUpTo(company.corpCode(), receiptNo);
    }

    /** 회사 번호를 모르는 종목은 회사 번호를 오늘 받았는지로 답한다. */
    private boolean isCheckedToday(Company company) {
        LocalDate today = LocalDate.now(clock);
        if (company == null) {
            return today.equals(corpCodesFetchedOn);
        }
        return company.reportsCheckedAt() != null
                && today.equals(company.reportsCheckedAt().atZoneSameInstant(clock.getZone()).toLocalDate());
    }

    private void refresh(String stockCode, long deadline) {
        lockDart(deadline);
        try {
            Company company = store.findCompany(stockCode);
            if (isCheckedToday(company)) { // 기다리는 동안 다른 요청이 받았다.
                return;
            }
            OffsetDateTime now = OffsetDateTime.now(clock);
            if (company == null) {
                Map<String, String> corpCodes = dart.fetchCorpCodes(deadline);
                store.saveCompanies(corpCodes.keySet().toArray(String[]::new),
                        corpCodes.values().toArray(String[]::new));
                corpCodesFetchedOn = now.toLocalDate();
                company = store.findCompany(stockCode);
                if (company == null) {
                    return;
                }
            }
            List<Report> reports = dart.fetchReports(company.corpCode(), now.toLocalDate(), deadline);
            transaction.executeWithoutResult(status -> {
                if (!reports.isEmpty()) {
                    store.saveReports(reports);
                }
                store.markReportsChecked(stockCode, now);
            });
        } finally {
            dartLock.unlock();
        }
    }

    /** @return 본문이 있으면 true */
    private boolean fetchBody(String receiptNo, long deadline) {
        lockDart(deadline);
        try {
            Boolean saved = store.hasBody(receiptNo);
            if (saved != null) { // 기다리는 동안 다른 요청이 받았다.
                return saved;
            }
            List<Section> sections = dart.fetchSections(receiptNo, deadline);
            // 배포 중에는 앱이 둘이라 잠금만으로는 부족하다. 먼저 표시한 쪽만 조각을 넣는다.
            transaction.executeWithoutResult(status -> {
                if (store.markBodyFetched(receiptNo, OffsetDateTime.now(clock)) && !sections.isEmpty()) {
                    store.saveSections(receiptNo, sections);
                }
            });
            return store.hasBody(receiptNo);
        } finally {
            dartLock.unlock();
        }
    }

    /** 한 번 여는 동안 잠금을 기다리고 DART에서 받는 시간을 모두 더해 timeout의 두 배까지다. */
    private long deadline() {
        return System.nanoTime() + 2 * timeout.toNanos();
    }

    private void lockDart(long deadline) {
        try {
            if (dartLock.getQueueLength() < MAX_WAITING
                    && dartLock.tryLock(Math.min(timeout.toNanos(), deadline - System.nanoTime()),
                            TimeUnit.NANOSECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new ApiException(ErrorCode.REPORT_002);
    }

    /** @param sections html은 null이다 */
    public record OpenedReport(Report report, List<Section> sections) {
    }
}
