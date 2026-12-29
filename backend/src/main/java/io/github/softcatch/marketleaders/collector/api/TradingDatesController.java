package io.github.softcatch.marketleaders.collector.api;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.common.ApiResponse;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TradingDatesController {

    private final FindTradingDates tradingDates;

    TradingDatesController(FindTradingDates tradingDates) {
        this.tradingDates = tradingDates;
    }

    @GetMapping("/api/trading-dates")
    ApiResponse<TradingDates> tradingDates() {
        List<LocalDate> dates = tradingDates.all();
        return new ApiResponse<>(dates.getLast(), new TradingDates(dates));
    }

    record TradingDates(List<LocalDate> dates) {
    }
}
