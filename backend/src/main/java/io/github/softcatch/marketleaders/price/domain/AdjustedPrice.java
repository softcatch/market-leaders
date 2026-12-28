package io.github.softcatch.marketleaders.price.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 한 종목의 하루 수정주가와 수정 거래량. 거래정지일의 시가, 고가, 저가는 null이다. */
public record AdjustedPrice(LocalDate tradeDate, BigDecimal openPrice, BigDecimal highPrice, BigDecimal lowPrice,
        BigDecimal closePrice, BigDecimal volume) {

    /**
     * 시세마다 그날보다 뒤인 기준가 변경을 모두 반영한다.
     *
     * @param prices 한 종목의 시세. 날짜 오름차순
     * @param adjustments 같은 종목의 기준가 변경. 날짜 내림차순
     * @return 날짜 오름차순
     */
    public static List<AdjustedPrice> adjust(List<DailyPrice> prices, List<PriceAdjustment> adjustments) {
        List<AdjustedPrice> adjusted = new ArrayList<>(prices.size());
        BigDecimal base = BigDecimal.ONE;
        BigDecimal prev = BigDecimal.ONE;
        int next = 0;
        for (DailyPrice price : prices.reversed()) {
            while (next < adjustments.size() && adjustments.get(next).tradeDate().isAfter(price.tradeDate())) {
                base = base.multiply(adjustments.get(next).basePrice());
                prev = prev.multiply(adjustments.get(next).prevClose());
                next++;
            }
            adjusted.add(new AdjustedPrice(price.tradeDate(), scale(price.openPrice(), base, prev),
                    scale(price.highPrice(), base, prev), scale(price.lowPrice(), base, prev),
                    scale(price.closePrice(), base, prev), scale(BigDecimal.valueOf(price.volume()), prev, base)));
        }
        return adjusted.reversed();
    }

    /** 오차가 쌓이지 않게 곱셈을 모두 한 뒤 한 번만 나눈다. */
    private static BigDecimal scale(BigDecimal value, BigDecimal numerator, BigDecimal denominator) {
        return value == null ? null : value.multiply(numerator).divide(denominator, 6, RoundingMode.HALF_UP);
    }
}
