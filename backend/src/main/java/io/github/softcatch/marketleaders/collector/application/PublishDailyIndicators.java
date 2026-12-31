package io.github.softcatch.marketleaders.collector.application;

import io.github.softcatch.marketleaders.collector.domain.BatchRunStore;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import io.github.softcatch.marketleaders.indicator.application.SaveDailyIndicators;
import io.github.softcatch.marketleaders.price.application.SavePriceBars;
import io.github.softcatch.marketleaders.quality.application.CheckDailyQuality;
import io.github.softcatch.marketleaders.sector.application.SaveDailySectors;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** 밀린 거래일을 오래된 순서로 계산하고 검사해 공개한다. 한 날짜가 실패하거나 보류되면 멈춘다. */
@Service
public class PublishDailyIndicators {

    private final BatchRunStore runs;
    private final MarketIndexStore indexes;
    private final SaveDailyIndicators indicators;
    private final CheckDailyQuality quality;
    private final SaveDailySectors sectors;
    private final SavePriceBars bars;

    PublishDailyIndicators(BatchRunStore runs, MarketIndexStore indexes, SaveDailyIndicators indicators,
            CheckDailyQuality quality, SaveDailySectors sectors, SavePriceBars bars) {
        this.runs = runs;
        this.indexes = indexes;
        this.indicators = indicators;
        this.quality = quality;
        this.sectors = sectors;
        this.bars = bars;
    }

    /**
     * @param published 이번에 공개한 날짜
     * @param held 이번에 보류됐거나 이미 보류되어 처리를 멈춘 날짜. 없으면 null
     */
    public record Result(List<LocalDate> published, LocalDate held) {
    }

    /** 저장하다 실패하면 예외를 던진다. 그 앞에 공개한 날짜는 그대로 남는다. */
    public Result run() {
        List<LocalDate> finished = new ArrayList<>();
        for (LocalDate date = nextDate(); date != null; date = nextDate()) {
            finish(date);
            finished.add(date);
        }
        LocalDate held = runs.findHeld();
        finished.remove(held);
        return new Result(finished, held);
    }

    /** 지표, 산업군 값, 끝난 주봉과 월봉, 검사 결과, 공개 여부를 한 트랜잭션으로 저장한다. */
    private void finish(LocalDate date) {
        indicators.run(date, () -> {
            // 날짜를 고른 뒤 잠금을 잡기 전에 다른 실행이 끝냈을 수 있다. 예외를 던지면 지표도 되돌려진다.
            if (!date.equals(nextDate())) {
                throw new CollectionAlreadyRunningException("다른 실행이 " + date + "를 먼저 처리해 저장하지 않는다");
            }
            // 방금 저장한 종목 지표를 DB에서 읽으므로 산업군은 저장뿐 아니라 계산도 이 트랜잭션 안에서 한다.
            sectors.run(date);
            bars.saveFinished(date);
            runs.finish(date, quality.run(date));
        });
    }

    /** 처리할 날짜. 밀린 날짜가 없거나 보류된 날짜가 있으면 null. */
    LocalDate nextDate() {
        if (runs.findHeld() != null) {
            return null;
        }
        LocalDate published = runs.findLatestPublished();
        LocalDate latest = indexes.findLatestDate();
        return published == null ? latest
                : indexes.findDates(published.plusDays(1), latest).stream().findFirst().orElse(null);
    }
}
