package io.github.softcatch.marketleaders.indicator.application;

import io.github.softcatch.marketleaders.indicator.domain.GroupIndex;
import io.github.softcatch.marketleaders.indicator.domain.GroupRanks;
import io.github.softcatch.marketleaders.indicator.domain.GroupStock;
import io.github.softcatch.marketleaders.indicator.domain.GroupStockStore;
import io.github.softcatch.marketleaders.indicator.domain.RelativeStrength;
import io.github.softcatch.marketleaders.indicator.domain.SectorSummary;
import io.github.softcatch.marketleaders.indicator.domain.StockIndicator;
import io.github.softcatch.marketleaders.stock.application.FindMergerDates;
import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 날짜 하나의 모든 그룹 값을 앞 날짜까지의 지수에 이어 계산한다. 저장하지 않는다. */
@Service
public class CalculateGroupDay {

    /** 시장 범위. 첫 값은 모든 시장이고 나머지는 그날 시세의 시장이다. */
    public static final List<String> SCOPES = List.of("ALL", "KOSPI", "KOSDAQ");

    private final FindServiceStocks serviceStocks;
    private final FindMergerDates mergerDates;
    private final GroupStockStore stocks;

    CalculateGroupDay(FindServiceStocks serviceStocks, FindMergerDates mergerDates, GroupStockStore stocks) {
        this.serviceStocks = serviceStocks;
        this.mergerDates = mergerDates;
        this.stocks = stocks;
    }

    public record Key(String group, String scope) {
    }

    /** lastIndex는 종목이 없는 날에도 남는 마지막 지수다. 구할 수 없는 값은 null이다. */
    public record Value(BigDecimal lastIndex, int stockCount, Integer rsRating, Integer rsRank, String topStockCode,
            Integer newHighCount, BigDecimal volumeRatio, Integer aboveMa50Count) {

        public BigDecimal index() {
            return stockCount == 0 ? null : lastIndex;
        }
    }

    /**
     * @param previousDate date의 바로 앞 거래일. 첫 거래일이면 null
     * @param groups 종목코드별 그룹
     * @param pastIndexes 계산할 모든 그룹의 앞 거래일마다의 {@link Value#lastIndex}. 오름차순이고 길이가 모두 같다.
     *                    252개보다 적으면 종목 지표가 없는 기간으로 보고 종목 지표로 구하는 값을 비운다
     * @return pastIndexes와 같은 그룹의 값
     */
    public Map<Key, Value> calculate(LocalDate date, LocalDate previousDate, Map<String, String> groups,
            Map<Key, List<BigDecimal>> pastIndexes) {
        Map<Key, List<GroupStock>> members = findMembers(date, previousDate, groups);
        Map<Key, BigDecimal> lastIndexes = new HashMap<>();
        Map<String, Map<Key, BigDecimal>> scores = new HashMap<>();
        pastIndexes.forEach((key, past) -> {
            List<GroupStock> stocks = members.getOrDefault(key, List.of());
            BigDecimal index = GroupIndex.next(past.isEmpty() ? null : past.getLast(), stocks.size(),
                    stocks.stream().filter(GroupStock::continued).map(stock ->
                            new GroupIndex.Day(stock.closePrice(), stock.basePrice(), stock.volume())).toList());
            lastIndexes.put(key, index);
            List<BigDecimal> indexes = new ArrayList<>(past);
            indexes.add(index);
            GroupIndex.score(indexes, stocks.size()).ifPresent(score ->
                    scores.computeIfAbsent(key.scope(), scope -> new HashMap<>()).put(key, score));
        });
        Map<Key, Integer> ratings = new HashMap<>();
        Map<Key, Integer> ranks = new HashMap<>();
        scores.values().forEach(scope -> { // 순위는 시장 범위마다 따로 매긴다.
            ratings.putAll(RelativeStrength.ratings(scope));
            ranks.putAll(GroupRanks.of(scope));
        });

        Map<Key, Value> values = new HashMap<>();
        pastIndexes.forEach((key, past) -> {
            List<GroupStock> stocks = members.getOrDefault(key, List.of());
            boolean hasIndicators = past.size() >= StockIndicator.DAYS - 1;
            SectorSummary summary = SectorSummary.of(!hasIndicators ? List.of() : stocks.stream()
                    .map(stock -> new SectorSummary.Member(stock.code(), stock.rs(), stock.marketCap(),
                            stock.newHigh(), stock.volumeRatio(), stock.aboveMa50())).toList());
            values.put(key, new Value(lastIndexes.get(key), stocks.size(), ratings.get(key), ranks.get(key),
                    summary.topStockCode().orElse(null), summary.newHighCount().orElse(null),
                    summary.volumeRatio().orElse(null), summary.aboveMa50Count().orElse(null)));
        });
        return values;
    }

    /** 그날 시세가 있는 서비스 대상. 합병 첫날인 종목은 상장 첫날처럼 이어지지 않은 것으로 바꾼다. */
    private Map<Key, List<GroupStock>> findMembers(LocalDate date, LocalDate previousDate,
            Map<String, String> groups) {
        List<String> codes = serviceStocks.on(date).stream().filter(groups::containsKey).toList();
        Set<String> targets = new HashSet<>(codes);
        Map<String, LocalDate> mergers = mergerDates.on(codes, date);
        Map<Key, List<GroupStock>> members = new HashMap<>();
        for (GroupStock found : stocks.findOn(date, previousDate)) {
            if (!targets.contains(found.code())) {
                continue;
            }
            GroupStock stock = date.equals(mergers.get(found.code())) ? found.asFirstDay() : found;
            for (String scope : List.of(SCOPES.getFirst(), stock.market())) {
                members.computeIfAbsent(new Key(groups.get(stock.code()), scope), key -> new ArrayList<>()).add(stock);
            }
        }
        return members;
    }
}
