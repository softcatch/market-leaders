package io.github.softcatch.marketleaders.report.api;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.report.application.FindReports;
import io.github.softcatch.marketleaders.report.application.FindReports.OpenedReport;
import io.github.softcatch.marketleaders.report.domain.Report;
import io.github.softcatch.marketleaders.report.domain.Section;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stocks/{code}/reports")
class ReportController {

    private final FindReports reports;

    ReportController(FindReports reports) {
        this.reports = reports;
    }

    @GetMapping
    Success<Reports> list(@PathVariable String code) {
        return new Success<>(new Reports(reports.list(code).stream().map(Item::of).toList()));
    }

    @GetMapping("/{receiptNo}")
    Success<Detail> report(@PathVariable String code, @PathVariable String receiptNo) {
        OpenedReport opened = reports.open(code, receiptNo);
        Item item = Item.of(opened.report());
        return new Success<>(new Detail(item.receiptNo(), item.type(), item.period(), item.receivedDate(),
                opened.sections().stream().map(section -> new Title(section.seq(), section.title())).toList()));
    }

    @GetMapping("/{receiptNo}/sections/{seq}")
    Success<Section> section(@PathVariable String code, @PathVariable String receiptNo, @PathVariable String seq) {
        // 숫자가 아닌 순서는 0으로 바꿔 없는 순서와 똑같이 답한다.
        return new Success<>(reports.section(code, receiptNo, seq.matches("[0-9]{1,4}") ? Integer.parseInt(seq) : 0));
    }

    /** 시세와 관계없는 자료라 다른 조회 API와 달리 asOf가 없다. */
    record Success<T>(boolean success, T data) {

        Success(T data) {
            this(true, data);
        }
    }

    record Reports(List<Item> reports) {
    }

    record Item(String receiptNo, Report.Type type, YearMonth period, LocalDate receivedDate) {

        static Item of(Report report) {
            return new Item(report.receiptNo(), report.type(), YearMonth.from(report.periodMonth()),
                    report.receivedDate());
        }
    }

    record Detail(String receiptNo, Report.Type type, YearMonth period, LocalDate receivedDate,
            List<Title> sections) {
    }

    record Title(int seq, String title) {
    }
}
