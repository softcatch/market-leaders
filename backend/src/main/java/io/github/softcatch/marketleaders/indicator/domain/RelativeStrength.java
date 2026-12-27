package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** RS 점수와 1~99 변환. 종목과 그룹이 같은 식을 쓴다. */
public final class RelativeStrength {

    private static final Map<Integer, BigDecimal> WEIGHTS = Map.of(
            63, new BigDecimal("0.4"),
            126, new BigDecimal("0.2"),
            189, new BigDecimal("0.2"),
            252, new BigDecimal("0.2"));

    private RelativeStrength() {
    }

    /** 수정 종가(거래일 오름차순)로 {@code t}번째 날의 점수를 구한다. 거래일이나 종가가 모자라면 비어 있다. */
    public static Optional<BigDecimal> score(List<BigDecimal> closes, int t) {
        if (t < 252 || closes.get(t) == null) {
            return Optional.empty();
        }
        BigDecimal score = BigDecimal.ZERO;
        for (var weight : WEIGHTS.entrySet()) {
            BigDecimal past = closes.get(t - weight.getKey());
            if (past == null) {
                return Optional.empty();
            }
            BigDecimal change = closes.get(t).divide(past, MathContext.DECIMAL64).subtract(BigDecimal.ONE);
            score = score.add(weight.getValue().multiply(change));
        }
        return Optional.of(score);
    }

    /** 점수를 낮은 순으로 1~99로 바꾼다. 동점은 평균 순위를 쓰고, 하나뿐이면 99다. */
    public static <K> Map<K, Integer> ratings(Map<K, BigDecimal> scores) {
        // TreeMap은 compareTo로 비교하므로 0.1과 0.10이 같은 점수로 묶인다.
        Map<BigDecimal, List<K>> byScore = new TreeMap<>();
        scores.forEach((key, score) -> byScore.computeIfAbsent(score, s -> new ArrayList<>()).add(key));

        Map<K, Integer> ratings = new HashMap<>();
        int intervals = scores.size() - 1;
        int first = 0;
        for (List<K> tied : byScore.values()) {
            int last = first + tied.size() - 1;
            // 1 + round(98 × 평균 위치 / intervals). 평균 위치 = (first + last) / 2라 분모, 분자를 2배 해 정수로 반올림한다.
            int rating = intervals == 0 ? 99 : 1 + (98 * (first + last) + intervals) / (2 * intervals);
            tied.forEach(key -> ratings.put(key, rating));
            first = last + 1;
        }
        return ratings;
    }
}
