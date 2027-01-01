package io.github.softcatch.marketleaders.report.infra;

import io.github.softcatch.marketleaders.report.domain.Report;
import io.github.softcatch.marketleaders.report.domain.ReportStore;
import io.github.softcatch.marketleaders.report.domain.Section;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ReportMapper extends ReportStore {

    @Override
    void saveReports(@Param("reports") List<Report> reports);

    @Override
    void saveSections(@Param("receiptNo") String receiptNo, @Param("sections") List<Section> sections);
}
