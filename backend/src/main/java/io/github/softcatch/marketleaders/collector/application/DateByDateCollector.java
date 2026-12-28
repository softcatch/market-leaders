package io.github.softcatch.marketleaders.collector.application;

import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.CollectionLog;
import io.github.softcatch.marketleaders.collector.domain.Dataset;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 아직 완료하지 않은 날짜를 하나씩 받아, 저장과 완료 기록을 한 트랜잭션으로 남긴다. */
@Component
class DateByDateCollector {

    private static final Logger log = LoggerFactory.getLogger(DateByDateCollector.class);

    private final CollectionLog completed;
    private final TransactionTemplate transaction;
    private final Clock clock;

    DateByDateCollector(CollectionLog completed, TransactionTemplate transaction, Clock clock) {
        this.completed = completed;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * 응답이 빠진 날짜는 완료하지 않고 알린다. 다른 오류는 바로 던진다.
     *
     * @param stopAtFailure 응답이 빠진 날짜에서 멈추고 뒤 날짜를 받지 않는다
     * @param save 저장하고, 저장 대상 건수를 돌려준다
     * @return 받지 못한 날짜와 이유
     */
    <T> List<String> collect(CollectionLock.Held held, Dataset dataset, Collection<LocalDate> dates,
            boolean stopAtFailure, Function<LocalDate, List<T>> fetch, ToIntBiFunction<LocalDate, List<T>> save) {
        Set<LocalDate> done = completed.findCompletedDates(dataset);
        List<String> failures = new ArrayList<>();
        for (LocalDate date : dates) {
            if (done.contains(date)) {
                continue;
            }
            List<T> rows;
            try {
                rows = fetch.apply(date);
                if (rows.isEmpty()) {
                    throw new IncompleteDataException("0건을 받았다");
                }
            } catch (IncompleteDataException e) {
                log.warn("{} {} 받지 못함: {}", dataset, date, e.getMessage()); // 뒤에서 다른 오류로 멈춰도 남는다.
                failures.add(dataset + " " + date + " (" + e.getMessage() + ")");
                if (stopAtFailure) {
                    break;
                }
                continue;
            }
            try {
                transaction.executeWithoutResult(status -> {
                    held.verify();
                    int saved = save.applyAsInt(date, rows);
                    completed.complete(dataset, date, rows.size(), saved, OffsetDateTime.now(clock));
                });
            } catch (RuntimeException e) {
                log.error("{} {} 저장 실패", dataset, date); // DB 오류 메시지에 행 내용이 들어 있을 수 있어 예외는 남기지 않는다.
                throw e;
            }
            log.info("{} {} 수집 완료: {}건 받음", dataset, date, rows.size());
        }
        return failures;
    }
}
