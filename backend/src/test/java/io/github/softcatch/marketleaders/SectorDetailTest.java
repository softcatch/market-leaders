package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 산업군 상세와 그룹 지수를 HTTP 응답과 실제 PostgreSQL로 확인한다. 산업군, 종목, 값은 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class SectorDetailTest {

    /** 모두 거래일이다. 금요일과 월요일만 공개했고 나머지는 batch_run이 없다. */
    private static final LocalDate THU = LocalDate.of(2025, 3, 6);
    private static final LocalDate FRI = LocalDate.of(2025, 3, 7);
    private static final LocalDate MON = LocalDate.of(2025, 3, 10);
    private static final LocalDate TUE = LocalDate.of(2025, 3, 11);
    private static final LocalDate WED = LocalDate.of(2025, 3, 12);

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transaction;

    /** 지수 종가는 날짜마다 다르다. 코스피는 2500 + 일, 코스닥은 700 + 일이다. */
    @BeforeEach
    void 거래일과_공개된_날짜와_대표_종목을_둔다() {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES ('000010', 'KR0000000000', '가짜중공업', 'KOSDAQ', 'COMMON')");
        for (LocalDate day : List.of(THU, FRI, MON, TUE, WED)) {
            jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?, ?), ('KOSDAQ', ?, ?)",
                    day, 2500 + day.getDayOfMonth(), day, 700 + day.getDayOfMonth());
            price(day);
        }
        run(FRI, "COMPLETED");
        run(MON, "COMPLETED");
    }

    @Test
    void 상세와_series는_휴장일이면_바로_앞_거래일의_결과이고_산업군_값이_저장된_보류_날짜는_DATE_002다() {
        long sector = sector("조선");
        kosdaqOnly(sector, FRI, "100", 3, 1);
        kosdaqOnly(sector, MON, "100", 4, 1);
        kosdaqOnly(sector, TUE, "100", 5, 1);
        run(TUE, "HELD");

        String saturday = get(sector + "?date=2025-03-08");

        assertThat(JsonPath.<String>read(saturday, "$.asOf")).isEqualTo("2025-03-07");
        assertThat(JsonPath.<Integer>read(saturday, "$.data.stockCount")).isEqualTo(3);
        assertFailure(400, "DATE-002", sector + "?date=2025-03-11");
        assertThat(JsonPath.<String>read(get(sector + "/series?to=2025-03-08"), "$.asOf")).isEqualTo("2025-03-07");
        assertThat(points(sector, "to=2025-03-08")).containsExactly("2025-03-07 100.0 2507.0");
        assertFailure(400, "DATE-002", sector + "/series?to=2025-03-11");
    }

    /** 네 날짜 모두 공개됐다. 월요일과 최근 날짜인 수요일은 산업군 값이 없고, 화요일은 값은 있지만 종목이 없다. */
    @Test
    void 산업군_값이_없는_기준_날짜는_DATE_002고_중간_날짜면_series에서_그_날짜만_빠지며_종목이_없던_날은_null이다() {
        run(TUE, "COMPLETED");
        run(WED, "COMPLETED");
        long sector = sector("조선");
        kosdaqOnly(sector, FRI, "100", 3, 1);
        kosdaqOnly(sector, TUE, null, 0, null);

        assertFailure(400, "DATE-002", sector + "?date=2025-03-10");
        assertFailure(400, "DATE-002", String.valueOf(sector));
        assertFailure(400, "DATE-002", sector + "/series?to=2025-03-10");
        assertFailure(400, "DATE-002", sector + "/series");
        assertThat(points(sector, "to=2025-03-11")).containsExactly("2025-03-07 100.0 2507.0",
                "2025-03-11 null 2511.0");
    }

    /**
     * 시장마다 모든 값이 다르다. 순위는 거래일마다 전체 1, 코스피 2, 코스닥 -1씩 달라 하루만 어긋나도 변동이 다르다.
     * 거래일은 이틀 간격이고 2거래일 전은 보류지만 거래일로 센다. 게임은 순위가 전날에만 있었다.
     */
    @ParameterizedTest
    @CsvSource({
            "'',            12, 8, 2.35, 99, 10, 21, 4, 3, 2.35, 9",
            "market=ALL,    12, 8, 2.35, 99, 10, 21, 4, 3, 2.35, 9",
            "market=KOSPI,   8, 8, -1.5, 88, 20, 42, 3, 2, 1.2,  7",
            "market=KOSDAQ,  4, 0, 0.5,  77, 40, -21, 1, 1, 0.75, 2"})
    void 상세의_모든_값은_고른_시장의_값이고_순위_변동은_21거래일_전과_비교한다(String query, int stockCount, int kospiCount,
            String changeRate, int rs, int rank, int rankChange, int newHighCount, int rankedCount, String volumeRatio,
            int aboveMa50Count) {
        LocalDate last = LocalDate.of(2026, 6, 1);
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date - 2 * n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, 30) n", last);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " SELECT ?::date - 2 * n, CASE n WHEN 2 THEN 'HELD' ELSE 'COMPLETED' END, now()"
                + " FROM generate_series(0, 30) n", last);
        price(last);
        long ship = sector("조선");
        jdbc.update("INSERT INTO sector_daily SELECT ?, scope, ?::date - 2 * n,"
                + " CASE n WHEN 0 THEN last_index WHEN 1 THEN previous_index ELSE 50 END, stocks, rs, rank + step * n,"
                + " '000010', new_high, volume, above FROM generate_series(0, 30) n, (VALUES"
                + " ('ALL', 102.345, 100, 12, 99, 10, 1, 4, 2.345, 9),"
                + " ('KOSPI', 197, 200, 8, 88, 20, 2, 3, 1.204, 7),"
                + " ('KOSDAQ', 402, 400, 4, 77, 40, -1, 1, 0.75, 2))"
                + " v (scope, last_index, previous_index, stocks, rs, rank, step, new_high, volume, above)", ship, last);
        long defense = sector("방산");
        daily(defense, "ALL", last, "100", 5, 1);
        daily(defense, "KOSPI", last, "100", 5, 1);
        daily(defense, "KOSDAQ", last, null, 0, null);
        long chip = sector("반도체");
        daily(chip, "ALL", last, "100", 4, 2);
        daily(chip, "KOSPI", last, "100", 2, null);
        daily(chip, "KOSDAQ", last, "100", 2, null);
        long game = sector("게임");
        kosdaqOnly(game, last.minusDays(2), "100", 3, 3);
        kosdaqOnly(game, last, "100", 2, null);

        client.get().uri("/api/sectors/" + ship + "?" + query).exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2026-06-01", "data": {
                         "id": %d, "name": "조선", "stockCount": %d, "kospiCount": %d, "changeRate": %s, "rs": %d,
                         "rank": %d, "rankChange": %d, "newHighCount": %d, "categoryName": "산업재", "rankedCount": %d,
                         "volumeRatio": %s, "aboveMa50Count": %d}}
                        """.formatted(ship, stockCount, kospiCount, changeRate, rs, rank, rankChange, newHighCount,
                        rankedCount, volumeRatio, aboveMa50Count), JsonCompareMode.STRICT);
    }

    /** 코스피에서는 방산만 순위가 있다. 조선은 전날까지 코스피에도 종목이 있었다. */
    @Test
    void 고른_시장에_종목이_없으면_상세의_개수는_0이고_계산값은_null이며_rankedCount는_그대로다() {
        long ship = sector("조선");
        daily(ship, "ALL", FRI, "100", 6, 1);
        daily(ship, "KOSDAQ", FRI, "100", 3, 1);
        daily(ship, "KOSPI", FRI, "100", 3, 1);
        kosdaqOnly(ship, MON, "110", 3, 1);
        long defense = sector("방산");
        daily(defense, "ALL", MON, "100", 3, 2);
        daily(defense, "KOSPI", MON, "100", 3, 1);
        daily(defense, "KOSDAQ", MON, null, 0, null);

        client.get().uri("/api/sectors/" + ship + "?market=KOSPI").exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-03-10", "data": {
                         "id": %d, "name": "조선", "stockCount": 0, "kospiCount": 0, "changeRate": null, "rs": null,
                         "rank": null, "rankChange": null, "newHighCount": 0, "categoryName": "산업재",
                         "rankedCount": 1, "volumeRatio": null, "aboveMa50Count": 0}}
                        """.formatted(ship), JsonCompareMode.STRICT);
    }

    /** 가장 큰 수는 bigint도 넘는다. 화요일은 공개 전이고, 금요일은 공개됐지만 산업군 값이 없다. */
    @ParameterizedTest
    @ValueSource(strings = {"2000000000", "abc", "0", "-1", "99999999999999999999"})
    void 없는_산업군과_형식이_틀린_번호는_날짜_오류가_겹쳐도_상세와_series_모두_SECTOR_001이다(String id) {
        kosdaqOnly(sector("조선"), MON, "100", 3, 1);

        for (String path : List.of(id, id + "?date=2025-3-7", id + "?date=2025-03-11", id + "?date=2025-03-07",
                id + "/series", id + "/series?from=2025-3-7", id + "/series?to=2025-3-7",
                id + "/series?to=2025-03-11", id + "/series?to=2025-03-07")) {
            assertFailure(404, "SECTOR-001", path)
                    .jsonPath("$.error.message").isEqualTo("볼 수 없는 산업군입니다.");
        }
    }

    /** 목요일은 저장됐지만 batch_run이 없는 처음 기간이고 화요일은 보류다. 두 날도 산업군 값이 있다. */
    @Test
    void series는_공개된_날짜만_오래된_순서로_주고_from과_to와_비교_지수를_따른다() {
        run(TUE, "HELD");
        run(WED, "COMPLETED");
        long sector = sector("조선");
        for (LocalDate day : List.of(WED, TUE, MON, FRI, THU)) {
            daily(sector, "ALL", day, "100.345", 6, 1);
            daily(sector, "KOSPI", day, "200", 3, 1);
            daily(sector, "KOSDAQ", day, "300", 3, 1);
        }

        client.get().uri("/api/sectors/" + sector + "/series").exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-03-12", "data": {"points": [
                         {"date": "2025-03-07", "indexValue": 100.35, "benchmarkValue": 2507},
                         {"date": "2025-03-10", "indexValue": 100.35, "benchmarkValue": 2510},
                         {"date": "2025-03-12", "indexValue": 100.35, "benchmarkValue": 2512}]}}
                        """, JsonCompareMode.STRICT);
        String fri = "2025-03-07 100.35 2507.0";
        String mon = "2025-03-10 100.35 2510.0";
        String wed = "2025-03-12 100.35 2512.0";
        assertThat(points(sector, "from=2025-03-01")).containsExactly(fri, mon, wed);
        assertThat(points(sector, "from=2025-03-10")).containsExactly(mon, wed);
        assertThat(points(sector, "from=2025-03-13")).isEmpty();
        assertThat(points(sector, "to=2025-03-10")).containsExactly(fri, mon);

        // 비교 지수를 생략하면 코스닥 범위만 코스닥 지수다.
        String friday = "to=2025-03-07&";
        assertThat(points(sector, friday + "benchmark=KOSDAQ")).containsExactly("2025-03-07 100.35 707.0");
        assertThat(points(sector, friday + "market=KOSPI")).containsExactly("2025-03-07 200.0 2507.0");
        assertThat(points(sector, friday + "market=KOSDAQ")).containsExactly("2025-03-07 300.0 707.0");
        assertThat(points(sector, friday + "market=KOSDAQ&benchmark=KOSPI"))
                .containsExactly("2025-03-07 300.0 2507.0");
    }

    /**
     * 요청이 기준 날짜를 읽은 뒤 sector_daily에서 기다리게 하고, 그 사이에 다시 계산한 결과를 커밋한다.
     * SQL마다 새로 커밋된 값을 읽는 트랜잭션이면 새 결과가 나온다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "/series"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void 읽는_도중에_다시_계산한_결과가_커밋돼도_응답은_모두_이전_결과다(String path) {
        try {
            long sector = sector("조선");
            kosdaqOnly(sector, FRI, "100", 3, 2);
            kosdaqOnly(sector, MON, "110", 3, 1);
            String before = get(sector + path);

            CompletableFuture<String> reading = transaction.execute(status -> {
                jdbc.execute("LOCK TABLE sector_daily IN ACCESS EXCLUSIVE MODE");
                CompletableFuture<String> request = CompletableFuture.supplyAsync(() -> get(sector + path));
                sector_daily를_기다릴_때까지_둔다(request);
                jdbc.update("DELETE FROM sector_daily");
                kosdaqOnly(sector, FRI, "200", 5, 9);
                kosdaqOnly(sector, MON, "100", 6, 4);
                return request;
            });

            assertThat(reading.join()).isEqualTo(before);
            assertThat(get(sector + path)).isNotEqualTo(before);
        } finally {
            jdbc.execute("TRUNCATE sector_daily, stock_sector, sector, sector_category, batch_run, market_index_daily,"
                    + " stock CASCADE");
        }
    }

    /** 이름만 있고 값이 빈 요청은 생략이 아니다. 공개된 날짜는 3월 7일부터 10일까지고 13일은 거래일이 아니다. */
    @ParameterizedTest
    @CsvSource({"benchmark=ALL, COMMON-001", "benchmark=kospi, COMMON-001", "benchmark=, COMMON-001",
            "from=2025-3-7, DATE-001", "from=, DATE-001", "to=2025-02-30, DATE-001", "to=, DATE-001",
            "to=2025-03-06, DATE-001", "to=2025-03-13, DATE-001"})
    void series의_허용하지_않은_비교_지수는_COMMON_001이고_고를_수_없는_날짜는_DATE_001이다(String query, String code) {
        long sector = sector("조선");
        kosdaqOnly(sector, MON, "100", 3, 1);

        assertFailure(400, code, sector + "/series?" + query);
    }

    // ---- 도구

    private String get(String path) {
        byte[] body = client.get().uri("/api/sectors/" + path).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    private RestTestClient.BodyContentSpec assertFailure(int status, String code, String path) {
        return client.get().uri("/api/sectors/" + path).exchange()
                .expectStatus().isEqualTo(status)
                .expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    /** 날짜, 그룹 지수, 비교 지수. */
    private List<String> points(long sector, String query) {
        List<Map<String, Object>> points = JsonPath.read(get(sector + "/series?" + query), "$.data.points");
        return points.stream().map(point -> point.get("date") + " " + number(point.get("indexValue")) + " "
                + number(point.get("benchmarkValue"))).toList();
    }

    private static Double number(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private void sector_daily를_기다릴_때까지_둔다(CompletableFuture<String> request) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (!request.isDone() && Instant.now().isBefore(deadline)) {
            if (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE relation = 'sector_daily'::regclass"
                    + " AND NOT granted", Integer.class) > 0) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("요청이 sector_daily를 기다리지 않았다: " + request);
    }

    private long sector(String name) {
        long category = jdbc.queryForObject("INSERT INTO sector_category (name) VALUES ('산업재')"
                + " ON CONFLICT (name) DO UPDATE SET name = excluded.name RETURNING category_id", Long.class);
        return jdbc.queryForObject("INSERT INTO sector (category_id, name) VALUES (?, ?) RETURNING sector_id",
                Long.class, category, name);
    }

    /** 실제 저장처럼 세 시장 범위의 행을 모두 둔다. 코스피에는 종목이 없다. */
    private void kosdaqOnly(long sector, LocalDate day, String index, int count, Integer rank) {
        daily(sector, "ALL", day, index, count, rank);
        daily(sector, "KOSDAQ", day, index, count, rank);
        daily(sector, "KOSPI", day, null, 0, null);
    }

    /** RS는 99 - 순위다. 대표 종목은 000010, 신고가와 50일선 위는 1개, 거래량 배율은 1이고, 종목이 없으면 실제 저장처럼 모두 NULL이다. */
    private void daily(long sector, String market, LocalDate day, String index, int count, Integer rank) {
        Integer one = count == 0 ? null : 1;
        jdbc.update("INSERT INTO sector_daily VALUES (?, ?, ?, ?::numeric, ?, ?, ?, ?, ?, ?, ?)", sector, market, day,
                index, count, rank == null ? null : 99 - rank, rank, count == 0 ? null : "000010", one,
                one, one);
    }

    private void run(LocalDate day, String status) {
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, ?, now())", day, status);
    }

    private void price(LocalDate day) {
        jdbc.update("INSERT INTO daily_price VALUES ('000010', ?, 'KOSDAQ', NULL, NULL, NULL, 100, 0, 1, 1, 1, 1)", day);
    }
}
