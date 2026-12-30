package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Transactional;

/** 조건 검색을 HTTP 응답과 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class ScreenerTest {

    /** 검색하는 날. 다음 날도 공개했고 그다음 날은 공개 전이다. 주말도 거래일로 친다. */
    private static final LocalDate DAY = LocalDate.of(2025, 3, 10);

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RefreshPriceAdjustments adjustments;

    @BeforeEach
    void 거래일과_공개된_날짜를_둔다() {
        jdbc.update("INSERT INTO market_index_daily SELECT code, ?::date + n, 100"
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(-30, 2) n", DAY);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " VALUES (?, 'COMPLETED', now()), (?, 'COMPLETED', now())", DAY, DAY.plusDays(1));
    }

    /** 000010만 모두 만족하고 값은 기준에 딱 걸친다. 나머지는 하나씩만 어긋나, 그 조건을 빼면 함께 나온다. */
    @Test
    void 여러_조건을_보내면_모두_만족하는_종목만_나온다() {
        long sector = sector("가짜반도체");
        // 12일 중 9일 올라 75%이고, 마지막 날은 1000에서 1010으로 올라 1%다. 10은 전날 내렸다.
        for (int n = 1; n <= 13; n++) {
            bars(code(n), n == 10 ? "=^^^^^^^^vvv^" : "=vvv^^^^^^^^^", "");
            jdbc.update("INSERT INTO stock_sector VALUES (?, ?)", code(n), n == 3 ? null : sector);
            jdbc.update("UPDATE daily_indicator SET rs_rating = 80, volume_ratio = 2, high_gap_pct = 5,"
                    + " is_above_ma50 = true WHERE stock_code = ?", code(n));
        }
        change("daily_price", 2, "market = 'KOSDAQ'");
        change("daily_indicator", 4, "volume_ratio = 1.9");
        change("daily_indicator", 5, "volume_ratio = NULL");
        change("daily_indicator", 6, "rs_rating = 79");
        change("daily_indicator", 7, "rs_rating = NULL");
        change("daily_indicator", 8, "high_gap_pct = 5.1");
        change("daily_indicator", 9, "high_gap_pct = NULL");
        change("daily_indicator", 11, "is_above_ma50 = false");
        change("daily_indicator", 12, "is_above_ma50 = NULL");
        // 100000에서 100999로 올라 0.999%다. 반올림하면 1%가 된다.
        jdbc.update("UPDATE daily_price SET open_price = open_price * 100, high_price = high_price * 100,"
                + " low_price = low_price * 100, close_price = close_price * 100, price_change = price_change * 100"
                + " WHERE stock_code = ?", code(13));
        change("daily_price", 13, "close_price = 100999, price_change = 999");
        // 상장 첫날이라 기준가가 0이고 등락률이 없다.
        bars(code(14), "=", "");
        change("daily_price", 14, "price_change = close_price");

        Map<String, List<Integer>> failing = new LinkedHashMap<>();
        failing.put("\"market\": \"KOSPI\"", List.of(2));
        failing.put("\"sectorId\": " + sector, List.of(3));
        failing.put("\"minVolumeRatio\": 2", List.of(4, 5));
        failing.put("\"minRs\": 80", List.of(6, 7));
        failing.put("\"maxGap\": 5", List.of(8, 9));
        failing.put("\"minRisingDays\": 2", List.of(10));
        failing.put("\"aboveMa50\": true", List.of(11, 12));
        failing.put("\"minChangeRate\": 1", List.of(13));
        failing.put("\"candle\": \"up\"", List.of());
        failing.put("\"minPsychology\": 75", List.of());

        assertThat(codes(search(String.join(", ", failing.keySet())))).containsExactly(code(1));
        failing.forEach((removed, numbers) -> {
            List<String> expected = new ArrayList<>(List.of(code(1)));
            numbers.forEach(n -> expected.add(code(n)));
            String rest = failing.keySet().stream().filter(c -> !c.equals(removed)).collect(Collectors.joining(", "));
            assertThat(codes(search(rest))).as(removed + " 없이").containsExactlyInAnyOrderElementsOf(expected);
        });
        // false는 생략과 같다.
        assertThat(codes(search(String.join(", ", failing.keySet()).replace("true", "false"))))
                .containsExactlyInAnyOrder(code(1), code(11), code(12));
        assertThat(codes(search("\"minChangeRate\": -100"))).hasSize(13).doesNotContain(code(14));
    }

    /**
     * 1은 9/12(양봉인 날은 8일), 2는 8/12, 3은 3/12, 4는 일봉이 12개뿐이다. 5는 액면분할, 6은 액면병합이 있고 각각 100%와 0%다.
     * 7은 0%지만 그날 거래가 없다. 8과 9는 합병한 날부터 일봉이 12개, 13개다. 다음 날은 모두 오른다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "minPsychology": 75                      | 159
            "minPsychology": 76                      | 59
            "minPsychology": 67                      | 159
            "minPsychology": 0                       | 123569
            "maxPsychology": 25                      | 36
            "maxPsychology": 24                      | 6
            "maxPsychology": 66                      | 36
            "minPsychology": 25, "maxPsychology": 75 | 123
            "minRs": null                            | 123456789
            """)
    void 투자심리도는_수정_종가가_오른_날만_세고_거래가_없던_날과_일봉이_부족한_종목은_뺀다(
            String conditions, String expected) {
        bars("000010", "^^=^^^^g^^^=-v^", "^");
        bars("000020", "=^^^^^^^^vvvv", "^");
        bars("000030", "=^^^vvvvvvvvv", "^");
        bars("000040", "^^^^^^^^^^^^", "^");
        bars("000050", "=^^^^^s^^^^^^", "^");
        bars("000060", "=vvvvvxvvvvvv", "^");
        bars("000070", "=vvvvvvvvvvv-", "^");
        bars("000080", "^^^^^M^^^^^^^^^^^", "^");
        bars("000090", "vvvvvM^^^^^^^^^^^^", "^");
        adjustments.refresh();

        assertThat(order(search(conditions))).isEqualTo(expected);
    }

    /**
     * 1은 3일, 2는 음봉으로 3일 오름, 3은 양봉으로 3일 내림, 4와 5는 보합과 거래 없는 날에 끊긴다.
     * 6은 액면분할한 날에 올랐고 7은 액면병합한 날에 내렸다. 8은 합병 첫날이라 비교할 전날이 없다. 9는 20일이다.
     * 0은 그날 거래가 없고 A는 시가와 종가가 같다.
     * B는 상장한 지 이틀째이고 이틀 모두 양봉이다. 상장 첫날은 거래소 전일 대비가 양수여도 오른 날로 세지 않는다. 다음 날은 모두 내린다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "minBullishDays": 2                     | 13456789B
            "minBullishDays": 3                     | 1369
            "minBullishDays": 20                    | 9
            "minRisingDays": 2                      | 1245679
            "minRisingDays": 3                      | 1269
            "minRisingDays": 20                     | 9
            "minBullishDays": 3, "minRisingDays": 3 | 169
            "candle": "up"                          | 13456789B
            "candle": "down"                        | 2
            """)
    void 연속_양봉과_연속_상승은_기준일부터_끊기기_전까지_센다(String conditions, String expected) {
        bars("000010", "v^^^", "v");
        bars("000020", "vggg", "v");
        bars("000030", "vddd", "v");
        bars("000040", "^^^=^^", "v");
        bars("000050", "^^^-^^", "v");
        bars("000060", "v^s^", "v");
        bars("000070", "^^x^^", "v");
        bars("000080", "^^^M^", "v");
        bars("000090", "v" + "^".repeat(20), "v");
        bars("000000", "^^^-", "v");
        bars("0000A0", "^^^=", "v");
        bars("0000B0", "^^", "v");
        adjustments.refresh();

        assertThat(order(search(conditions))).isEqualTo(expected);
    }

    /** 60개 중 55개만 분류했다. 시가총액은 모두 다르다. */
    @Test
    void 응답과_정렬은_종목_목록과_같고_산업군이_있어도_50개씩_나눈다() {
        long sector = sector("가짜반도체");
        for (int n = 1; n <= 60; n++) {
            bars(code(n), "^", "^");
            change("daily_price", n, "listed_shares = " + (n * 7 % 61));
            jdbc.update("INSERT INTO stock_sector VALUES (?, ?)", code(n), n <= 55 ? sector : null);
        }

        for (int page = 1; page <= 3; page++) {
            post("\"date\": \"" + DAY + "\", \"market\": \"ALL\", \"sort\": \"marketCap\", \"dir\": \"asc\", \"page\": "
                    + page).expectStatus().isOk()
                    .expectBody().json(list("sort=marketCap&dir=asc&page=" + page), JsonCompareMode.STRICT);
        }
        post("\"date\": \"" + DAY + "\"").expectBody().json(list(""), JsonCompareMode.STRICT);
        // {}는 공개된 최근 날짜의 전체 종목이다.
        post("").expectStatus().isOk().expectBody()
                .jsonPath("$.asOf").isEqualTo(DAY.plusDays(1).toString())
                .jsonPath("$.data.totalCount").isEqualTo(60);

        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 2; page++) {
            String body = search("\"sort\": \"marketCap\", \"page\": " + page + ", \"sectorId\": " + sector);
            assertCounts(body, 55, 2);
            assertThat(codes(body)).hasSize(page == 1 ? 50 : 5);
            seen.addAll(codes(body));
        }
        assertThat(seen).containsExactlyElementsOf(codes(list("sort=marketCap&sectorId=" + sector)));
        assertCounts(search("\"sectorId\": " + (sector + 1000)), 0, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"goldenCross\": {}", "\"rs\": 80", "\"market\": \"NYSE\"", "\"sectorId\": 0",
            "\"sectorId\": \"1\"", "\"candle\": \"flat\"", "\"minBullishDays\": 1", "\"minBullishDays\": 21",
            "\"minBullishDays\": 2.5", "\"minRisingDays\": 1", "\"minRisingDays\": 21", "\"minRisingDays\": \"5\"",
            "\"minPsychology\": -1", "\"minPsychology\": 101", "\"minPsychology\": 74.5", "\"maxPsychology\": -1",
            "\"maxPsychology\": 101", "\"minPsychology\": 76, \"maxPsychology\": 75", "\"minRs\": 0",
            "\"minRs\": 100", "\"minRs\": \"80\"", "\"minRs\": \"\"", "\"minRs\": 80.5", "\"minRs\": 80.0",
            "\"maxGap\": -1", "\"maxGap\": 101", "\"minVolumeRatio\": -0.1", "\"minVolumeRatio\": \"2\"",
            "\"minChangeRate\": \"3\"", "\"aboveMa50\": \"true\"", "\"aboveMa50\": 1", "\"sort\": \"isin_code\"",
            "\"dir\": \"up\"", "\"page\": 0", "\"page\": \"1\"", "\"minRs\": "})
    void 모르는_필드와_틀린_형식과_범위를_벗어난_값은_COMMON_001이다(String field) {
        assertFailure("COMMON-001", field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]"})
    void 본문이_객체가_아니면_COMMON_001이다(String body) {
        postBody(body).expectStatus().isBadRequest().expectBody().jsonPath("$.error.code").isEqualTo("COMMON-001");
    }

    /** 범위의 양 끝과, 생략과 같은 null은 받는다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "\"minPsychology\": 0, \"maxPsychology\": 0, \"minRs\": 1, \"maxGap\": 0, \"minVolumeRatio\": 0",
            "\"minPsychology\": 100, \"maxPsychology\": 100, \"minRs\": 99, \"maxGap\": 100, \"minChangeRate\": -1.5,"
                    + " \"minVolumeRatio\": 2.5",
            "\"market\": null, \"sectorId\": null, \"candle\": null, \"maxPsychology\": null, \"sort\": null,"
                    + " \"page\": null"})
    void 범위의_양_끝과_null은_받는다(String fields) {
        assertCounts(search(fields), 0, 0);
    }

    @Test
    void 날짜_오류는_종목_목록과_같은_코드다() {
        assertFailure("DATE-001", "\"date\": \"abc\"");
        assertFailure("DATE-002", "\"date\": \"" + DAY.plusDays(2) + "\"");
    }

    // ---- 도구

    private RestTestClient.ResponseSpec post(String fields) {
        return postBody("{" + fields + "}");
    }

    private RestTestClient.ResponseSpec postBody(String body) {
        return client.post().uri("/api/screener").contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    /** DAY의 결과 */
    private String search(String conditions) {
        byte[] body = post("\"date\": \"" + DAY + "\", " + conditions).expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    private String list(String query) {
        byte[] body = client.get().uri("/api/stocks?date=" + DAY + "&" + query).exchange()
                .expectStatus().isOk().expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    private void assertFailure(String code, String fields) {
        post(fields).expectStatus().isBadRequest().expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    private static void assertCounts(String body, int totalCount, int totalPages) {
        assertThat(JsonPath.<Integer>read(body, "$.data.totalCount")).isEqualTo(totalCount);
        assertThat(JsonPath.<Integer>read(body, "$.data.totalPages")).isEqualTo(totalPages);
    }

    private static List<String> codes(String body) {
        return JsonPath.read(body, "$.data.stocks[*].code");
    }

    /** 000010, 000030을 13으로 줄여 쓴다. 정렬은 보지 않으므로 코드 순으로 맞춘다. */
    private static String order(String body) {
        return codes(body).stream().map(code -> code.substring(4, 5)).sorted().collect(Collectors.joining());
    }

    private static String code(int n) {
        return "%05d0".formatted(n);
    }

    /**
     * 일봉을 글자 하나씩으로 둔다. until의 마지막 글자가 DAY이고 after는 그 뒤다. 첫 봉의 직전 종가는 950이다.
     * <pre>
     * ^ 양봉 상승   v 음봉 하락   g 음봉 상승   d 양봉 하락   = 보합(시가와 종가가 같음)   - 거래 없음
     * s 가격이 절반이 되는 분할을 하고 양봉 상승   x 가격이 두 배가 되는 병합을 하고 음봉 하락   M 스팩 합병 첫날, 양봉 상승
     * </pre>
     */
    private void bars(String code, String until, String after) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSPI', 'COMMON')", code);
        LocalDate first = DAY.minusDays(until.length() - 1);
        double close = 950;
        String bars = until + after;
        for (int i = 0; i < bars.length(); i++) {
            char bar = bars.charAt(i);
            LocalDate day = first.plusDays(i);
            double base = bar == 's' ? close / 2 : bar == 'x' ? close * 2 : close;
            int change = switch (bar) {
                case '^', 'g', 's', 'M' -> 10;
                case 'v', 'd', 'x' -> -10;
                default -> 0;
            };
            close = base + change;
            Double open = switch (bar) {
                case '-' -> null;
                case 'g' -> close + 5;
                case 'd' -> close - 5;
                default -> base;
            };
            jdbc.update("INSERT INTO daily_price VALUES (?, ?, 'KOSPI', ?, ?, ?, ?, ?, ?, 1, 1, 1)", code, day, open,
                    open == null ? null : Math.max(open, close), open == null ? null : Math.min(open, close), close,
                    change, open == null ? 0 : 1);
            jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date) VALUES (?, ?)", code, day);
            if (bar == 'M') {
                jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, 'SPAC', '가짜 스팩'), (?, ?, 'COMMON', '가짜 회사')",
                        code, first, code, day);
            }
        }
    }

    /** DAY의 값을 바꾼다. */
    private void change(String table, int n, String assignment) {
        assertThat(jdbc.update("UPDATE " + table + " SET " + assignment + " WHERE stock_code = ? AND trade_date = ?",
                code(n), DAY)).isOne();
    }

    private long sector(String name) {
        jdbc.update("INSERT INTO sector_category (name) VALUES ('가짜대분류')");
        return jdbc.queryForObject("INSERT INTO sector (category_id, name) SELECT category_id, ? FROM sector_category"
                + " RETURNING sector_id", Long.class, name);
    }
}
