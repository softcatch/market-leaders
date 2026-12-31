package io.github.softcatch.marketleaders.price.application;

import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import io.github.softcatch.marketleaders.price.domain.PriceBarStore;
import io.github.softcatch.marketleaders.price.domain.PriceBarStore.Difference;
import io.github.softcatch.marketleaders.price.domain.StockDay;
import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 끝난 주봉과 월봉을 저장한다. 부르는 쪽의 트랜잭션에 들어간다. */
@Service
public class SavePriceBars {

    private static final Logger log = LoggerFactory.getLogger(SavePriceBars.class);
    private static final List<CandleInterval> INTERVALS = List.of(CandleInterval.WEEK, CandleInterval.MONTH);

    private final PriceBarStore bars;

    SavePriceBars(PriceBarStore bars) {
        this.bars = bars;
    }

    /**
     * @param missing 다시 만들기 전에 빠져 있던 봉 수
     * @param stillMissing 다시 만든 뒤에도 빠져 있는 봉 수
     * @param extra 다시 만들기 전에 있던, 없어야 하는 봉 수
     * @param stillExtra 다시 만든 뒤에도 남은, 없어야 하는 봉 수
     */
    public record Repaired(long missing, long stillMissing, long extra, long stillExtra) {
    }

    /** date를 처리할 때 끝나 있는 직전 주와 직전 달을 저장한다. 저장된 봉이 하나도 없으면 과거 전체를 채운다. */
    public void saveFinished(LocalDate date) {
        if (bars.isEmpty()) {
            for (CandleInterval interval : INTERVALS) {
                log.info("{} 봉 전체 채우기: {}행", interval, bars.fill(interval, date));
            }
            return;
        }
        String[] spacs = bars.findSpacCodes();
        for (CandleInterval interval : INTERVALS) {
            LocalDate previous = interval == CandleInterval.WEEK ? date.minusWeeks(1) : date.minusMonths(1);
            bars.rebuildPeriod(interval, previous, date);
            bars.rebuildStocks(interval, spacs, date); // 합병일이 바뀌거나 취소되면 오래된 봉까지 달라진다.
        }
    }

    /** date의 시세를 다시 받은 뒤 부른다. */
    public void rebuildDay(LocalDate date, LocalDate asOf) {
        if (isFilled(asOf)) {
            INTERVALS.forEach(interval -> bars.rebuildPeriod(interval, date, asOf));
        }
    }

    /** 기준가 변경이 바뀐 뒤 부른다. */
    public void rebuildDays(List<StockDay> days, LocalDate asOf) {
        if (!days.isEmpty() && isFilled(asOf)) {
            INTERVALS.forEach(interval -> rebuild(interval, days, asOf));
        }
    }

    /** 빠진 봉과 없어야 하는 봉을 찾아 한 번만 다시 만든다. 전체 시세를 읽으므로 몇 초 걸린다. */
    public Repaired repair(LocalDate asOf) {
        long missing = 0;
        long stillMissing = 0;
        long extra = 0;
        long stillExtra = 0;
        for (CandleInterval interval : INTERVALS) {
            List<Difference> found = bars.findDifferences(interval, asOf);
            if (found.isEmpty()) {
                continue;
            }
            rebuild(interval, found.stream().map(bar -> new StockDay(bar.code(), bar.periodStart())).toList(), asOf);
            List<Difference> left = bars.findDifferences(interval, asOf);
            missing += found.stream().filter(Difference::missing).count();
            stillMissing += left.stream().filter(Difference::missing).count();
            extra += found.stream().filter(bar -> !bar.missing()).count();
            stillExtra += left.stream().filter(bar -> !bar.missing()).count();
        }
        return new Repaired(missing, stillMissing, extra, stillExtra);
    }

    /** 비어 있을 때 일부만 넣으면 다음 배치가 과거 전체를 채우지 않는다. */
    private boolean isFilled(LocalDate asOf) {
        return asOf != null && !bars.isEmpty();
    }

    private void rebuild(CandleInterval interval, List<StockDay> days, LocalDate asOf) {
        bars.rebuildDays(interval, days.stream().map(StockDay::code).toArray(String[]::new),
                days.stream().map(StockDay::date).toArray(LocalDate[]::new), asOf);
    }
}
