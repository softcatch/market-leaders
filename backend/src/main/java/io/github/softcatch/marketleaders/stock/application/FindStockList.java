package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.stock.domain.ListedStockQuote;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListCondition;
import io.github.softcatch.marketleaders.stock.domain.StockListStore;
import io.github.softcatch.marketleaders.stock.domain.StockSearch;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 기준 날짜의 종목 목록을 찾는다. */
@Service
public class FindStockList {

    private static final int PAGE_SIZE = 50;

    private final FindTradingDates tradingDates;
    private final FindDelistedStocks delistedStocks;
    private final StockListStore stocks;
    private final FindServiceStocks serviceStocks;
    private final FindMergerDates mergerDates;

    FindStockList(FindTradingDates tradingDates, FindDelistedStocks delistedStocks, StockListStore stocks,
            FindServiceStocks serviceStocks, FindMergerDates mergerDates) {
        this.tradingDates = tradingDates;
        this.delistedStocks = delistedStocks;
        this.stocks = stocks;
        this.serviceStocks = serviceStocks;
        this.mergerDates = mergerDates;
    }

    /**
     * 조회하는 사이에 배치가 결과를 바꿔도 날짜, 개수, 목록이 서로 맞도록 한 시점의 데이터만 읽는다.
     *
     * @param date         요청에서 받은 그대로. 생략했으면 null
     * @param search       검색어가 없으면 null
     * @param bySearchRank 검색 순위가 먼저인지. 순위가 같으면 condition의 정렬을 따른다. search가 있을 때만 쓴다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockList find(String date, StockListCondition condition, StockSearch search, boolean bySearchRank) {
        LocalDate asOf = tradingDates.resolve(date);
        if (condition.screen() != null && condition.screen().barCount() > 0) {
            condition = condition.withCodes(codesByBars(asOf, condition.screen()));
        }
        long offset = (condition.page() - 1L) * PAGE_SIZE;
        int totalCount;
        List<ListedStockQuote> page;
        if (search == null) {
            totalCount = stocks.count(asOf, condition);
            page = stocks.find(asOf, condition, PAGE_SIZE, offset);
        } else {
            List<ListedStockQuote> matched = search(asOf, condition, search, bySearchRank);
            totalCount = matched.size();
            page = condition.paged() ? matched.stream().skip(offset).limit(PAGE_SIZE).toList() : matched;
        }
        int totalPages = condition.paged() ? Math.ceilDiv(totalCount, PAGE_SIZE) : Math.min(totalCount, 1);
        return new StockList(asOf, totalCount, totalPages, page, delistedStocks.on(tradingDates.latest()));
    }

    /** 일봉을 읽는 조건은 느리므로 개수와 목록에서 되풀이하지 않게 종목코드로 먼저 바꾼다. */
    private String[] codesByBars(LocalDate asOf, ScreenCondition screen) {
        Map<String, LocalDate> mergers = mergerDates.on(serviceStocks.on(asOf), asOf);
        String[] codes = mergers.keySet().toArray(String[]::new);
        String[] dates = Arrays.stream(codes).map(code -> mergers.get(code).toString()).toArray(String[]::new);
        return stocks.findCodesByBars(asOf, screen, codes, dates).toArray(String[]::new);
    }

    /** 초성은 SQL로 찾기 어려워 그날 종목을 정렬된 채 모두 읽고 거른다. sorted는 순위가 같은 종목의 순서를 바꾸지 않는다. */
    private List<ListedStockQuote> search(LocalDate asOf, StockListCondition condition, StockSearch search,
            boolean bySearchRank) {
        Stream<ListedStockQuote> matched = stocks.find(asOf, condition, Integer.MAX_VALUE, 0).stream()
                .filter(stock -> search.matches(stock.code(), stock.name()));
        return (bySearchRank ? matched.sorted(Comparator.comparingInt(stock -> search.rank(stock.name()))) : matched)
                .toList();
    }

    /** delistedCodes는 목록에 없는 종목도 담은, 지금 상장폐지된 종목 전부다. */
    public record StockList(LocalDate asOf, int totalCount, int totalPages, List<ListedStockQuote> stocks,
            Set<String> delistedCodes) {
    }
}
