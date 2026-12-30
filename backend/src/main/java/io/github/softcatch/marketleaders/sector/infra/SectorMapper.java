package io.github.softcatch.marketleaders.sector.infra;

import static java.util.stream.Collectors.toMap;

import io.github.softcatch.marketleaders.sector.domain.SectorDay;
import io.github.softcatch.marketleaders.sector.domain.SectorStore;
import io.github.softcatch.marketleaders.sector.domain.SectorTable;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface SectorMapper extends SectorStore {

    record SectorId(String name, long id) {
    }

    @Override
    default void limitTransaction(Duration remaining) {
        setTransactionTimeout(Math.max(1, remaining.toMillis())); // 0은 제한이 없다는 뜻이다.
    }

    @Override
    default Map<String, Long> replaceTable(SectorTable table) {
        deleteDays();
        deleteStocks();
        String[] sectors = table.categories().keySet().toArray(String[]::new);
        String[] categories = table.categories().values().toArray(String[]::new);
        saveCategories(categories);
        saveSectors(sectors, categories);
        deleteOtherSectors(sectors);
        deleteEmptyCategories();
        List<String> codes = new ArrayList<>(table.codes());
        saveStocks(codes.toArray(String[]::new), codes.stream().map(table.sectors()::get).toArray(String[]::new));
        return findSectorIds().stream().collect(toMap(SectorId::name, SectorId::id));
    }

    String setTransactionTimeout(long millis);

    void deleteDays();

    void deleteStocks();

    void saveCategories(@Param("categories") String[] categories);

    void saveSectors(@Param("sectors") String[] sectors, @Param("categories") String[] categories);

    void deleteOtherSectors(@Param("sectors") String[] sectors);

    void deleteEmptyCategories();

    void saveStocks(@Param("codes") String[] codes, @Param("sectors") String[] sectors);

    List<SectorId> findSectorIds();

    @Override
    List<PastIndex> findPastIndexes(@Param("to") LocalDate to, @Param("days") int days);

    @Override
    void saveDays(@Param("date") LocalDate date, @Param("days") List<SectorDay> days);
}
