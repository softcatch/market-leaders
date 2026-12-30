package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.indicator.domain.GroupIndex.Day;
import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 지수를 잇는 나머지 규칙과 점수의 조건은 RebuildSectorsTest가 확인한다. */
class GroupIndexTest {

    @Test
    void 지수는_소수_10자리로_반올림하고_다음_날은_반올림한_값에_잇는다() {
        // 133.3333333333 × 3. 반올림하지 않고 이으면 400이다.
        BigDecimal second = GroupIndex.next(new BigDecimal("100"), 1, List.of(day("4", "3")));
        assertThat(second).isEqualByComparingTo("133.3333333333");
        assertThat(GroupIndex.next(second, 1, List.of(day("12", "4")))).isEqualByComparingTo("399.9999999999");
    }

    private static Day day(String close, String basePrice) {
        return new Day(new BigDecimal(close), new BigDecimal(basePrice), 1);
    }
}
