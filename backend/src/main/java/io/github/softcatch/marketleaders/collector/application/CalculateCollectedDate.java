package io.github.softcatch.marketleaders.collector.application;

import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.CollectionLog;
import io.github.softcatch.marketleaders.collector.domain.Dataset;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.MarketIndexStore;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 모두 받은 날짜 하나를, 수집이 시세를 바꾸지 못하게 같은 잠금을 쥐고 계산해 저장한다. */
@Service
public class CalculateCollectedDate {

    private final CollectionLock lock;
    private final CollectionLog completed;
    private final MarketIndexStore indexes;
    private final TransactionTemplate transaction;

    CalculateCollectedDate(CollectionLock lock, CollectionLog completed, MarketIndexStore indexes,
            TransactionTemplate transaction) {
        this.lock = lock;
        this.completed = completed;
        this.indexes = indexes;
        this.transaction = transaction;
    }

    /**
     * 수집이 실행 중이거나 date의 자료를 다 받지 않았으면 계산하지 않고 예외를 던진다.
     *
     * @param calculate date로 끝나는 거래일 목록(오름차순)을 받아 계산한다. 오래 걸리므로 트랜잭션 밖에서 부른다
     * @param save 계산한 결과를 저장한다. 한 트랜잭션 안에서 부른다
     */
    public <T> void run(LocalDate date, Function<List<LocalDate>, T> calculate, Consumer<T> save) {
        // 바깥 트랜잭션이 있으면 커밋 전에 잠금이 풀리고 MyBatis가 조회 결과를 계속 쥔다. NEVER도 세션을 묶어 쓰지 않는다.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("트랜잭션 안에서 부를 수 없다");
        }
        try (var held = lock.acquire()) {
            List<Dataset> missing = Stream.of(Dataset.STOCK_TYPE_HISTORY, Dataset.STOCK_QUOTE)
                    .filter(dataset -> !completed.findCompletedDates(dataset).contains(date)).toList();
            if (!missing.isEmpty()) {
                throw new IncompleteDataException(date + "의 자료를 다 받지 않아 계산하지 않는다: " + missing);
            }
            List<LocalDate> tradingDays = indexes.findDates(LocalDate.EPOCH, date);
            if (tradingDays.isEmpty() || !tradingDays.getLast().equals(date)) {
                throw new IncompleteDataException(date + "의 지수가 없어 계산하지 않는다");
            }
            T result = calculate.apply(tradingDays);
            transaction.executeWithoutResult(status -> {
                held.verify();
                save.accept(result);
            });
        }
    }

    /** 시세를 다 받지 않은 거래일이 있으면 그 날짜를 알리는 예외를 던진다. run의 calculate 안에서 부른다. */
    public void requireQuotes(List<LocalDate> tradingDays) {
        Set<LocalDate> received = completed.findCompletedDates(Dataset.STOCK_QUOTE);
        List<LocalDate> missing = tradingDays.stream().filter(date -> !received.contains(date)).toList();
        if (!missing.isEmpty()) {
            throw new IncompleteDataException("시세를 다 받지 않은 거래일이 있어 계산하지 않는다: " + missing);
        }
    }
}
