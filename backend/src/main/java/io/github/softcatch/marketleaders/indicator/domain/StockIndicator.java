package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 한 종목의 하루 지표. 구할 수 없는 값은 null이다. */
public record StockIndicator(String stockCode, BigDecimal rsScore, Integer rsRating, Boolean newHigh,
        BigDecimal highGapPct, BigDecimal low52w, BigDecimal high52w, Boolean aboveMa50, BigDecimal volumeRatio) {

    /** 계산에 필요한 거래일 수. RS와 신고가가 252거래일 전까지 본다. */
    public static final int DAYS = 253;
    private static final int YEAR = 252;

    /**
     * 마지막 날의 지표를 구한다. 순위는 전 종목의 점수가 있어야 하므로 비워 둔다.
     * 네 목록은 같은 거래일로 맞춘 오름차순 수정주가이고, 시세가 없는 날은 null이다. 거래가 없던 날은 고가와 저가만 null이다.
     */
    public static StockIndicator of(String stockCode, List<BigDecimal> highs, List<BigDecimal> lows,
            List<BigDecimal> closes, List<BigDecimal> volumes) {
        int t = closes.size() - 1;
        Optional<NewHigh> newHigh = NewHigh.at(highs, closes, t);
        // VolumeRatio는 null을 받지 못한다. 시세가 끊기지 않고 이어진 마지막 구간만 준다.
        List<BigDecimal> recentVolumes = volumes.subList(volumes.lastIndexOf(null) + 1, volumes.size());
        return new StockIndicator(stockCode,
                RelativeStrength.score(closes, t).orElse(null),
                null,
                newHigh.map(NewHigh::broken).orElse(null),
                newHigh.map(NewHigh::gapPct).orElse(null),
                lastYear(lows).stream().filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null),
                lastYear(highs).stream().filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null),
                SectorSummary.aboveMa50(closes, t).orElse(null),
                VolumeRatio.at(recentVolumes, recentVolumes.size() - 1).orElse(null));
    }

    public StockIndicator withRsRating(Integer rating) {
        return new StockIndicator(stockCode, rsScore, rating, newHigh, highGapPct, low52w, high52w, aboveMa50,
                volumeRatio);
    }

    /** 오늘을 포함한 최근 252거래일. */
    private static List<BigDecimal> lastYear(List<BigDecimal> values) {
        return values.subList(Math.max(0, values.size() - YEAR), values.size());
    }
}
