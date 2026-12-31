package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.indicator.application.SaveDailyIndicators;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 하루치 종목 지표의 계산과 저장을 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
class SaveDailyIndicatorsTest {

    private static final String NEW_HIGH = "000010";
    private static final String OLD_HIGH = "000020";
    private static final String SPLIT = "000030";
    private static final String DAYS_50 = "000040";
    private static final String DAYS_49 = "000050";
    private static final String HALTED = "000060";
    private static final String SPAC = "000070";
    private static final String NO_QUOTE = "000080";

    /** 253번째 거래일. 직전 252거래일은 1~252일, 오늘을 포함한 252거래일은 2~253일이다. */
    private static final int TODAY = 253;

    /** 코드, RS 점수, RS, 신고가, 남은 거리, 52주 최저가, 52주 최고가, 50일선 위, 거래량 배율. */
    private static final List<String> EXPECTED = List.of(
            // 오늘 고가 125가 신고가. 거리는 직전 최고가 100과 종가 90으로 10%다. 125로 구하면 28%다.
            "000010 -0.1 1 true 10 80 125 false 3",
            // 1일의 고가 200은 직전 최고가에만 든다. (200 - 120) / 200
            "000020 0.2 99 false 40 100 120 true 0.5",
            // 분할 전 1000원, 10주를 100원, 100주로 고쳐 계산한다.
            "000030 0.1 50 true 0 100 110 true 2",
            "000040 - - - - 100 110 true 1",
            "000050 - - - - 100 110 - 1",
            "000060 - - - - - - - -");

    @Autowired
    private SaveDailyIndicators indicators;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private CollectionLock lock;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RestTestClient client;

    @BeforeEach
    void 시세를_둔다() {
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, ?) n", day(1), TODAY);
        jdbc.update("INSERT INTO collection_log SELECT dataset, ?::date + n, 1, 1, now()"
                + " FROM unnest(ARRAY['STOCK_QUOTE', 'STOCK_TYPE_HISTORY']) dataset, generate_series(0, ?) n",
                day(1), TODAY);

        type(NEW_HIGH, 1, "COMMON");
        save(NEW_HIGH, 1, 1, 100, 50, 100, 0, 100); // 저가 50은 오늘을 포함한 252거래일보다 하루 앞이다.
        save(NEW_HIGH, 2, 252, 100, 100, 100, 0, 100);
        save(NEW_HIGH, TODAY, TODAY, 125, 80, 90, -10, 300);

        type(OLD_HIGH, 1, "COMMON");
        save(OLD_HIGH, 1, 1, 200, 100, 100, 0, 100);
        save(OLD_HIGH, 2, 252, 100, 100, 100, 0, 100);
        save(OLD_HIGH, TODAY, TODAY, 120, 120, 120, 20, 50);

        type(SPLIT, 1, "COMMON");
        save(SPLIT, 1, 242, 1000, 1000, 1000, 0, 10);
        save(SPLIT, 243, 252, 100, 100, 100, 0, 100); // 기준가 100, 직전 종가 1000
        save(SPLIT, TODAY, TODAY, 110, 110, 110, 10, 200);

        type(DAYS_50, 1, "SPAC");
        type(DAYS_50, 204, "COMMON"); // 합병한 날부터 세어 오늘이 50거래일째다.
        save(DAYS_50, 1, 203, 9000, 1, 5000, 0, 7);
        save(DAYS_50, 204, 252, 100, 100, 100, 0, 100);
        save(DAYS_50, TODAY, TODAY, 110, 110, 110, 10, 100);

        type(DAYS_49, 205, "COMMON");
        save(DAYS_49, 205, 252, 100, 100, 100, 0, 100);
        save(DAYS_49, TODAY, TODAY, 110, 110, 110, 10, 100);

        type(HALTED, 252, "COMMON");
        save(HALTED, 252, TODAY, null, null, 100, 0, 0);

        type(SPAC, 1, "SPAC");
        save(SPAC, 1, TODAY, 100, 100, 100, 0, 100);

        type(NO_QUOTE, 1, "COMMON");
        save(NO_QUOTE, 1, 252, 100, 100, 100, 0, 100);
        refresh();
    }

    @AfterEach
    void 비운다() {
        jdbc.execute("ALTER TABLE daily_indicator DROP CONSTRAINT IF EXISTS fake_failure");
        jdbc.execute("TRUNCATE batch_run, daily_indicator, price_adjustment, market_index_daily, collection_log, stock CASCADE");
    }

    @Test
    void 그날_시세가_있는_서비스_대상의_지표를_저장하고_구할_수_없는_값은_NULL이다() {
        indicators.run(day(TODAY));

        assertThat(rows(TODAY)).isEqualTo(EXPECTED);
    }

    /** 액면분할, 합병, 봉이 모자란 종목이 섞여 있다. 3, 2, 1, 0.5는 저장된 값과 딱 같다. */
    @ParameterizedTest
    @ValueSource(strings = {"3", "2.01", "2", "1", "0.5"})
    void 조건_검색의_일봉_20일_평균_하루_배율은_저장된_거래량_배율로_거른_결과와_같다(String minRatio) {
        indicators.run(day(TODAY));
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, 'COMPLETED', now())", day(TODAY));

        byte[] body = client.post().uri("/api/screener").contentType(MediaType.APPLICATION_JSON)
                .body("{\"volume\": {\"interval\": \"day\", \"within\": 1, \"average\": 20, \"minRatio\": " + minRatio + "}}")
                .exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();

        assertThat(JsonPath.<List<String>>read(new String(body, StandardCharsets.UTF_8), "$.data.stocks[*].code"))
                .isNotEmpty().containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
                        "SELECT stock_code FROM daily_indicator WHERE volume_ratio >= ?::numeric", String.class, minRatio));
    }

    @Test
    void 뒤에_액면분할과_시세가_생겨도_그_날짜를_다시_계산한_값은_같다() {
        indicators.run(day(TODAY));
        for (String code : List.of(NEW_HIGH, OLD_HIGH, SPLIT, DAYS_50, DAYS_49)) {
            save(code, TODAY + 1, TODAY + 1, 999, 1, 10, 0, 9); // 기준가 10
        }
        refresh();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_adjustment WHERE trade_date = ?", int.class,
                day(TODAY + 1))).isEqualTo(5);

        indicators.run(day(TODAY));

        assertThat(rows(TODAY)).isEqualTo(EXPECTED);
    }

    @Test
    void 다시_실행하면_대상에서_빠진_종목의_행만_없어지고_다른_날짜는_그대로다() {
        indicators.run(day(TODAY - 1));
        List<String> yesterday = rows(TODAY - 1);
        assertThat(yesterday).isNotEmpty();
        indicators.run(day(TODAY));
        jdbc.update("UPDATE stock_type_history SET stock_type = 'FUND' WHERE stock_code = ?", HALTED);

        indicators.run(day(TODAY));

        assertThat(rows(TODAY)).isEqualTo(EXPECTED.subList(0, 5));
        assertThat(rows(TODAY - 1)).isEqualTo(yesterday);
    }

    @Test
    void 저장_중_실패하면_처음_저장하는_날짜는_비어_있고_저장된_날짜는_이전_값이_그대로다() {
        indicators.run(day(TODAY));
        jdbc.update("UPDATE daily_price SET volume = volume * 2 WHERE trade_date = ?", day(TODAY)); // 저장할 값이 달라진다.
        jdbc.execute("ALTER TABLE daily_indicator ADD CONSTRAINT fake_failure CHECK (stock_code <> '" + DAYS_49
                + "') NOT VALID");

        for (int day : List.of(TODAY - 1, TODAY)) {
            assertThatThrownBy(() -> indicators.run(day(day))).hasStackTraceContaining("fake_failure");
        }

        assertThat(rows(TODAY - 1)).isEmpty();
        assertThat(rows(TODAY)).isEqualTo(EXPECTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOCK_TYPE_HISTORY", "STOCK_QUOTE"})
    void 그_날짜의_완료_기록이_하나라도_없으면_저장하지_않고_날짜를_알린다(String dataset) {
        jdbc.update("DELETE FROM collection_log WHERE dataset = ? AND base_date = ?", dataset, day(TODAY));

        assertThatThrownBy(() -> indicators.run(day(TODAY))).hasMessageContaining(day(TODAY).toString());

        assertThat(rows(TODAY)).isEmpty();
    }

    @Test
    void 수집이_잠금을_잡고_있으면_저장하지_않는다() {
        try (var held = lock.acquire()) {
            assertThatThrownBy(() -> indicators.run(day(TODAY)))
                    .isInstanceOf(CollectionAlreadyRunningException.class);
        }

        assertThat(rows(TODAY)).isEmpty();
    }

    // ---- 도구

    /** from일부터 to일까지 값이 같은 시세. 고가와 저가가 null이면 거래가 없던 날이다. */
    private void save(String code, int from, int to, Integer high, Integer low, int close, int change, long volume) {
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                SELECT ?, ?::date + n, 'KOSDAQ', ?::numeric, ?::numeric, ?::numeric, ?, ?, ?, 1, 1, 1
                FROM generate_series(0, ?) n
                """, code, day(from), high, high, low, close, change, volume, to - from);
    }

    private void type(String code, int from, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSDAQ', 'COMMON') ON CONFLICT DO NOTHING", code);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, day(from), type, "가짜 법인 " + from);
    }

    private void refresh() {
        transaction.executeWithoutResult(status -> adjustments.refresh());
    }

    /** {@link #EXPECTED}와 같은 순서. NULL은 -로 쓴다. */
    private List<String> rows(int day) {
        return jdbc.queryForList("""
                SELECT concat_ws(' ', stock_code, coalesce(trim_scale(rs_score)::text, '-'),
                    coalesce(rs_rating::text, '-'), coalesce(is_new_high::text, '-'),
                    coalesce(trim_scale(high_gap_pct)::text, '-'), coalesce(trim_scale(low_52w)::text, '-'),
                    coalesce(trim_scale(high_52w)::text, '-'), coalesce(is_above_ma50::text, '-'),
                    coalesce(trim_scale(volume_ratio)::text, '-'))
                FROM daily_indicator WHERE trade_date = ? ORDER BY stock_code
                """, String.class, day(day));
    }

    /** 1은 2025-01-01이다. 주말도 거래일로 친다. */
    private static LocalDate day(int day) {
        return LocalDate.of(2024, 12, 31).plusDays(day);
    }
}
