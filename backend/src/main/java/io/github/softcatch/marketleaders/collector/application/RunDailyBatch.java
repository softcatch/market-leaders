package io.github.softcatch.marketleaders.collector.application;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.summingInt;
import static java.util.stream.Collectors.toList;

import io.github.softcatch.marketleaders.collector.domain.BatchAttemptStore;
import io.github.softcatch.marketleaders.collector.domain.BatchRunStore;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.CollectionLog;
import io.github.softcatch.marketleaders.collector.domain.Dataset;
import io.github.softcatch.marketleaders.collector.domain.QualityCheck;
import io.github.softcatch.marketleaders.notification.application.NotifyOperator;
import io.github.softcatch.marketleaders.price.application.SavePriceBars;
import io.github.softcatch.marketleaders.sector.application.SaveDailySectors;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 예약 실행 한 번. 자료를 받고 밀린 날짜를 공개한 뒤 결과를 기록하고 운영자에게 알린다.
 *
 * <p>예외 메시지에는 주소나 행 내용이 들어 있을 수 있어 기록, 알림, 로그에 예외 클래스 이름만 남긴다.
 */
@Service
public class RunDailyBatch {

    private static final Logger log = LoggerFactory.getLogger(RunDailyBatch.class);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int LAST_HOUR = 16;
    /** 1초마다 다시 시도하므로 약 5분이다. */
    private static final int LOCK_RETRIES = 300;
    private static final String TITLE = "[매일 배치] ";
    private static final String COLLECT = "수집";
    private static final String PUBLISH = "계산과 공개";

    private final BatchAttemptStore attempts;
    private final BatchRunStore runs;
    private final CollectionLog completed;
    private final CollectionLock lock;
    private final CollectMarketData collect;
    private final PublishDailyIndicators publish;
    private final SaveDailySectors sectors;
    private final SavePriceBars bars;
    private final TransactionTemplate transaction;
    private final NotifyOperator operator;
    private final Clock clock;

    RunDailyBatch(BatchAttemptStore attempts, BatchRunStore runs, CollectionLog completed, CollectionLock lock,
            CollectMarketData collect, PublishDailyIndicators publish, SaveDailySectors sectors,
            SavePriceBars bars, TransactionTemplate transaction, NotifyOperator operator, Clock clock) {
        this.attempts = attempts;
        this.runs = runs;
        this.completed = completed;
        this.lock = lock;
        this.collect = collect;
        this.publish = publish;
        this.sectors = sectors;
        this.bars = bars;
        this.transaction = transaction;
        this.operator = operator;
        this.clock = clock;
    }

    /**
     * @param failure 성공이면 null
     * @param message 알릴 것이 없으면 null
     */
    private record Outcome(String failure, String message) {
    }

    /** 실패해도 예외를 던지지 않는다. */
    public void run() {
        // 시계 보정으로 예약 시각보다 조금 일찍 깨어나도 앞 시간으로 잘리지 않게 1분을 더한다.
        OffsetDateTime scheduledAt = OffsetDateTime.ofInstant(clock.instant().plusSeconds(60), SEOUL)
                .truncatedTo(ChronoUnit.HOURS);
        LocalDate today = scheduledAt.toLocalDate();
        boolean last = scheduledAt.getHour() == LAST_HOUR;
        try {
            if (last && isDone(today) || !attempts.start(scheduledAt)) {
                return;
            }
        } catch (RuntimeException e) {
            operator.send(failed(today, "시작", e, List.of()).message());
            return;
        }

        Outcome outcome = process(scheduledAt, today, last);
        try {
            attempts.finish(scheduledAt, OffsetDateTime.now(clock), outcome.failure());
        } catch (RuntimeException e) { // RUNNING으로 남아 다음 실행이 알린다. 이번 결과도 알려야 하므로 멈추지 않는다.
            log.error("매일 배치 {} 결과를 기록하지 못했다: {}", scheduledAt, e.getClass().getSimpleName());
        }
        if (outcome.message() != null) {
            operator.send(outcome.message());
        }
    }

    private Outcome process(OffsetDateTime scheduledAt, LocalDate today, boolean last) {
        String stage = COLLECT;
        LocalDate before = null;
        try {
            try {
                retryWhileLocked(() -> failAbandoned(scheduledAt));
            } catch (CollectionAlreadyRunningException e) {
                if (runs.findHeld() == null) {
                    throw e;
                }
                // 보류 중이면 수집과 계산을 하지 않아 잠금 없이 보류만 알린다. 꺼진 실행은 다음 실행이 정리한다.
            }
            before = runs.findLatestPublished(); // 잠금을 기다리는 동안 다른 실행이 공개한 날짜는 이번 결과가 아니다.
            if (runs.findHeld() == null) {
                retryWhileLocked(() -> collect.run(firstDate(today), today));
                stage = PUBLISH;
                retryWhileLocked(publish::run);
            }
            List<QualityCheck> checks = runs.findChecksAfter(before);
            if (!checks.isEmpty()) {
                return new Outcome(null, TITLE + describe(checks));
            }
            return new Outcome(null, last && !isDone(today) ? TITLE + "4시 실행에서 새로 공개한 날짜가 없습니다. 직전 평일("
                    + previousWeekday(today) + ")이 휴장일이거나 자료가 아직 올라오지 않았을 수 있습니다." : null);
        } catch (RuntimeException e) {
            LocalDate date = today;
            List<QualityCheck> checks = List.of();
            if (stage.equals(PUBLISH)) {
                try {
                    checks = runs.findChecksAfter(before);
                    LocalDate next = publish.nextDate();
                    date = next == null ? today : next;
                } catch (RuntimeException unreadable) { // DB가 멈춘 경우다. 실패는 그대로 알린다.
                    log.error("매일 배치에서 공개한 날짜를 읽지 못했다: {}", unreadable.getClass().getSimpleName());
                }
            }
            return failed(date, stage, e, checks);
        }
    }

    /** 살아 있는 실행을 꺼진 것으로 보지 않도록, 수집과 계산이 쥐는 잠금을 얻은 뒤에만 정리한다. */
    private void failAbandoned(OffsetDateTime scheduledAt) {
        List<String> failures;
        try (var held = lock.acquire()) {
            failures = attempts.failAbandoned(scheduledAt, OffsetDateTime.now(clock));
        }
        if (!failures.isEmpty()) {
            operator.send(TITLE + "실패: 끝나지 않은 지난 실행이 있습니다.\n" + String.join("\n", failures));
        }
    }

    /** 다른 실행이 잠금을 쥐었거나 같은 날짜를 먼저 끝냈으면 다시 부른다. 둘 다 이어서 할 수 있다. */
    private static void retryWhileLocked(Runnable step) {
        for (int retries = 0; ; retries++) {
            try {
                step.run();
                return;
            } catch (CollectionAlreadyRunningException e) {
                if (retries == LOCK_RETRIES) {
                    throw e;
                }
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) { // 앱이 꺼지는 중이다.
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 끝까지 받지 못한 날짜가 빠지지 않는 시작일. 이미 받은 날짜는 수집이 건너뛴다. */
    private LocalDate firstDate(LocalDate today) {
        LocalDate published = runs.findLatestPublished();
        return published != null ? published.plusDays(1)
                : completed.findCompletedDates(Dataset.STOCK_QUOTE).stream().min(Comparator.naturalOrder())
                        .orElse(previousWeekday(today));
    }

    private boolean isDone(LocalDate today) {
        LocalDate published = runs.findLatestPublished();
        return runs.findHeld() != null || published != null && !published.isBefore(previousWeekday(today));
    }

    /** 평일에만 실행하므로 월요일만 주말을 건너뛴다. */
    private static LocalDate previousWeekday(LocalDate today) {
        return today.minusDays(today.getDayOfWeek() == DayOfWeek.MONDAY ? 3 : 1);
    }

    private Outcome failed(LocalDate date, String stage, RuntimeException e, List<QualityCheck> checks) {
        String failure = date + ", " + stage + ", " + e.getClass().getSimpleName();
        log.error("매일 배치 실패: {}", failure);
        return new Outcome(failure, TITLE + "실패: " + failure + (checks.isEmpty() ? "" : "\n" + describe(checks)));
    }

    private String describe(List<QualityCheck> checks) {
        var published = checks.stream().filter(QualityCheck::published)
                .collect(groupingBy(QualityCheck::tradeDate, TreeMap::new, toList()));
        StringBuilder text = new StringBuilder();
        if (!published.isEmpty()) {
            text.append("공개 완료: ").append(published.firstKey());
            if (published.size() > 1) {
                text.append(" ~ ").append(published.lastKey()).append(" (").append(published.size()).append("일)");
            }
            text.append(", 정확성 검사 통과");
            published.forEach((date, results) ->
                    text.append("\n- ").append(date).append(": ").append(counts(results)));
            text.append(describeSectors(published.navigableKeySet()));
            text.append(describeBars());
        }
        checks.stream().filter(check -> !check.published() && !check.passed())
                .collect(groupingBy(QualityCheck::tradeDate, TreeMap::new, toList()))
                .forEach((date, reasons) -> text.append(text.isEmpty() ? "" : "\n").append("보류: ").append(date)
                        .append(", ").append(counts(reasons)).append(". 풀릴 때까지 다음 날짜를 공개하지 않습니다."));
        return text.toString();
    }

    /** 공개는 이미 끝났으므로 읽지 못해도 예외를 던지지 않고 확인하지 못했다고 알린다. */
    private String describeSectors(NavigableSet<LocalDate> published) {
        try {
            List<LocalDate> missing = sectors.findMissing(published);
            List<String> unclassified = sectors.findUnclassified(published.last());
            return (missing.isEmpty() ? "" : "\n- 산업군 값 없음, 전체 계산 필요: "
                    + missing.stream().map(LocalDate::toString).collect(joining(", ")))
                    + (unclassified.isEmpty() ? "" : "\n- 분류표에 없는 새 종목: " + String.join(", ", unclassified));
        } catch (RuntimeException e) {
            log.error("매일 배치에서 산업군 값과 새 종목을 확인하지 못했다: {}", e.getClass().getSimpleName());
            return "\n- 산업군 값과 분류표에 없는 새 종목을 확인하지 못했습니다.";
        }
    }

    /** 공개는 이미 끝났으므로 실패해도 예외를 던지지 않고 확인하지 못했다고 알린다. */
    private String describeBars() {
        StringBuilder text = new StringBuilder();
        try {
            retryWhileLocked(() -> text.append(repairBars()));
            return text.toString();
        } catch (RuntimeException e) {
            log.error("매일 배치에서 빠진 봉을 확인하지 못했다: {}", e.getClass().getSimpleName());
            return "\n- 빠진 주봉과 월봉을 확인하지 못했습니다.";
        }
    }

    /** 수집과 계산이 봉을 바꾸는 동안 비교하지 않도록 같은 잠금을 쥔다. */
    private String repairBars() {
        SavePriceBars.Repaired result;
        try (var held = lock.acquire()) {
            result = transaction.execute(status -> {
                held.verify();
                return bars.repair(runs.findLatest());
            });
        }
        return (result.missing() == 0 ? "" : "\n- 빠진 봉 " + result.missing() + "건을 다시 만들었습니다."
                        + (result.stillMissing() == 0 ? "" : " 아직 " + result.stillMissing() + "건 빠짐"))
                + (result.extra() == 0 ? "" : "\n- 없어야 하는 봉 " + result.extra() + "건을 지웠습니다."
                        + (result.stillExtra() == 0 ? "" : " 아직 " + result.stillExtra() + "건 남음"));
    }

    /** 검사 이름을 우리말로 바꾼 걸린 수. */
    static String counts(List<QualityCheck> checks) {
        return checks.stream()
                .collect(groupingBy(QualityCheck::name, TreeMap::new, summingInt(QualityCheck::failedCount)))
                .entrySet().stream().map(count -> switch (count.getKey()) {
                    case "MISSING_STOCK" -> "빠진 종목";
                    case "INCONSISTENT_PRICE" -> "모순";
                    case "MARKET_CAP" -> "원본 시가총액 다름";
                    case "PRICE_ADJUSTMENT" -> "새 기준가 변경";
                    default -> count.getKey();
                } + " " + count.getValue() + "건").collect(joining(", "));
    }
}
