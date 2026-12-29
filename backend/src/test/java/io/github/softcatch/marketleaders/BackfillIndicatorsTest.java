package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.collector.application.BackfillIndicators;
import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.indicator.application.IndicatorItem;
import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import java.time.Duration;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 지난 날짜 채우기를 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다.
 *
 * <p>하루치 계산값과 그 날짜 뒤의 자료를 쓰지 않는지는 SaveDailyIndicatorsTest가 확인한다. 여기서는 매일 배치가 같은 날짜를 차례로
 * 공개한 결과와 비교한다.
 */
@SpringBootTest
@Import({PostgresTestConfiguration.class, BackfillIndicatorsTest.Fakes.class})
class BackfillIndicatorsTest {

    /** RS가 처음 나오는 날. */
    private static final int FIRST = 253;
    /** 매일 배치가 공개해 둔 최근 날짜. 채울 날짜는 253~258일이다. */
    private static final int PUBLISHED = 259;
    /** 자료는 받았지만 지수가 없어, 지수를 넣기 전에는 매일 배치가 처리하지 않는다. */
    private static final int NEXT = 260;
    private static final String STOCK = "000010";

    private static final Map<IndicatorItem, List<String>> COLUMNS = Map.of(
            IndicatorItem.RS, List.of("rs_score", "rs_rating"),
            IndicatorItem.NEW_HIGH, List.of("is_new_high", "high_gap_pct"),
            IndicatorItem.HIGH_LOW_52W, List.of("low_52w", "high_52w"),
            IndicatorItem.ABOVE_MA50, List.of("is_above_ma50"),
            IndicatorItem.VOLUME_RATIO, List.of("volume_ratio"));

    private static final List<String> ALERTS = new CopyOnWriteArrayList<>();
    /** 잠금이 한 번 풀린 직후에 한 번 실행한다. */
    private static final AtomicReference<Runnable> AFTER_RELEASE = new AtomicReference<>();

    @Autowired
    private BackfillIndicators backfill;
    @Autowired
    private PublishDailyIndicators publish;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    @Qualifier("postgresCollectionLock")
    private CollectionLock lock;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 최근_날짜_하나만_공개해_둔다() {
        openMarket(1, PUBLISHED);
        jdbc.update("INSERT INTO collection_log SELECT dataset, ?::date + n, 1, 1, now()"
                + " FROM unnest(ARRAY['STOCK_QUOTE', 'STOCK_TYPE_HISTORY']) dataset, generate_series(0, ?) n",
                day(1), NEXT - 1);
        stock(STOCK, 3);
        stock("000020", 5);
        stock("000030", 7);
        publish.run();
        assertThat(published()).containsExactly(day(PUBLISHED));
        ALERTS.clear();
    }

    @AfterEach
    void 비운다() {
        AFTER_RELEASE.set(null);
        for (String table : List.of("daily_indicator", "data_quality_check", "batch_run")) {
            jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT IF EXISTS fake_failure");
        }
        jdbc.execute("TRUNCATE batch_run, data_quality_check, daily_indicator, price_adjustment, market_index_daily,"
                + " collection_log, stock CASCADE");
    }

    @Test
    void 거래일_253일째부터_공개된_최근_날짜_앞까지_매일_배치와_같은_결과로_채우고_다시_실행해도_같다() {
        assertThat(backfill.run(day(1), day(NEXT)).published()).isEqualTo(days(FIRST, PUBLISHED - 1));
        List<String> filled = saved();

        assertThat(backfill.run(day(1), day(NEXT)).published()).isEmpty();

        assertThat(saved()).isEqualTo(filled).isEqualTo(savedByDailyBatch());
    }

    @Test
    void 매일_배치가_공개한_날짜가_없으면_시작하지_않는다() {
        clearResults();

        assertThatThrownBy(() -> backfill.run(day(1), day(NEXT))).isInstanceOf(IllegalStateException.class);

        assertThat(saved()).isEmpty();
    }

    /** 셋 가운데 하나라도 따로 커밋하면 실패한 날짜에 무언가 남는다. */
    @ParameterizedTest
    @ValueSource(strings = {"daily_indicator", "data_quality_check", "batch_run"})
    void 중간_날짜에서_실패하면_그_날짜는_남지_않고_다시_실행하면_이어서_해_한_번에_끝낸_결과와_같다(String table) {
        jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT fake_failure CHECK (trade_date <> '" + day(255) + "')");

        assertThatThrownBy(() -> backfill.run(day(1), day(NEXT))).hasStackTraceContaining("fake_failure");

        assertThat(savedDates()).containsExactly(day(253), day(254), day(PUBLISHED));

        jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT fake_failure");
        assertThat(backfill.run(day(1), day(NEXT)).published()).isEqualTo(days(255, PUBLISHED - 1));
        assertThat(saved()).isEqualTo(savedByDailyBatch());
    }

    @Test
    void 검사에_걸리면_보류로_남기고_멈춰_한_번_알리며_매일_배치는_계속하고_풀면_이어서_채운다() {
        jdbc.update("UPDATE daily_price SET low_price = close_price + 1 WHERE stock_code = ? AND trade_date = ?",
                STOCK, day(255));

        var result = backfill.run(day(1), day(NEXT));

        assertThat(result.published()).containsExactly(day(253), day(254));
        assertThat(result.held()).isEqualTo(day(255));
        assertThat(savedDates()).containsExactly(day(253), day(254), day(255), day(PUBLISHED));
        assertThat(published()).containsExactly(day(253), day(254), day(PUBLISHED));
        assertThat(ALERTS).singleElement().asString().contains(day(255).toString())
                .containsAnyOf("모순", "INCONSISTENT_PRICE");

        openMarket(NEXT, NEXT);
        assertThat(publish.run()).isEqualTo(new PublishDailyIndicators.Result(List.of(day(NEXT)), null));

        jdbc.update("UPDATE batch_run SET status = 'COMPLETED', release_reason = '가짜 이유', released_at = now()"
                + " WHERE trade_date = ?", day(255));
        assertThat(backfill.run(day(1), day(PUBLISHED - 1)).published()).isEqualTo(days(256, PUBLISHED - 1));
    }

    /** 첫 날짜 뒤에 매일 배치가 끼어들고, 그다음 날짜 뒤에는 수집이 잠금을 쥔다. 기간 내내 잠그면 끼어들지 못한다. */
    @Test
    void 날짜_사이에_매일_배치가_끼어들고_잠금을_뺏기면_멈추며_다시_실행한_결과가_차례로_실행한_결과와_같다() {
        openMarket(NEXT, NEXT);
        AtomicReference<CollectionLock.Held> collecting = new AtomicReference<>();
        AFTER_RELEASE.set(() -> {
            publish.run();
            AFTER_RELEASE.set(() -> collecting.set(lock.acquire()));
        });

        try {
            assertThatThrownBy(() -> backfill.run(day(1), day(PUBLISHED - 1)))
                    .isInstanceOf(CollectionAlreadyRunningException.class);
        } finally {
            if (collecting.get() != null) {
                collecting.get().close();
            }
        }
        assertThat(published()).contains(day(NEXT)).doesNotContain(day(PUBLISHED - 1));

        backfill.run(day(1), day(PUBLISHED - 1));

        assertThat(saved()).isEqualTo(savedByDailyBatch());
    }

    /** 둘 다 그 날짜의 완료 기록은 있다. 앞은 갱신 전에 실패한 수집, 뒤는 앞선 하루를 받지 못한 수집이다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 수집이_중간에_실패해_기준가_변경이_갱신되지_않았으면_계산하지_않고_수집이_끝나면_계산한다(boolean allReceived) {
        if (allReceived) { // 200일에 액면분할이 있었다.
            jdbc.update("UPDATE daily_price SET price_change = price_change + 50 WHERE stock_code = ? AND trade_date = ?",
                    STOCK, day(200));
        } else {
            jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = ?", day(200));
        }
        List<String> before = saved();

        assertThatThrownBy(() -> backfill.run(day(1), day(NEXT))).isInstanceOf(IncompleteDataException.class);
        assertThat(saved()).isEqualTo(before);

        jdbc.update("INSERT INTO collection_log VALUES ('STOCK_QUOTE', ?, 1, 1, now()) ON CONFLICT DO NOTHING", day(200));
        refresh();
        assertThat(backfill.run(day(1), day(NEXT)).published()).isEqualTo(days(FIRST, PUBLISHED - 1));
    }

    /**
     * 다시 받은 날의 완료 기록은 새 시각으로 바뀐다. 종류 이력은 그날부터 끝까지 다시 받아야 한다.
     * 기준가 변경은 6일에 생겨 252거래일 뒤인 258일까지만 영향을 준다.
     */
    @ParameterizedTest
    @CsvSource({"시세, 255, 255, 259", "기준가 변경, 6, 253, 258", "종목 종류, 256, 256, 259"})
    void 과거_자료를_다시_받으면_저절로_계산하지_않고_범위를_알리며_다시_계산하면_처음부터_한_결과와_같다(
            String changed, int changedDay, int from, int to) {
        backfill.run(day(1), day(NEXT));
        assertThat(backfill.findOutdated()).isEmpty();
        List<String> before = saved();

        switch (changed) {
            // 시가총액은 그대로 두어 검사 결과도 달라진다.
            case "시세" -> jdbc.update("UPDATE daily_price SET close_price = close_price + 1, volume = volume * 2"
                    + " WHERE stock_code = ? AND trade_date = ?", STOCK, day(changedDay));
            case "기준가 변경" -> jdbc.update("UPDATE daily_price SET price_change = price_change + 50"
                    + " WHERE stock_code = ? AND trade_date = ?", STOCK, day(changedDay));
            default -> jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, 'FUND', '가짜 투자회사')",
                    STOCK, day(changedDay));
        }
        refresh();
        if (changed.equals("종목 종류")) {
            jdbc.update("UPDATE collection_log SET completed_at = clock_timestamp()"
                    + " WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= ?", day(changedDay));
        } else {
            received(changedDay);
        }

        assertThat(backfill.run(day(1), day(NEXT)).published()).isEmpty();
        assertThat(saved()).isEqualTo(before);
        assertThat(backfill.findOutdated()).isEqualTo(days(from, to));

        backfill.recalculate(day(from), day(to), EnumSet.allOf(IndicatorItem.class));

        assertThat(backfill.findOutdated()).isEmpty();
        assertThat(saved()).isNotEqualTo(before).isEqualTo(savedByDailyBatch());
    }

    /** 일부만 다시 계산한 날짜를 끝난 것으로 보면 나머지 열이 옛 값인 것을 알 수 없다. */
    @ParameterizedTest
    @EnumSource(IndicatorItem.class)
    void 고른_항목의_열만_다시_채우고_자료가_바뀐_날짜라는_표시는_남긴다(IndicatorItem item) {
        backfill.run(day(255), day(255));
        List<String> others = COLUMNS.entrySet().stream().filter(entry -> entry.getKey() != item)
                .flatMap(entry -> entry.getValue().stream()).toList();
        List<String> calculated = values(COLUMNS.get(item));
        jdbc.update("UPDATE daily_indicator SET rs_score = 12345, rs_rating = 42, is_new_high = NOT is_new_high,"
                + " high_gap_pct = 77, low_52w = 1, high_52w = 99999, is_above_ma50 = NOT is_above_ma50,"
                + " volume_ratio = 88 WHERE trade_date = ?", day(255));
        List<String> untouched = values(others);
        assertThat(values(COLUMNS.get(item))).doesNotContainAnyElementsOf(calculated);
        received(255);

        backfill.recalculate(day(255), day(255), Set.of(item));

        assertThat(values(COLUMNS.get(item))).isEqualTo(calculated);
        assertThat(values(others)).isEqualTo(untouched);
        assertThat(backfill.findOutdated()).contains(day(255));
    }

    @Test
    void 기간을_지정하면_그_날짜만_채우고_하루치_시간과_전체_예상_시간을_알려준다() {
        var result = backfill.run(day(254), day(255));

        assertThat(result.published()).containsExactly(day(254), day(255));
        assertThat(savedDates()).containsExactly(day(254), day(255), day(PUBLISHED));
        assertThat(result.perDate()).isGreaterThan(Duration.ZERO);
        assertThat(result.estimatedTotal()).isEqualTo(result.perDate().multipliedBy(6)); // 253~258일
    }

    // ---- 도구

    /** 지금 자료로 매일 배치가 253일부터 차례로 공개한 결과. 저장된 결과를 지우고 다시 만든다. */
    private List<String> savedByDailyBatch() {
        clearResults();
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, 'COMPLETED', now())",
                day(FIRST - 1));
        publish.run();
        jdbc.update("DELETE FROM batch_run WHERE trade_date = ?", day(FIRST - 1));
        return saved();
    }

    private void clearResults() {
        jdbc.execute("TRUNCATE batch_run, data_quality_check, daily_indicator");
    }

    /** 저장된 지표, 검사 결과, 공개 표시의 모든 값. 끝난 시각만 뺀다. */
    private List<String> saved() {
        return jdbc.queryForList("""
                SELECT row_text FROM (
                    SELECT trade_date, 'indicator ' || i::text AS row_text FROM daily_indicator i
                    UNION ALL SELECT trade_date, 'check ' || c::text FROM data_quality_check c
                    UNION ALL SELECT trade_date, 'run ' || trade_date || ' ' || status FROM batch_run
                ) saved ORDER BY trade_date, row_text
                """, String.class);
    }

    /** 지표, 검사 결과, 공개 표시 가운데 하나라도 있는 날짜. */
    private List<LocalDate> savedDates() {
        return jdbc.queryForList("""
                SELECT trade_date FROM daily_indicator UNION SELECT trade_date FROM data_quality_check
                UNION SELECT trade_date FROM batch_run ORDER BY 1
                """, LocalDate.class);
    }

    private List<LocalDate> published() {
        return jdbc.queryForList("SELECT trade_date FROM batch_run WHERE status = 'COMPLETED' ORDER BY trade_date",
                LocalDate.class);
    }

    /** 255일의 종목마다 고른 열의 값. */
    private List<String> values(List<String> columns) {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, " + String.join(", ", columns)
                + ") FROM daily_indicator WHERE trade_date = ? ORDER BY stock_code", String.class, day(255));
    }

    private void openMarket(int from, int to) {
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, ?) n", day(from), to - from);
    }

    /** 그날의 시세를 다시 받았다. */
    private void received(int day) {
        jdbc.update("UPDATE collection_log SET completed_at = clock_timestamp()"
                + " WHERE dataset = 'STOCK_QUOTE' AND base_date = ?", day(day));
    }

    private void refresh() {
        transaction.executeWithoutResult(status -> adjustments.refresh());
    }

    /** 1일부터 260일까지 날마다 값이 다르고 기준가 변경이 없는 시세. */
    private void stock(String code, int step) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSDAQ', 'COMMON')", code);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, 'COMMON', '가짜 법인')", code, day(1));
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                SELECT ?, ?::date + n, 'KOSDAQ', close, close + 5, close - 5, close,
                       close - lag(close, 1, close) OVER (ORDER BY n), 1000 + close * n, 1, 7, close * 7
                FROM (SELECT n, 100 + n * ? % 17 AS close FROM generate_series(0, ?) n) price
                """, code, day(1), step, NEXT - 1);
    }

    private static List<LocalDate> days(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(BackfillIndicatorsTest::day).toList();
    }

    /** 1은 2025-01-01이다. 주말도 거래일로 친다. */
    private static LocalDate day(int day) {
        return LocalDate.of(2024, 12, 31).plusDays(day);
    }

    // 다른 테스트가 자동으로 찾아 쓰지 않게 @TestConfiguration을 붙이지 않는다.
    static class Fakes {

        @Bean
        @Primary
        OperatorChannel fakeChannel() {
            return ALERTS::add;
        }

        /** 실제 잠금을 그대로 쓰되, 풀린 직후에 다른 작업을 끼워 넣을 수 있게 한다. */
        @Bean
        @Primary
        CollectionLock interruptibleLock(@Qualifier("postgresCollectionLock") CollectionLock real) {
            return () -> {
                CollectionLock.Held held = real.acquire();
                return new CollectionLock.Held() {
                    @Override
                    public void verify() {
                        held.verify();
                    }

                    @Override
                    public void close() {
                        held.close();
                        Runnable next = AFTER_RELEASE.getAndSet(null);
                        if (next != null) {
                            next.run();
                        }
                    }
                };
            };
        }
    }
}
