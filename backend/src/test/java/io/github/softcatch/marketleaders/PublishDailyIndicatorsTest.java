package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators;
import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators.Result;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 밀린 날짜의 검사와 공개를 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
class PublishDailyIndicatorsTest {

    private static final String TRADED = "000010";
    private static final String HALTED = "000020";
    private static final String GONE = "000030";

    @Autowired
    private PublishDailyIndicators publish;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RestTestClient client;

    /** 거래일은 1~5일이다. 2일까지 공개해 3~5일이 밀려 있다. */
    @BeforeEach
    void 밀린_날짜를_둔다() {
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, 4) n", day(1));
        jdbc.update("INSERT INTO collection_log SELECT dataset, ?::date + n, 1, 1, now()"
                + " FROM unnest(ARRAY['STOCK_QUOTE', 'STOCK_TYPE_HISTORY']) dataset, generate_series(0, 4) n", day(1));
        // 1일의 보류는 공개된 최근 날짜보다 앞이라 매일 처리를 멈추지 않는다.
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " VALUES (?, 'HELD', now()), (?, 'COMPLETED', now())", day(1), day(2));

        type(TRADED, 1, "COMMON");
        quote(TRADED, 1, 5);
        type(HALTED, 1, "COMMON");
        quote(HALTED, 1, 5);
        jdbc.update("UPDATE daily_price SET open_price = NULL, high_price = NULL, low_price = NULL, volume = 0"
                + " WHERE stock_code = ?", HALTED);
        type(GONE, 1, "COMMON");
        type(GONE, 4, "UNKNOWN"); // 4일에 빠진 종목은 5일에 세지 않는다.
        quote(GONE, 1, 3);

        // 산업군 값은 공개된 최근 날짜까지 있다.
        jdbc.update("INSERT INTO sector_category (name) VALUES ('전기')");
        jdbc.update("INSERT INTO sector (category_id, name) SELECT category_id, '반도체' FROM sector_category");
        jdbc.update("INSERT INTO stock_sector SELECT stock_code, sector_id FROM stock, sector");
        jdbc.update("INSERT INTO sector_daily (sector_id, market_scope, trade_date, index_value, stock_count)"
                + " SELECT sector_id, scope, ?::date + n, CASE WHEN scope <> 'KOSPI' THEN 100 END,"
                + " CASE WHEN scope <> 'KOSPI' THEN 3 ELSE 0 END"
                + " FROM sector, unnest(ARRAY['ALL', 'KOSPI', 'KOSDAQ']) scope, generate_series(0, 1) n", day(1));
    }

    @AfterEach
    void 비운다() {
        for (String table : List.of("daily_indicator", "data_quality_check", "batch_run", "sector_daily")) {
            jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT IF EXISTS fake_failure");
        }
        jdbc.execute("TRUNCATE sector_daily, stock_sector, sector, sector_category, batch_run, data_quality_check,"
                + " daily_indicator, price_adjustment, market_index_daily,"
                + " collection_log, stock CASCADE");
    }

    @Test
    void 검사를_통과한_밀린_날짜를_지표와_검사_결과와_산업군_값과_함께_오래된_순서로_공개한다() {
        assertThat(publish.run()).isEqualTo(new Result(List.of(day(3), day(4), day(5)), null));

        assertThat(saved()).containsExactly("3 COMPLETED 지표 3 검사 4 산업군 3",
                "4 COMPLETED 지표 2 검사 4 산업군 3", "5 COMPLETED 지표 2 검사 4 산업군 3");
    }

    /** 넷 가운데 하나라도 따로 커밋하면 4일에 무언가 남는다. */
    @ParameterizedTest
    @ValueSource(strings = {"daily_indicator", "data_quality_check", "batch_run", "sector_daily"})
    void 저장_중_실패한_날짜는_아무것도_남지_않고_멈추며_다시_실행하면_그_날짜부터_이어서_한다(String table) {
        jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT fake_failure CHECK (trade_date <> '" + day(4)
                + "') NOT VALID");

        assertThatThrownBy(() -> publish.run()).hasStackTraceContaining("fake_failure");

        assertThat(saved()).containsExactly("3 COMPLETED 지표 3 검사 4 산업군 3", "4 - 지표 0 검사 0 산업군 0",
                "5 - 지표 0 검사 0 산업군 0");

        jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT fake_failure");
        assertThat(publish.run()).isEqualTo(new Result(List.of(day(4), day(5)), null));
    }

    @Test
    void 보류된_날짜는_산업군_값까지_남고_SQL로_풀_때까지_멈추며_풀면_다음_거래일부터_이어서_한다() {
        jdbc.update("UPDATE daily_price SET low_price = 101 WHERE stock_code = ? AND trade_date = ?", TRADED, day(4));

        assertThat(publish.run()).isEqualTo(new Result(List.of(day(3)), day(4)));

        // 다시 계산하면 통과할 시세로 고쳐도 보류가 그대로다.
        jdbc.update("UPDATE daily_price SET low_price = 100 WHERE stock_code = ? AND trade_date = ?", TRADED, day(4));
        assertThat(publish.run()).isEqualTo(new Result(List.of(), day(4)));
        assertThat(saved()).containsExactly("3 COMPLETED 지표 3 검사 4 산업군 3", "4 HELD 지표 2 검사 4 산업군 3",
                "5 - 지표 0 검사 0 산업군 0");

        assertThat(jdbc.update("UPDATE batch_run SET status = 'COMPLETED', release_reason = '원본 확인, 정상',"
                + " released_at = now() WHERE trade_date = ? AND status = 'HELD'", day(4))).isEqualTo(1);
        assertThat(publish.run()).isEqualTo(new Result(List.of(day(5)), null));
        assertThat(saved()).containsExactly("3 COMPLETED 지표 3 검사 4 산업군 3", "4 COMPLETED 지표 2 검사 4 산업군 3",
                "5 COMPLETED 지표 2 검사 4 산업군 3");
    }

    /** 5일은 종목 목록만 받아 4일까지 공개된다. 분류표에 없는 000040은 산업군과 목록 어느 쪽에서도 세지 않는다. */
    @Test
    void 다음_날_목록에서_빠진_종목이_있어도_산업군의_종목_수와_sectorId로_조회한_개수가_같다() {
        jdbc.update("DELETE FROM market_index_daily WHERE trade_date = ?", day(5));
        jdbc.update("DELETE FROM daily_price WHERE trade_date = ?", day(5));
        type(TRADED, 5, "UNKNOWN");
        // 대표 종목은 앞 거래일이 252일 있어야 저장되고, 대표 종목이 없는 산업군은 목록에 나오지 않는다.
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date - n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(1, 252) n", day(1));
        jdbc.update("INSERT INTO sector_daily (sector_id, market_scope, trade_date, index_value, stock_count)"
                + " SELECT sector_id, market_scope, trade_date - n, index_value, stock_count"
                + " FROM sector_daily, generate_series(1, 252) n WHERE trade_date = ?", day(1));
        jdbc.update("UPDATE daily_price SET market = 'KOSPI' WHERE stock_code = ?", HALTED);
        type("000040", 1, "COMMON");
        quote("000040", 1, 4);
        assertThat(publish.run().published()).containsExactly(day(3), day(4));

        // GONE은 3일까지만 있다.
        assertSameCount("market=ALL", 2);
        assertSameCount("market=KOSPI", 1);
        assertSameCount("market=KOSDAQ", 1);
        assertSameCount("market=ALL&date=" + day(3), 3);
    }

    @Test
    void 공개한_날짜가_없으면_가장_최근_거래일_하나만_처리한다() {
        jdbc.execute("TRUNCATE batch_run");

        assertThat(publish.run()).isEqualTo(new Result(List.of(day(5)), null));
    }

    @ParameterizedTest
    @CsvSource({"9, 4, true", "10, 4, false", "1, 5, false"})
    void 하루에_10개가_빠지거나_빠진_종목에_그날_시세가_있으면_보류한다(int count, int lastQuote, boolean passed) {
        missing(count, lastQuote);

        publish.run();

        assertChecked("MISSING_STOCK", passed);
    }

    @Nested
    @TestPropertySource(properties = "market-leaders.quality.missing-stock-limit=2")
    class 빠짐_기준을_2개로_바꾸면 {

        @Test
        void 두_개만_빠져도_보류한다() {
            missing(2, 4);

            publish.run();

            assertChecked("MISSING_STOCK", false);
        }
    }

    @ParameterizedTest
    @CsvSource({"99, 110, 100, 105", "111, 110, 100, 105", "105, 110, 100, 99", "105, 110, 100, 111",
            ", 110, 100, 105", "105, , 100, 105", "105, 110, , 105", "105, , , 105"})
    void 시가나_종가가_저가와_고가_사이를_벗어나거나_시가_고가_저가_중_일부만_비면_보류한다(
            Integer open, Integer high, Integer low, int close) {
        jdbc.update("UPDATE daily_price SET open_price = ?, high_price = ?, low_price = ?, close_price = ?,"
                + " market_cap = ? * listed_shares WHERE stock_code = ? AND trade_date = ?",
                open, high, low, close, close, TRADED, day(5));

        publish.run();

        assertChecked("INCONSISTENT_PRICE", false);
    }

    @Test
    void 원본_시가총액이_다르거나_기준가가_바뀐_날은_공개하고_건수를_남긴다() {
        jdbc.update("UPDATE daily_price SET market_cap = market_cap + 1 WHERE trade_date = ?", day(5));
        // 4일과 5일에 하나씩 생긴다. 기준가 90, 직전 종가 100
        jdbc.update("UPDATE daily_price SET price_change = 10 WHERE stock_code = ? AND trade_date >= ?", TRADED, day(4));
        transaction.executeWithoutResult(status -> adjustments.refresh());

        assertThat(publish.run().published()).contains(day(5));

        assertThat(jdbc.queryForList("SELECT check_name || ' ' || failed_count FROM data_quality_check"
                + " WHERE trade_date = ? AND check_name IN ('MARKET_CAP', 'PRICE_ADJUSTMENT') ORDER BY check_name",
                String.class, day(5))).containsExactly("MARKET_CAP 2", "PRICE_ADJUSTMENT 1");
    }

    // ---- 도구

    /** 산업군은 하나뿐이다. */
    private void assertSameCount(String query, int expected) {
        String sectors = get("/api/sectors?" + query);
        assertThat(JsonPath.<List<Integer>>read(sectors, "$.data.sectors[*].stockCount")).containsExactly(expected);
        int id = JsonPath.read(sectors, "$.data.sectors[0].id");
        assertThat(JsonPath.<Integer>read(get("/api/stocks?sectorId=" + id + "&" + query), "$.data.totalCount"))
                .isEqualTo(expected);
    }

    private String get(String uri) {
        byte[] body = client.get().uri(uri).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    /** 5일의 검사 결과와, 그 결과에 맞는 공개 여부. */
    private void assertChecked(String check, boolean passed) {
        assertThat(jdbc.queryForObject("SELECT passed FROM data_quality_check WHERE trade_date = ? AND check_name = ?",
                boolean.class, day(5), check)).isEqualTo(passed);
        assertThat(jdbc.queryForObject("SELECT status FROM batch_run WHERE trade_date = ?", String.class, day(5)))
                .isEqualTo(passed ? "COMPLETED" : "HELD");
    }

    /** 5일에 목록에서 빠진 종목들. 종류와 관계없이 세는지 보려고 보통주가 아닌 종목으로 둔다. */
    private void missing(int count, int lastQuote) {
        for (int i = 0; i < count; i++) {
            String code = "1000" + (10 + i);
            type(code, 1, "FUND");
            type(code, 5, "UNKNOWN");
            quote(code, 1, lastQuote);
        }
    }

    /** from일부터 to일까지 모든 가격이 100인 시세. */
    private void quote(String code, int from, int to) {
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                SELECT ?, ?::date + n, 'KOSDAQ', 100, 100, 100, 100, 0, 10, 1000, 7, 700 FROM generate_series(0, ?) n
                """, code, day(from), to - from);
    }

    private void type(String code, int from, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSDAQ', 'COMMON') ON CONFLICT DO NOTHING", code);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, day(from), type,
                type.equals("UNKNOWN") ? null : "가짜 법인");
    }

    /** 밀린 날짜마다 공개 표시와 저장된 지표, 검사 결과, 산업군 값의 수. */
    private List<String> saved() {
        return List.of(3, 4, 5).stream().map(n -> n + " " + jdbc.queryForObject("""
                SELECT coalesce((SELECT status FROM batch_run WHERE trade_date = day), '-')
                    || ' 지표 ' || (SELECT count(*) FROM daily_indicator WHERE trade_date = day)
                    || ' 검사 ' || (SELECT count(*) FROM data_quality_check WHERE trade_date = day)
                    || ' 산업군 ' || (SELECT count(*) FROM sector_daily WHERE trade_date = day)
                FROM (SELECT ?::date AS day) d
                """, String.class, day(n))).toList();
    }

    /** 1은 2025-01-01이다. 주말도 거래일로 친다. */
    private static LocalDate day(int day) {
        return LocalDate.of(2024, 12, 31).plusDays(day);
    }
}
