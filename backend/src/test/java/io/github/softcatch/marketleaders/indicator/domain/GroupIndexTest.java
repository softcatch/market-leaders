package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.indicator.domain.GroupIndex.Day;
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
        assertValues(traded(List.of(closes("100 110"), closes("1000 900"), closes("10 13"))), "100 110");
    }

    @Test
    void 전날이나_그날_종가가_없는_종목은_그날_평균에서_뺀다() {
        GroupIndex index = traded(List.of(
                closes("100 110 121"),
                closes("- 100 130"),
                closes("100 - 500")));

        // 둘째 날은 첫 종목만 10%, 셋째 날은 (10% + 30%) / 2 = 20%
        assertValues(index, "100 110 132");
        assertThat(index.stockCounts()).containsExactly(2, 2, 3);
    }

    @Test
    void 거래량이_0인_종목은_평균에서_빼고_종목_수에는_넣는다() {
        // (10% + 30%) / 2 = 20%. 0%로 넣으면 13.3%다.
        GroupIndex index = GroupIndex.of(List.of(
                days(closes("100 110")), days(closes("100 130")), halted(days(closes("100 100")), 1)));

        assertValues(index, "100 120");
        assertThat(index.stockCounts()).containsExactly(3, 3);
    }

    @Test
    void 종목이_없는_날은_비우고_다시_생기면_마지막_지수에_잇는다() {
        // 넷째 날은 평균에 넣을 종목이 하나도 없어(모두 상장 첫날과 같다) 마지막 지수 그대로다.
        GroupIndex index = traded(List.of(closes("100 110 - 50 55")));

        assertValues(index, "100 110 - 110 121");
        assertThat(index.stockCounts()).containsExactly(1, 1, 0, 1, 1);
    }

    @Test
    void 지수는_소수_10자리로_반올림하고_다음_날은_반올림한_값에_잇는다() {
        // 133.3333333333 × 3. 반올림하지 않고 이으면 400이다.
        assertValues(traded(List.of(closes("3 4 12"))), "100 133.3333333333 399.9999999999");
    }

    @Test
    void 첫_종목이_상장하기_전은_비어_있고_상장_뒤_253거래일부터_점수가_있다() {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(10, null));
        closes.addAll(Collections.nCopies(253, new BigDecimal("50")));
        GroupIndex index = traded(Collections.nCopies(3, closes));

        assertThat(index.values().subList(0, 10)).containsOnlyNulls();
        assertThat(index.values().get(10)).isEqualByComparingTo("100");
        assertThat(index.score(261)).isEmpty();
        assertThat(index.score(262)).isPresent();
    }

    @Test
    void 기준일에_시세가_있는_종목이_3개_이상이어야_점수가_있다() {
        // 252번째 날 두 종목이 10% 오르고 한 종목은 거래정지다. 253번째 날 한 종목이 상장폐지된다.
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(252, new BigDecimal("100")));
        closes.addAll(closes("110 110"));
        List<BigDecimal> delisted = new ArrayList<>(closes);
        delisted.set(253, null);
        GroupIndex index = GroupIndex.of(List.of(days(closes), days(delisted),
                halted(days(Collections.nCopies(254, new BigDecimal("100"))), 252)));

        assertThat(index.score(252).orElseThrow()).isEqualByComparingTo("0.1");
        assertThat(index.score(253)).isEmpty();
    }

    @Test
    void 기준일_뒤의_값은_결과에_영향이_없다() {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(252, new BigDecimal("100")));
        closes.add(new BigDecimal("110"));
        List<BigDecimal> changed = new ArrayList<>(closes);
        changed.addAll(closes("999 - 1"));

        GroupIndex before = traded(Collections.nCopies(3, closes));
        GroupIndex after = traded(Collections.nCopies(3, changed));

        assertThat(after.values().subList(0, 253)).isEqualTo(before.values());
        assertThat(after.score(252)).isPresent().isEqualTo(before.score(252));
    }

    // 모든 종목이 날마다 거래된 그룹
    private static GroupIndex traded(List<List<BigDecimal>> closes) {
        return GroupIndex.of(closes.stream().map(GroupIndexTest::days).toList());
    }

    /** 날마다 거래된 종목. 기준가는 마지막으로 있던 종가이고, 첫날의 기준가 1은 쓰면 안 되는 값이다. */
    static List<Day> days(List<BigDecimal> closes) {
        List<Day> days = new ArrayList<>();
        BigDecimal basePrice = BigDecimal.ONE;
        for (BigDecimal close : closes) {
            days.add(close == null ? null : new Day(close, basePrice, 1));
            basePrice = close == null ? basePrice : close;
        }
        return days;
    }

    /** t번째 날의 거래량이 0인 종목 */
    private static List<Day> halted(List<Day> days, int t) {
        days.set(t, new Day(days.get(t).close(), days.get(t).basePrice(), 0));
        return days;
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
