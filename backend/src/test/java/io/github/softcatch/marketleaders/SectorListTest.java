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
import java.util.stream.Stream;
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

/** 대분류 목록과 산업군 목록을 HTTP 응답과 실제 PostgreSQL로 확인한다. 산업군, 종목, 값은 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class SectorListTest {

    /** 금요일과 월요일은 공개했고 화요일은 거래일이지만 공개 전이다. */
    private static final LocalDate FRI = LocalDate.of(2025, 3, 7);
    private static final LocalDate MON = LocalDate.of(2025, 3, 10);
    private static final LocalDate TUE = LocalDate.of(2025, 3, 11);

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transaction;

    @BeforeEach
    void 거래일과_공개된_날짜와_대표_종목을_둔다() {
        for (LocalDate day : List.of(FRI, MON, TUE)) {
            tradingDay(day);
        }
        run(FRI, "COMPLETED");
        run(MON, "COMPLETED");
        stock("000010", "가짜중공업");
        for (LocalDate day : List.of(FRI, MON, TUE)) {
            price("000010", day, "KOSPI");
        }
    }

    @Test
    void 휴장일이면_바로_앞_거래일의_결과이고_산업군_값이_저장된_보류_날짜는_DATE_002다() {
        long sector = sector("조선", "산업재");
        kosdaqOnly(sector, FRI, "100", 3, 1);
        kosdaqOnly(sector, MON, "100", 4, 1);
        kosdaqOnly(sector, TUE, "100", 5, 1);
        run(TUE, "HELD");

        String saturday = get("date=2025-03-08");

        assertThat(JsonPath.<String>read(saturday, "$.asOf")).isEqualTo("2025-03-07");
        assertThat(JsonPath.<List<Integer>>read(saturday, "$.data.sectors[*].stockCount")).containsExactly(3);
        assertFailure("DATE-002", "date=2025-03-11");
    }

    @Test
    void 공개됐지만_산업군_값이_없는_날짜는_목록만_DATE_002고_대분류_목록은_정상이다() {
        kosdaqOnly(sector("조선", "산업재"), FRI, "100", 3, 1);

        assertFailure("DATE-002", "date=2025-03-10");
        assertFailure("DATE-002", "");
        client.get().uri("/api/sector-categories").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.asOf").isEqualTo("2025-03-10")
                .jsonPath("$.data.categories[*].name").isEqualTo("산업재");
    }

    /** 번호 순서와 순위가 다르고, 시장마다 순위가 다르다. 코스닥은 조선이 1위다. */
    @Test
    void 순위_순이고_순위가_없으면_맨_뒤이며_고른_시장에_종목이_없으면_빠지고_대분류로_걸러도_순위가_그대로다() {
        long water = 시장별_산업군("수처리", "산업재", 0, null, 2, null, null);
        long ship = 시장별_산업군("조선", "산업재", 0, null, 3, 1, 3);
        long defense = 시장별_산업군("방산", "산업재", 4, 1, 0, null, 2);
        long chip = 시장별_산업군("반도체", "정보기술", 2, null, 3, 2, 1);
        시장별_산업군("게임", "정보기술", 0, null, 0, null, null);
        long industry = jdbc.queryForObject("SELECT category_id FROM sector_category WHERE name = '산업재'", Long.class);

        String fields = """
                {"id": %d, "name": "%s", "stockCount": %d, "kospiCount": %d, "changeRate": 0, "rs": %s, "rank": %s,
                 "rankChange": null, "newHighCount": 1,
                 "topStock": {"code": "000010", "name": "가짜중공업", "market": "KOSPI", "isDelisted": false}}
                """;
        client.get().uri("/api/sectors").exchange()
                .expectStatus().isOk()
                .expectBody().json("{\"success\": true, \"asOf\": \"2025-03-10\", \"data\": {\"sectors\": ["
                        + String.join(",", fields.formatted(chip, "반도체", 5, 2, 98, 1),
                                fields.formatted(defense, "방산", 4, 4, 97, 2),
                                fields.formatted(ship, "조선", 3, 0, 96, 3),
                                fields.formatted(water, "수처리", 2, 0, null, null))
                        + "]}}", JsonCompareMode.STRICT);

        // 이름, 순위, 종목 수, 코스피 종목 수
        assertThat(rows(get("market=KOSPI"))).containsExactly("방산 1 4 4", "반도체 null 2 2");
        assertThat(rows(get("market=KOSDAQ"))).containsExactly("조선 1 3 0", "반도체 2 3 0", "수처리 null 2 0");
        assertThat(rows(get("categoryId=" + industry))).containsExactly("방산 2 4 4", "조선 3 3 0", "수처리 null 2 0");
        assertThat(rows(get("categoryId=" + (industry + 1000)))).isEmpty();
    }

    /**
     * 순위가 거래일마다 한 칸씩 오르거나 내려, 하루만 어긋나도 값이 달라진다. 다른 시장 범위의 순위는 300이 더 크다.
     * 거래일은 이틀 간격이고, 2거래일 전은 보류, 3거래일 전은 산업군 값이 없는 날이다. 두 날도 거래일로 센다.
     */
    @ParameterizedTest
    @CsvSource({"'', 21", "change=1w, 5", "change=1m, 21", "change=3m, 63", "change=6m, 126"})
    void 기간마다_과거_순위에서_현재_순위를_뺀_값이고_현재나_과거의_순위가_없으면_null이다(String query, int days) {
        LocalDate last = LocalDate.of(2026, 6, 1);
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date - 2 * n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(0, 130) n", last);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " SELECT ?::date - 2 * n, CASE n WHEN 2 THEN 'HELD' ELSE 'COMPLETED' END, now()"
                + " FROM generate_series(0, 130) n", last);
        price("000010", last, "KOSPI");
        ranks("상승", last, "10 + n");
        ranks("하락", last, "200 - n");
        ranks("과거없음", last, "CASE n WHEN 0 THEN 250 END");
        ranks("현재없음", last, "CASE WHEN n > 0 THEN 5 END");

        String body = get(query);

        assertThat(JsonPath.<List<String>>read(body, "$.data.sectors[*].name"))
                .containsExactly("상승", "하락", "과거없음", "현재없음");
        assertThat(JsonPath.<List<Integer>>read(body, "$.data.sectors[*].rankChange"))
                .containsExactly(days, -days, null, null);
    }

    /** 102.345 / 100이라 2.345%이고 2.35가 된다. 목요일의 50과 비교하면 104.69다. */
    @Test
    void 종목이_없다가_다시_생긴_날의_등락률은_직전에_지수가_있던_날과_비교해_소수_둘째_자리로_반올림한다() {
        LocalDate thursday = FRI.minusDays(1);
        tradingDay(thursday);
        run(thursday, "COMPLETED");
        run(TUE, "COMPLETED");
        long sector = sector("조선", "산업재");
        kosdaqOnly(sector, thursday, "50", 3, null);
        kosdaqOnly(sector, FRI, "100", 3, null);
        kosdaqOnly(sector, MON, null, 0, null);
        kosdaqOnly(sector, TUE, "102.345", 3, null);

        assertThat(JsonPath.<Number>read(get(""), "$.data.sectors[0].changeRate").doubleValue()).isEqualTo(2.35);
    }

    /** 000020은 월요일에 상장폐지됐다. 000010은 공개 전인 화요일에 빠졌다. 지금 시장은 둘 다 코스피다. */
    @Test
    void 지난_날짜의_대표_종목은_그날의_시장이고_지금_상장폐지됐으면_isDelisted가_true다() {
        stock("000020", "가짜조선");
        price("000020", FRI, "KOSDAQ");
        history("000020", FRI, "COMMON");
        history("000020", MON, "UNKNOWN");
        history("000010", FRI, "COMMON");
        history("000010", TUE, "UNKNOWN");
        long delisted = sector("조선", "산업재");
        kosdaqOnly(delisted, FRI, "100", 3, 1);
        jdbc.update("UPDATE sector_daily SET top_stock_code = '000020'"
                + " WHERE sector_id = ? AND stock_count > 0", delisted);
        kosdaqOnly(sector("방산", "산업재"), FRI, "100", 3, 2);

        String body = get("date=2025-03-07");

        assertThat(JsonPath.<List<String>>read(body, "$.data.sectors[*].topStock.code"))
                .containsExactly("000020", "000010");
        assertThat(JsonPath.<List<Boolean>>read(body, "$.data.sectors[*].topStock.isDelisted"))
                .containsExactly(true, false);
        assertThat(JsonPath.<List<String>>read(body, "$.data.sectors[*].topStock.market"))
                .containsExactly("KOSDAQ", "KOSPI");
    }

    /**
     * 요청이 기준 날짜를 읽은 뒤 sector_daily에서 기다리게 하고, 그 사이에 다시 계산한 결과를 커밋한다.
     * SQL마다 새로 커밋된 값을 읽는 트랜잭션이면 새 결과가 나온다.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void 읽는_도중에_다시_계산한_결과가_커밋돼도_응답은_모두_이전_결과다() {
        try {
            long sector = sector("조선", "산업재");
            kosdaqOnly(sector, FRI, "100", 3, 2);
            kosdaqOnly(sector, MON, "110", 3, 1);
            String before = get("");

            CompletableFuture<String> reading = transaction.execute(status -> {
                jdbc.execute("LOCK TABLE sector_daily IN ACCESS EXCLUSIVE MODE");
                CompletableFuture<String> request = CompletableFuture.supplyAsync(() -> get(""));
                sector_daily를_기다릴_때까지_둔다(request);
                jdbc.update("DELETE FROM sector_daily");
                jdbc.update("UPDATE sector SET name = '새조선'");
                kosdaqOnly(sector, FRI, "200", 5, 9);
                kosdaqOnly(sector, MON, "100", 6, 4);
                return request;
            });

            assertThat(reading.join()).isEqualTo(before);
            assertThat(rows(get(""))).containsExactly("새조선 4 6 0");
        } finally {
            jdbc.execute("TRUNCATE sector_daily, stock_sector, sector, sector_category, batch_run, market_index_daily,"
                    + " stock CASCADE");
        }
    }

    /** 이름만 있고 값이 빈 요청은 생략이 아니다. */
    @ParameterizedTest
    @ValueSource(strings = {"change=1y", "change=1M", "change=", "categoryId=abc", "categoryId=0", "categoryId=-1",
            "categoryId="})
    void 허용하지_않은_값과_빈_값은_COMMON_001이다(String query) {
        kosdaqOnly(sector("조선", "산업재"), MON, "100", 3, 1);

        assertFailure("COMMON-001", query);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "산업재,정보기술,소비재"})
    void 대분류_목록에_저장된_대분류가_모두_있고_없으면_빈_배열이다(String names) {
        List<String> expected = names.isEmpty() ? List.of()
                : Stream.of(names.split(",")).map(name -> category(name) + " " + name).toList();

        byte[] body = client.get().uri("/api/sector-categories").exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();

        List<Map<String, Object>> categories = JsonPath.read(new String(body, StandardCharsets.UTF_8),
                "$.data.categories");
        assertThat(categories).extracting(category -> category.get("id") + " " + category.get("name"))
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    // ---- 도구

    private String get(String query) {
        byte[] body = client.get().uri("/api/sectors?" + query).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    private void assertFailure(String code, String query) {
        client.get().uri("/api/sectors?" + query).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    /** 이름, 순위, 종목 수, 코스피 종목 수. */
    private static List<String> rows(String body) {
        List<Map<String, Object>> sectors = JsonPath.read(body, "$.data.sectors");
        return sectors.stream().map(sector -> "%s %s %s %s".formatted(sector.get("name"), sector.get("rank"),
                sector.get("stockCount"), sector.get("kospiCount"))).toList();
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

    private long category(String name) {
        return jdbc.queryForObject("INSERT INTO sector_category (name) VALUES (?)"
                + " ON CONFLICT (name) DO UPDATE SET name = excluded.name RETURNING category_id", Long.class, name);
    }

    private long sector(String name, String category) {
        return jdbc.queryForObject("INSERT INTO sector (category_id, name) VALUES (?, ?) RETURNING sector_id",
                Long.class, category(category), name);
    }

    /** 금요일과 월요일에 세 시장 범위의 값을 둔다. 금요일에는 순위가 없다. */
    private long 시장별_산업군(String name, String category, int kospi, Integer kospiRank, int kosdaq,
            Integer kosdaqRank, Integer allRank) {
        long sector = sector(name, category);
        for (LocalDate day : List.of(FRI, MON)) {
            boolean ranked = day.equals(MON);
            daily(sector, "KOSPI", day, kospi == 0 ? null : "100", kospi, ranked ? kospiRank : null);
            daily(sector, "KOSDAQ", day, kosdaq == 0 ? null : "100", kosdaq, ranked ? kosdaqRank : null);
            daily(sector, "ALL", day, kospi + kosdaq == 0 ? null : "100", kospi + kosdaq, ranked ? allRank : null);
        }
        return sector;
    }

    /** 실제 저장처럼 세 시장 범위의 행을 모두 둔다. 코스피에는 종목이 없다. */
    private void kosdaqOnly(long sector, LocalDate day, String index, int count, Integer rank) {
        daily(sector, "ALL", day, index, count, rank);
        daily(sector, "KOSDAQ", day, index, count, rank);
        daily(sector, "KOSPI", day, null, 0, null);
    }

    /** 대표 종목은 000010, 신고가는 1개, RS는 99 - 순위다. */
    private void daily(long sector, String market, LocalDate day, String index, int count, Integer rank) {
        jdbc.update("INSERT INTO sector_daily VALUES (?, ?, ?, ?::numeric, ?, ?, ?, ?, ?, 1, 0)", sector, market, day,
                index, count, rank == null ? null : 99 - rank, rank, count == 0 ? null : "000010", Math.min(count, 1));
    }

    /** n거래일 전의 순위를 식으로 둔다. */
    private void ranks(String name, LocalDate last, String rank) {
        jdbc.update("INSERT INTO sector_daily SELECT ?, scope, ?::date - 2 * n, 100, 5,"
                + " CASE WHEN r IS NOT NULL THEN 50 END, r + CASE scope WHEN 'ALL' THEN 0 ELSE 300 END,"
                + " '000010', 0, 1, 0 FROM unnest(ARRAY['ALL', 'KOSPI', 'KOSDAQ']) scope, generate_series(0, 130) n,"
                + " LATERAL (SELECT " + rank + " AS r) ranked WHERE n <> 3", sector(name, "산업재"), last);
    }

    private void tradingDay(LocalDate day) {
        jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?, 100), ('KOSDAQ', ?, 100)", day, day);
    }

    private void run(LocalDate day, String status) {
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, ?, now())", day, status);
    }

    private void stock(String code, String name) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', ?, 'KOSPI', 'COMMON')", code, name);
    }

    private void price(String code, LocalDate day, String market) {
        jdbc.update("INSERT INTO daily_price VALUES (?, ?, ?, NULL, NULL, NULL, 100, 0, 1, 1, 1, 1)", code, day, market);
    }

    private void history(String code, LocalDate from, String type) {
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, from, type,
                type.equals("UNKNOWN") ? null : "가짜 주식회사");
    }
}
