package io.github.softcatch.marketleaders.collector.application;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.partitioningBy;
import static java.util.stream.Collectors.toSet;

import io.github.softcatch.marketleaders.collector.domain.BatchRunStore;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.CollectionLog;
import io.github.softcatch.marketleaders.collector.domain.Dataset;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.price.application.SaveDailyPrices;
import io.github.softcatch.marketleaders.price.application.SavePriceBars;
import io.github.softcatch.marketleaders.stock.application.SaveListedStocks;
import io.github.softcatch.marketleaders.stock.application.SaveListedStocks.Listing;
import io.github.softcatch.marketleaders.stock.application.SaveQuotedStocks;
import io.github.softcatch.marketleaders.stock.application.SaveQuotedStocks.Quoted;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기간의 시장 자료를 받아 저장하고, 모두 받았으면 기준가 변경을 갱신한다. 바뀐 날이 든 주봉과 월봉도 같은 트랜잭션에서 고친다.
 * API 호출은 트랜잭션 밖에서 하고, 그동안 잠금 연결 하나만 쥔다.
 */
@Service
public class CollectMarketData {

    private static final Logger log = LoggerFactory.getLogger(CollectMarketData.class);

    private final MarketDataClient client;
    private final MarketIndexStore indexes;
    private final CollectionLock lock;
    private final CollectionLog completed;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final DateByDateCollector dateByDate;
    private final SaveListedStocks listedStocks;
    private final SaveQuotedStocks quotedStocks;
    private final SaveDailyPrices dailyPrices;
    private final RefreshPriceAdjustments priceAdjustments;
    private final SavePriceBars bars;
    private final BatchRunStore runs;

    CollectMarketData(MarketDataClient client, MarketIndexStore indexes, CollectionLock lock,
            CollectionLog completed, TransactionTemplate transaction, Clock clock, DateByDateCollector dateByDate,
            SaveListedStocks listedStocks, SaveQuotedStocks quotedStocks, SaveDailyPrices dailyPrices,
            RefreshPriceAdjustments priceAdjustments, SavePriceBars bars, BatchRunStore runs) {
        this.client = client;
        this.indexes = indexes;
        this.lock = lock;
        this.completed = completed;
        this.transaction = transaction;
        this.clock = clock;
        this.dateByDate = dateByDate;
        this.listedStocks = listedStocks;
        this.quotedStocks = quotedStocks;
        this.dailyPrices = dailyPrices;
        this.priceAdjustments = priceAdjustments;
        this.bars = bars;
        this.runs = runs;
    }

    /** from과 to를 모두 포함한다. 종목 종류 이력은 이 기간과 관계없이 받지 않은 가장 오래된 거래일부터 받는다. */
    public void run(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        if (from.isAfter(to) || to.isAfter(today)) {
            throw new IllegalArgumentException(
                    "시작일 ≤ 종료일 ≤ 오늘(" + today + ")이어야 한다: " + from + "~" + to);
        }
        try (var held = lock.acquire()) {
            client.startRun(); // 잠금을 얻기 전에 부르면 실행 중인 다른 수집의 요청 수를 지운다.
            SortedSet<LocalDate> tradingDays = collectIndexes(held, from, to);
            List<String> failures = new ArrayList<>(collectTypeHistory(held));
            failures.addAll(collectStockQuotes(held, tradingDays));
            if (!failures.isEmpty()) {
                throw new IncompleteDataException("완료하지 못한 날짜: " + String.join(", ", failures));
            }
            verifyNoQuoteGaps();
            transaction.executeWithoutResult(status -> {
                held.verify();
                bars.rebuildDays(priceAdjustments.refresh(), runs.findLatest());
            });
        }
    }

    /** 받은 시세 사이에 거래일이 빠지면 다음 거래일의 평소 주가 변동이 기준가 변경으로 저장된다. 지난 실행에서 빠진 날도 본다. */
    private void verifyNoQuoteGaps() {
        SortedSet<LocalDate> done = new TreeSet<>(completed.findCompletedDates(Dataset.STOCK_QUOTE));
        if (done.isEmpty()) {
            return;
        }
        List<LocalDate> gaps = indexes.findDates(done.first(), done.last()).stream()
                .filter(date -> !done.contains(date)).toList();
        if (!gaps.isEmpty()) {
            log.error("받은 시세 사이에 빠진 거래일 {}일: {}", gaps.size(), gaps);
            throw new IncompleteDataException("받은 시세 사이에 빠진 거래일이 있어 기준가 변경을 갱신하지 않았다. --from="
                    + gaps.getFirst() + " --to=" + gaps.getLast() + "로 다시 받는다: " + gaps);
        }
    }

    /** @return 요청한 기간의 거래일 */
    private SortedSet<LocalDate> collectIndexes(CollectionLock.Held held, LocalDate requestedFrom, LocalDate to) {
        // 지수가 0건이었거나 요청하지 않은 거래일도 빠진 날로 잡히도록 저장된 마지막 날의 다음 날부터 받는다.
        LocalDate latest = indexes.findLatestDate();
        LocalDate from = latest != null && latest.isBefore(requestedFrom) ? latest.plusDays(1) : requestedFrom;
        List<IndexQuote> quotes = new ArrayList<>(fetchIndex(Market.KOSPI, from, to));
        quotes.addAll(fetchIndex(Market.KOSDAQ, from, to));

        Map<LocalDate, Set<Market>> marketsByDate = quotes.stream()
                .collect(groupingBy(IndexQuote::tradeDate, TreeMap::new, mapping(IndexQuote::market, toSet())));
        SortedSet<LocalDate> tradingDays = new TreeSet<>(marketsByDate.keySet());
        marketsByDate.values().removeIf(markets -> markets.size() == 2);
        if (!marketsByDate.isEmpty()) {
            log.error("한쪽 지수만 있는 날짜(날짜=있는 지수): {}", marketsByDate);
            throw new IncompleteDataException("한쪽 지수만 있는 날짜가 있다(날짜=있는 지수): " + marketsByDate);
        }
        List<LocalDate> dropped = indexes.findDates(from, to).stream()
                .filter(date -> !tradingDays.contains(date)).toList();
        if (!dropped.isEmpty()) {
            log.error("저장된 거래일이 이번 지수 응답에 없음: {}", dropped);
            throw new IncompleteDataException("저장된 거래일이 이번 지수 응답에 없다: " + dropped);
        }

        transaction.executeWithoutResult(status -> {
            held.verify();
            indexes.saveAll(quotes);
        });
        log.info("지수 수집 완료 {}~{}: 거래일 {}일, {}행 저장", from, to, tradingDays.size(), quotes.size());
        logMissingDays(from, to, tradingDays);
        return tradingDays.tailSet(requestedFrom);
    }

    /** 종목과 시세는 DateByDateCollector가 남기지만 지수는 남기는 곳이 없다. */
    private List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to) {
        try {
            return client.fetchIndex(market, from, to);
        } catch (IncompleteDataException e) {
            log.error("{} 지수 {}~{}: 응답이 왔지만 빠졌거나 읽을 수 없는 자료가 있다", market, from, to);
            throw e;
        }
    }

    /** 휴장일과 아직 갱신되지 않은 날은 똑같이 0건으로 온다. 더 나중 지수가 있을 때만 휴장일로 본다. */
    private void logMissingDays(LocalDate from, LocalDate to, Set<LocalDate> tradingDays) {
        LocalDate latest = indexes.findLatestDate();
        Map<Boolean, List<LocalDate>> missing = from.datesUntil(to.plusDays(1))
                .filter(date -> date.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0)
                .filter(date -> !tradingDays.contains(date))
                .collect(partitioningBy(date -> latest != null && date.isBefore(latest)));
        if (!missing.get(true).isEmpty()) {
            log.info("휴장일로 본 평일: {}", missing.get(true));
        }
        if (!missing.get(false).isEmpty()) {
            log.warn("지수 자료 없음(휴장일이거나 아직 갱신되지 않음): {}", missing.get(false));
        }
    }

    /**
     * 종류나 법인명이 바뀐 날만 저장하므로 날짜 순서대로 받는다. 중간이 비지 않도록 요청한 기간과 관계없이
     * 저장된 거래일 가운데 완료하지 않은 가장 오래된 날부터 받고, 한 날짜가 실패하면 멈춘다.
     */
    private List<String> collectTypeHistory(CollectionLock.Held held) {
        Set<LocalDate> done = completed.findCompletedDates(Dataset.STOCK_TYPE_HISTORY);
        List<LocalDate> dates = indexes.findDates(LocalDate.EPOCH, LocalDate.now(clock)).stream()
                .filter(date -> !done.contains(date)).toList();
        if (dates.isEmpty()) {
            return List.of();
        }
        LocalDate first = dates.getFirst();
        if (done.stream().anyMatch(first::isBefore) || listedStocks.hasTypeHistoryAfter(first)) {
            String failure = Dataset.STOCK_TYPE_HISTORY + " " + first + " (뒤 날짜의 이력이나 완료 기록이 있어 받지 않았다. "
                    + first + "부터의 이력과 완료 기록을 직접 지운 뒤 다시 실행한다)";
            log.warn(failure); // 뒤에서 다른 오류로 멈춰도 남는다.
            return List.of(failure);
        }
        return dateByDate.collect(held, Dataset.STOCK_TYPE_HISTORY, dates, true, this::fetchListedStocks,
                (date, rows) -> {
                    List<Listing> listings = rows.stream().filter(stock -> stock.market() != Market.KONEX)
                            .map(stock -> new Listing(stock.code(), stock.isin(), stock.name(), stock.market().name(),
                                    stock.corporationName())).toList();
                    listedStocks.save(date, listings);
                    return listings.size();
                });
    }

    /** 빈 목록을 저장하면 모든 종목이 UNKNOWN이 되므로, 코넥스만 있어도 받지 못한 것으로 본다. */
    private List<ListedStock> fetchListedStocks(LocalDate date) {
        List<ListedStock> rows = client.fetchListedStocks(date);
        if (rows.stream().allMatch(stock -> stock.market() == Market.KONEX)) {
            throw new IncompleteDataException("코스피와 코스닥 종목이 0건이다");
        }
        return rows;
    }

    private List<String> collectStockQuotes(CollectionLock.Held held, SortedSet<LocalDate> tradingDays) {
        return dateByDate.collect(held, Dataset.STOCK_QUOTE, tradingDays, false, client::fetchStockQuotes, (date, rows) -> {
            List<StockQuote> quotes = rows.stream().filter(quote -> quote.market() != Market.KONEX).toList();
            quotedStocks.save(date, quotes.stream()
                    .map(q -> new Quoted(q.code(), q.isin(), q.name(), q.market().name())).toList());
            dailyPrices.save(date, quotes.stream()
                    .map(q -> new SaveDailyPrices.Quote(q.code(), q.market().name(), q.openPrice(), q.highPrice(),
                            q.lowPrice(), q.closePrice(), q.priceChange(), q.volume(), q.tradingValue(),
                            q.listedShares(), q.marketCap())).toList());
            bars.rebuildDay(date, runs.findLatest());
            return quotes.size();
        });
    }
}
