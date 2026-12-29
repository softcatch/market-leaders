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
import org.junit.jupiter.params.provider.CsvSource;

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

    @Test
    void 종목이_3개_미만이거나_253거래일이_안_된_그룹은_다른_그룹의_RS와_순위를_바꾸지_않는다() {
        Map<String, GroupIndex> groups = new HashMap<>(Map.of(
                "a", group(3, closes("100", "120")),
                "b", group(3, closes("100", "110")),
                "c", group(3, closes("100", "100"))));
        Map<String, Integer> ratings = Map.of("a", 99, "b", 50, "c", 1);
        Map<String, Integer> ranks = Map.of("a", 1, "b", 2, "c", 3);
        assertThat(RelativeStrength.ratings(scores(groups, 252))).isEqualTo(ratings);
        assertThat(GroupRanks.of(scores(groups, 252))).isEqualTo(ranks);

        List<BigDecimal> listedLate = closes("100", "130");
        listedLate.set(0, null);
        groups.put("두 종목", group(2, closes("100", "115")));
        groups.put("252거래일", group(3, listedLate));

        assertThat(RelativeStrength.ratings(scores(groups, 252))).isEqualTo(ratings);
        assertThat(GroupRanks.of(scores(groups, 252))).isEqualTo(ranks);
    }

    @ParameterizedTest
    @CsvSource({"5, 3", "21, 2", "63, 1", "126, -1"})
    void 과거_순위는_그_날짜의_값과_종목_수로_구한다(int daysAgo, int change) {
        // x는 날마다 내려 늘 꼴찌이고, 경쟁 그룹은 가격이 그대로다.
        // 경쟁 그룹 수가 기준일 1개, 5일 전 4개, 21일 전 3개, 63일 전 2개, 126일 전 0개라 x는 2, 5, 4, 3, 1위다.
        // 기준일의 r1은 126거래일 전 지수가 비어 있어도 그 전의 마지막 지수로 점수를 구한다.
        int t = 378;
        List<BigDecimal> falling = new ArrayList<>();
        for (int i = 0; i <= t; i++) {
            falling.add(new BigDecimal(1000 - i));
        }
        Map<String, GroupIndex> groups = Map.of(
                "x", group(3, falling),
                "r1", group(3, flatExcept(t - 126)),
                "r2", group(3, flatExcept(t - 126, t)),
                "r3", group(3, flatExcept(t - 126, t - 63, t)),
                "r4", group(3, flatExcept(t - 126, t - 63, t - 21, t)));

        assertThat(GroupRanks.changes(
                GroupRanks.of(scores(groups, t - daysAgo)),
                GroupRanks.of(scores(groups, t))))
                .containsEntry("x", change);
    }

    // 점수가 있는 그룹만 모은다.
    private static Map<String, BigDecimal> scores(Map<String, GroupIndex> groups, int t) {
        Map<String, BigDecimal> scores = new HashMap<>();
        groups.forEach((name, index) -> index.score(t).ifPresent(score -> scores.put(name, score)));
        return scores;
    }

    private static GroupIndex group(int stocks, List<BigDecimal> closes) {
        return GroupIndex.of(Collections.nCopies(stocks, GroupIndexTest.days(closes)));
    }

    // 252일 동안 그대로이다가 마지막 날만 바뀌는 253일 치 종가
    private static List<BigDecimal> closes(String price, String last) {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(252, new BigDecimal(price)));
        closes.add(new BigDecimal(last));
        return closes;
    }

    private static List<BigDecimal> flatExcept(int... missingDays) {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(379, new BigDecimal("100")));
        for (int day : missingDays) {
            closes.set(day, null);
        }
        return closes;
    }
}
