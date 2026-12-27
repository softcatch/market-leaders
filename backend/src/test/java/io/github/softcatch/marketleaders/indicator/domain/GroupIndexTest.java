package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Test;

class GroupIndexTest {

    @Test
    void 첫날은_100이고_다음_날부터_수익률의_단순_평균으로_잇는다() {
        // (10% - 10% + 30%) / 3 = 10%. 가격이 달라도 가중하지 않는다.
        assertValues(GroupIndex.of(List.of(closes("100 110"), closes("1000 900"), closes("10 13"))), "100 110");
    }

    @Test
    void 전날이나_그날_종가가_없는_종목은_그날_평균에서_뺀다() {
        GroupIndex index = GroupIndex.of(List.of(
                closes("100 110 121"),
                closes("- 100 130"),
                closes("100 - 500")));

        // 둘째 날은 첫 종목만 10%, 셋째 날은 (10% + 30%) / 2 = 20%
        assertValues(index, "100 110 132");
        assertThat(index.stockCounts()).containsExactly(2, 2, 3);
    }

    @Test
    void 거래정지_종목은_0퍼센트로_넣는다() {
        assertValues(GroupIndex.of(List.of(closes("100 110"), closes("100 100"))), "100 105");
    }

    @Test
    void 계산할_종목이_없는_날은_지수를_그대로_둔다() {
        // 셋째 날은 그날 종가가 없고, 넷째 날은 전날 종가가 없다.
        assertValues(GroupIndex.of(List.of(closes("100 110 - 50 55"))), "100 110 110 110 121");
    }

    @Test
    void 나누어떨어지지_않는_수익률도_표시용으로_반올림하지_않는다() {
        // 100 × 4/3을 유효숫자 16자리까지
        assertValues(GroupIndex.of(List.of(closes("3 4"))), "100 133.3333333333333");
    }

    @Test
    void 여러_날을_이어도_유효숫자가_16자리를_넘지_않는다() {
        assertThat(GroupIndex.of(List.of(closes("3 4 3 4 3 4 3 4"))).values())
                .hasSize(8)
                .allSatisfy(value -> assertThat(value.precision()).isLessThanOrEqualTo(16));
    }

    @Test
    void 첫_종목이_상장하기_전은_비어_있고_상장_뒤_253거래일부터_점수가_있다() {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(10, null));
        closes.addAll(Collections.nCopies(253, new BigDecimal("50")));
        GroupIndex index = GroupIndex.of(Collections.nCopies(3, closes));

        assertThat(index.values().subList(0, 10)).containsOnlyNulls();
        assertThat(index.values().get(10)).isEqualByComparingTo("100");
        assertThat(index.score(261)).isEmpty();
        assertThat(index.score(262)).isPresent();
    }

    @Test
    void 기준일에_시세가_있는_종목이_3개_이상이어야_점수가_있다() {
        // 252번째 날 10% 오르고, 253번째 날 한 종목이 상장폐지된다.
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(252, new BigDecimal("100")));
        closes.addAll(closes("110 110"));
        List<BigDecimal> delisted = new ArrayList<>(closes);
        delisted.set(253, null);
        GroupIndex index = GroupIndex.of(List.of(closes, closes, delisted));

        assertThat(index.score(252).orElseThrow()).isEqualByComparingTo("0.1");
        assertThat(index.score(253)).isEmpty();
    }

    @Test
    void 기준일_뒤의_값은_결과에_영향이_없다() {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(252, new BigDecimal("100")));
        closes.add(new BigDecimal("110"));
        List<BigDecimal> changed = new ArrayList<>(closes);
        changed.addAll(closes("999 - 1"));

        GroupIndex before = GroupIndex.of(Collections.nCopies(3, closes));
        GroupIndex after = GroupIndex.of(Collections.nCopies(3, changed));

        assertThat(after.values().subList(0, 253)).isEqualTo(before.values());
        assertThat(after.score(252)).isPresent().isEqualTo(before.score(252));
    }

    private static void assertValues(GroupIndex index, String expected) {
        assertThat(index.values())
                .usingElementComparator(Comparator.nullsFirst(Comparator.<BigDecimal>naturalOrder()))
                .containsExactlyElementsOf(closes(expected));
    }

    // 날짜순 종가. "-"는 값이 없는 날이다.
    private static List<BigDecimal> closes(String closes) {
        return Arrays.stream(closes.split(" "))
                .map(close -> close.equals("-") ? null : new BigDecimal(close))
                .toList();
    }
}
