package io.github.softcatch.marketleaders.collector.application;

import static java.util.stream.Collectors.toSet;

import io.github.softcatch.marketleaders.collector.domain.BatchRun;
import io.github.softcatch.marketleaders.collector.domain.BatchRunStore;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLog;
import io.github.softcatch.marketleaders.collector.domain.Dataset;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import io.github.softcatch.marketleaders.collector.domain.QualityCheck;
import io.github.softcatch.marketleaders.indicator.application.IndicatorItem;
import io.github.softcatch.marketleaders.indicator.application.SaveDailyIndicators;
import io.github.softcatch.marketleaders.notification.application.NotifyOperator;
import io.github.softcatch.marketleaders.quality.application.CheckDailyQuality;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 매일 배치가 처음 공개한 날짜보다 앞선 날짜를 같은 계산과 검사로 채우고, 이미 채운 날짜를 다시 계산한다.
 * 잠금은 날짜마다 잡고 놓아 매일 배치가 사이에 끼어들 수 있다.
 */
@Service
public class BackfillIndicators {

    private static final Logger log = LoggerFactory.getLogger(BackfillIndicators.class);

    private final BatchRunStore runs;
    private final MarketIndexStore indexes;
    private final CollectionLog completed;
    private final SaveDailyIndicators indicators;
    private final CheckDailyQuality quality;
    private final NotifyOperator operator;

    BackfillIndicators(BatchRunStore runs, MarketIndexStore indexes, CollectionLog completed,
            SaveDailyIndicators indicators, CheckDailyQuality quality, NotifyOperator operator) {
        this.runs = runs;
        this.indexes = indexes;
        this.completed = completed;
        this.indicators = indicators;
        this.quality = quality;
        this.operator = operator;
    }

    /**
     * @param published 이번에 공개한 날짜
     * @param held 이번에 보류되어 멈춘 날짜. 없으면 null
     * @param perDate 하루치 평균 시간. 계산한 날짜가 없으면 0
     * @param estimatedTotal 채운 날짜까지 포함해 전체 범위를 처음부터 채울 때의 예상 시간
     */
    public record Result(List<LocalDate> published, LocalDate held, Duration perDate, Duration estimatedTotal) {
    }

    /** from과 to를 모두 포함해, 아직 처리하지 않은 날짜를 오래된 순서로 채운다. 실패하면 예외를 던지고 앞선 날짜는 남는다. */
    public Result run(LocalDate from, LocalDate to) {
        List<LocalDate> all = fillableDates();
        Set<LocalDate> done = runs.findAll().stream().map(BatchRun::tradeDate).collect(toSet());
        List<LocalDate> targets = within(all, from, to).stream().filter(date -> !done.contains(date)).toList();
        List<LocalDate> published = new ArrayList<>();
        LocalDate held = null;
        OffsetDateTime checked = null;
        long start = System.nanoTime();
        for (LocalDate date : targets) {
            checked = verifyCollected(targets.getLast(), checked);
            OffsetDateTime quotesAt = checked;
            indicators.run(date, () -> {
                verifyUnchanged(quotesAt);
                runs.finish(date, quality.run(date));
            });
            List<QualityCheck> failed = failedChecks(date);
            log.info("지난 날짜 채우기 {} {} ({}/{}일), 지금까지 {}초", date, failed.isEmpty() ? "공개" : "보류",
                    published.size() + 1, targets.size(), Duration.ofNanos(System.nanoTime() - start).toSeconds());
            if (!failed.isEmpty()) {
                held = date;
                operator.send("[지난 날짜 채우기] 보류: " + date + ", " + RunDailyBatch.counts(failed)
                        + ". 여기서 멈췄습니다. 다시 실행하면 이 날짜를 건너뛰고 이어서 합니다. 매일 배치는 계속합니다.");
                break;
            }
            published.add(date);
        }
        int count = published.size() + (held == null ? 0 : 1);
        Duration perDate = count == 0 ? Duration.ZERO : Duration.ofNanos(System.nanoTime() - start).dividedBy(count);
        Result result = new Result(published, held, perDate, perDate.multipliedBy(all.size()));
        log.info("지난 날짜 채우기 끝: 공개 {}일, 보류 {}, 하루치 {}ms, 전체 {}일 예상 {}분", published.size(),
                held == null ? "없음" : held, perDate.toMillis(), all.size(), result.estimatedTotal().toMinutes());
        return result;
    }

    /**
     * 이미 처리한 날짜만 다시 계산하고 검사한다. 공개 여부는 바꾸지 않는다. 공개한 날짜가 검사에 걸리면 이전 결과로 되돌리고 예외를 던진다.
     *
     * @param items 일부만 고르면 그 열만 바꾼다. 나머지 열은 옛 값이므로 {@link #findOutdated}에 계속 남는다
     */
    public void recalculate(LocalDate from, LocalDate to, Set<IndicatorItem> items) {
        List<BatchRun> targets = runs.findAll().stream()
                .filter(run -> !run.tradeDate().isBefore(from) && !run.tradeDate().isAfter(to)).toList();
        OffsetDateTime checked = null;
        long start = System.nanoTime();
        for (int i = 0; i < targets.size(); i++) {
            LocalDate date = targets.get(i).tradeDate();
            checked = verifyCollected(targets.getLast().tradeDate(), checked);
            OffsetDateTime quotesAt = checked;
            indicators.run(date, items, () -> {
                verifyUnchanged(quotesAt);
                recheck(date);
                if (items.size() == IndicatorItem.values().length) {
                    runs.updateFinishedAt(date);
                }
            });
            log.info("다시 계산 {} ({}/{}일), 지금까지 {}초", date, i + 1, targets.size(),
                    Duration.ofNanos(System.nanoTime() - start).toSeconds());
        }
        log.info("다시 계산 끝: {}일, 항목 {}. 아직 채우지 않은 날짜는 계산하지 않는다", targets.size(), items);
    }

    /** 계산한 뒤에 시세나 종목 종류를 다시 받아 값이 달라질 수 있는 날짜. DB를 직접 고친 것은 알 수 없다. */
    public List<LocalDate> findOutdated() {
        return runs.findOutdated(SaveDailyIndicators.TRADING_DAYS);
    }

    /** 채울 범위와 남은 날짜, 다시 계산할 날짜, 보류 날짜를 로그로 보여준다. 아무것도 바꾸지 않는다. */
    public void report() {
        List<LocalDate> all = fillableDates();
        List<BatchRun> finished = runs.findAll();
        Set<LocalDate> done = finished.stream().map(BatchRun::tradeDate).collect(toSet());
        log.info("채울 범위: {}", ranges(all));
        log.info("남은 날짜: {}", ranges(all.stream().filter(date -> !done.contains(date)).toList()));
        log.info("보류 날짜: {}", ranges(finished.stream().filter(run -> !run.published()).map(BatchRun::tradeDate).toList()));
        log.info("다시 계산할 날짜: {}", ranges(findOutdated()));
        log.info("다시 계산할 날짜는 수집 명령으로 다시 받은 자료만 보고 찾는다. SQL로 직접 고친 자료는 알 수 없다");
    }

    /** RS가 처음 나오는 거래일부터 공개된 최근 날짜 앞까지. */
    private List<LocalDate> fillableDates() {
        LocalDate latest = runs.findLatestPublished();
        if (latest == null) {
            throw new IllegalStateException("공개한 날짜가 없다. 매일 배치가 한 번 공개한 뒤에 실행한다");
        }
        return indexes.findDates(LocalDate.EPOCH, latest.minusDays(1)).stream()
                .skip(SaveDailyIndicators.TRADING_DAYS - 1).toList();
    }

    private static List<LocalDate> within(List<LocalDate> dates, LocalDate from, LocalDate to) {
        return dates.stream().filter(date -> !date.isBefore(from) && !date.isAfter(to)).toList();
    }

    /**
     * until까지의 수집이 기준가 변경 갱신까지 끝났는지 본다. 오래 걸리는 비교는 시세를 새로 받았을 때만 다시 한다.
     *
     * @param checked 지난번에 돌려준 값. 처음이면 null
     * @return 확인한 시세를 마지막으로 받은 시각
     */
    private OffsetDateTime verifyCollected(LocalDate until, OffsetDateTime checked) {
        OffsetDateTime quotesAt = completed.findLatestQuoteCompletion();
        Set<LocalDate> received = completed.findCompletedDates(Dataset.STOCK_QUOTE);
        List<LocalDate> gaps = indexes.findDates(LocalDate.EPOCH, until).stream()
                .filter(date -> !received.contains(date)).toList();
        if (!gaps.isEmpty()) {
            throw new IncompleteDataException("시세를 받지 않은 거래일이 있어 계산하지 않는다. 수집을 먼저 끝낸다: " + ranges(gaps));
        }
        if (!quotesAt.equals(checked) && !completed.isPriceAdjustmentRefreshed(until)) {
            throw new IncompleteDataException("기준가 변경이 지금 시세와 달라 계산하지 않는다. 수집을 끝까지 실행한다");
        }
        return quotesAt;
    }

    /** 확인한 뒤 잠금을 잡기 전에 수집이 시세를 바꿨을 수 있다. 예외를 던지면 저장이 되돌려진다. */
    private void verifyUnchanged(OffsetDateTime checked) {
        if (!Objects.equals(completed.findLatestQuoteCompletion(), checked)) {
            throw new CollectionAlreadyRunningException("그 사이 수집이 시세를 바꿔 저장하지 않는다. 다시 실행한다");
        }
    }

    /** 검사 결과를 새로 바꾼다. 보류된 날짜는 통과해도 직접 공개할 때까지 보류로 둔다. */
    private void recheck(LocalDate date) {
        runs.deleteChecks(date);
        if (!quality.run(date) && runs.findAll().contains(new BatchRun(date, true))) {
            throw new IllegalStateException("이미 공개한 " + date + "을 다시 계산했더니 검사에 걸려 이전 결과로 되돌리고 멈췄다: "
                    + RunDailyBatch.counts(failedChecks(date)));
        }
    }

    /** 공개를 막은 검사. */
    private List<QualityCheck> failedChecks(LocalDate date) {
        return runs.findChecksAfter(date.minusDays(1)).stream()
                .filter(check -> check.tradeDate().equals(date) && !check.passed()).toList();
    }

    /** 이어진 거래일을 "시작~끝"으로 묶는다. */
    private String ranges(Collection<LocalDate> dates) {
        if (dates.isEmpty()) {
            return "없음";
        }
        Set<LocalDate> chosen = new HashSet<>(dates);
        List<String> ranges = new ArrayList<>();
        LocalDate first = null;
        LocalDate last = null;
        for (LocalDate day : indexes.findDates(LocalDate.EPOCH, indexes.findLatestDate())) {
            if (chosen.contains(day)) {
                first = first == null ? day : first;
                last = day;
            } else if (first != null) {
                ranges.add(first + "~" + last);
                first = null;
            }
        }
        if (first != null) {
            ranges.add(first + "~" + last);
        }
        return dates.size() + "일 (" + String.join(", ", ranges) + ")";
    }
}
