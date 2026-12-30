package io.github.softcatch.marketleaders.sector.api;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ApiResponse;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.sector.application.FindSectorList;
import io.github.softcatch.marketleaders.sector.application.FindSectorList.CategoryList;
import io.github.softcatch.marketleaders.sector.application.FindSectorList.SectorList;
import io.github.softcatch.marketleaders.sector.domain.ListedSector;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore.Category;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SectorListController {

    /** change별 거래일 수. */
    private static final Map<String, Integer> CHANGE_DAYS = Map.of("1w", 5, "1m", 21, "3m", 63, "6m", 126);

    private final FindSectorList sectorList;

    SectorListController(FindSectorList sectorList) {
        this.sectorList = sectorList;
    }

    /** categoryId는 문자열로, change는 defaultValue 없이 받는다. 그러지 않으면 Spring이 빈 값을 생략한 요청과 같게 만든다. */
    @GetMapping("/api/sectors")
    ApiResponse<Sectors> sectors(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) String categoryId,
            @RequestParam(required = false) String change) {
        Integer rankChangeDays = CHANGE_DAYS.get(change == null ? "1m" : change);
        if (rankChangeDays == null) {
            throw new ApiException(ErrorCode.COMMON_001);
        }
        SectorList found = sectorList.find(date, RequestValues.market(market),
                categoryId == null ? null : RequestValues.integer(categoryId, 1, Integer.MAX_VALUE), rankChangeDays);
        return new ApiResponse<>(found.asOf(), new Sectors(found.sectors().stream()
                .map(sector -> SectorItem.of(sector, found.delistedCodes().contains(sector.topStockCode())))
                .toList()));
    }

    @GetMapping("/api/sector-categories")
    ApiResponse<Categories> categories() {
        CategoryList found = sectorList.categories();
        return new ApiResponse<>(found.asOf(), new Categories(found.categories()));
    }

    record Categories(List<Category> categories) {
    }

    record Sectors(List<SectorItem> sectors) {
    }

    record SectorItem(long id, String name, int stockCount, int kospiCount, BigDecimal changeRate, Integer rs,
            Integer rank, Integer rankChange, int newHighCount, TopStock topStock) {

        static SectorItem of(ListedSector sector, boolean isDelisted) {
            return new SectorItem(sector.id(), sector.name(), sector.stockCount(), sector.kospiCount(),
                    sector.changeRate(), sector.rs(), sector.rank(), sector.rankChange(), sector.newHighCount(),
                    new TopStock(sector.topStockCode(), sector.topStockName(), sector.topStockMarket(), isDelisted));
        }
    }

    record TopStock(String code, String name, String market, boolean isDelisted) {
    }
}
