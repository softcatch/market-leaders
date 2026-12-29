package io.github.softcatch.marketleaders.stock.api;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.stock.application.FindStockList;
import io.github.softcatch.marketleaders.stock.application.FindStockList.StockList;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StockListController {

    private static final int MAX_CODES = 100;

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
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir,
            @RequestParam(required = false) String page) {
        // 산업군이 없는 동안 무시하면 산업군으로 거른 것처럼 전체 종목이 나온다.
        if (sectorId != null) {
            throw invalid();
        }
        StockSort stockSort = sort == null ? StockSort.RS
                : StockSort.of(sort).orElseThrow(StockListController::invalid);
        StockListCondition condition = new StockListCondition(
                RequestValues.market(market),
                minRs == null ? null : number(minRs, 1, 99),
                newHigh != null && oneOf(newHigh, "true", "false"),
                codes == null ? null : codes(codes),
                stockSort,
                dir == null ? stockSort.ascendingByDefault() : oneOf(dir, "asc", "desc"),
                page == null || codes != null ? 1 : number(page, 1, Integer.MAX_VALUE));
        StockList found = stockList.find(date, condition);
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

    private static int number(String value, int min, int max) {
        try {
            int number = Integer.parseInt(value);
            if (number >= min && number <= max) {
                return number;
            }
        } catch (NumberFormatException e) {
            // 범위를 벗어난 값과 똑같이 답한다.
        }
        throw invalid();
    }

    /** yes면 true, no면 false이고 둘 다 아니면 거절한다. */
    private static boolean oneOf(String value, String yes, String no) {
        if (!value.equals(yes) && !value.equals(no)) {
            throw invalid();
        }
        return value.equals(yes);
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.COMMON_001);
    }

    record Stocks(int totalCount, int totalPages, List<StockItem> stocks) {
    }

    /** sector는 산업군을 연결하기 전까지 항상 null이다. */
    record StockItem(String code, String name, String market, Object sector, BigDecimal closePrice,
            BigDecimal changeRate, Integer rs, boolean isDelisted, BigDecimal volumeRatio, long volume,
            long tradingValue, BigDecimal marketCap, Boolean isNewHigh) {

        static StockItem of(ListedStockQuote stock, boolean isDelisted) {
            return new StockItem(stock.code(), stock.name(), stock.market(), null, stock.closePrice(),
                    round(stock.changeRate()), stock.rs(), isDelisted, round(stock.volumeRatio()), stock.volume(),
                    stock.tradingValue(), stock.marketCap(), stock.isNewHigh());
        }

        private static BigDecimal round(BigDecimal value) {
            return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
        }
    }
}
