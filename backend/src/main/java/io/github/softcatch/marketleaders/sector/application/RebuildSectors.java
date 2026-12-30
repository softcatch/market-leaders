package io.github.softcatch.marketleaders.sector.application;

import io.github.softcatch.marketleaders.collector.application.CalculateCollectedDate;
import io.github.softcatch.marketleaders.indicator.application.CalculateGroupDay;
import io.github.softcatch.marketleaders.indicator.application.CalculateGroupDay.Key;
import io.github.softcatch.marketleaders.indicator.application.CalculateGroupDay.Value;
import io.github.softcatch.marketleaders.sector.domain.SectorDay;
import io.github.softcatch.marketleaders.sector.domain.SectorStore;
import io.github.softcatch.marketleaders.sector.domain.SectorTable;
import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/** 분류표로 산업군과 모든 날짜의 산업군 값을 통째로 바꾼다. 커밋하기 전까지 조회는 이전 결과를 읽는다. */
@Service
public class RebuildSectors {

    /** 종목 지표는 253번째 거래일부터 있다. */
    private static final int DAYS_WITHOUT_INDICATORS = 252;
    /** 거래일 하루의 예상 시간. 가짜 시세 432만 행, 산업군 81개로 재서 정했다. 실제로 잰 뒤 고친다. */
    private static final Duration ESTIMATED_PER_DAY = Duration.ofMillis(20);

    private final CalculateCollectedDate collectedDate;
    private final CalculateGroupDay groupDay;
    private final FindServiceStocks serviceStocks;
    private final SectorStore store;

    RebuildSectors(CalculateCollectedDate collectedDate, CalculateGroupDay groupDay, FindServiceStocks serviceStocks,
            SectorStore store) {
        this.collectedDate = collectedDate;
        this.groupDay = groupDay;
        this.serviceStocks = serviceStocks;
        this.store = store;
    }

    /**
     * @param unknownStocks 분류표에는 있지만 DB에 없어 저장하지 않을 종목코드
     * @param unclassifiedStocks 지금 또는 과거의 서비스 대상인데 분류표에 없는 종목코드
     */
    public record Preview(List<String> unknownStocks, List<String> unclassifiedStocks, int sectorCount,
            int dateCount, Duration estimated) {
    }

    /** DB를 바꾸지 않는다. */
    public Preview preview(String csv) {
        SectorTable table = SectorTable.parse(csv);
        Set<String> unknown = new TreeSet<>(table.codes());
        unknown.removeAll(store.findStockCodes());
        Set<String> unclassified = new TreeSet<>();
        store.findTypeChangeDates().forEach(date -> unclassified.addAll(serviceStocks.on(date)));
        unclassified.removeAll(table.codes());
        List<LocalDate> indicatorDates = store.findIndicatorDates();
        int dateCount = indicatorDates.isEmpty() ? 0 : store.countTradingDays(indicatorDates.getLast());
        return new Preview(List.copyOf(unknown), List.copyOf(unclassified), table.categories().size(), dateCount,
                ESTIMATED_PER_DAY.multipliedBy(dateCount));
    }

    /**
     * 첫 거래일부터 종목 지표가 있는 마지막 날까지 계산한다. 실패하거나 limit을 넘으면 이전 결과가 그대로 남는다.
     *
     * @return 걸린 시간
     */
    public Duration run(String csv, Duration limit) {
        SectorTable table = SectorTable.parse(csv);
        long start = System.nanoTime();
        List<LocalDate> indicatorDates = store.findIndicatorDates();
        if (indicatorDates.isEmpty()) {
            throw new IllegalStateException("종목 지표가 하나도 없어 계산하지 않는다");
        }
        try {
            collectedDate.run(indicatorDates.getLast(),
                    tradingDays -> calculate(table, tradingDays, start, limit),
                    values -> save(table, values, start, limit));
        } catch (RuntimeException e) {
            if (elapsed(start).compareTo(limit) >= 0) {
                throw new IllegalStateException("제한 시간 " + limit.toSeconds() + "초를 넘어 멈췄다. 이전 결과가 그대로 있다", e);
            }
            throw e;
        }
        return elapsed(start);
    }

    private Map<LocalDate, Map<Key, Value>> calculate(SectorTable table, List<LocalDate> tradingDays, long start,
            Duration limit) {
        checkInputs(tradingDays);
        Map<Key, List<BigDecimal>> indexes = new HashMap<>();
        for (String sector : table.categories().keySet()) {
            CalculateGroupDay.SCOPES.forEach(scope -> indexes.put(new Key(sector, scope), new ArrayList<>()));
        }
        Map<LocalDate, Map<Key, Value>> values = new LinkedHashMap<>();
        LocalDate previous = null;
        for (LocalDate date : tradingDays) {
            remaining(start, limit);
            Map<Key, Value> day = groupDay.calculate(date, previous, table.sectors(), indexes);
            day.forEach((key, value) -> indexes.get(key).add(value.lastIndex()));
            values.put(date, day);
            previous = date;
        }
        return values;
    }

    /** 잠금을 잡은 뒤에 다시 읽는다. 그 사이에 매일 배치가 하루를 더했으면 그 날짜가 빠지므로 멈춘다. */
    private void checkInputs(List<LocalDate> tradingDays) {
        collectedDate.requireQuotes(tradingDays);
        List<LocalDate> indicatorDates = store.findIndicatorDates();
        if (!indicatorDates.getLast().equals(tradingDays.getLast())) {
            throw new IllegalStateException("시작하는 동안 종목 지표의 마지막 날짜가 바뀌었다. 다시 실행한다");
        }
        Set<LocalDate> missing = new TreeSet<>(tradingDays.subList(
                Math.min(DAYS_WITHOUT_INDICATORS, tradingDays.size()), tradingDays.size()));
        missing.removeAll(new HashSet<>(indicatorDates));
        if (!missing.isEmpty()) {
            throw new IllegalStateException("종목 지표가 없는 날짜가 있어 계산하지 않는다: " + missing);
        }
    }

    private void save(SectorTable table, Map<LocalDate, Map<Key, Value>> values, long start, Duration limit) {
        store.limitTransaction(remaining(start, limit));
        Map<String, Long> ids = store.replaceTable(table);
        values.forEach((date, day) -> store.saveDays(date, day.entrySet().stream()
                .map(entry -> toDay(ids.get(entry.getKey().group()), entry.getKey().scope(), entry.getValue()))
                .toList()));
    }

    private static SectorDay toDay(long sectorId, String scope, Value value) {
        return new SectorDay(sectorId, scope, value.index(), value.stockCount(), value.rsRating(), value.rsRank(),
                value.topStockCode(), value.newHighCount(), value.volumeRatio(), value.aboveMa50Count());
    }

    private static Duration elapsed(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private static Duration remaining(long start, Duration limit) {
        Duration remaining = limit.minus(elapsed(start));
        if (!remaining.isPositive()) {
            throw new IllegalStateException("계산이 끝나지 않았다");
        }
        return remaining;
    }
}
