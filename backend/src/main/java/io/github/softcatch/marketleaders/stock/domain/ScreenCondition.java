package io.github.softcatch.marketleaders.stock.domain;

/**
 * 조건 검색에만 있는 조건. null이면 거르지 않고, 값이 없는 종목은 그 조건을 만족하지 않는다.
 *
 * @param bullish        true면 양봉, false면 음봉
 * @param minVolumeRatio 저장된 값과 double로 비교한다. 1e400000 같은 값도 무한대가 되어 SQL 오류가 나지 않는다
 * @param minChangeRate  minVolumeRatio와 같다
 * @param aboveMa50      false면 거르지 않는다
 */
public record ScreenCondition(Boolean bullish, Integer minBullishDays, Integer minRisingDays, Integer minPsychology,
        Integer maxPsychology, Double minVolumeRatio, Double minChangeRate, Integer maxGap, boolean aboveMa50) {

    /** 투자심리도에 쓰는 일봉 수. StockListMapper.xml의 12와 같다. */
    private static final int PSYCHOLOGY_BARS = 12;

    public boolean hasPsychology() {
        return minPsychology != null || maxPsychology != null;
    }

    /** 종목마다 읽어야 하는 최근 일봉 수. 저장된 값만으로 거를 수 있으면 0이다. */
    public int barCount() {
        return Math.max(hasPsychology() ? PSYCHOLOGY_BARS : 0,
                Math.max(minBullishDays == null ? 0 : minBullishDays, minRisingDays == null ? 0 : minRisingDays));
    }
}
