package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class VolumeRatioTest {

    private static final int T = 20;

    @Test
    void 기준일_거래량을_직전_20거래일_평균으로_나눈다() {
        assertThat(VolumeRatio.at(volumes(100, 250), T).orElseThrow()).isEqualByComparingTo("2.5");
    }

    @Test
    void 거래량_0인_날도_평균에_넣는다() {
        List<BigDecimal> volumes = volumes(100, 100);
        Collections.fill(volumes.subList(0, 10), BigDecimal.ZERO);

        assertThat(VolumeRatio.at(volumes, T).orElseThrow()).isEqualByComparingTo("2");
    }

    @Test
    void 평균이_0이면_계산하지_않는다() {
        assertThat(VolumeRatio.at(volumes(0, 100), T)).isEmpty();
    }

    @Test
    void 앞에_20거래일이_있어야_계산한다() {
        List<BigDecimal> volumes = volumes(100, 250);

        assertThat(VolumeRatio.at(volumes, T - 1)).isEmpty();
        assertThat(VolumeRatio.at(volumes, T)).isPresent();
    }

    @Test
    void 기준일_뒤의_값은_결과를_바꾸지_않는다() {
        List<BigDecimal> volumes = volumes(100, 250);
        List<BigDecimal> withFuture = new ArrayList<>(volumes);
        withFuture.add(BigDecimal.valueOf(99_999));

        assertThat(VolumeRatio.at(withFuture, T)).isEqualTo(VolumeRatio.at(volumes, T));
    }

    /** 직전 20거래일의 거래량이 모두 previous이고 마지막이 기준일인 목록. */
    private static List<BigDecimal> volumes(long previous, long today) {
        List<BigDecimal> volumes = new ArrayList<>(Collections.nCopies(T, BigDecimal.valueOf(previous)));
        volumes.add(BigDecimal.valueOf(today));
        return volumes;
    }
}
