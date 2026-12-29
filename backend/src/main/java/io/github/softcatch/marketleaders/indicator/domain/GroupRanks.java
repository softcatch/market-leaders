package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/** 그룹 순위와 순위 변화. */
public final class GroupRanks {

    private GroupRanks() {
    }

    /** 높은 점수가 1위다. 동점은 같은 순위이고 다음 순위는 건너뛴다(1, 2, 2, 4). */
    public static <K> Map<K, Integer> of(Map<K, BigDecimal> scores) {
        Map<K, Integer> ranks = new HashMap<>();
        // 그룹 수의 제곱만큼 비교한다. 그룹이 수천 개로 늘면 정렬로 바꾼다.
        scores.forEach((key, score) -> ranks.put(key,
                1 + (int) scores.values().stream().filter(other -> other.compareTo(score) > 0).count()));
        return ranks;
    }

    /** 과거 순위 - 현재 순위. 양수면 올라온 것이고, 한쪽에 없는 그룹은 넣지 않는다. */
    public static <K> Map<K, Integer> changes(Map<K, Integer> past, Map<K, Integer> now) {
        Map<K, Integer> changes = new HashMap<>(past);
        changes.keySet().retainAll(now.keySet());
        changes.replaceAll((key, rank) -> rank - now.get(key));
        return changes;
    }
}
