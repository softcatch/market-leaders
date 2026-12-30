package io.github.softcatch.marketleaders.sector.domain;

import java.math.BigDecimal;

/** 산업군 하나, 시장 범위 하나의 하루 값. 구할 수 없는 값은 null이다. */
public record SectorDay(long sectorId, String marketScope, BigDecimal indexValue, int stockCount, Integer rsRating,
        Integer rsRank, String topStockCode, Integer newHighCount, BigDecimal volumeRatio, Integer aboveMa50Count) {
}
