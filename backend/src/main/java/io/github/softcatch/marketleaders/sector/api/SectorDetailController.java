package io.github.softcatch.marketleaders.sector.api;

import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.sector.application.FindSectorDetail;
import io.github.softcatch.marketleaders.sector.application.FindSectorDetail.DatedSector;
import io.github.softcatch.marketleaders.sector.application.FindSectorDetail.SectorSeries;
import io.github.softcatch.marketleaders.sector.domain.SectorDetail;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore.Point;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 번호와 날짜는 여기서 해석하지 않는다. 없는 산업군을 날짜 오류보다 먼저 답해야 한다. */
@RestController
class SectorDetailController {

    private final FindSectorDetail sectorDetail;

    SectorDetailController(FindSectorDetail sectorDetail) {
        this.sectorDetail = sectorDetail;
    }

    @GetMapping("/api/sectors/{id}")
    ApiResponse<SectorDetail> sector(
            @PathVariable String id,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String market) {
        DatedSector found = sectorDetail.find(id, date, RequestValues.market(market));
        return new ApiResponse<>(found.asOf(), found.sector());
    }

    /** benchmark를 생략하면 코스닥 범위는 코스닥 지수, 나머지는 코스피 지수다. */
    @GetMapping("/api/sectors/{id}/series")
    ApiResponse<Series> series(
            @PathVariable String id,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) String benchmark,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        String scope = RequestValues.market(market);
        boolean kosdaq = benchmark == null ? scope.equals("KOSDAQ") : RequestValues.oneOf(benchmark, "KOSDAQ", "KOSPI");
        SectorSeries found = sectorDetail.series(id, scope, kosdaq ? "KOSDAQ" : "KOSPI", from, to);
        return new ApiResponse<>(found.asOf(), new Series(found.points()));
    }

    record Series(List<Point> points) {
    }
}
