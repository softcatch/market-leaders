package io.github.softcatch.marketleaders.quality.application;

import io.github.softcatch.marketleaders.quality.domain.DailyQualityStore;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 하루치 자료의 정확성을 검사하고 결과를 저장한다. 부르는 쪽의 트랜잭션에 들어간다. */
@Service
public class CheckDailyQuality {

    private final DailyQualityStore store;
    private final int missingStockLimit;

    CheckDailyQuality(DailyQualityStore store,
            @Value("${market-leaders.quality.missing-stock-limit}") int missingStockLimit) {
        this.store = store;
        this.missingStockLimit = missingStockLimit;
    }

    /** @return 공개해도 되는지. false면 보류한다 */
    public boolean run(LocalDate date) {
        store.check(date, missingStockLimit);
        return store.isPassed(date);
    }
}
