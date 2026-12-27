package io.github.softcatch.marketleaders.collector.api;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;

class CollectCommandTest {

    private final CollectMarketData collect = mock(CollectMarketData.class);
    private final CollectCommand command = new CollectCommand(collect);

    @Test
    void 시작일과_종료일을_읽어_수집한다() throws Exception {
        command.run(new DefaultApplicationArguments("--from=2026-01-05", "--to=2026-01-09"));

        verify(collect).run(LocalDate.of(2026, 1, 5), LocalDate.of(2026, 1, 9));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "--from=2026-01-05", "--to=2026-01-09", "--from --to=2026-01-09",
            "--from= --to=2026-01-09", "--from=20260105 --to=2026-01-09", "--from=2026-01-05 --to=2026-02-30"})
    void 날짜가_없거나_형식이_틀리면_수집하지_않고_거절한다(String args) {
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments(args.split(" "))))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(collect);
    }
}
