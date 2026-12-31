package io.github.softcatch.marketleaders.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Candle;
import io.github.softcatch.marketleaders.stock.domain.ScreenCondition.Change;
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
        Streak streak = new Streak(interval, 7);
        // 12봉이 저마다 직전 봉보다 올랐는지 본다.
        Psychology psychology = new Psychology(interval, 75, null);
        // 일봉의 50일선은 저장된 값으로 거른다.
        int ma50 = interval == BarInterval.DAY ? 0 : 50;

        assertBars(interval, 3, new ScreenCondition(candle, null, null, null, null, null, null, null));
        assertBars(interval, 9, new ScreenCondition(null, volume, null, null, null, null, null, null));
        assertBars(interval, 7, new ScreenCondition(null, null, change, null, null, null, null, null));
        assertBars(interval, 7, new ScreenCondition(null, null, null, streak, null, null, null, null));
        assertBars(interval, 8, new ScreenCondition(null, null, null, null, streak, null, null, null));
        assertBars(interval, 13, new ScreenCondition(null, null, null, null, null, psychology, null, null));
        assertBars(interval, ma50, new ScreenCondition(null, null, null, null, null, null, interval, null));
        assertBars(interval, 9, new ScreenCondition(candle, volume, change, streak, streak, null, null, null));
    }

    @Test
    void 봉_단위가_다른_조건은_따로_센다() {
        ScreenCondition mixed = new ScreenCondition(new Candle(BarInterval.DAY, 20, true, 1),
                new Volume(BarInterval.WEEK, 5, 20, BigDecimal.TWO, null, 1), null, null,
                new Streak(BarInterval.DAY, 5), null, BarInterval.MONTH, null);

        assertThat(Stream.of(BarInterval.values()).map(mixed::barCount)).containsExactly(20, 25, 50);
    }

    private static void assertBars(BarInterval interval, int expected, ScreenCondition condition) {
        for (BarInterval each : BarInterval.values()) {
            assertThat(condition.barCount(each)).as("%s, %s", each, condition).isEqualTo(each == interval ? expected : 0);
        }
    }
}
