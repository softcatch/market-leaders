package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;

class GroupRanksTest {

    @Test
    void 높은_점수가_1위이고_동점_다음_순위는_건너뛴다() {
        // 소수 자릿수만 다른 점수도 같은 점수다.
        assertThat(GroupRanks.of(Map.of(
                "a", new BigDecimal("0.1"), "b", new BigDecimal("0.2"), "c", new BigDecimal("0.20"),
                "d", new BigDecimal("0.3"))))
                .isEqualTo(Map.of("d", 1, "b", 2, "c", 2, "a", 4));
    }

    @Test
    void 순위_변화는_과거에서_현재를_빼고_한쪽에_없으면_비운다() {
        assertThat(GroupRanks.changes(
                Map.of("up", 5, "same", 3, "gone", 1),
                Map.of("up", 2, "same", 3, "new", 1)))
                .isEqualTo(Map.of("up", 3, "same", 0));
    }
}
