package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class NewHighTest {

    private static final int T = 252;

    @Test
    void 직전_최고가를_넘어야_신고가이고_같으면_신고가가_아니다() {
        assertThat(at(highs(100, 101), 90).broken()).isTrue();
        assertThat(at(highs(100, 100), 90).broken()).isFalse();
    }

    @Test
    void 남은_거리는_종가로_계산하고_종가가_최고가보다_높으면_0이다() {
        assertThat(at(highs(100, 105), 90).gapPct()).isEqualByComparingTo("10");
        assertThat(at(highs(100, 105), 102).gapPct()).isEqualByComparingTo("0");
    }

    @Test
    void 직전_253거래일째_고가는_보지_않는다() {
        List<BigDecimal> highs = highs(100, 101);
        highs.add(0, won(999));

        NewHigh result = NewHigh.at(highs, closes(T + 2, 90), T + 1).orElseThrow();

        assertThat(result.broken()).isTrue();
        assertThat(result.gapPct()).isEqualByComparingTo("10");
    }

    @Test
    void 앞에_252거래일이_있어야_판정한다() {
        List<BigDecimal> highs = highs(100, 101);
        List<BigDecimal> closes = closes(T + 1, 90);

        assertThat(NewHigh.at(highs, closes, T - 1)).isEmpty();
        assertThat(NewHigh.at(highs, closes, T)).isPresent();
    }

    @Test
    void 고가가_빈_날은_빼고_나머지의_최댓값으로_판정한다() {
        List<BigDecimal> highs = highs(100, 110);
        highs.set(0, won(120)); // 252거래일 전. 빈 날도 거래일로 세므로 범위에 든다
        Collections.fill(highs.subList(1, 11), null);

        NewHigh result = at(highs, 90);

        assertThat(result.broken()).isFalse();
        assertThat(result.gapPct()).isEqualByComparingTo("25");
    }

    @Test
    void 직전_252거래일의_고가가_모두_비면_판정하지_않는다() {
        List<BigDecimal> highs = highs(100, 101);
        Collections.fill(highs.subList(0, T), null);

        assertThat(NewHigh.at(highs, closes(T + 1, 90), T)).isEmpty();
    }

    @Test
    void 기준일_고가가_비면_신고가가_아니고_거리는_종가로_계산한다() {
        List<BigDecimal> highs = highs(100, 101);
        highs.set(T, null);

        NewHigh result = at(highs, 90);

        assertThat(result.broken()).isFalse();
        assertThat(result.gapPct()).isEqualByComparingTo("10");
    }

    @Test
    void 기준일_뒤의_값은_결과를_바꾸지_않는다() {
        List<BigDecimal> highs = highs(100, 101);
        List<BigDecimal> closes = closes(T + 1, 90);
        List<BigDecimal> futureHighs = new ArrayList<>(highs);
        List<BigDecimal> futureCloses = new ArrayList<>(closes);
        futureHighs.add(won(999));
        futureCloses.add(won(999));

        assertThat(NewHigh.at(futureHighs, futureCloses, T)).isEqualTo(NewHigh.at(highs, closes, T));
    }

    @Test
    void 나누어떨어지지_않는_거리도_반올림하지_않고_계산한다() {
        // (300 - 200) / 300 × 100, 유효숫자 16자리
        assertThat(at(highs(300, 300), 200).gapPct()).isEqualByComparingTo("33.33333333333333");
    }

    @Test
    void 상장_전을_null로_채운_목록은_252거래일_전이_상장_전이면_판정하지_않는다() {
        List<BigDecimal> highs = highs(100, 101);
        List<BigDecimal> closes = closes(T + 1, 90);
        highs.add(0, null);
        closes.add(0, null);

        assertThat(NewHigh.at(highs, closes, T)).isEmpty();
        assertThat(NewHigh.at(highs, closes, T + 1)).isPresent();
    }

    @Test
    void 전날_고가도_직전_최고가에_넣는다() {
        List<BigDecimal> highs = highs(100, 110);
        highs.set(T - 1, won(120));

        assertThat(at(highs, 90).broken()).isFalse();
    }

    private static NewHigh at(List<BigDecimal> highs, long close) {
        return NewHigh.at(highs, closes(T + 1, close), T).orElseThrow();
    }

    /** 직전 252거래일의 고가가 모두 previous이고 마지막이 기준일인 목록. */
    private static List<BigDecimal> highs(long previous, long today) {
        List<BigDecimal> highs = new ArrayList<>(Collections.nCopies(T, won(previous)));
        highs.add(won(today));
        return highs;
    }

    /** 기준일만 close이고 앞은 모두 50인 목록. */
    private static List<BigDecimal> closes(int size, long close) {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(size - 1, won(50)));
        closes.add(won(close));
        return closes;
    }

    private static BigDecimal won(long value) {
        return BigDecimal.valueOf(value);
    }
}
