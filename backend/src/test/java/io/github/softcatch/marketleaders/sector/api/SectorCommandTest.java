package io.github.softcatch.marketleaders.sector.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.softcatch.marketleaders.sector.application.RebuildSectors;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ByteArrayResource;

@ExtendWith(OutputCaptureExtension.class)
class SectorCommandTest {

    private static final String CSV = "종목코드,대분류,산업군\n000010,전기,반도체\n";

    private final RebuildSectors sectors = mock(RebuildSectors.class);
    private final SectorCommand command = new SectorCommand(sectors,
            new ByteArrayResource(CSV.getBytes(StandardCharsets.UTF_8)));

    @BeforeEach
    void 대조_결과를_둔다() {
        when(sectors.preview(CSV)).thenReturn(new RebuildSectors.Preview(
                List.of("0009X0"), List.of("000040"), 137, 1719, Duration.ofSeconds(83)));
    }

    @Test
    void 지정하지_않으면_대조_목록과_규모만_보여주고_계산하지_않는다(CapturedOutput output) throws Exception {
        command.run(new DefaultApplicationArguments());

        assertThat(output).contains("0009X0", "000040", "137", "1719", "83");
        verify(sectors, never()).run(any(), any());
    }

    @Test
    void 계산을_지정하면_5분_제한으로_계산하고_걸린_시간을_보여준다(CapturedOutput output) throws Exception {
        when(sectors.run(CSV, Duration.ofMinutes(5))).thenReturn(Duration.ofSeconds(97));

        command.run(new DefaultApplicationArguments("--calculate"));

        assertThat(output).contains("97");
    }
}
