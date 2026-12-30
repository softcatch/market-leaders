package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.zaxxer.hikari.HikariDataSource;
import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import io.github.softcatch.marketleaders.sector.application.RebuildSectors;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

/**
 * 매일 배치를 실제 PostgreSQL로 확인한다. API, 슬랙, 시계는 가짜고 종목과 시세는 모두 지어냈다.
 *
 * <p>예약된 작업은 저절로 실행되지 않는다. 그 시각에 실행될 작업을 찾아 직접 실행한다. 서버의 기본 시간대는 UTC다.
 */
@SpringBootTest(properties = {DailyBatchTest.ENABLED, "SLACK_WEBHOOK_URL="})
@Import({PostgresTestConfiguration.class, DailyBatchTest.Fakes.class})
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class DailyBatchTest {

    static final String ENABLED = "market-leaders.batch.enabled=true";

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final TimeZone ORIGINAL_ZONE = TimeZone.getDefault();
    private static final LocalDate MON = LocalDate.of(2026, 1, 5);
    private static final LocalDate TUE = MON.plusDays(1);
    private static final LocalDate WED = MON.plusDays(2);
    private static final LocalDate THU = MON.plusDays(3);
    private static final LocalDate FRI = MON.plusDays(4);
    private static final LocalDate NEXT_MON = MON.plusDays(7);
    /** 채우기에서 생긴 보류. 공개된 최근 날짜보다 앞이라 매일 배치를 멈추지도 알리지도 않는다. */
    private static final LocalDate OLD_HELD = LocalDate.of(2026, 1, 2);
    private static final String KEY = "notARealKey";
    private static final String CSV = "종목코드,대분류,산업군\n000010,전기,반도체\n";
    private static final String NO_SECTOR_VALUES = "산업군 값 없음, 전체 계산 필요";

    private static final FakeClient API = new FakeClient();
    private static final FakeClock CLOCK = new FakeClock();
    private static final List<String> ALERTS = new CopyOnWriteArrayList<>();

    @Autowired
    private ApplicationContext app;
    @Autowired
    private CollectMarketData collect;
    @Autowired
    private PublishDailyIndicators publish;
    @Autowired
    private RebuildSectors sectors;
    @Autowired
    private CollectionLock lock;
    @Autowired
    private HikariDataSource pool;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeAll
    static void 기본_시간대를_UTC로_바꾼다() { // 앱이 뜨기 전에 실행된다.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterAll
    static void 기본_시간대를_되돌린다() {
        TimeZone.setDefault(ORIGINAL_ZONE);
    }

    @BeforeEach
    void 월요일까지_공개해_둔다() {
        API.reset();
        API.open(MON);
        CLOCK.set(TUE.atTime(14, 0));
        collect.run(MON, MON);
        publish.run();
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, 'HELD', now())", OLD_HELD);
        assertThat(published()).containsExactly(MON);
        API.calls.clear();
        ALERTS.clear();
    }

    @AfterEach
    void 비운다() {
        jdbc.execute("ALTER TABLE daily_indicator DROP CONSTRAINT IF EXISTS fake_failure");
        jdbc.execute("TRUNCATE sector_daily, stock_sector, sector, sector_category, batch_run, data_quality_check,"
                + " daily_indicator, price_adjustment, market_index_daily,"
                + " collection_log, stock CASCADE");
        jdbc.execute("TRUNCATE batch_attempt");
    }

    @Test
    void 한국_시간_평일_2시와_4시에_실행되고_2시에_끝냈으면_4시에는_실행하지_않는다() {
        assertThat(fireTimes(FRI.atStartOfDay(), NEXT_MON.plusDays(1).atStartOfDay())).containsExactly(
                FRI.atTime(14, 0), FRI.atTime(16, 0), NEXT_MON.atTime(14, 0), NEXT_MON.atTime(16, 0));

        API.open(MON, TUE, WED, THU, FRI);
        runAt(NEXT_MON.atTime(14, 0));
        assertThat(published()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(ALERTS).singleElement().asString().contains(TUE.toString(), FRI.toString())
                .doesNotContain(OLD_HELD.toString());

        API.calls.clear();
        runAt(NEXT_MON.atTime(16, 0)); // 직전 평일인 금요일까지 공개했다.
        assertThat(API.calls).isEmpty();
        assertThat(ALERTS).hasSize(1);
    }

    @Test
    void 수집이_중간에_실패하면_공개하지_않고_기록과_알림을_남기며_다음_실행이_밀린_날짜부터_공개한다() {
        API.open(MON, TUE, WED);
        API.failingQuotes = WED; // 화요일 자료는 모두 저장된 뒤다.

        runAt(THU.atTime(14, 0));

        assertThat(published()).containsExactly(MON);
        assertThat(attempts()).containsExactly("2026-01-08 14:00 FAILED 끝남 이유 있음");
        assertThat(ALERTS).hasSize(1);

        API.failingQuotes = null;
        runAt(THU.atTime(16, 0));

        assertThat(published()).containsExactly(MON, TUE, WED);
        assertThat(attempts()).containsExactly("2026-01-08 14:00 FAILED 끝남 이유 있음",
                "2026-01-08 16:00 SUCCEEDED 끝남 이유 없음");
    }

    @Test
    void 보류되면_날짜와_이유를_알리고_다음_평일_2시에는_자료를_받지_않고_다시_알린다() {
        API.open(MON, TUE, WED);
        API.contradictory = TUE;

        runAt(THU.atTime(14, 0));
        assertHeldAlert(1);

        API.calls.clear();
        runAt(THU.atTime(16, 0));
        assertThat(ALERTS).hasSize(1);

        API.open(MON, TUE, WED, THU);
        runAt(FRI.atTime(14, 0));
        assertHeldAlert(2);
        assertThat(API.calls).isEmpty();
        assertThat(published()).containsExactly(MON);
    }

    @Test
    void 새로_공개한_날짜가_없으면_4시_실행이_끝난_뒤에만_휴장일일_수_있다고_알린다() {
        runAt(WED.atTime(14, 0)); // 화요일 자료가 없다.
        assertThat(ALERTS).isEmpty();

        API.calls.clear();
        runAt(WED.atTime(16, 0));
        assertThat(API.calls).isNotEmpty();
        assertThat(ALERTS).singleElement().asString().contains("휴장일");
    }

    /** 새로 공개한 날짜가 없는 4시로 본다. 잠금만 쓰면 뒤에 시작한 앱이 기다렸다가 한 번 더 알린다. */
    @Test
    void 앱_두_개가_같은_시각에_시작해도_실행과_알림은_한_번이다() {
        try (var other = start("--" + ENABLED)) {
            CountDownLatch oneFinished = new CountDownLatch(1);
            // 먼저 시작한 앱을 수집 중에 붙잡아 두 실행을 겹치게 한다. 다른 앱이 끝나지 않으면 5초 뒤 놓아준다.
            API.duringCall = () -> await(oneFinished);
            LocalDateTime time = WED.atTime(16, 0);
            Runnable first = taskAt(app, time);
            Runnable second = taskAt(other, time);
            CLOCK.set(time);

            CompletableFuture.allOf(Stream.of(first, second).map(task -> CompletableFuture.runAsync(task)
                    .whenComplete((result, error) -> oneFinished.countDown())).toArray(CompletableFuture[]::new)).join();
        }

        assertThat(API.calls).isNotEmpty().doesNotHaveDuplicates();
        assertThat(ALERTS).hasSize(1);
        assertThat(attempts()).singleElement().asString().startsWith("2026-01-07 16:00 ");
    }

    /** 실행 중에 다른 앱이 이 실행을 꺼진 것으로 잘못 봐도 마지막에는 실제 결과가 남는다. */
    @Test
    void 도중에_꺼져_RUNNING으로_남은_기록은_다음_실행이_FAILED로_바꾸고_알린다() {
        API.open(MON, TUE, WED);
        Runnable task = taskAt(app, THU.atTime(16, 0));
        jdbc.update("INSERT INTO batch_attempt (scheduled_at, status) VALUES ('2026-01-08 14:00+09', 'RUNNING')");
        API.duringCall = () -> jdbc.update("UPDATE batch_attempt SET status = 'FAILED', finished_at = now(),"
                + " failure = '잘못 바꿈' WHERE scheduled_at = '2026-01-08 16:00+09'");
        CLOCK.set(THU.atTime(16, 0));

        task.run();

        assertThat(attempts()).containsExactly("2026-01-08 14:00 FAILED 끝남 이유 있음",
                "2026-01-08 16:00 SUCCEEDED 끝남 이유 없음");
        assertThat(ALERTS).anySatisfy(alert -> assertThat(alert).contains("실패"));
    }

    @Test
    void 실패_알림과_기록과_로그에_예외_메시지와_인증키가_없다(CapturedOutput output) {
        API.open(MON, TUE, WED);
        API.failingQuotes = WED;
        runAt(THU.atTime(14, 0));

        API.failingQuotes = null;
        jdbc.execute("ALTER TABLE daily_indicator ADD CONSTRAINT fake_failure CHECK (trade_date <> '" + WED + "')");
        runAt(THU.atTime(16, 0));

        List<String> failures = jdbc.queryForList("SELECT failure FROM batch_attempt ORDER BY scheduled_at", String.class);
        assertThat(failures).hasSize(2).doesNotHaveDuplicates(); // 단계와 오류 종류가 다르다.
        assertThat(failures.getLast()).contains(WED.toString());
        assertThat(ALERTS).hasSize(2);
        assertThat(ALERTS.getLast()).contains(TUE.toString(), WED.toString()); // 앞서 공개한 날짜와 실패한 날짜
        assertThat(output.getAll() + ALERTS + failures).doesNotContain(KEY, "fake_failure");
    }

    @Test
    void 다른_작업이_잠금을_쥐고_있으면_풀릴_때까지_기다렸다가_실행한다() {
        API.open(MON, TUE, WED);
        Runnable task = taskAt(app, THU.atTime(14, 0));
        CLOCK.set(THU.atTime(14, 0));
        var held = lock.acquire();
        var release = CompletableFuture.runAsync(held::close, CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS));

        task.run();

        release.join();
        assertThat(published()).containsExactly(MON, TUE, WED);
    }

    /** 두 번째는 배치를 켠 서버에서 수집 명령을 실행한 경우다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "--" + ENABLED + " --spring.profiles.active=collect --from=2026-01-05 --to=2026-01-05"})
    void 설정을_켜지_않았거나_수집_명령이면_예약하지_않는다(String args) {
        assertThat(cronTasks(app)).as("켠 앱").isNotEmpty();

        try (var other = start(args.split(" "))) {
            assertThat(cronTasks(other)).isEmpty();
        }
    }

    @Test
    void 분류표에_없는_새_종목은_산업군_없이_공개되고_분류표에_넣을_때까지_공개_완료마다_알린다() {
        rebuildSectors(CSV);
        // 000030은 확인했지만 미정이다.
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES ('000030', 'KR7000000000', '가짜종목', 'KOSPI', 'COMMON')");
        jdbc.update("INSERT INTO stock_sector VALUES ('000030', NULL)");
        API.listed = API.quoted = List.of("000010", "000020", "000030");

        API.open(MON, TUE);
        runAt(WED.atTime(14, 0));
        API.open(MON, TUE, WED);
        runAt(THU.atTime(14, 0));

        assertThat(published()).containsExactly(MON, TUE, WED);
        assertThat(sectorStockCounts()).containsExactly(MON + " 1", TUE + " 1", WED + " 1");
        assertThat(ALERTS).hasSize(2).allSatisfy(alert ->
                assertThat(alert).contains("공개 완료", "000020").doesNotContain("000010", "000030"));

        rebuildSectors(CSV + "000020,전기,반도체\n000030,,\n");
        API.open(MON, TUE, WED, THU);
        runAt(FRI.atTime(14, 0));

        assertThat(ALERTS).hasSize(3);
        assertThat(ALERTS.getLast()).contains("공개 완료").doesNotContain("000020", "000030");
        assertThat(sectorStockCounts()).endsWith(THU + " 2");
    }

    /** 저장된 마지막 날짜인 월요일에 이으면 화요일의 등락이 빠진 지수가 저장된다. */
    @Test
    void 바로_앞_거래일의_산업군_값이_없으면_전체_계산을_할_때까지_종목_지표만_공개하고_알린다() {
        rebuildSectors(CSV);
        API.open(MON, TUE);
        runAt(WED.atTime(14, 0));
        jdbc.update("DELETE FROM sector_daily WHERE trade_date = ?", TUE);
        ALERTS.clear();

        API.open(MON, TUE, WED);
        runAt(THU.atTime(14, 0));
        API.open(MON, TUE, WED, THU);
        runAt(FRI.atTime(14, 0));

        assertThat(published()).containsExactly(MON, TUE, WED, THU);
        assertThat(jdbc.queryForList("SELECT trade_date FROM daily_indicator ORDER BY trade_date", LocalDate.class))
                .containsExactly(MON, TUE, WED, THU);
        assertThat(sectorStockCounts()).containsExactly(MON + " 1");
        assertThat(ALERTS).hasSize(2).allSatisfy(alert -> assertThat(alert).contains("공개 완료", NO_SECTOR_VALUES));

        rebuildSectors(CSV);
        API.open(MON, TUE, WED, THU, FRI);
        runAt(NEXT_MON.atTime(14, 0));

        assertThat(sectorStockCounts()).containsExactly(MON + " 1", TUE + " 1", WED + " 1", THU + " 1", FRI + " 1");
        assertThat(ALERTS.getLast()).contains("공개 완료").doesNotContain(NO_SECTOR_VALUES);
    }

    @Test
    void 잘못_온_목록과_시세로_보류된_날짜를_SQL로_지우고_다시_받으면_새_자료로_다시_계산하고_검사한다() {
        rebuildSectors(CSV);
        API.open(MON, TUE, WED);
        // 목록에서 000010이 빠졌는데 시세는 있고, 저가가 모순이며, 없는 종목 000090이 들어 있다.
        API.listed = List.of("000090");
        API.quoted = List.of("000010", "000090");
        API.contradictory = TUE;
        runAt(THU.atTime(14, 0));
        assertThat(checkedOnTuesday()).containsExactly("HELD INCONSISTENT_PRICE 1", "HELD MISSING_STOCK 1");

        // 수요일의 목록도 화요일에 이어 저장했으므로 이력은 그 날짜부터 모두 지운다.
        jdbc.execute("""
                BEGIN;
                DELETE FROM stock_type_history WHERE valid_from >= '2026-01-06';
                DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= '2026-01-06';
                DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = '2026-01-06';
                DELETE FROM daily_price WHERE trade_date = '2026-01-06';
                DELETE FROM daily_indicator WHERE trade_date = '2026-01-06';
                DELETE FROM sector_daily WHERE trade_date = '2026-01-06';
                DELETE FROM data_quality_check WHERE trade_date = '2026-01-06';
                DELETE FROM batch_run WHERE trade_date = '2026-01-06' AND status = 'HELD';
                COMMIT;
                """);
        API.listed = API.quoted = List.of("000010");
        API.contradictory = null;
        runAt(FRI.atTime(14, 0));

        assertThat(published()).containsExactly(MON, TUE, WED);
        assertThat(checkedOnTuesday()).containsExactly("COMPLETED INCONSISTENT_PRICE 0", "COMPLETED MISSING_STOCK 0");
        for (String table : List.of("daily_price", "daily_indicator")) {
            assertThat(jdbc.queryForList("SELECT stock_code FROM " + table + " WHERE trade_date = ?", String.class, TUE))
                    .as(table).containsExactly("000010");
        }
        assertThat(sectorStockCounts()).containsExactly(MON + " 1", TUE + " 1", WED + " 1");
    }

    // ---- 도구

    private void rebuildSectors(String csv) {
        sectors.run(csv, Duration.ofMinutes(1));
    }

    /** 산업군 값이 있는 날짜와 그날의 전체 시장 종목 수. */
    private List<String> sectorStockCounts() {
        return jdbc.queryForList("SELECT trade_date || ' ' || stock_count FROM sector_daily"
                + " WHERE market_scope = 'ALL' ORDER BY trade_date", String.class);
    }

    /** 화요일의 공개 표시와, 공개를 막는 검사마다 걸린 수. */
    private List<String> checkedOnTuesday() {
        return jdbc.queryForList("SELECT status || ' ' || check_name || ' ' || failed_count"
                + " FROM batch_run JOIN data_quality_check USING (trade_date) WHERE trade_date = ?"
                + " AND check_name IN ('INCONSISTENT_PRICE', 'MISSING_STOCK') ORDER BY check_name", String.class, TUE);
    }

    private void assertHeldAlert(int count) {
        assertThat(ALERTS).hasSize(count);
        assertThat(ALERTS.getLast()).contains(TUE.toString()).containsAnyOf("모순", "INCONSISTENT_PRICE");
    }

    private void runAt(LocalDateTime time) {
        Runnable task = taskAt(app, time);
        CLOCK.set(time);
        task.run();
    }

    /** 한국 시간 time에 실행될 작업. */
    private static Runnable taskAt(ApplicationContext app, LocalDateTime time) {
        List<CronTask> tasks = cronTasks(app).stream()
                .filter(task -> time.equals(next(task, time.minusSeconds(1)))).toList();
        assertThat(tasks).as("한국 시간 " + time + "에 예약된 작업").hasSize(1);
        return tasks.getFirst().getRunnable();
    }

    private List<LocalDateTime> fireTimes(LocalDateTime from, LocalDateTime to) {
        List<LocalDateTime> times = new ArrayList<>();
        for (CronTask task : cronTasks(app)) {
            for (var time = next(task, from); time != null && time.isBefore(to); time = next(task, time)) {
                times.add(time);
            }
        }
        return times.stream().sorted().toList();
    }

    private static List<CronTask> cronTasks(ApplicationContext app) {
        return app.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .flatMap(holder -> holder.getScheduledTasks().stream())
                .map(task -> (CronTask) task.getTask()).toList();
    }

    /** 시간대가 UTC인 서버에서 after 다음에 실행될 시각. 둘 다 한국 시간으로 적는다. */
    private static LocalDateTime next(CronTask task, LocalDateTime after) {
        Clock utc = Clock.fixed(after.atZone(SEOUL).toInstant(), ZoneOffset.UTC);
        Instant next = task.getTrigger().nextExecution(new SimpleTriggerContext(utc));
        return next == null ? null : LocalDateTime.ofInstant(next, SEOUL);
    }

    /** 같은 DB와 같은 가짜를 쓰는 앱을 하나 더 띄운다. */
    private ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(MarketLeadersApplication.class, Fakes.class).web(WebApplicationType.NONE)
                .run(Stream.concat(Stream.of(args), Stream.of("--spring.datasource.url=" + pool.getJdbcUrl(),
                        "--spring.datasource.username=" + pool.getUsername(),
                        "--spring.datasource.password=" + pool.getPassword(), "--SLACK_WEBHOOK_URL="))
                        .filter(arg -> !arg.isEmpty()).toArray(String[]::new));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<LocalDate> published() {
        return jdbc.queryForList("SELECT trade_date FROM batch_run WHERE status = 'COMPLETED' ORDER BY trade_date",
                LocalDate.class);
    }

    private List<String> attempts() {
        return jdbc.queryForList("""
                SELECT to_char(scheduled_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') || ' ' || status
                    || CASE WHEN finished_at IS NULL THEN ' 안 끝남' ELSE ' 끝남' END
                    || CASE WHEN failure IS NULL THEN ' 이유 없음' ELSE ' 이유 있음' END
                FROM batch_attempt ORDER BY scheduled_at
                """, String.class);
    }

    // 다른 테스트가 자동으로 찾아 쓰지 않게 @TestConfiguration을 붙이지 않는다.
    static class Fakes {

        @Bean
        @Primary
        MarketDataClient fakeClient() {
            return API;
        }

        @Bean
        @Primary
        Clock fakeClock() {
            return CLOCK;
        }

        @Bean
        @Primary
        OperatorChannel fakeChannel() {
            return ALERTS::add;
        }

        /** 실제 시각이 평일 2시나 4시여도 저절로 실행되지 않게 한다. */
        @Bean
        TaskScheduler idleScheduler() {
            return mock(TaskScheduler.class);
        }
    }

    /** 실제 시계처럼 읽을 때마다 조금씩 흐른다. 예약 시각에 꼭 맞게 읽히지 않고, 앱마다 다르게 읽힌다. */
    private static class FakeClock extends Clock {

        private final AtomicLong millis = new AtomicLong();

        void set(LocalDateTime seoulTime) {
            millis.set(seoulTime.atZone(SEOUL).toInstant().toEpochMilli());
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.incrementAndGet());
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }
    }

    private static class FakeClient implements MarketDataClient {

        final List<String> calls = new CopyOnWriteArrayList<>();
        volatile Runnable duringCall;
        /** 이날 시세를 받을 때 실패한다. */
        volatile LocalDate failingQuotes;
        /** 이날 000010의 시세는 저가가 시가보다 높다. */
        volatile LocalDate contradictory;
        /** 상장종목 목록과 시세에 들어 있는 종목코드. */
        volatile List<String> listed;
        volatile List<String> quoted;
        private volatile List<LocalDate> dates;

        void reset() {
            calls.clear();
            duringCall = () -> { };
            failingQuotes = null;
            contradictory = null;
            listed = quoted = List.of("000010");
        }

        /** 자료가 올라온 거래일. */
        void open(LocalDate... dates) {
            this.dates = List.of(dates);
        }

        private void called(String call) {
            calls.add(call);
            duringCall.run();
        }

        @Override
        public List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to) {
            called("지수 " + market);
            return dates.stream().filter(date -> !date.isBefore(from) && !date.isAfter(to))
                    .map(date -> new IndexQuote(market, date, new BigDecimal(100))).toList();
        }

        @Override
        public List<ListedStock> fetchListedStocks(LocalDate date) {
            called("상장종목 " + date);
            return listed.stream().map(code ->
                    new ListedStock(date, code, "KR7000000000", "가짜종목", Market.KOSPI, "가짜 법인")).toList();
        }

        @Override
        public List<StockQuote> fetchStockQuotes(LocalDate date) {
            called("시세 " + date);
            if (date.equals(failingQuotes)) {
                throw new MarketDataUnavailableException("가짜 주소?serviceKey=" + KEY);
            }
            BigDecimal price = new BigDecimal(100);
            return quoted.stream().map(code -> new StockQuote(date, code, "KR7000000000", "가짜종목", Market.KOSPI,
                    price, price, date.equals(contradictory) && code.equals("000010") ? new BigDecimal(101) : price,
                    price, BigDecimal.ZERO, 10, 1000, 7, 700)).toList();
        }
    }
}
