package io.github.softcatch.marketleaders.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.AboveMa50;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Candle;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Change;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.GoldenCross;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Psychology;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Streak;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Volume;
import java.math.BigDecimal;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ScreenConditionTest {

    /** 모자라면 만족한 종목이 빠지고, 남으면 필요 없는 시세를 읽는다. */
    @ParameterizedTest
    @EnumSource(BarInterval.class)
    void 조건마다_계산에_필요한_봉_수만_그_봉_단위에서_읽는다(BarInterval interval) {
        Candle candle = new Candle(interval, 3, true, 1);
        // 가장 오래된 봉도 그 앞의 5봉 평균과 비교한다.
        Volume volume = new Volume(interval, 4, 5, BigDecimal.TWO, null, 1);
        // 가장 오래된 봉도 직전 봉과 비교한다.
        Change change = new Change(interval, 6, BigDecimal.ONE, 1);
        // 4봉 중 가장 오래된 봉부터 7봉을 거슬러 센다. 연속 상승은 그 직전 봉도 필요하다.
        Streak streak = new Streak(interval, 4, 7);
        // 12봉이 저마다 직전 봉보다 올랐는지 본다.
        Psychology psychology = new Psychology(interval, 4, 75, null);
        AboveMa50 above20 = new AboveMa50(interval, 3, 20);
        AboveMa50 above50 = new AboveMa50(interval, 1, 50);
        // 기준일의 50일선은 저장된 값으로 거른다.
        int ma50 = interval == BarInterval.DAY ? 0 : 50;

        assertBars(interval, 3, screen(candle, null, null, null, null, null, null, null));
        assertBars(interval, 9, screen(null, volume, null, null, null, null, null, null));
        assertBars(interval, 7, screen(null, null, change, null, null, null, null, null));
        assertBars(interval, 10, screen(null, null, null, streak, null, null, null, null));
        assertBars(interval, 11, screen(null, null, null, null, streak, null, null, null));
        assertBars(interval, 16, screen(null, null, null, null, null, psychology, null, null));
        assertBars(interval, 22, screen(null, null, null, null, null, null, above20, null));
        assertBars(interval, ma50, screen(null, null, null, null, null, null, above50, null));
        assertBars(interval, 11, screen(candle, volume, change, streak, streak, null, null, null));
    }

    /** 5번째 봉에서 넘었는지 보려면 그 직전 봉의 60봉 평균까지 필요하다. */
    @ParameterizedTest
    @EnumSource(BarInterval.class)
    void 골든크로스는_max번째_봉의_직전_봉까지_장기_평균을_계산할_봉_수를_읽는다(BarInterval interval) {
        assertBars(interval, 65, goldenCross(interval, null, 5));
        assertBars(interval, 65, goldenCross(interval, 3, 5));
    }

    /** 모자라면 250거래일 안에서 오래전에 발생한 종목이 빠진다. 250거래일은 최대 56주, 14달에 걸친다. */
    @Test
    void 골든크로스에_max가_없으면_최근_250거래일을_덮는_봉_수를_읽는다() {
        for (Integer min : new Integer[] {null, 10}) {
            assertBars(BarInterval.DAY, 310, goldenCross(BarInterval.DAY, min, null));
            assertThat(goldenCross(BarInterval.WEEK, min, null).barCount(BarInterval.WEEK)).isGreaterThanOrEqualTo(116);
            assertThat(goldenCross(BarInterval.MONTH, min, null).barCount(BarInterval.MONTH)).isGreaterThanOrEqualTo(74);
        }
    }

    @Test
    void 봉_단위가_다른_조건은_따로_센다() {
        ScreenCondition mixed = screen(new Candle(BarInterval.DAY, 20, true, 1),
                new Volume(BarInterval.WEEK, 5, 20, BigDecimal.TWO, null, 1), null, null,
                new Streak(BarInterval.DAY, 1, 5), null, new AboveMa50(BarInterval.MONTH, 1, 50), null);

        assertThat(Stream.of(BarInterval.values()).map(mixed::barCount)).containsExactly(20, 25, 50);
    }

    private static ScreenCondition goldenCross(BarInterval interval, Integer min, Integer max) {
        return screen(null, null, null, null, null, null, null, new GoldenCross(interval, 20, 60, min, max));
    }

    /** RS와 신고가까지는 봉을 읽지 않는다. */
    private static ScreenCondition screen(Candle candle, Volume volume, Change change, Streak bullishStreak,
            Streak risingStreak, Psychology psychology, AboveMa50 aboveMa50, GoldenCross goldenCross) {
        return new ScreenCondition(candle, volume, change, bullishStreak, risingStreak, psychology, aboveMa50,
                250, 5, 250, goldenCross);
    }

    private static void assertBars(BarInterval interval, int expected, ScreenCondition condition) {
        for (BarInterval each : BarInterval.values()) {
            assertThat(condition.barCount(each)).as("%s, %s", each, condition).isEqualTo(each == interval ? expected : 0);
        }
    }
}
