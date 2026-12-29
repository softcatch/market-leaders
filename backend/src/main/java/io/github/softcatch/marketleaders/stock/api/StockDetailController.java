package io.github.softcatch.marketleaders.stock.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.stock.application.FindStockDetail;
import io.github.softcatch.marketleaders.stock.application.FindStockDetail.StockDetail;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import java.math.BigDecimal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StockDetailController {

    private final FindStockDetail stockDetail;

    StockDetailController(FindStockDetail stockDetail) {
        this.stockDetail = stockDetail;
    }

    @GetMapping("/api/stocks/{code}")
    ApiResponse<Detail> stock(@PathVariable String code) {
        StockDetail found = stockDetail.find(code);
        return new ApiResponse<>(found.asOf(), Detail.of(found.stock()));
    }

    record Detail(@JsonUnwrapped StockFields fields, BigDecimal priceChange, BigDecimal lowPrice,
            BigDecimal highPrice, BigDecimal low52w, BigDecimal high52w, long tradingValue, BigDecimal marketCap) {

        /** 상장폐지된 종목은 찾지 않으므로 isDelisted는 항상 false다. */
        static Detail of(ListedStockQuote stock) {
            return new Detail(StockFields.of(stock, false), stock.priceChange(), stock.lowPrice(), stock.highPrice(),
                    stock.low52w(), stock.high52w(), stock.tradingValue(), stock.marketCap());
        }
    }
}
