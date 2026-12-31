package io.github.softcatch.marketleaders.stock.domain;

import java.math.BigDecimal;

/**
 * 조건 검색에만 있는 조건. null이면 거르지 않고, 값이 없는 종목은 그 조건을 만족하지 않는다.
 *
 * @param aboveMa50 종가가 50봉 평균보다 위인지 볼 봉 단위
 */
public record ScreenCondition(Candle candle, Volume volume, Change change, Streak bullishStreak, Streak risingStreak,
        Psychology psychology, BarInterval aboveMa50, Integer maxGap, GoldenCross goldenCross) {

    /** 투자심리도에 쓰는 봉 수. StockListMapper.xml의 12와 같다. */
    private static final int PSYCHOLOGY_BARS = 12;
    private static final int MA_BARS = 50;

    /** 최근 within봉 중 양봉(bullish가 false면 음봉)이 minCount번 이상. */
    public record Candle(BarInterval interval, int within, boolean bullish, int minCount) {
    }

    /**
     * 최근 within봉 중 거래량이 직전 average봉 평균의 minRatio배 이상인 봉이 minCount번 이상.
     *
     * @param bullish 같은 봉이 양봉(true)이나 음봉(false)이어야 한다. null이면 가리지 않는다
     */
    public record Volume(BarInterval interval, int within, int average, BigDecimal minRatio, Boolean bullish,
            int minCount) {
    }

    /** 최근 within봉 중 직전 봉보다 minRate% 이상 오른 봉이 minCount번 이상. */
    public record Change(BarInterval interval, int within, BigDecimal minRate, int minCount) {
    }

    /** 기준일이 든 봉부터 min봉 이상 연속. */
    public record Streak(BarInterval interval, int min) {
    }

    /** min과 max 중 하나는 null일 수 있다. */
    public record Psychology(BarInterval interval, Integer min, Integer max) {
    }

    /**
     * 최근 250거래일 안에 shortAverage봉 평균이 longAverage봉 평균을 위로 넘었고 지금도 위. 넘은 봉이 1봉째다.
     *
     * @param min 가장 최근에 넘은 봉부터 센 봉 수의 하한. null이면 거르지 않는다
     * @param max 그 봉 수의 상한. null이면 거르지 않는다
     */
    public record GoldenCross(BarInterval interval, int shortAverage, int longAverage, Integer min, Integer max) {

        /**
         * 발생했을 수 있는 가장 오래된 봉의 직전 봉까지 장기 평균을 계산할 봉 수. max봉보다 먼저 발생했으면 min과 관계없이 빠진다.
         *
         * <p>max가 없으면 250거래일이 걸치는 봉을 모두 본다. 휴장이 많을수록 여러 주에 걸치고, 양 끝의 주는 일부만 들 수 있다.
         * 2020~2026년 달력에서 가장 많을 때가 56주라 2주를 더했다. 15달에 걸치려면 온전한 13달의 거래일이 248일 이하여야 해 14달이면 된다.
         */
        private int barCount() {
            int crossedWithin = max != null ? max : switch (interval) {
                case DAY -> 250;
                case WEEK -> 58;
                case MONTH -> 14;
            };
            return crossedWithin + longAverage;
        }
    }

    /** 종목마다 읽어야 하는 최근 봉 수. 비교할 직전 봉도 센다. 이 봉 단위를 읽는 조건이 없으면 0이다. */
    public int barCount(BarInterval interval) {
        int count = 0;
        if (candle != null && candle.interval == interval) {
            count = candle.within;
        }
        if (volume != null && volume.interval == interval) {
            count = Math.max(count, volume.within + volume.average);
        }
        if (change != null && change.interval == interval) {
            count = Math.max(count, change.within + 1);
        }
        if (bullishStreak != null && bullishStreak.interval == interval) {
            count = Math.max(count, bullishStreak.min);
        }
        if (risingStreak != null && risingStreak.interval == interval) {
            count = Math.max(count, risingStreak.min + 1);
        }
        if (psychology != null && psychology.interval == interval) {
            count = Math.max(count, PSYCHOLOGY_BARS + 1);
        }
        // 일봉은 저장된 is_above_ma50으로 거른다.
        if (aboveMa50 == interval && interval != BarInterval.DAY) {
            count = Math.max(count, MA_BARS);
        }
        if (goldenCross != null && goldenCross.interval == interval) {
            count = Math.max(count, goldenCross.barCount());
        }
        return count;
    }

    /** 저장된 값만으로 거를 수 없어 봉을 읽어야 하는지. */
    public boolean readsBars() {
        for (BarInterval interval : BarInterval.values()) {
            if (barCount(interval) > 0) {
                return true;
            }
        }
        return false;
    }
}
