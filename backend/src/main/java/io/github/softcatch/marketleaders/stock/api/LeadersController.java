package io.github.softcatch.marketleaders.stock.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.stock.application.FindLeaders;
import io.github.softcatch.marketleaders.stock.application.FindLeaders.Leaders;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LeadersController {

    private static final int DEFAULT_MAX_GAP = 5;

    private final FindLeaders leaders;

    LeadersController(FindLeaders leaders) {
        this.leaders = leaders;
    }

    /** maxGap도 문자열로 받는다. Spring이 빈 값을 null로 바꾸면 maxGap=이 생략한 요청과 같아진다. */
    @GetMapping("/api/leaders")
    ApiResponse<Board> leaders(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) String maxGap,
            @RequestParam(required = false) String tab) {
        boolean breakoutTab = tab == null || RequestValues.oneOf(tab, "breakout", "near");
        Leaders found = leaders.find(date, RequestValues.market(market),
                maxGap == null ? DEFAULT_MAX_GAP : RequestValues.integer(maxGap, 0, 100));
        List<Leader> items = (breakoutTab ? found.breakout() : found.near()).stream()
                .map(stock -> new Leader(StockFields.of(stock, found.delistedCodes().contains(stock.code())),
                        StockFields.round(stock.highGapPct()), stock.low52w()))
                .toList();
        return new ApiResponse<>(found.asOf(),
                new Board(new Counts(found.breakout().size(), found.near().size()), items));
    }

    record Board(Counts counts, List<Leader> stocks) {
    }

    record Counts(int breakout, int near) {
    }

    record Leader(@JsonUnwrapped StockFields fields, BigDecimal highGapPct, BigDecimal low52w) {
    }
}
