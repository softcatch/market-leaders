package io.github.softcatch.marketleaders.stock.api;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.stock.api.StockListController.Stocks;
import io.github.softcatch.marketleaders.stock.application.FindStockList;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ScreenerController {

    private final FindStockList stockList;

    ScreenerController(FindStockList stockList) {
        this.stockList = stockList;
    }

    /** 모르는 필드와 JSON 타입이 다른 값은 application.yaml의 Jackson 설정이 거절한다. */
    @PostMapping("/api/screener")
    ApiResponse<Stocks> screen(@RequestBody Conditions request) {
        StockSort sort = request.sort == null ? StockSort.RS
                : StockSort.of(request.sort).orElseThrow(() -> new ApiException(ErrorCode.COMMON_001));
        Integer minPsychology = range(request.minPsychology, 0, 100);
        Integer maxPsychology = range(request.maxPsychology, 0, 100);
        require(minPsychology == null || maxPsychology == null || minPsychology <= maxPsychology);
        require(request.minVolumeRatio == null || request.minVolumeRatio >= 0);
        ScreenCondition screen = new ScreenCondition(
                request.candle == null ? null : RequestValues.oneOf(request.candle, "up", "down"),
                range(request.minBullishDays, 2, 20),
                range(request.minRisingDays, 2, 20),
                minPsychology,
                maxPsychology,
                request.minVolumeRatio,
                request.minChangeRate,
                range(request.maxGap, 0, 100),
                Boolean.TRUE.equals(request.aboveMa50));
        StockListCondition condition = new StockListCondition(
                RequestValues.market(request.market),
                range(request.sectorId, 1, Integer.MAX_VALUE),
                range(request.minRs, 1, 99),
                false,
                null,
                sort,
                request.dir == null ? sort.ascendingByDefault() : RequestValues.oneOf(request.dir, "asc", "desc"),
                request.page == null ? 1 : range(request.page, 1, Integer.MAX_VALUE),
                screen);
        return StockListController.response(stockList.find(request.date, condition, null, false));
    }

    /** 생략한 값은 null 그대로다. */
    private static Integer range(Integer value, int min, int max) {
        require(value == null || value >= min && value <= max);
        return value;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new ApiException(ErrorCode.COMMON_001);
        }
    }

    record Conditions(String date, String market, Integer sectorId, String candle, Integer minBullishDays,
            Integer minRisingDays, Integer minPsychology, Integer maxPsychology, Double minVolumeRatio,
            Double minChangeRate, Integer minRs, Integer maxGap, Boolean aboveMa50, String sort, String dir,
            Integer page) {
    }
}
