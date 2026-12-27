package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RelativeStrengthTest {

    @Test
    void 정해진_네_기간의_수익률을_가중해_더한다() {
        // 0.4×0.2 + 0.2×0.5 + 0.2×1 + 0.2×1.5
        assertThat(RelativeStrength.score(closes(), 252).orElseThrow()).isEqualByComparingTo("0.68");
    }

    @Test
    void 점수를_반올림하지_않는다() {
        // 네 기간 수익률이 모두 0.00000001이고 가중치 합은 1
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(253, new BigDecimal("100")));
        closes.set(252, new BigDecimal("100.000001"));

        assertThat(RelativeStrength.score(closes, 252).orElseThrow()).isEqualByComparingTo("0.00000001");
    }

    @Test
    void 거래일이_253일_이상이어야_값이_있다() {
        List<BigDecimal> closes = Collections.nCopies(253, new BigDecimal("100"));

        assertThat(RelativeStrength.score(closes, 251)).isEmpty();
        assertThat(RelativeStrength.score(closes, 252)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 63, 126, 189, 252})
    void 필요한_다섯_날_중_하나라도_종가가_없으면_비어_있다(int missing) {
        List<BigDecimal> closes = closes();
        closes.set(missing, null);

        assertThat(RelativeStrength.score(closes, 252)).isEmpty();
    }

    @Test
    void 기준일_뒤의_값은_결과에_영향이_없다() {
        List<BigDecimal> changed = closes();
        changed.addAll(Collections.nCopies(70, new BigDecimal("999")));

        assertThat(RelativeStrength.score(changed, 252))
                .isPresent()
                .isEqualTo(RelativeStrength.score(changed.subList(0, 253), 252));
    }

    @Test
    void 점수가_낮은_순으로_1부터_99까지_매긴다() {
        assertThat(RelativeStrength.ratings(scores("a", "0.3", "b", "-0.1", "c", "0.2")))
                .isEqualTo(Map.of("b", 1, "c", 50, "a", 99));
    }

    @Test
    void 소수_0_5는_올린다() {
        // 98 × 1/4 = 24.5, 98 × 3/4 = 73.5
        assertThat(RelativeStrength.ratings(scores("a", "1", "b", "2", "c", "3", "d", "4", "e", "5")))
                .isEqualTo(Map.of("a", 1, "b", 26, "c", 50, "d", 75, "e", 99));
    }

    @Test
    void 가운데_점수가_같으면_평균_순위를_쓴다() {
        assertThat(RelativeStrength.ratings(scores("a", "1", "b", "2", "c", "2", "d", "3")))
                .isEqualTo(Map.of("a", 1, "b", 50, "c", 50, "d", 99));
    }

    @Test
    void 최저와_최고_점수가_같아도_평균_순위를_쓴다() {
        // 순위 1.5, 3, 4.5 → 1 + round(12.25), 1 + 49, 1 + round(85.75)
        assertThat(RelativeStrength.ratings(scores("a", "1", "b", "1", "c", "2", "d", "3", "e", "3")))
                .isEqualTo(Map.of("a", 13, "b", 13, "c", 50, "d", 87, "e", 87));
    }

    @Test
    void 모두_같으면_모두_50이다() {
        assertThat(RelativeStrength.ratings(scores("a", "1", "b", "1", "c", "1")))
                .isEqualTo(Map.of("a", 50, "b", 50, "c", 50));
    }

    @Test
    void 소수_자릿수만_다른_점수는_같은_점수다() {
        // 순위 1.5 → 1 + round(24.5)
        assertThat(RelativeStrength.ratings(scores("a", "0.1", "b", "0.10", "c", "0.2")))
                .isEqualTo(Map.of("a", 26, "b", 26, "c", 99));
    }

    @Test
    void 하나뿐이면_99이고_없으면_빈_결과다() {
        assertThat(RelativeStrength.ratings(scores("a", "-0.5"))).isEqualTo(Map.of("a", 99));
        assertThat(RelativeStrength.ratings(scores())).isEmpty();
    }

    // 필요한 다섯 날만 채운다. 다른 날을 읽으면 값이 없어 실패한다.
    private static List<BigDecimal> closes() {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(253, null));
        closes.set(0, new BigDecimal("48"));
        closes.set(63, new BigDecimal("60"));
        closes.set(126, new BigDecimal("80"));
        closes.set(189, new BigDecimal("100"));
        closes.set(252, new BigDecimal("120"));
        return closes;
    }

    private static Map<String, BigDecimal> scores(String... keysAndScores) {
        Map<String, BigDecimal> scores = new HashMap<>();
        for (int i = 0; i < keysAndScores.length; i += 2) {
            scores.put(keysAndScores[i], new BigDecimal(keysAndScores[i + 1]));
        }
        return scores;
    }
}
