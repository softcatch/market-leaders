package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListStore;
import io.github.softcatch.marketleaders.stock.domain.StockSort;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 기준 날짜의 주도주를 돌파와 근접으로 나눠 찾는다. */
@Service
public class FindLeaders {

    private static final int MIN_RS = 80;

    private final FindTradingDates tradingDates;
    private final FindDelistedStocks delistedStocks;
    private final StockListStore stocks;

    FindLeaders(FindTradingDates tradingDates, FindDelistedStocks delistedStocks, StockListStore stocks) {
        this.tradingDates = tradingDates;
        this.delistedStocks = delistedStocks;
        this.stocks = stocks;
    }

    /**
     * 두 탭의 개수를 항상 함께 주므로 RS 80 이상을 한 번에 읽어 나눈다. 전체의 5분의 1 정도다.
     *
     * @param date   요청에서 받은 그대로. 생략했으면 null
     * @param maxGap 근접으로 볼 신고가까지의 거리(%). 반올림하기 전의 값과 비교한다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Leaders find(String date, String market, int maxGap) {
        LocalDate asOf = tradingDates.resolve(date);
        StockListCondition condition =
                new StockListCondition(market, null, MIN_RS, false, null, StockSort.RS, false, 1, null);
        // 신고가를 판정하지 않은 종목은 돌파도 근접도 아니다.
        List<ListedStockQuote> judged = stocks.find(asOf, condition, Integer.MAX_VALUE, 0).stream()
                .filter(stock -> stock.isNewHigh() != null && stock.highGapPct() != null).toList();
        BigDecimal limit = BigDecimal.valueOf(maxGap);
        return new Leaders(asOf,
                judged.stream().filter(ListedStockQuote::isNewHigh).toList(),
                judged.stream().filter(stock -> !stock.isNewHigh() && stock.highGapPct().compareTo(limit) <= 0)
                        .toList(),
                delistedStocks.on(tradingDates.latest()));
    }

    /** delistedCodes는 목록에 없는 종목도 담은, 지금 상장폐지된 종목 전부다. */
    public record Leaders(LocalDate asOf, List<ListedStockQuote> breakout, List<ListedStockQuote> near,
            Set<String> delistedCodes) {
    }
}
