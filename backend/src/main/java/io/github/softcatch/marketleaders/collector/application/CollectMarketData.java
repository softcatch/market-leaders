package io.github.softcatch.marketleaders.collector.application;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;

import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 기간의 시장 자료를 받아 저장한다. API 호출은 트랜잭션 밖에서 하고, 그동안 잠금 연결 하나만 쥔다. */
@Service
public class CollectMarketData {

    private static final Logger log = LoggerFactory.getLogger(CollectMarketData.class);

    private final MarketDataClient client;
    private final MarketIndexStore indexes;
    private final CollectionLock lock;
    private final TransactionTemplate transaction;
    private final Clock clock;

    CollectMarketData(MarketDataClient client, MarketIndexStore indexes, CollectionLock lock,
            TransactionTemplate transaction, Clock clock) {
        this.client = client;
        this.indexes = indexes;
        this.lock = lock;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** from과 to를 모두 포함한다. */
    public void run(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        if (from.isAfter(to) || to.isAfter(today)) {
            throw new IllegalArgumentException(
                    "시작일 ≤ 종료일 ≤ 오늘(" + today + ")이어야 한다: " + from + "~" + to);
        }
        try (var held = lock.acquire()) {
            collectIndexes(held, from, to);
        }
    }

    private void collectIndexes(CollectionLock.Held held, LocalDate from, LocalDate to) {
        List<IndexQuote> quotes = new ArrayList<>(client.fetchIndex(Market.KOSPI, from, to));
        quotes.addAll(client.fetchIndex(Market.KOSDAQ, from, to));

        Map<LocalDate, Set<Market>> marketsByDate = quotes.stream()
                .collect(groupingBy(IndexQuote::tradeDate, TreeMap::new, mapping(IndexQuote::market, toSet())));
        Set<LocalDate> tradingDays = Set.copyOf(marketsByDate.keySet());
        marketsByDate.values().removeIf(markets -> markets.size() == 2);
        if (!marketsByDate.isEmpty()) {
            throw new IncompleteDataException("한쪽 지수만 있는 날짜가 있다(날짜=있는 지수): " + marketsByDate);
        }

        transaction.executeWithoutResult(status -> {
            held.verify();
            indexes.saveAll(quotes);
        });
        log.info("지수 수집 완료 {}~{}: 거래일 {}일, {}행 저장", from, to, tradingDays.size(), quotes.size());
        warnMissingDays(from, to, tradingDays);
    }

    /** 휴장일과 아직 갱신되지 않은 날은 똑같이 0건으로 온다. 더 나중 지수가 있을 때만 휴장일로 본다. */
    private void warnMissingDays(LocalDate from, LocalDate to, Set<LocalDate> tradingDays) {
        LocalDate latest = indexes.findLatestDate();
        List<LocalDate> missing = from.datesUntil(to.plusDays(1))
                .filter(date -> date.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0)
                .filter(date -> !tradingDays.contains(date))
                .filter(date -> latest == null || !date.isBefore(latest))
                .toList();
        if (!missing.isEmpty()) {
            log.warn("지수 자료 없음(휴장일이거나 아직 갱신되지 않음): {}", missing);
        }
    }
}
