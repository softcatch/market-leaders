package io.github.softcatch.marketleaders.sector.domain;

import java.math.BigDecimal;

/**
 * 산업군 목록의 한 줄. 모두 고른 시장의 값이고 구할 수 없는 값은 null이다.
 *
 * @param changeRate     직전에 지수가 있던 날과 비교한 등락률(%). 소수 둘째 자리로 반올림했다
 * @param topStockMarket 지금이 아니라 그날의 시장
 */
public record ListedSector(long id, String name, int stockCount, int kospiCount, BigDecimal changeRate, Integer rs,
        Integer rank, Integer rankChange, int newHighCount, String topStockCode, String topStockName,
        String topStockMarket) {
}
