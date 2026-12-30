package io.github.softcatch.marketleaders.sector.domain;

import java.math.BigDecimal;

/**
 * 산업군 상세. 모두 고른 시장의 값이고 구할 수 없는 값은 null이다. 고른 시장에 종목이 없으면 개수는 0이다.
 *
 * @param changeRate  직전에 지수가 있던 날과 비교한 등락률(%). 소수 둘째 자리로 반올림했다
 * @param rankedCount 고른 시장에서 그날 순위가 있는 산업군 수
 * @param volumeRatio 소수 둘째 자리로 반올림했다
 */
public record SectorDetail(long id, String name, int stockCount, int kospiCount, BigDecimal changeRate, Integer rs,
        Integer rank, Integer rankChange, int newHighCount, String categoryName, int rankedCount,
        BigDecimal volumeRatio, int aboveMa50Count) {
}
