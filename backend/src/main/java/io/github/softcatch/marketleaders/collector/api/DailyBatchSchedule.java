package io.github.softcatch.marketleaders.collector.api;

import io.github.softcatch.marketleaders.collector.application.RunDailyBatch;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 매일 배치 예약. 설정으로 켠 서버에서만 동작하고 수집과 채우기 명령에서는 켜지 않는다. */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty("market-leaders.batch.enabled")
@Profile("!collect & !backfill")
class DailyBatchSchedule {

    private final RunDailyBatch batch;

    DailyBatchSchedule(RunDailyBatch batch) {
        this.batch = batch;
    }

    @Scheduled(cron = "0 0 14,16 * * MON-FRI", zone = "Asia/Seoul")
    void run() {
        batch.run();
    }
}
