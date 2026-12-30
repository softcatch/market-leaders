package io.github.softcatch.marketleaders.sector.application;

import static java.util.stream.Collectors.toMap;

import io.github.softcatch.marketleaders.indicator.application.CalculateGroupDay;
import io.github.softcatch.marketleaders.indicator.application.CalculateGroupDay.Key;
import io.github.softcatch.marketleaders.sector.domain.SectorStore;
import io.github.softcatch.marketleaders.sector.domain.SectorStore.PastIndex;
import io.github.softcatch.marketleaders.sector.domain.SectorStore.StockSector;
import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/** 저장된 분류와 앞 날짜의 지수에 이어 날짜 하나의 산업군 값을 더한다. */
@Service
public class SaveDailySectors {

    private final CalculateGroupDay groupDay;
    private final FindServiceStocks serviceStocks;
    private final SectorStore store;

    SaveDailySectors(CalculateGroupDay groupDay, FindServiceStocks serviceStocks, SectorStore store) {
        this.groupDay = groupDay;
        this.serviceStocks = serviceStocks;
        this.store = store;
    }

    /**
     * date의 종목 지표를 저장한 트랜잭션 안에서 부른다. 바로 앞 거래일의 산업군 값이 없으면 그날의 등락이 빠진 지수를
     * 잇게 되므로 저장하지 않는다. 전체 계산을 할 때까지 다음 날짜도 같다.
     */
    public void run(LocalDate date) {
        LocalDate previous = store.findPreviousTradingDay(date);
        if (previous == null || !store.hasDays(previous)) {
            return;
        }
        Map<String, String> groups = store.findStockSectors().stream().filter(stock -> stock.sectorId() != null)
                .collect(toMap(StockSector::stockCode, stock -> stock.sectorId().toString()));
        Map<Key, List<BigDecimal>> indexes = new HashMap<>();
        for (PastIndex past : store.findPastIndexes(previous, RebuildSectors.DAYS_WITHOUT_INDICATORS)) {
            List<BigDecimal> filled = indexes.computeIfAbsent(
                    new Key(String.valueOf(past.sectorId()), past.marketScope()), key -> new ArrayList<>());
            // 종목이 없던 날은 그 전의 마지막 지수로 채운다.
            filled.add(past.indexValue() != null || filled.isEmpty() ? past.indexValue() : filled.getLast());
        }
        store.saveDays(date, groupDay.calculate(date, previous, groups, indexes).entrySet().stream()
                .map(entry -> RebuildSectors.toDay(Long.parseLong(entry.getKey().group()), entry.getKey().scope(),
                        entry.getValue()))
                .toList());
    }

    /** dates 가운데 산업군 값이 없는 날짜. */
    public List<LocalDate> findMissing(Collection<LocalDate> dates) {
        return dates.stream().filter(date -> !store.hasDays(date)).toList();
    }

    /** date의 서비스 대상 가운데 분류표에 없는 종목코드 오름차순. 미정인 종목은 분류표에 있다. */
    public List<String> findUnclassified(LocalDate date) {
        TreeSet<String> codes = new TreeSet<>(serviceStocks.on(date));
        store.findStockSectors().forEach(stock -> codes.remove(stock.stockCode()));
        return List.copyOf(codes);
    }
}
