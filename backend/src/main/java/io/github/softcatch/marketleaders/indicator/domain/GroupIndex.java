package io.github.softcatch.marketleaders.indicator.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

/** 그룹 지수를 하루씩 잇고 RS 점수를 구한다. */
public final class GroupIndex {

    private static final int SCALE = 10;

    private GroupIndex() {
    }

    /** 한 종목의 하루. 등락률은 직전 종가가 아니라 기준가로 구한다. */
    public record Day(BigDecimal close, BigDecimal basePrice, long volume) {
    }

    /**
     * 하루를 이은 지수. 종목이 없거나 평균에 넣을 종목이 없으면 last 그대로다.
     *
     * @param last 마지막 지수. 아직 없으면 null
     * @param stockCount 그날 시세가 있는 종목 수
     * @param continued 그중 전 거래일에도 시세가 있던 종목. 상장 첫날과 합병 첫날인 종목은 넣지 않는다
     */
    public static BigDecimal next(BigDecimal last, int stockCount, List<Day> continued) {
        if (last == null) {
            return stockCount == 0 ? null : new BigDecimal("100");
        }
        List<Day> traded = continued.stream().filter(day -> day.volume() > 0).toList();
        if (traded.isEmpty()) {
            return last;
        }
        BigDecimal ratioSum = traded.stream()
                .map(day -> day.close().divide(day.basePrice(), MathContext.DECIMAL64))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return last.multiply(ratioSum).divide(BigDecimal.valueOf(traded.size()), SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 마지막 날의 RS 점수. 그날 시세가 있는 종목이 3개 미만이면 비어 있다.
     *
     * @param filled 거래일마다 하나씩인 지수. 종목이 없는 날은 그 전의 마지막 지수이고, 첫 지수보다 앞은 null이다
     * @param stockCount 마지막 날 시세가 있는 종목 수
     */
    public static Optional<BigDecimal> score(List<BigDecimal> filled, int stockCount) {
        return stockCount < 3 ? Optional.empty() : RelativeStrength.score(filled, filled.size() - 1);
    }
}
