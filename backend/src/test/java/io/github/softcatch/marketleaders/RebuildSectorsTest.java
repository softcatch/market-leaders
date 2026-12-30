package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators;
import io.github.softcatch.marketleaders.collector.domain.CollectionAlreadyRunningException;
import io.github.softcatch.marketleaders.collector.domain.CollectionLock;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.sector.application.RebuildSectors;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 산업군 전체 계산과 저장을 실제 PostgreSQL로 확인한다. 종목, 시세, 지표, 분류표는 모두 지어냈다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class RebuildSectorsTest {

    private static final Duration LIMIT = Duration.ofMinutes(1);
    /** 종목 지표가 있는 마지막 거래일. 지표는 253번째 거래일부터 있다. */
    private static final int LAST = 254;

    /** 0009X0은 DB에 없고, 000080은 확인했지만 미정이다. */
    private static final String CSV = """
            종목코드,대분류,산업군
            000010,전기,반도체
            000020,전기,반도체
            000030,전기,반도체
            0009X0,전기,반도체
            000040,의약,바이오
            000050,의약,바이오
            000060,의약,바이오
            000070,서비스,게임
            000071,서비스,게임
            000072,서비스,게임
            000080,,
            """;

    /** 분류를 바꾼 표. 000030의 산업군, 바이오의 대분류, 게임의 이름이 다르고 서비스 대상인 000080이 없다. */
    private static final String CHANGED_CSV = CSV.replace("000030,전기,반도체", "000030,헬스,바이오")
            .replace("의약", "헬스").replace("게임", "오락").replace("000080,,\n", "");

    /** 산업군, 시장 범위, 지수, 종목 수, RS, 순위, 대표 종목, 신고가 수, 거래량 배율, 50일선 위 종목 수. */
    private static final List<String> DAY_252 = List.of(
            "게임 ALL - 0 - - - - - -", // 그날 시세가 없다.
            "게임 KOSDAQ - 0 - - - - - -",
            "게임 KOSPI - 0 - - - - - -",
            "바이오 ALL 100 2 - - - - - -", // 000060은 아직 스팩이다.
            "바이오 KOSDAQ 100 2 - - - - - -",
            "바이오 KOSPI - 0 - - - - - -",
            "반도체 ALL 100 3 - - - - - -",
            "반도체 KOSDAQ 100 1 - - - - - -",
            "반도체 KOSPI 100 2 - - - - - -");

    private static final List<String> DAY_253 = List.of(
            "게임 ALL 120 3 - - 000070 0 1 0", // 마지막 지수 120에 잇는다. 252거래일 전이 첫 지수보다 앞이라 RS가 없다.
            "게임 KOSDAQ - 0 - - - - - -",
            "게임 KOSPI 120 3 - - 000070 0 1 0",
            "바이오 ALL 105 3 1 2 000050 0 1.5 1", // (10% + 0%) / 2. 합병 첫날인 000060은 뺀다.
            "바이오 KOSDAQ 105 3 99 1 000050 0 1.5 1", // 이 범위에는 혼자다.
            "바이오 KOSPI - 0 - - - - - -",
            "반도체 ALL 120 3 99 1 000020 2 1.5 2", // (10% + 30%) / 2. 거래량이 0인 000030은 뺀다.
            "반도체 KOSDAQ 100 1 - - 000030 0 0 0",
            "반도체 KOSPI 120 2 - - 000020 2 2.25 2");

    private static final List<String> DAY_254 = List.of(
            "게임 ALL 132 3 - - 000070 0 1 0",
            "게임 KOSDAQ - 0 - - - - - -",
            "게임 KOSPI 132 3 - - 000070 0 1 0",
            "바이오 ALL 110.25 2 - - 000050 0 2 0", // 상장폐지된 000040이 빠져 두 종목이다. (0% + 10%) / 2
            "바이오 KOSDAQ 110.25 2 - - 000050 0 2 0",
            "바이오 KOSPI - 0 - - - - - -",
            "반도체 ALL 114 3 99 1 000020 2 1.5 2", // (0% - 10%) / 2. 252거래일 전이 비어 있어 첫날의 지수로 RS를 구한다.
            "반도체 KOSDAQ 100 1 - - 000030 0 0 0",
            "반도체 KOSPI 114 2 - - 000020 2 2.25 2");

    @Autowired
    private RebuildSectors sectors;
    @Autowired
    private PublishDailyIndicators publish;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private CollectionLock lock;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 시세와_종목_지표를_둔다() {
        // 마지막 날 뒤에도 지수만 있는 거래일이 하루 있다.
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, ?) n", day(1), LAST);
        jdbc.update("INSERT INTO collection_log SELECT dataset, ?::date + n, 1, 1, now()"
                + " FROM unnest(ARRAY['STOCK_QUOTE', 'STOCK_TYPE_HISTORY']) dataset, generate_series(0, ?) n",
                day(1), LAST);
        // 보류된 날짜도 계산한다.
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, 'HELD', now())", day(LAST));

        // 000010~000030: 253일에 10%, 30%, 거래정지. 254일에 0%, -10%, 거래정지
        type("000010", 1, "COMMON");
        save("000010", "KOSPI", 1, 252, 100, 0, 1, 10);
        save("000010", "KOSPI", 253, 253, 110, 10, 1, 10);
        save("000010", "KOSPI", 254, 254, 110, 0, 1, 10);
        type("000020", 1, "COMMON");
        save("000020", "KOSPI", 1, 252, 100, 0, 1, 100);
        save("000020", "KOSPI", 253, 253, 130, 30, 1, 100);
        save("000020", "KOSPI", 254, 254, 117, -13, 1, 100);
        type("000030", 1, "COMMON");
        save("000030", "KOSDAQ", 1, 252, 100, 0, 1, 10);
        save("000030", "KOSDAQ", 253, LAST, 100, 0, 0, 10);
        // 둘째 날에는 반도체 종목이 하나도 없다.
        jdbc.update("DELETE FROM daily_price WHERE trade_date = ?", day(2));

        type("000040", 1, "COMMON");
        type("000040", LAST, "UNKNOWN");
        save("000040", "KOSDAQ", 1, 252, 100, 0, 1, 10);
        save("000040", "KOSDAQ", 253, 253, 110, 10, 1, 10);
        type("000050", 1, "COMMON");
        save("000050", "KOSDAQ", 1, LAST, 100, 0, 1, 10);
        type("000060", 1, "SPAC");
        type("000060", 253, "COMMON");
        save("000060", "KOSDAQ", 1, 252, 2000, 0, 1, 10);
        save("000060", "KOSDAQ", 253, 253, 5000, 3000, 1, 10);
        save("000060", "KOSDAQ", 254, 254, 5500, 500, 1, 10);

        type("000070", 1, "COMMON");
        save("000070", "KOSPI", 3, 250, 100, 0, 1, 10);
        save("000070", "KOSPI", 251, 251, 120, 20, 1, 10);
        save("000070", "KOSPI", 253, 253, 130, 10, 1, 10); // 252일의 시세가 없어 이날의 등락률은 쓰지 않는다.
        save("000070", "KOSPI", 254, 254, 143, 13, 1, 10);
        // 게임을 3종목으로 만들지만 거래량이 0이라 지수는 바꾸지 않는다.
        for (String code : List.of("000071", "000072")) {
            type(code, 253, "COMMON");
            save(code, "KOSPI", 253, LAST, 1, 0, 0, 10);
        }

        type("000080", 1, "COMMON");
        save("000080", "KOSPI", 1, LAST, 100, 0, 1, 10);
        type("000090", 1, "FUND");
        save("000090", "KOSPI", 1, LAST, 100, 0, 1, 10);
        refresh();

        indicator(253, LAST, "000010", 80, true, true, "1.5");
        indicator(253, LAST, "000020", 80, true, true, "3");
        indicator(253, LAST, "000030", null, null, false, "0");
        indicator(253, 253, "000040", 50, false, true, "1");
        indicator(253, LAST, "000050", 90, false, false, "2");
        indicator(253, LAST, "000060", null, null, null, null);
        indicator(253, LAST, "000070", null, null, null, "1");
        indicator(253, LAST, "000080", 99, true, true, "9");
    }

    @AfterEach
    void 비운다() {
        jdbc.execute("DROP TRIGGER IF EXISTS fake_delay ON sector_daily");
        jdbc.execute("TRUNCATE sector_daily, stock_sector, sector, sector_category, daily_indicator, batch_run,"
                + " data_quality_check,"
                + " price_adjustment, market_index_daily, collection_log, stock CASCADE");
    }

    @Test
    void 분류표와_모든_산업군_시장_범위_날짜의_값을_저장한다() {
        assertThat(sectors.run(CSV, LIMIT)).isPositive();

        assertThat(rows(252)).isEqualTo(DAY_252);
        assertThat(rows(253)).isEqualTo(DAY_253);
        assertThat(rows(254)).isEqualTo(DAY_254);
        // 첫 거래일부터 종목 지표가 있는 마지막 날까지 산업군 3개 × 시장 범위 3개
        assertThat(jdbc.queryForObject("SELECT concat_ws(' ', min(trade_date), max(trade_date), count(*))"
                + " FROM sector_daily", String.class)).isEqualTo(day(1) + " " + day(LAST) + " " + LAST * 9);
        assertThat(classification()).containsExactly("000010 전기 반도체", "000020 전기 반도체", "000030 전기 반도체",
                "000040 의약 바이오", "000050 의약 바이오", "000060 의약 바이오", "000070 서비스 게임",
                "000071 서비스 게임", "000072 서비스 게임", "000080 - -");
    }

    @Test
    void 기준일_뒤에_시세와_액면분할이_생겨도_앞_날짜의_값은_같다() {
        sectors.run(CSV, LIMIT);
        List<String> before = daily();
        for (String code : List.of("000010", "000020", "000050", "000060", "000070")) {
            save(code, "KOSPI", LAST + 1, LAST + 1, 37, 0, 1, 10); // 기준가 37
            indicator(LAST + 1, LAST + 1, code, 1, true, true, "7");
        }
        refresh();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_adjustment", int.class)).isEqualTo(5);

        sectors.run(CSV, LIMIT);

        assertThat(daily()).hasSize(before.size() + 9).containsAll(before);
        // 분할한 날의 등락률은 직전 종가가 아니라 기준가로 구해 0%다.
        assertThat(rows(LAST + 1)).contains("반도체 ALL 114 2 - - 000010 2 7 2");
    }

    /** 254일은 252거래일 전에 종목이 없어, RS에 그보다 앞의 지수를 써야 한다. */
    @Test
    void 매일_배치로_하루씩_더한_값은_전체_계산과_모든_열에서_같다() {
        int last = 259;
        String csv = CSV + "000100,의약,바이오\n";
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, ?) n", day(256), last - 256);
        jdbc.update("INSERT INTO collection_log SELECT dataset, ?::date + n, 1, 1, now()"
                + " FROM unnest(ARRAY['STOCK_QUOTE', 'STOCK_TYPE_HISTORY']) dataset, generate_series(0, ?) n",
                day(256), last - 256);

        save("000010", "KOSPI", 255, 255, 113, 3, 7, 10);
        save("000010", "KOSPI", 256, last, 113, 0, 3, 10);
        save("000020", "KOSPI", 255, 256, 117, 0, 1, 100);
        save("000020", "KOSPI", 257, 257, 40, 1, 5, 300); // 액면분할. 기준가 39, 직전 종가 117
        save("000020", "KOSPI", 258, last, 40, 0, 5, 300);
        save("000030", "KOSDAQ", 255, last, 100, 0, 0, 10);
        // 바이오는 256일에 모두 거래가 없고, 257일에 000100이 상장한다.
        save("000050", "KOSDAQ", 255, 255, 103, 3, 1, 10);
        save("000050", "KOSDAQ", 256, 256, 103, 0, 0, 10);
        save("000050", "KOSDAQ", 257, last, 103, 0, 2, 10);
        save("000060", "KOSDAQ", 255, 255, 5600, 100, 1, 10);
        save("000060", "KOSDAQ", 256, 256, 5600, 0, 0, 10);
        save("000060", "KOSDAQ", 257, last, 5600, 0, 1, 10);
        type("000100", 257, "COMMON");
        save("000100", "KOSDAQ", 257, 257, 400, 300, 9, 10);
        save("000100", "KOSDAQ", 258, 258, 410, 10, 9, 10);
        save("000100", "KOSDAQ", 259, 259, 400, -10, 9, 10);
        // 게임은 256일과 257일에 종목이 없다.
        save("000070", "KOSPI", 255, 255, 150, 7, 1, 10);
        save("000070", "KOSPI", 258, 258, 160, 10, 1, 10);
        save("000070", "KOSPI", 259, 259, 170, 10, 1, 10);
        for (String code : List.of("000071", "000072")) {
            save(code, "KOSPI", 255, 255, 1, 0, 0, 10);
            save(code, "KOSPI", 258, last, 1, 0, 0, 10);
        }
        refresh();
        // 253일까지 공개하고 전체 계산을 한 상태에서 254일부터 하루씩 더한다.
        jdbc.update("DELETE FROM daily_indicator WHERE trade_date > ?", day(253));
        jdbc.update("UPDATE batch_run SET trade_date = ?, status = 'COMPLETED'", day(253));
        sectors.run(csv, LIMIT);

        assertThat(publish.run().published()).hasSize(last - 253).endsWith(day(last));

        List<String> added = daily();
        // 비교할 값이 실제로 있다. 게임은 (143 → 150), 종목 없음 이틀, 이어지지 않은 첫날, (160 → 170)이다.
        assertThat(jdbc.queryForList("SELECT coalesce(trim_scale(index_value)::text, '-') FROM sector_daily"
                + " JOIN sector USING (sector_id) WHERE name = '게임' AND market_scope = 'ALL' AND trade_date > ?"
                + " ORDER BY trade_date", String.class, day(254)))
                .containsExactly("138.4615384615", "-", "-", "138.4615384615", "147.1153846153");
        assertThat(jdbc.queryForList("SELECT DISTINCT trade_date FROM sector_daily d WHERE trade_date > ?"
                + " AND num_nulls(VARIADIC ARRAY(SELECT jsonb_each_text.value FROM jsonb_each_text(to_jsonb(d)))) = 0"
                + " ORDER BY trade_date", LocalDate.class, day(253))).hasSize(last - 253);
        assertThat(jdbc.queryForObject("SELECT max(new_high_count) > 0 AND max(above_ma50_count) > 0"
                + " AND max(rs_rank) > 1 AND max(volume_ratio) > 0 FROM sector_daily WHERE trade_date > ?",
                boolean.class, day(253))).isTrue();

        sectors.run(csv, LIMIT);
        assertThat(daily()).isEqualTo(added);
    }

    @Test
    void 다시_실행하면_값과_번호가_같고_분류를_바꿔도_같은_이름의_번호는_그대로다() {
        sectors.run(CSV, LIMIT);
        List<String> before = snapshot();
        String ids = "SELECT string_agg(sector_id::text, ' ' ORDER BY name) FROM sector WHERE name IN ('반도체', '바이오')";
        String kept = jdbc.queryForObject(ids, String.class);

        sectors.run(CSV, LIMIT);
        assertThat(snapshot()).isEqualTo(before);

        sectors.run(CHANGED_CSV, LIMIT);
        assertThat(jdbc.queryForObject(ids, String.class)).isEqualTo(kept);
        assertThat(classification()).containsExactly("000010 전기 반도체", "000020 전기 반도체", "000030 헬스 바이오",
                "000040 헬스 바이오", "000050 헬스 바이오", "000060 헬스 바이오", "000070 서비스 오락",
                "000071 서비스 오락", "000072 서비스 오락");
        assertThat(rows(LAST)).hasSize(9).contains("바이오 ALL 110.25 3 99 1 000050 0 1 0")
                .noneMatch(row -> row.startsWith("게임"));
    }

    @Test
    void 계산하는_동안과_중단된_뒤에도_이전_결과가_읽힌다() {
        sectors.run(CSV, LIMIT);
        List<String> before = snapshot();
        delayInsert("WHEN (NEW.trade_date = '" + day(LAST) + "')", "pg_advisory_xact_lock(94)");

        CompletableFuture<Void> running = transaction.execute(status -> {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(94)");
            CompletableFuture<Void> run = CompletableFuture.runAsync(() -> sectors.run(CHANGED_CSV, LIMIT));
            int pid = waitingPid(run);

            assertThat(snapshot()).isEqualTo(before);
            assertThatThrownBy(() -> lock.acquire()).isInstanceOf(CollectionAlreadyRunningException.class);

            jdbc.queryForList("SELECT pg_terminate_backend(?)", pid); // 앱이 꺼져 연결이 끊긴 것과 같다.
            return run;
        });

        assertThatThrownBy(running::join).isNotNull();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void 정한_시간을_넘으면_끝까지_계산하지_않고_멈추며_이전_결과가_남는다() {
        sectors.run(CSV, LIMIT);
        List<String> before = snapshot();
        delayInsert("", "pg_sleep(0.01)"); // 끝까지 넣으면 2,286행이라 20초가 넘는다.
        Instant start = Instant.now();

        assertThatThrownBy(() -> sectors.run(CHANGED_CSV, Duration.ofSeconds(1))).isNotNull();

        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(15));
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void 수집이_잠금을_잡고_있으면_계산하지_않는다() {
        try (var held = lock.acquire()) {
            assertThatThrownBy(() -> sectors.run(CSV, LIMIT)).isInstanceOf(CollectionAlreadyRunningException.class);
        }

        assertThat(snapshot()).isEmpty();
    }

    @Test
    void 종목_지표가_없는_날짜가_중간에_있으면_계산하지_않고_그_날짜를_알린다() {
        jdbc.update("DELETE FROM daily_indicator WHERE trade_date = ?", day(253));

        assertThatThrownBy(() -> sectors.run(CSV, LIMIT)).hasMessageContaining(day(253).toString());

        assertThat(snapshot()).isEmpty();
    }

    @Test
    void 시세를_다_받지_않은_거래일이_중간에_있으면_계산하지_않고_그_날짜를_알리며_이전_결과가_남는다() {
        sectors.run(CSV, LIMIT);
        List<String> before = snapshot();
        // 종목 지표가 없는 처음 252거래일 안이라 지표로는 알 수 없다.
        jdbc.update("DELETE FROM daily_price WHERE trade_date = ?", day(100));
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = ?", day(100));

        assertThatThrownBy(() -> sectors.run(CSV, LIMIT)).hasMessageContaining(day(100).toString());

        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "000010,전기,반도체 | 5930,전기,반도체 | 5930", // 앞의 0이 사라졌다.
            "000020,전기,반도체 | 000010,전기,반도체 | 000010", // 같은 종목이 두 줄이다.
            "000040,의약,바이오 | 000040,의약,반도체 | 반도체", // 같은 산업군이 두 대분류에 있다.
            "종목코드,대분류,산업군 | 종목코드,산업군,대분류 | 종목코드",
            "000050,의약,바이오 | 000050,의약,바이오,1000 | 000050"})
    void 분류표가_잘못됐으면_잘못된_곳을_알리고_이전_결과가_남는다(String line, String wrong, String reported) {
        sectors.run(CSV, LIMIT);
        List<String> before = snapshot();

        assertThatThrownBy(() -> sectors.run(CSV.replace(line, wrong), LIMIT))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(reported);

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void 미리보기는_대조_목록과_규모를_돌려주고_DB를_바꾸지_않는다() {
        // 000040은 지난 날짜에만 서비스 대상이었다. 펀드인 000090은 대상이 아니라 알리지 않는다.
        RebuildSectors.Preview preview = sectors.preview(CSV.replace("000040,의약,바이오\n", ""));

        assertThat(preview.unknownStocks()).containsExactly("0009X0");
        assertThat(preview.unclassifiedStocks()).containsExactly("000040");
        assertThat(preview.sectorCount()).isEqualTo(3);
        assertThat(preview.dateCount()).isEqualTo(LAST);
        assertThat(preview.estimated()).isPositive();
        assertThat(snapshot()).isEmpty();
    }

    // ---- 도구

    /** from일부터 to일까지 값이 같은 시세. 저장된 시가총액은 종가 × 상장주식수와 순서가 반대라 쓰면 대표 종목이 달라진다. */
    private void save(String code, String market, int from, int to, int close, int change, long volume, int shares) {
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                SELECT ?, ?::date + n, ?, ?::numeric, ?::numeric, ?::numeric, ?, ?, ?, 1, ?, ?
                FROM generate_series(0, ?) n
                """, code, day(from), market, volume == 0 ? null : close, volume == 0 ? null : close,
                volume == 0 ? null : close, close, change, volume, shares, 1000 - shares, to - from);
    }

    /** 지금 시장은 모두 코스닥으로 둔다. 시장 범위는 그날 시세의 시장으로 나눈다. */
    private void type(String code, int from, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSDAQ', 'COMMON') ON CONFLICT DO NOTHING", code);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, day(from), type, "가짜 법인 " + from);
    }

    private void indicator(int from, int to, String code, Integer rs, Boolean newHigh, Boolean aboveMa50,
            String volumeRatio) {
        jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date, rs_rating, is_new_high, is_above_ma50,"
                + " volume_ratio) SELECT ?, ?::date + n, ?, ?, ?, ?::numeric FROM generate_series(0, ?) n",
                code, day(from), rs, newHigh, aboveMa50, volumeRatio, to - from);
    }

    private void refresh() {
        transaction.executeWithoutResult(status -> adjustments.refresh());
    }

    /** sector_daily에 한 행을 넣을 때마다 call을 먼저 부른다. */
    private void delayInsert(String when, String call) {
        jdbc.execute("CREATE OR REPLACE FUNCTION fake_delay() RETURNS trigger LANGUAGE plpgsql AS"
                + " $$ BEGIN PERFORM " + call + "; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER fake_delay BEFORE INSERT ON sector_daily FOR EACH ROW " + when
                + " EXECUTE FUNCTION fake_delay()");
    }

    /** 계산이 마지막 날의 행을 넣다가 멈출 때까지 기다린다. */
    private int waitingPid(CompletableFuture<Void> run) {
        Instant deadline = Instant.now().plus(LIMIT);
        while (!run.isDone() && Instant.now().isBefore(deadline)) {
            List<Integer> pids = jdbc.queryForList(
                    "SELECT pid FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class);
            if (!pids.isEmpty()) {
                return pids.getFirst();
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("계산이 마지막 날의 행을 넣기 전에 끝났다: " + run);
    }

    /** 상수와 같은 순서. NULL은 -로 쓴다. */
    private List<String> rows(int day) {
        return jdbc.queryForList("""
                SELECT concat_ws(' ', s.name, market_scope, coalesce(trim_scale(index_value)::text, '-'), stock_count,
                    coalesce(rs_rating::text, '-'), coalesce(rs_rank::text, '-'), coalesce(top_stock_code, '-'),
                    coalesce(new_high_count::text, '-'), coalesce(trim_scale(d.volume_ratio)::text, '-'),
                    coalesce(above_ma50_count::text, '-'))
                FROM sector_daily d JOIN sector s USING (sector_id)
                WHERE trade_date = ? ORDER BY s.name COLLATE "C", market_scope COLLATE "C"
                """, String.class, day(day));
    }

    private List<String> classification() {
        return jdbc.queryForList("""
                SELECT concat_ws(' ', stock_code, coalesce(c.name, '-'), coalesce(s.name, '-'))
                FROM stock_sector LEFT JOIN sector s USING (sector_id) LEFT JOIN sector_category c USING (category_id)
                ORDER BY stock_code
                """, String.class);
    }

    private List<String> daily() {
        return reader().queryForList("SELECT d::text FROM sector_daily d ORDER BY sector_id, market_scope, trade_date",
                String.class);
    }

    /** 번호를 포함한 분류와 sector_daily 전체. */
    private List<String> snapshot() {
        List<String> rows = new ArrayList<>(daily());
        rows.addAll(reader().queryForList("""
                SELECT concat_ws(' ', stock_code, x.sector_id, s.name, s.category_id, c.name) FROM stock_sector x
                LEFT JOIN sector s USING (sector_id) LEFT JOIN sector_category c USING (category_id) ORDER BY stock_code
                """, String.class));
        return rows;
    }

    /** 계산이 조회를 막으면 기다리지 않고 실패한다. */
    private JdbcTemplate reader() {
        JdbcTemplate reader = new JdbcTemplate(jdbc.getDataSource());
        reader.setQueryTimeout(5);
        return reader;
    }

    /** 1은 2025-01-01이다. 주말도 거래일로 친다. */
    private static LocalDate day(int day) {
        return LocalDate.of(2024, 12, 31).plusDays(day);
    }
}
