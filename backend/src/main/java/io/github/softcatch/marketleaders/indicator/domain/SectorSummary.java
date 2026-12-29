package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/** 산업군의 대표 종목, 신고가 비율, 거래량 배율 중앙값, 50일선 위 비율. 비율은 0~1이다. */
public record SectorSummary(
        Optional<String> topStockCode,
        Optional<BigDecimal> newHighRatio,
        Optional<BigDecimal> volumeRatio,
        Optional<BigDecimal> aboveMa50Ratio) {

    private static final int MA_DAYS = 50;

    // RS가 없으면 맨 뒤, RS와 시가총액이 같으면 종목코드가 앞선 종목이 가장 크다.
    private static final Comparator<Member> BY_LEADERSHIP = Comparator
            .comparing(Member::rs, Comparator.nullsFirst(Comparator.<Integer>naturalOrder()))
            .thenComparing(Member::marketCap)
            .thenComparing(Member::stockCode, Comparator.reverseOrder());

    /** 기준일에 시세가 있는 소속 종목. RS, 신고가 여부, 거래량 배율은 구하지 못했으면 null이다. */
    public record Member(String stockCode, Integer rs, BigDecimal marketCap, Boolean newHigh,
                         BigDecimal volumeRatio, List<BigDecimal> closes) {
    }

    /** {@code t}는 수정 종가(거래일 오름차순)에서 기준일의 위치다. */
    public static SectorSummary of(List<Member> members, int t) {
        return new SectorSummary(
                members.stream().max(BY_LEADERSHIP).map(Member::stockCode),
                ratio(members, member -> Boolean.TRUE.equals(member.newHigh())),
                median(members.stream().map(Member::volumeRatio).filter(Objects::nonNull).sorted().toList()),
                ratio(members, member -> aboveMa50(member.closes(), t).orElse(false)));
    }

    private static Optional<BigDecimal> ratio(List<Member> members, Predicate<Member> condition) {
        if (members.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(BigDecimal.valueOf(members.stream().filter(condition).count())
                .divide(BigDecimal.valueOf(members.size()), MathContext.DECIMAL64));
    }

    private static Optional<BigDecimal> median(List<BigDecimal> sorted) {
        if (sorted.isEmpty()) {
            return Optional.empty();
        }
        // 홀수면 두 위치가 같은 가운데 값이다.
        int size = sorted.size();
        return Optional.of(sorted.get((size - 1) / 2).add(sorted.get(size / 2))
                .divide(BigDecimal.TWO, MathContext.DECIMAL64));
    }

    /** 종가가 50일선보다 위인지. 최근 50거래일에 종가가 없는 날이 있으면 비어 있다. */
    static Optional<Boolean> aboveMa50(List<BigDecimal> closes, int t) {
        if (t < MA_DAYS - 1) {
            return Optional.empty();
        }
        List<BigDecimal> recent = closes.subList(t - MA_DAYS + 1, t + 1);
        if (recent.stream().anyMatch(Objects::isNull)) {
            return Optional.empty();
        }
        // 종가 > 합계 / 50을 나누지 않고 비교해 반올림 오차를 없앤다.
        BigDecimal sum = recent.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return Optional.of(closes.get(t).multiply(BigDecimal.valueOf(MA_DAYS)).compareTo(sum) > 0);
    }
}
