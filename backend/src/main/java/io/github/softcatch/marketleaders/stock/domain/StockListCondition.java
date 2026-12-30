package io.github.softcatch.marketleaders.stock.domain;

/**
 * 종목 목록의 필터, 정렬, 페이지.
 *
 * @param market   ALL이면 거르지 않는다
 * @param sectorId null이면 거르지 않는다
 * @param minRs    null이면 거르지 않는다
 * @param codes    null이면 거르지 않는다
 * @param page     1부터 시작한다
 */
public record StockListCondition(String market, Integer sectorId, Integer minRs, boolean newHighOnly, String[] codes,
        StockSort sort, boolean ascending, int page) {

    /** codes나 sectorId가 있으면 페이지를 나누지 않고 page를 쓰지 않는다. */
    public boolean paged() {
        return codes == null && sectorId == null;
    }
}
