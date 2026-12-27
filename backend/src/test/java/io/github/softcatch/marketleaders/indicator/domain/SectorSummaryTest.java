package io.github.softcatch.marketleaders.indicator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.indicator.domain.SectorSummary.Member;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SectorSummaryTest {

    private static final int T = 49;

    @Test
    void RS가_가장_높은_종목이_대표다() {
        assertTop("000020", ranked("000010", 80, 100), ranked("000020", 90, 100), ranked("000030", null, 100));
    }

    @Test
    void RS가_같으면_시가총액이_큰_종목이_대표다() {
        assertTop("000020", ranked("000010", 90, 100), ranked("000020", 90, 200));
    }

    @Test
    void RS가_없는_종목은_시가총액이_커도_뒤에_선다() {
        assertTop("000020", ranked("000010", null, 999), ranked("000020", 1, 100));
    }

    @Test
    void 모두_RS가_없으면_시가총액이_가장_큰_종목이_대표다() {
        assertTop("000020", ranked("000010", null, 100), ranked("000020", null, 300), ranked("000030", null, 200));
    }

    @Test
    void RS와_시가총액이_모두_같으면_입력_순서와_관계없이_종목코드가_앞선_종목이_대표다() {
        Member first = ranked("000010", 90, 100);
        Member second = ranked("000020", 90, 100);

        assertTop("000010", first, second);
        assertTop("000010", second, first);
    }

    @Test
    void 신고가를_판정하지_못한_종목도_신고가_비율의_분모에_넣는다() {
        assertThat(newHighRatio(true, false, false, null)).isEqualByComparingTo("0.25");
    }

    @Test
    void 거래량_배율은_중앙값이고_짝수면_가운데_둘의_평균이다() {
        assertThat(volumeRatio("10", "1", "3")).isEqualByComparingTo("3");
        assertThat(volumeRatio("10", "2", "1", "4")).isEqualByComparingTo("3");
    }

    @Test
    void 거래량_배율이_없는_종목은_중앙값에서_뺀다() {
        assertThat(volumeRatio("10", null, "1", "3")).isEqualByComparingTo("3");
    }

    @Test
    void 거래량_배율이_모두_없으면_그_값만_비어_있다() {
        SectorSummary summary = SectorSummary.of(List.of(withVolumeRatio(null), withVolumeRatio(null)), T);

        assertThat(summary.volumeRatio()).isEmpty();
        assertThat(summary.topStockCode()).isPresent();
        assertThat(summary.newHighRatio()).isPresent();
        assertThat(summary.aboveMa50Ratio()).isPresent();
    }

    @Test
    void 종가가_50일_평균보다_커야_위로_세고_같으면_세지_않는다() {
        // 평균은 (49 × 100 + 101) / 50 = 100.02와 100
        assertThat(aboveMa50Ratio(T, closes(49, 101))).isEqualByComparingTo("1");
        assertThat(aboveMa50Ratio(T, closes(49, 100))).isEqualByComparingTo("0");
    }

    @Test
    void 직전_50거래일보다_앞선_종가는_평균에_넣지_않는다() {
        List<BigDecimal> closes = closes(49, 101);
        closes.addFirst(new BigDecimal("99999"));

        assertThat(aboveMa50Ratio(T + 1, closes)).isEqualByComparingTo("1");
    }

    @Test
    void 거래일이_49일이면_위로_세지_않는다() {
        assertThat(aboveMa50Ratio(48, closes(48, 101))).isEqualByComparingTo("0");
    }

    @Test
    void 최근_50거래일_안에_빈_값이_있는_종목은_위로_세지_않고_분모에는_넣는다() {
        // 앞이 비면 상장한 지 49일인 종목이다.
        List<BigDecimal> listedLate = closes(49, 101);
        listedLate.set(0, null);
        List<BigDecimal> gap = closes(49, 101);
        gap.set(20, null);

        assertThat(aboveMa50Ratio(T, closes(49, 101), listedLate)).isEqualByComparingTo("0.5");
        assertThat(aboveMa50Ratio(T, closes(49, 101), gap)).isEqualByComparingTo("0.5");
    }

    @Test
    void 비율과_거래량_배율_중앙값을_반올림하지_않는다() {
        // 1 / 3, 유효숫자 16자리
        assertThat(newHighRatio(true, false, false)).isEqualByComparingTo("0.3333333333333333");
        assertThat(aboveMa50Ratio(T, closes(49, 101), closes(49, 100), closes(49, 100)))
                .isEqualByComparingTo("0.3333333333333333");
        // (1.23456 + 1.23457) / 2
        assertThat(volumeRatio("1.23456", "1.23457")).isEqualByComparingTo("1.234565");
    }

    @Test
    void 소속_종목이_없으면_모두_비어_있다() {
        SectorSummary summary = SectorSummary.of(List.of(), T);

        assertThat(summary.topStockCode()).isEmpty();
        assertThat(summary.newHighRatio()).isEmpty();
        assertThat(summary.volumeRatio()).isEmpty();
        assertThat(summary.aboveMa50Ratio()).isEmpty();
    }

    @Test
    void 기준일_뒤의_값은_결과를_바꾸지_않는다() {
        SectorSummary before = summaryWithFuture();

        assertThat(before.aboveMa50Ratio().orElseThrow()).isEqualByComparingTo("0.5");
        assertThat(summaryWithFuture("99999", "99999")).isEqualTo(before);
        assertThat(summaryWithFuture("1", "1")).isEqualTo(before);
    }

    /** 50일선 위인 종목과 평균과 같은 종목의 기준일 뒤에 future를 붙인다. */
    private static SectorSummary summaryWithFuture(String... future) {
        List<BigDecimal> above = closes(49, 101);
        List<BigDecimal> flat = closes(49, 100);
        for (String close : future) {
            above.add(new BigDecimal(close));
            flat.add(new BigDecimal(close));
        }
        return SectorSummary.of(List.of(
                new Member("000010", 90, BigDecimal.valueOf(100), true, BigDecimal.ONE, above),
                new Member("000020", 80, BigDecimal.valueOf(200), false, BigDecimal.TWO, flat)), T);
    }

    private static void assertTop(String code, Member... members) {
        assertThat(SectorSummary.of(List.of(members), T).topStockCode()).contains(code);
    }

    private static BigDecimal newHighRatio(Boolean... newHighs) {
        List<Member> members = Stream.of(newHighs)
                .map(newHigh -> new Member("000010", 50, BigDecimal.TEN, newHigh, BigDecimal.ONE, closes(49, 100)))
                .toList();
        return SectorSummary.of(members, T).newHighRatio().orElseThrow();
    }

    private static BigDecimal volumeRatio(String... ratios) {
        List<Member> members = Stream.of(ratios).map(SectorSummaryTest::withVolumeRatio).toList();
        return SectorSummary.of(members, T).volumeRatio().orElseThrow();
    }

    @SafeVarargs
    private static BigDecimal aboveMa50Ratio(int t, List<BigDecimal>... closes) {
        List<Member> members = Stream.of(closes)
                .map(stock -> new Member("000010", 50, BigDecimal.TEN, false, BigDecimal.ONE, stock))
                .toList();
        return SectorSummary.of(members, t).aboveMa50Ratio().orElseThrow();
    }

    private static Member ranked(String code, Integer rs, long marketCap) {
        return new Member(code, rs, BigDecimal.valueOf(marketCap), false, BigDecimal.ONE, closes(49, 100));
    }

    private static Member withVolumeRatio(String ratio) {
        return new Member("000010", 50, BigDecimal.TEN, false,
                ratio == null ? null : new BigDecimal(ratio), closes(49, 100));
    }

    /** 앞의 days일은 모두 100이고 마지막이 today인 수정 종가. */
    private static List<BigDecimal> closes(int days, long today) {
        List<BigDecimal> closes = new ArrayList<>(Collections.nCopies(days, BigDecimal.valueOf(100)));
        closes.add(BigDecimal.valueOf(today));
        return closes;
    }
}
