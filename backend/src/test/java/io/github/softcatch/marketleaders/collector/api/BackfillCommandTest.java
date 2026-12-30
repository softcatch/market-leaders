package io.github.softcatch.marketleaders.collector.api;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.softcatch.marketleaders.collector.application.BackfillIndicators;
import io.github.softcatch.marketleaders.indicator.application.IndicatorItem;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;

class BackfillCommandTest {

    private final BackfillIndicators backfill = mock(BackfillIndicators.class);
    private final BackfillCommand command = new BackfillCommand(backfill);

    @Test
    void 항목을_고르면_그_기간의_고른_항목만_다시_계산한다() throws Exception {
        command.run(new DefaultApplicationArguments("--from=2026-01-05", "--to=2026-01-09", "--items=RS,VOLUME_RATIO"));

        verify(backfill).recalculate(LocalDate.of(2026, 1, 5), LocalDate.of(2026, 1, 9),
                Set.of(IndicatorItem.RS, IndicatorItem.VOLUME_RATIO));
    }

    /** 항목을 잘못 적었을 때 모르는 항목만 빼고 실행하거나 전체를 다시 계산하면 안 된다. */
    @ParameterizedTest
    @ValueSource(strings = {"--from=2026-01-05", "--from=20260105 --to=2026-01-09", "--from=2026-01-09 --to=2026-01-05",
            "--from=2026-01-05 --to=2026-01-09 --items=RS,없는항목", "--from=2026-01-05 --to=2026-01-09 --items=",
            "--items=RS"})
    void 기간이나_항목이_틀리면_아무것도_하지_않고_거절한다(String args) {
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments(args.split(" "))))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(backfill);
    }
}
