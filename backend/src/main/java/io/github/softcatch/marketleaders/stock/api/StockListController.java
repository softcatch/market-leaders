package io.github.softcatch.marketleaders.stock.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.stock.application.FindStockList;
import io.github.softcatch.marketleaders.stock.application.FindStockList.StockList;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockSearch;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StockListController {

    private static final int MAX_CODES = 100;
    private static final int MAX_QUERY_LENGTH = 50;

    private final FindStockList stockList;

    StockListController(FindStockList stockList) {
        this.stockList = stockList;
    }

    /** 숫자와 참/거짓도 문자열로 받는다. Spring이 빈 값을 null로 바꾸면 page=이 생략한 요청과 같아진다. */
    @GetMapping("/api/stocks")
    ApiResponse<Stocks> stocks(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) String sectorId,
            @RequestParam(required = false) String minRs,
            @RequestParam(required = false) String newHigh,
            @RequestParam(required = false) String codes,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir,
            @RequestParam(required = false) String page) {
        StockSort stockSort = sort == null ? StockSort.RS
                : StockSort.of(sort).orElseThrow(StockListController::invalid);
        boolean ascending = dir == null ? stockSort.ascendingByDefault() : RequestValues.oneOf(dir, "asc", "desc");
        StockSearch search = query == null ? null : search(query);
        // 검색에서 sort를 생략하면 검색 순위, 시가총액이 큰 순이고 dir은 쓰지 않는다.
        boolean bySearchRank = search != null && sort == null;
        StockListCondition condition = new StockListCondition(
                RequestValues.market(market),
                sectorId == null ? null : RequestValues.integer(sectorId, 1, Integer.MAX_VALUE),
                minRs == null ? null : RequestValues.integer(minRs, 1, 99),
                newHigh != null && RequestValues.oneOf(newHigh, "true", "false"),
                codes == null ? null : codes(codes),
                bySearchRank ? StockSort.MARKET_CAP : stockSort,
                !bySearchRank && ascending,
                page == null || codes != null || sectorId != null ? 1
                        : RequestValues.integer(page, 1, Integer.MAX_VALUE),
                null);
        return response(stockList.find(date, condition, search, bySearchRank));
    }

    static ApiResponse<Stocks> response(StockList found) {
        List<StockItem> items = found.stocks().stream()
                .map(stock -> StockItem.of(stock, found.delistedCodes().contains(stock.code()))).toList();
        return new ApiResponse<>(found.asOf(), new Stocks(found.totalCount(), found.totalPages(), items));
    }

    /** 빈 문자열이면 빈 종목코드 하나가 되어 0건이다. PostgreSQL은 NUL 문자를 받지 못해 오류를 낸다. */
    private static String[] codes(String value) {
        String[] codes = value.split(",");
        if (codes.length > MAX_CODES || value.indexOf('\0') >= 0) {
            throw invalid();
        }
        return codes;
    }

    /** 길이는 공백을 빼기 전에 센다. 공백만 있으면 생략한 것과 같아 null이다. */
    private static StockSearch search(String value) {
        if (value.length() > MAX_QUERY_LENGTH || value.indexOf('\0') >= 0) {
            throw invalid();
        }
        StockSearch search = new StockSearch(value);
        return search.isEmpty() ? null : search;
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.COMMON_001);
    }

    record Stocks(int totalCount, int totalPages, List<StockItem> stocks) {
    }

    record StockItem(@JsonUnwrapped StockFields fields, long volume, long tradingValue, BigDecimal marketCap,
            Boolean isNewHigh, BigDecimal highGapPct) {

        static StockItem of(ListedStockQuote stock, boolean isDelisted) {
            return new StockItem(StockFields.of(stock, isDelisted), stock.volume(), stock.tradingValue(),
                    stock.marketCap(), stock.isNewHigh(), StockFields.round(stock.highGapPct()));
        }
    }
}
