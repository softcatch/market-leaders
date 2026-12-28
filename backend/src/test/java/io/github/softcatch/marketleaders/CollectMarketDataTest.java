package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.zaxxer.hikari.HikariDataSource;
import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLockLostException;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.price.application.SaveDailyPrices;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 지수 수집과 잠금을 실제 PostgreSQL로 확인한다. 기본 시간대는 GMT, 지금은 한국의 1월 10일 토요일 0시 30분이다. */
@SpringBootTest
@Import({PostgresTestConfiguration.class, CollectMarketDataTest.Fakes.class})
@ExtendWith(OutputCaptureExtension.class)
class CollectMarketDataTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final TimeZone ORIGINAL_ZONE = TimeZone.getDefault();
    private static final LocalDate MONDAY = LocalDate.of(2026, 1, 5);
    private static final LocalDate FRIDAY = LocalDate.of(2026, 1, 9);
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 10);
    private static final String FAKE_CALL = "가짜 API 호출";

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private FakeClient api;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private HikariDataSource pool;
    @Autowired
    private ApplicationContext context;
    @MockitoSpyBean
    private RefreshPriceAdjustments adjustments;
    @MockitoSpyBean
    private SaveDailyPrices dailyPrices;

    @BeforeAll
    static void 기본_시간대를_GMT로_바꾼다() { // 앱이 뜨기 전에 실행된다.
        TimeZone.setDefault(TimeZone.getTimeZone("GMT"));
    }

    @AfterAll
    static void 기본_시간대를_되돌린다() {
        TimeZone.setDefault(ORIGINAL_ZONE);
    }

    @BeforeEach
    void 가짜를_처음_상태로_둔다() {
        api.reset();
    }

    /** 성공, 실패, 거절 어느 쪽으로 끝나도 잠금과 빌린 연결이 남지 않아야 한다. */
    @AfterEach
    void 잠금과_연결이_남지_않는다() {
        jdbc.execute("TRUNCATE market_index_daily, collection_log, price_adjustment, stock CASCADE");
        assertThat(advisoryLocks()).isZero();
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
    }

    // ---- 지수와 거래일

    @Test
    void 두_번_받아도_행이_늘지_않고_바뀐_값은_덮어쓴다() {
        collect.run(MONDAY, FRIDAY);
        List<String> first = rows();
        assertThat(api.calls).containsExactlyInAnyOrder("KOSPI 2026-01-05~2026-01-09", "KOSDAQ 2026-01-05~2026-01-09");
        assertThat(first).hasSize(10).contains("KOSPI 2026-01-09 100.5", "KOSDAQ 2026-01-09 100.5"); // 종료일

        collect.run(MONDAY, FRIDAY);
        assertThat(rows()).isEqualTo(first);

        api.everyDay("200.25");
        collect.run(MONDAY, FRIDAY);
        assertThat(rows()).hasSize(10).allMatch(row -> row.endsWith(" 200.25"));
    }

    @Test
    void 한_번에_저장하는_1000행을_넘어도_모두_저장한다() {
        LocalDate from = TODAY.minusDays(1099);
        api.quotes = IntStream.range(0, 2200).mapToObj(i -> new IndexQuote(i < 1100 ? Market.KOSPI : Market.KOSDAQ,
                from.plusDays(i % 1100), new BigDecimal(i + 1))).toList();

        collect.run(from, TODAY);

        // 값이 저장 순서라서 묶음 경계의 행이 빠지거나 겹치면 드러난다.
        assertThat(jdbc.queryForList("SELECT close_value::int FROM market_index_daily ORDER BY close_value", Integer.class))
                .contains(1000, 1001, 2000, 2001)
                .isEqualTo(IntStream.rangeClosed(1, 2200).boxed().toList());
    }

    @ParameterizedTest
    @EnumSource(value = Market.class, names = {"KOSPI", "KOSDAQ"})
    void 한쪽_지수만_있는_날짜가_있으면_알리고_아무것도_저장하지_않는다(Market missing) {
        api.remove(missing, MONDAY.plusDays(2));

        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY))
                .isInstanceOf(IncompleteDataException.class).hasMessageContaining("2026-01-07");

        assertThat(rows()).isEmpty();
    }

    @Test
    void 저장된_거래일이_이번_응답에_없으면_알리고_저장도_종목_호출도_하지_않는다() {
        collect.run(MONDAY, FRIDAY);
        List<String> first = rows();
        api.listedCalls.clear();
        api.stockQuoteCalls.clear();
        api.everyDay("200.25");
        api.remove(Market.KOSPI, MONDAY.plusDays(2));
        api.remove(Market.KOSDAQ, MONDAY.plusDays(2));

        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY))
                .isInstanceOf(IncompleteDataException.class).hasMessageContaining("2026-01-07");

        assertThat(rows()).isEqualTo(first);
        assertThat(api.listedCalls).isEmpty();
        assertThat(api.stockQuoteCalls).isEmpty();
    }

    @Test
    void 이후_지수가_없는_평일은_자료_없음으로_알리고_휴장일로_본_평일은_따로_남긴다(CapturedOutput output) {
        for (Market market : List.of(Market.KOSPI, Market.KOSDAQ)) {
            Stream.of(1, 3, 4).forEach(days -> api.remove(market, MONDAY.plusDays(days))); // 6일, 8일, 9일
        }

        collect.run(MONDAY.minusDays(1), TODAY);

        assertThat(noDataLogs(output)).contains("WARN", "2026-01-08", "2026-01-09")
                .doesNotContain("2026-01-06", "2026-01-10"); // 휴장일, 토요일
        assertThat(holidayLogs(output)).containsOnlyOnce("INFO").contains("2026-01-06")
                .doesNotContain("2026-01-04", "2026-01-08", "2026-01-09"); // 일요일, 아직 모르는 날
        assertThat(rows()).hasSize(4);
    }

    @Test
    void 이번에_받지_않았어도_DB에_이후_지수가_있으면_휴장일로_본다(CapturedOutput output) {
        collect.run(FRIDAY, FRIDAY);
        api.quotes = List.of();

        collect.run(MONDAY, MONDAY);

        assertThat(noDataLogs(output)).isEmpty();
        assertThat(holidayLogs(output)).contains("2026-01-05");
    }

    // ---- 날짜와 시간대

    @Test
    void 종료일은_한국의_오늘까지_된다() {
        collect.run(FRIDAY, TODAY); // GMT로는 아직 9일이다.
        assertThat(api.calls).hasSize(2);
        api.calls.clear();

        assertThatThrownBy(() -> collect.run(FRIDAY, TODAY.plusDays(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> collect.run(FRIDAY, MONDAY)).isInstanceOf(IllegalArgumentException.class);
        assertThat(api.calls).isEmpty();
    }

    @Test
    void 앱의_시계는_기본_시간대와_상관없이_한국_시간이다() {
        assertThat(context.getBeansOfType(Clock.class).values()).hasSize(2) // 앱의 시계와 테스트의 고정 시계
                .allMatch(clock -> clock.getZone().equals(SEOUL));
    }

    // ---- 잠금

    @Test
    void 수집_중에는_연결_하나가_잠금을_쥐고_두_번째_실행은_호출_없이_거절된다() {
        api.duringCall = () -> {
            assertThat(advisoryLocks()).isEqualTo(1);
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);
            int before = api.calls.size();
            assertThat(failureInOtherThread(MONDAY, FRIDAY)).isInstanceOf(CollectionAlreadyRunningException.class);
            // 날짜는 잠그기 전에 검사한다.
            assertThat(failureInOtherThread(FRIDAY, MONDAY)).isInstanceOf(IllegalArgumentException.class);
            assertThat(api.calls).hasSize(before);
            assertThat(advisoryLocks()).isEqualTo(1); // 거절된 실행이 남의 잠금을 풀지 않는다.
        };

        collect.run(MONDAY, FRIDAY);

        assertThat(api.calls).hasSize(2);
        assertThat(api.listedCalls).containsExactly(MONDAY, MONDAY.plusDays(1), MONDAY.plusDays(2),
                MONDAY.plusDays(3), FRIDAY);
        assertThat(rows()).hasSize(10);
    }

    @Test
    void 수집에_실패해도_다음_실행이_된다() {
        api.duringCall = () -> {
            throw new MarketDataUnavailableException("가짜 장애");
        };
        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY)).isInstanceOf(MarketDataUnavailableException.class);
        assertThat(advisoryLocks()).isZero();

        api.duringCall = () -> { };
        collect.run(MONDAY, FRIDAY);
        assertThat(rows()).hasSize(10);
    }

    @Test
    void 잠금_연결이_끊기면_저장하지_않고_멈추며_다음_실행은_된다() {
        // 연결이 실제로 끝날 때까지 최대 5초 기다린다.
        api.duringCall = () -> jdbc.queryForList(
                "SELECT pg_terminate_backend(pid, 5000) FROM pg_locks WHERE locktype = 'advisory'");
        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY)).isInstanceOf(CollectionLockLostException.class);
        assertThat(rows()).isEmpty();

        api.duringCall = () -> { };
        collect.run(MONDAY, FRIDAY);
        assertThat(rows()).hasSize(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT false", "SELECT 1 / 0 = 1"})
    void 연결은_살아_있는데_잠금을_풀지_못해도_다음_실행이_된다(String brokenUnlock, CapturedOutput output) {
        // 이 테스트의 컨테이너에서만 잠금 해제 함수를 바꾼다. 내장 함수는 덮어써도 원래대로 동작해 이름을 바꾼다.
        jdbc.execute("ALTER FUNCTION pg_catalog.pg_advisory_unlock(bigint) RENAME TO original_unlock");
        try {
            jdbc.execute("CREATE FUNCTION public.pg_advisory_unlock(bigint) RETURNS boolean LANGUAGE sql VOLATILE AS '"
                    + brokenUnlock + "'");
            collect.run(MONDAY, FRIDAY);
        } finally {
            jdbc.execute("DROP FUNCTION IF EXISTS public.pg_advisory_unlock(bigint)");
            jdbc.execute("ALTER FUNCTION pg_catalog.original_unlock(bigint) RENAME TO pg_advisory_unlock");
        }
        assertThat(output).contains("수집 잠금을 풀지 못해");
        // 풀은 버린 연결을 다른 스레드에서 닫는다.
        await().atMost(Duration.ofSeconds(10)).until(() -> advisoryLocks() == 0);

        collect.run(MONDAY, FRIDAY);
        assertThat(rows()).hasSize(10);
    }

    // ---- 수정계수. 가짜 시세는 날마다 종가 1050, 전일대비 -15라서 첫날 말고는 모두 기준가 1065인 사건이다.

    @Test
    void 모든_자료를_받은_뒤_같은_잠금과_한_트랜잭션에서_수정계수를_계산한다() {
        doAnswer(invocation -> {
            assertThat(api.stockQuoteCalls).hasSize(5);
            assertThat(api.listedCalls).hasSize(5);
            assertThat(advisoryLocks()).isEqualTo(1);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(failureInOtherThread(MONDAY, FRIDAY)).isInstanceOf(CollectionAlreadyRunningException.class);
            return invocation.callRealMethod();
        }).when(adjustments).refresh();

        collect.run(MONDAY, FRIDAY);

        verify(adjustments).refresh(); // 거절된 실행은 부르지 않는다.
        assertThat(api.listedCalls).hasSize(5);
        assertThat(adjustmentRows()).containsExactly("000010 2026-01-06 1065 1050", "000010 2026-01-07 1065 1050",
                "000010 2026-01-08 1065 1050", "000010 2026-01-09 1065 1050");
    }

    @Test
    void 받지_못한_날짜가_있으면_수정계수를_계산하지_않고_저장된_사건을_그대로_둔다() {
        collect.run(MONDAY, FRIDAY.minusDays(1));
        List<String> before = adjustmentRows();
        assertThat(before).hasSize(3);
        clearInvocations(adjustments);
        jdbc.update("UPDATE daily_price SET price_change = 0"); // 다시 계산하면 사건이 모두 없어진다.
        api.stockQuotes = date -> List.of();

        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY)).isInstanceOf(IncompleteDataException.class);

        verify(adjustments, never()).refresh();
        assertThat(adjustmentRows()).isEqualTo(before);
    }

    @Test
    void 지난_실행에서_빠진_거래일이_사이에_있으면_알리고_사건을_그대로_둔다() {
        화요일이_빠진_채_월요일만_받는다();
        // 지금 시세로는 나오지 않는 사건이라 다시 계산하면 없어진다.
        jdbc.update("INSERT INTO price_adjustment VALUES ('000010', ?, 500, 1000)", MONDAY);

        Throwable failure = catchThrowable(() -> collect.run(MONDAY.plusDays(2), MONDAY.plusDays(2)));

        assertThat(adjustmentRows()).containsExactly("000010 2026-01-05 500 1000");
        assertThat(failure).isInstanceOf(IncompleteDataException.class).hasMessageContaining("2026-01-06");
        assertThat(jdbc.queryForList("SELECT close_price::int FROM daily_price ORDER BY trade_date", Integer.class))
                .containsExactly(1000, 1210);
        assertThat(completedQuoteDates()).containsExactly(MONDAY, MONDAY.plusDays(2));
    }

    @Test
    void 빠진_거래일을_받으면_갱신하고_평소의_주가_변동은_사건으로_보지_않는다() {
        화요일이_빠진_채_월요일만_받는다();
        catchThrowable(() -> collect.run(MONDAY.plusDays(2), MONDAY.plusDays(2))); // 결과는 위 테스트가 본다.
        clearInvocations(adjustments);
        api.stockQuotes = CollectMarketDataTest::risingQuotes;

        collect.run(MONDAY.plusDays(1), MONDAY.plusDays(1));

        verify(adjustments).refresh();
        assertThat(completedQuoteDates()).containsExactly(MONDAY, MONDAY.plusDays(1), MONDAY.plusDays(2));
        assertThat(adjustmentRows()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"2026-01-09, 2026-01-05, 2026-01-08", "2026-01-05, 2026-01-06, 2026-01-09"})
    void 받은_기간의_앞이나_뒤에서_빠진_거래일은_갱신을_막지_않는다(LocalDate missing, LocalDate from, LocalDate to) {
        var quotes = api.stockQuotes;
        var listed = api.listed;
        api.stockQuotes = date -> List.of();
        api.listed = date -> List.of(); // 이력까지 완료되면 앞 기간을 받을 때 이력 때문에 실패한다.
        assertThatThrownBy(() -> collect.run(missing, missing)).isInstanceOf(IncompleteDataException.class);
        api.stockQuotes = quotes;
        api.listed = listed;

        collect.run(from, to);

        assertThat(adjustmentRows()).hasSize(3); // 받은 4일 가운데 첫날만 사건이 아니다.
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 지수가_없던_날이나_요청하지_않은_날이_사이에_있으면_알리고_다시_받으면_사건이_없다(boolean requested) {
        LocalDate tuesday = MONDAY.plusDays(1);
        LocalDate wednesday = MONDAY.plusDays(2);
        api.stockQuotes = CollectMarketDataTest::risingQuotes;
        api.tradingDays("100.5", MONDAY);
        collect.run(MONDAY, MONDAY);
        if (requested) {
            collect.run(tuesday, tuesday); // 아직 지수가 없어 0건으로 끝난다.
        }
        assertThat(rows()).hasSize(2);
        api.tradingDays("100.5", MONDAY, tuesday, wednesday);
        api.calls.clear();
        api.listedCalls.clear();
        api.stockQuoteCalls.clear();

        Throwable failure = catchThrowable(() -> collect.run(wednesday, wednesday));

        assertThat(adjustmentRows()).isEmpty();
        assertThat(failure).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("--from=2026-01-06 --to=2026-01-06");
        assertThat(api.calls).containsExactlyInAnyOrder("KOSPI 2026-01-06~2026-01-07", "KOSDAQ 2026-01-06~2026-01-07");
        assertThat(api.listedCalls).containsExactly(tuesday, wednesday); // 이력은 기간과 관계없이 빠진 날부터 받는다.
        assertThat(api.stockQuoteCalls).containsExactly(wednesday); // 시세는 요청한 날만 받는다.
        clearInvocations(adjustments);

        collect.run(tuesday, tuesday); // 안내한 기간

        verify(adjustments).refresh();
        assertThat(completedQuoteDates()).containsExactly(MONDAY, tuesday, wednesday);
        assertThat(adjustmentRows()).isEmpty();
    }

    @Test
    void 사이가_휴장일이면_다음_거래일_수집이_막히지_않고_갱신한다() {
        api.tradingDays("100.5", MONDAY, MONDAY.plusDays(2));
        collect.run(MONDAY, MONDAY);

        collect.run(MONDAY.plusDays(2), MONDAY.plusDays(2));

        assertThat(completedQuoteDates()).containsExactly(MONDAY, MONDAY.plusDays(2));
        assertThat(adjustmentRows()).containsExactly("000010 2026-01-07 1065 1050");
    }

    @Test
    void 저장된_것보다_앞의_기간을_받을_때는_요청한_기간만_받는다() {
        var listed = api.listed;
        api.listed = date -> List.of(); // 이력까지 완료되면 앞 기간을 받을 때 이력 때문에 실패한다.
        assertThatThrownBy(() -> collect.run(FRIDAY, FRIDAY)).isInstanceOf(IncompleteDataException.class);
        api.listed = listed;
        api.calls.clear();
        api.stockQuoteCalls.clear();

        collect.run(MONDAY, MONDAY.plusDays(1));

        assertThat(api.calls).containsExactlyInAnyOrder("KOSPI 2026-01-05~2026-01-06", "KOSDAQ 2026-01-05~2026-01-06");
        assertThat(api.stockQuoteCalls).containsExactly(MONDAY, MONDAY.plusDays(1));
    }

    @Test
    void 완료_기록이_없을_때_휴장일만_받아도_정상으로_끝난다() {
        api.quotes = List.of();

        collect.run(MONDAY, MONDAY);

        verify(adjustments).refresh();
        assertThat(completedQuoteDates()).isEmpty();
    }

    @Test
    void 수정계수_저장에_실패하면_이전_사건과_원본_시세가_남고_다음_실행은_된다() {
        collect.run(MONDAY, FRIDAY);
        List<String> before = adjustmentRows();
        assertThat(before).hasSize(4);
        jdbc.update("UPDATE daily_price SET price_change = 0 WHERE trade_date = ?", FRIDAY);
        var prices = jdbc.queryForList("SELECT * FROM daily_price ORDER BY trade_date");
        doAnswer(invocation -> {
            invocation.callRealMethod();
            assertThat(adjustmentRows()).hasSize(3); // 같은 트랜잭션에서는 바뀐 것이 보인다.
            throw new IllegalStateException("가짜 저장 오류");
        }).doCallRealMethod().when(adjustments).refresh();

        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY)).hasMessage("가짜 저장 오류");

        assertThat(adjustmentRows()).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT * FROM daily_price ORDER BY trade_date")).isEqualTo(prices);

        collect.run(MONDAY, FRIDAY);
        assertThat(adjustmentRows()).isEqualTo(before.subList(0, 3));
    }

    @Test
    void 자료를_모두_저장한_뒤_잠금을_잃으면_수정계수를_계산하지_않는다() {
        doAnswer(invocation -> { // 잠금은 저장하기 전에 확인하므로 마지막 날의 시세까지 저장된다.
            invocation.callRealMethod();
            jdbc.queryForList("SELECT pg_terminate_backend(pid, 5000) FROM pg_locks WHERE locktype = 'advisory'");
            return null;
        }).when(dailyPrices).save(eq(FRIDAY), any());

        assertThatThrownBy(() -> collect.run(MONDAY, FRIDAY)).isInstanceOf(CollectionLockLostException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_price", int.class)).isEqualTo(5);
        verify(adjustments, never()).refresh();
        assertThat(adjustmentRows()).isEmpty();
    }

    // ---- 명령

    @Test
    void 프로필이_없으면_수집_명령을_만들지_않는다() {
        assertThat(context.getBeanNamesForType(ApplicationRunner.class)).isEmpty();
    }

    @Test
    void 명령은_웹_서버_없이_수집하고_종료_코드_0으로_끝난다(@TempDir Path dir) throws Exception {
        Result result = runCommand(dir.resolve("log"));

        assertThat(result.output()).contains(FAKE_CALL).doesNotContain("Tomcat");
        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(rows()).hasSize(10);
    }

    @Test
    void 다른_앱이_수집_중이면_명령은_호출_없이_이유를_남기고_실패로_끝난다(@TempDir Path dir) {
        CompletableFuture<Result> second = new CompletableFuture<>();
        api.duringCall = () -> {
            if (!second.isDone()) {
                second.completeAsync(() -> runCommand(dir.resolve("log")), Runnable::run);
            }
        };

        collect.run(MONDAY, FRIDAY);

        assertThat(second.join().output()).contains("CollectionAlreadyRunningException").doesNotContain(FAKE_CALL);
        assertThat(second.join().exitCode()).isNotZero();
    }

    private record Result(int exitCode, String output) {
    }

    /** 앱의 main을 다른 프로세스로 실행한다. 외부 API와 시계만 가짜다. */
    private Result runCommand(Path log) {
        try {
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Duser.timezone=GMT", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                    "-cp", System.getProperty("java.class.path"), MarketLeadersApplication.class.getName(),
                    "--spring.profiles.active=collect", "--from=2026-01-05", "--to=2026-01-09",
                    "--spring.main.sources=" + Fakes.class.getName(), "--server.port=0")
                    .redirectErrorStream(true).redirectOutput(log.toFile());
            builder.environment().clear(); // 개발자 PC의 인증키와 DB 설정을 넘기지 않는다.
            builder.environment().putAll(Map.of("SPRING_DATASOURCE_URL", pool.getJdbcUrl(),
                    "SPRING_DATASOURCE_USERNAME", pool.getUsername(),
                    "SPRING_DATASOURCE_PASSWORD", pool.getPassword()));
            Process process = builder.start();
            try {
                assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("60초 안에 종료").isTrue();
                return new Result(process.exitValue(), Files.readString(log));
            } finally {
                process.destroyForcibly();
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private Throwable failureInOtherThread(LocalDate from, LocalDate to) {
        return CompletableFuture.supplyAsync(() -> catchThrowable(() -> collect.run(from, to))).join();
    }

    private int advisoryLocks() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND granted", int.class);
    }

    private List<String> rows() {
        return jdbc.queryForList("SELECT concat_ws(' ', index_code, trade_date, close_value) FROM market_index_daily"
                + " ORDER BY index_code, trade_date", String.class);
    }

    private List<String> adjustmentRows() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, trade_date, trim_scale(base_price),"
                + " trim_scale(prev_close)) FROM price_adjustment ORDER BY stock_code, trade_date", String.class);
    }

    private void 화요일이_빠진_채_월요일만_받는다() {
        api.stockQuotes = date -> date.equals(MONDAY.plusDays(1)) ? List.of() : risingQuotes(date);
        assertThatThrownBy(() -> collect.run(MONDAY, MONDAY.plusDays(1)))
                .isInstanceOf(IncompleteDataException.class).hasMessageContaining("2026-01-06");
    }

    /** 월요일부터 종가 1000, 1100, 1210이다. 전일대비가 종가 차이와 같아 기준가 변경이 없다. */
    private static List<StockQuote> risingQuotes(LocalDate date) {
        int day = (int) MONDAY.until(date, ChronoUnit.DAYS);
        BigDecimal close = new BigDecimal(List.of(1000, 1100, 1210).get(day));
        BigDecimal change = new BigDecimal(List.of(0, 100, 110).get(day));
        return List.of(new StockQuote(date, "000010", "KR7000010000", "가짜종목", Market.KOSPI, close, close, close,
                close, change, 1, 1, 1, 1));
    }

    private List<LocalDate> completedQuoteDates() {
        return jdbc.queryForList("SELECT base_date FROM collection_log WHERE dataset = 'STOCK_QUOTE' ORDER BY base_date",
                LocalDate.class);
    }

    private static String noDataLogs(CapturedOutput output) {
        return String.join("\n", output.getAll().lines().filter(line -> line.contains("자료 없음")).toList());
    }

    private static String holidayLogs(CapturedOutput output) {
        return String.join("\n", output.getAll().lines()
                .filter(line -> line.contains("INFO") && line.contains("휴장일")).toList());
    }

    // 다른 테스트가 자동으로 찾아 쓰지 않게 @TestConfiguration을 붙이지 않는다.
    static class Fakes {

        @Bean
        @Primary
        FakeClient fakeClient() {
            return new FakeClient();
        }

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-01-09T15:30:00Z"), SEOUL);
        }
    }

    static class FakeClient implements MarketDataClient {

        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<LocalDate> listedCalls = new CopyOnWriteArrayList<>();
        final List<LocalDate> stockQuoteCalls = new CopyOnWriteArrayList<>();
        volatile Runnable duringCall;
        volatile List<IndexQuote> quotes;
        volatile Function<LocalDate, List<ListedStock>> listed;
        volatile Function<LocalDate, List<StockQuote>> stockQuotes;

        FakeClient() {
            reset();
        }

        void reset() {
            calls.clear();
            listedCalls.clear();
            stockQuoteCalls.clear();
            duringCall = () -> { };
            everyDay("100.5");
            listed = date -> List.of(
                    new ListedStock(date, "000010", "KR7000000000", "가짜종목", Market.KOSPI, "가짜종목 주식회사"));
            stockQuotes = date -> List.of(quote(date, "000010", "가짜종목", Market.KOSPI));
        }

        /** 열이 뒤바뀌면 드러나도록 값이 모두 다르다. */
        static StockQuote quote(LocalDate date, String code, String name, Market market) {
            return new StockQuote(date, code, "KR7" + code + "000", name, market, new BigDecimal("1010"),
                    new BigDecimal("1090"), new BigDecimal("970"), new BigDecimal("1050"), new BigDecimal("-15"),
                    123_456, 9_000_000_001L, 3_000_000_002L, 3_150_000_000_003L);
        }

        /** 월요일부터 금요일까지 두 지수가 모두 있다. */
        void everyDay(String value) {
            tradingDays(value, MONDAY.datesUntil(TODAY).toArray(LocalDate[]::new));
        }

        void tradingDays(String value, LocalDate... dates) {
            quotes = Stream.of(Market.KOSPI, Market.KOSDAQ).flatMap(market -> Stream.of(dates)
                    .map(date -> new IndexQuote(market, date, new BigDecimal(value)))).toList();
        }

        void remove(Market market, LocalDate date) {
            quotes = quotes.stream().filter(q -> q.market() != market || !q.tradeDate().equals(date)).toList();
        }

        @Override
        public List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to) {
            calls.add(market + " " + from + "~" + to);
            called();
            return quotes.stream().filter(q -> q.market() == market
                    && !q.tradeDate().isBefore(from) && !q.tradeDate().isAfter(to)).toList();
        }

        @Override
        public List<ListedStock> fetchListedStocks(LocalDate date) {
            listedCalls.add(date);
            called();
            return listed.apply(date);
        }

        private void called() {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("API 호출 중 트랜잭션").isFalse();
            System.out.println(FAKE_CALL);
            duringCall.run();
        }

        @Override
        public List<StockQuote> fetchStockQuotes(LocalDate date) {
            stockQuoteCalls.add(date);
            called();
            return stockQuotes.apply(date);
        }
    }
}
