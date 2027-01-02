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
import org.junit.jupiter.params.provider.MethodSource;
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
                + " FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code, generate_series(-40, 2) n", DAY);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " VALUES (?, 'COMPLETED', now()), (?, 'COMPLETED', now())", DAY, DAY.plusDays(1));
    }

    /** 000010만 모두 만족하고 값은 기준에 딱 걸친다. 나머지는 하나씩만 어긋나, 그 조건을 빼면 함께 나온다. */
    @Test
    void 여러_조건을_보내면_모두_만족하는_종목만_나온다() {
        long sector = sector("가짜반도체");
        // 12일 중 9일 올라 75%이고 이틀 넘게 양봉으로 올랐다. 4는 마지막 날이 음봉, 5는 8일, 10은 전날 하락, 13은 10일,
        // 16은 음봉이 없다. 마지막 날의 등락률은 1% 안팎이다. 앞에 보합 20일이 있어 모두 골든크로스이고, 17만 일봉이 모자란다.
        for (int n = 1; n <= 17; n++) {
            bars(code(n), (n == 17 ? "" : "=".repeat(20)) + switch (n) {
                case 4 -> "=vvv^^^^^^^^g";
                case 5 -> "=vvvv^^^^^^^^";
                case 10 -> "=^^^^^^^^vvd^";
                case 13 -> "=vv^^^^^^^^^^";
                case 16 -> "====^^^^^^^^^";
                default -> "=vvv^^^^^^^^^";
            }, "");
            jdbc.update("INSERT INTO stock_sector VALUES (?, ?)", code(n), n == 3 ? null : sector);
            jdbc.update("UPDATE daily_indicator SET rs_rating = 80, high_gap_pct = 5,"
                    + " is_above_ma50 = true WHERE stock_code = ?", code(n));
        }
        change("daily_price", 2, "market = 'KOSDAQ'");
        change("daily_indicator", 6, "rs_rating = 79");
        change("daily_indicator", 7, "rs_rating = NULL");
        // 반올림하면 5%가 된다.
        change("daily_indicator", 8, "high_gap_pct = 5.004");
        change("daily_indicator", 9, "high_gap_pct = NULL");
        change("daily_indicator", 11, "is_above_ma50 = false");
        change("daily_indicator", 12, "is_above_ma50 = NULL");
        // 직전 5일의 평균이 1.4가 된다.
        jdbc.update("UPDATE daily_price SET volume = 3 WHERE stock_code = ? AND trade_date = ?", code(14),
                DAY.minusDays(1));
        change("daily_price", 15, "close_price = 1001, high_price = 1001, price_change = 1");

        Map<String, List<Integer>> failing = new LinkedHashMap<>();
        failing.put("\"market\": \"KOSPI\"", List.of(2));
        failing.put("\"sectorId\": " + sector, List.of(3));
        failing.put("\"bullishStreak\": {\"min\": 2}", List.of(4));
        failing.put("\"minRs\": 80", List.of(6, 7));
        failing.put("\"maxGap\": 5", List.of(8, 9));
        failing.put("\"risingStreak\": {\"min\": 2}", List.of(10));
        failing.put("\"aboveMa50\": {}", List.of(11, 12));
        failing.put("\"psychology\": {\"min\": 75, \"max\": 75}", List.of(5, 13));
        failing.put("\"candle\": {\"within\": 12, \"type\": \"bearish\"}", List.of(16));
        failing.put("\"volume\": {\"within\": 1, \"average\": 5, \"minRatio\": 1}", List.of(14));
        failing.put("\"change\": {\"within\": 1, \"minRate\": 0.9}", List.of(15));
        failing.put("\"goldenCross\": {\"short\": 5, \"long\": 20}", List.of(17));

        assertThat(codes(search(String.join(", ", failing.keySet())))).containsExactly(code(1));
        failing.forEach((removed, numbers) -> {
            List<String> expected = new ArrayList<>(List.of(code(1)));
            numbers.forEach(n -> expected.add(code(n)));
            String rest = failing.keySet().stream().filter(c -> !c.equals(removed)).collect(Collectors.joining(", "));
            assertThat(codes(search(rest))).as(removed + " 없이").containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    /**
     * 1은 9/12(양봉인 날은 8일), 2는 8/12, 3은 3/12, 4는 일봉이 12개뿐이다. 5는 액면분할, 6은 액면병합이 있고 각각 100%와 0%다.
     * 7은 0%지만 그날 거래가 없다. 8과 9는 합병한 날부터 일봉이 12개, 13개다. 다음 날은 모두 오른다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "psychology": {"min": 75}            | 159
            "psychology": {"min": 76}            | 59
            "psychology": {"min": 67}            | 159
            "psychology": {"min": 0}             | 123569
            "psychology": {"max": 25}            | 36
            "psychology": {"max": 24}            | 6
            "psychology": {"max": 66}            | 36
            "psychology": {"min": 25, "max": 75} | 123
            "minRs": null                        | 123456789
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
            "bullishStreak": {"min": 2}                             | 13456789B
            "bullishStreak": {"min": 3}                             | 1369
            "bullishStreak": {"min": 20}                            | 9
            "risingStreak": {"min": 2}                              | 1245679
            "risingStreak": {"min": 3}                              | 1269
            "risingStreak": {"min": 20}                             | 9
            "bullishStreak": {"min": 3}, "risingStreak": {"min": 3} | 169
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

    /**
     * 기준에 딱 걸치는 날이 1은 3일째, 2는 4일째, 3은 기준일 다음 날, 6은 기준일뿐이다. 4는 4일째뿐인데 2일째의 시세가 없어 일봉으로는
     * 3일째다. 5는 값이 없다. 7은 RS가 3일째, 신고가까지가 2일째다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "minRs": 80                                                    | 6
            "minRs": 80, "minRsWithin": 3                                  | 167
            "minRs": 80, "minRsWithin": 4                                  | 12467
            "maxGap": 5                                                    | 6
            "maxGap": 5, "maxGapWithin": 3                                 | 167
            "maxGap": 5, "maxGapWithin": 4                                 | 12467
            "minRs": 80, "minRsWithin": 3, "maxGap": 5, "maxGapWithin": 2  | 67
            """)
    void RS와_신고가까지는_지수의_날짜로_센_기간_안에_그날_값이_만족한_종목만_나온다(String conditions, String expected) {
        for (int n = 1; n <= 7; n++) {
            bars(code(n), "^^^^^", "^");
        }
        jdbc.update("UPDATE daily_indicator SET rs_rating = 79, high_gap_pct = 5.004 WHERE stock_code <> ?", code(5));
        int[][] rsAndGapDaysAgo = {{1, 2, 2}, {2, 3, 3}, {3, -1, -1}, {4, 3, 3}, {6, 0, 0}, {7, 2, 1}};
        for (int[] row : rsAndGapDaysAgo) {
            String where = " WHERE stock_code = ? AND trade_date = ?";
            jdbc.update("UPDATE daily_indicator SET rs_rating = 80" + where, code(row[0]), DAY.minusDays(row[1]));
            jdbc.update("UPDATE daily_indicator SET high_gap_pct = 5" + where, code(row[0]), DAY.minusDays(row[2]));
        }
        for (String table : List.of("daily_indicator", "daily_price")) {
            jdbc.update("DELETE FROM " + table + " WHERE stock_code = ? AND trade_date = ?", code(4), DAY.minusDays(1));
        }

        assertThat(order(search(conditions))).isEqualTo(expected);
    }

    /** 60개 중 55개만 분류했다. 시가총액은 모두 다르고, 신고가까지의 거리는 일곱 값 중 하나이거나 없다. */
    @Test
    void 응답과_정렬은_종목_목록과_같고_산업군이_있어도_50개씩_나눈다() {
        long sector = sector("가짜반도체");
        for (int n = 1; n <= 60; n++) {
            bars(code(n), "^", "^");
            change("daily_price", n, "listed_shares = " + (n * 7 % 61));
            change("daily_indicator", n, "high_gap_pct = " + (n % 8 == 0 ? "NULL" : n % 8 + ".125"));
            jdbc.update("INSERT INTO stock_sector VALUES (?, ?)", code(n), n <= 55 ? sector : null);
        }

        for (int page = 1; page <= 3; page++) {
            post("\"date\": \"" + DAY + "\", \"market\": \"ALL\", \"sort\": \"marketCap\", \"dir\": \"asc\", \"page\": "
                    + page).expectStatus().isOk()
                    .expectBody().json(list("sort=marketCap&dir=asc&page=" + page), JsonCompareMode.STRICT);
        }
        post("\"date\": \"" + DAY + "\"").expectBody().json(list(""), JsonCompareMode.STRICT);
        // 방향을 생략한다.
        post("\"date\": \"" + DAY + "\", \"sort\": \"highGapPct\"").expectStatus().isOk()
                .expectBody().json(list("sort=highGapPct"), JsonCompareMode.STRICT);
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

    /** 처음 다섯 개는 더 받지 않는 조건이다. 조건마다 틀린 곳은 하나씩이다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "'minBullishDays': 2", "'minRisingDays': 2", "'minPsychology': 75", "'maxPsychology': 75",
            "'aboveMa50': true",
            "'unknownField': 1", "'market': 'NYSE'", "'sectorId': 0", "'sectorId': '1'",
            "'minRs': 0", "'minRs': 100", "'minRs': '80'", "'minRs': ''", "'minRs': 80.5", "'minRs': 80.0",
            "'maxGap': -1", "'maxGap': 101", "'sort': 'isin_code'", "'dir': 'up'", "'page': 0", "'page': '1'",
            "'minRs': ", "'minRs': ' '",
            "'candle': 3",
            "'candle': {'type': 'bullish'}",
            "'candle': {'within': null, 'type': 'bullish'}",
            "'candle': {'within': 5}",
            "'candle': {'within': 5, 'type': 'up'}",
            "'candle': {'within': 5, 'type': 'bullish', 'unknownField': 1}",
            "'candle': {'interval': 'year', 'within': 5, 'type': 'bullish'}",
            "'candle': {'interval': 'WEEK', 'within': 5, 'type': 'bullish'}",
            "'candle': {'interval': 0, 'within': 5, 'type': 'bullish'}",
            "'candle': {'within': '5', 'type': 'bullish'}",
            "'candle': {'within': 5.0, 'type': 'bullish'}",
            "'candle': {'within': 0, 'type': 'bullish'}",
            "'candle': {'within': 251, 'type': 'bullish'}",
            "'candle': {'interval': 'week', 'within': 53, 'type': 'bullish'}",
            "'candle': {'interval': 'month', 'within': 13, 'type': 'bullish'}",
            "'candle': {'within': 5, 'type': 'bullish', 'minCount': 0}",
            "'candle': {'within': 5, 'type': 'bullish', 'minCount': 6}",
            "'volume': {'average': 20, 'minRatio': 2}",
            "'volume': {'within': 5, 'minRatio': 2}",
            "'volume': {'within': 5, 'average': 20}",
            "'volume': {'interval': 'week', 'within': 53, 'average': 20, 'minRatio': 2}",
            "'volume': {'within': 5, 'average': 10, 'minRatio': 2}",
            "'volume': {'interval': 'month', 'within': 5, 'average': 120, 'minRatio': 2}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 0}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': '2'}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 2, 'candle': 'any'}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 2, 'minCount': 6}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 1000000.0001}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 0.00001}",
            "'volume': {'within': 5, 'average': 20, 'minRatio': 1e999999999}",
            "'change': {'minRate': 3}",
            "'change': {'within': 5}",
            "'change': {'within': 5, 'minRate': '3'}",
            "'change': {'interval': 'month', 'within': 13, 'minRate': 3}",
            "'change': {'within': 5, 'minRate': 3, 'minCount': 6}",
            "'change': {'within': 5, 'minRate': 1000000.0001}",
            "'change': {'within': 5, 'minRate': -1000000.0001}",
            "'change': {'within': 5, 'minRate': 0.00001}",
            "'change': {'within': 5, 'minRate': -1e999999999}",
            "'goldenCross': {'long': 60}",
            "'goldenCross': {'short': 20}",
            "'goldenCross': {'short': 10, 'long': 60}",
            "'goldenCross': {'short': 20, 'long': 50}",
            "'goldenCross': {'short': '20', 'long': 60}",
            "'goldenCross': {'short': 60, 'long': 60}",
            "'goldenCross': {'short': 60, 'long': 20}",
            "'goldenCross': {'interval': 'month', 'short': 20, 'long': 120}",
            "'goldenCross': {'interval': 'year', 'short': 20, 'long': 60}",
            "'goldenCross': {'short': 20, 'long': 60, 'min': 0}",
            "'goldenCross': {'short': 20, 'long': 60, 'max': 0}",
            "'goldenCross': {'short': 20, 'long': 60, 'min': 251}",
            "'goldenCross': {'short': 20, 'long': 60, 'max': 251}",
            "'goldenCross': {'interval': 'week', 'short': 20, 'long': 60, 'max': 53}",
            "'goldenCross': {'interval': 'month', 'short': 20, 'long': 60, 'max': 13}",
            "'goldenCross': {'short': 20, 'long': 60, 'min': 6, 'max': 5}",
            "'goldenCross': {'short': 20, 'long': 60, 'max': 5.5}",
            "'goldenCross': {'short': 20, 'long': 60, 'max': ' '}",
            "'goldenCross': {'short': 20, 'long': 60, 'unknownField': 1}",
            "'bullishStreak': {}", "'bullishStreak': {'min': 1}", "'bullishStreak': {'min': 21}",
            "'bullishStreak': {'min': 2.5}",
            "'risingStreak': {}", "'risingStreak': {'min': 1}", "'risingStreak': {'min': 21}",
            "'psychology': {}", "'psychology': {'min': null, 'max': null}",
            "'psychology': {'min': -1}", "'psychology': {'min': 101}", "'psychology': {'min': 74.5}",
            "'psychology': {'max': -1}", "'psychology': {'max': 101}", "'psychology': {'min': 76, 'max': 75}",
            "'bullishStreak': {'min': 2, 'within': 0}", "'bullishStreak': {'min': 2, 'within': 251}",
            "'bullishStreak': {'interval': 'week', 'min': 2, 'within': 53}",
            "'bullishStreak': {'interval': 'month', 'min': 2, 'within': 13}",
            "'risingStreak': {'min': 2, 'within': 251}",
            "'psychology': {'interval': 'week', 'min': 75, 'within': 53}",
            "'aboveMa50': {'interval': 'month', 'within': 13}",
            "'aboveMa50': {'average': 10}", "'aboveMa50': {'interval': 'month', 'average': 120}",
            "'volume': {'within': 5, 'average': 50, 'minRatio': 2}", "'goldenCross': {'short': 50, 'long': 60}",
            "'minRsWithin': 5", "'minRs': 80, 'minRsWithin': 0", "'minRs': 80, 'minRsWithin': 251",
            "'maxGapWithin': 5", "'maxGap': 5, 'maxGapWithin': 0", "'maxGap': 5, 'maxGapWithin': 251",
            "'aboveMa50': {'interval': 'year'}", "'aboveMa50': {'unknownField': 1}"})
    void 빠진_값과_모르는_필드와_틀린_형식과_범위를_벗어난_값은_COMMON_001이다(String field) {
        assertFailure("COMMON-001", field.replace('\'', '"'));
    }

    /** 마지막은 공백만 더한 빈 조건이라, 크기 한도(10000)가 없으면 200이 된다. */
    static List<String> 받지_않는_본문() {
        return List.of("", "null", "[]", "{" + " ".repeat(10_001) + "}");
    }

    @ParameterizedTest
    @MethodSource("받지_않는_본문")
    void 본문이_객체가_아니거나_한도를_넘으면_COMMON_001이다(String body) {
        postBody(body).expectStatus().isBadRequest().expectBody().jsonPath("$.error.code").isEqualTo("COMMON-001");
    }

    /** ISO-2022-CN은 Java가 쓰지 못하는 문자 집합이라, 폼 본문을 읽으려 하면 500이 된다. */
    @Test
    void JSON이_아닌_Content_Type은_415다() {
        client.post().uri("/api/screener")
                .header("Content-Type", "application/x-www-form-urlencoded;charset=ISO-2022-CN").exchange()
                .expectStatus().isEqualTo(415);
    }

    /** 범위의 양 끝과, 생략과 같은 null은 받는다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "'candle': {'interval': 'day', 'within': 250, 'type': 'bullish', 'minCount': 250},"
                    + " 'volume': {'interval': 'day', 'within': 1, 'average': 120, 'minRatio': 0.01, 'minCount': 1},"
                    + " 'bullishStreak': {'min': 20}, 'risingStreak': {'min': 20},"
                    + " 'goldenCross': {'interval': 'day', 'short': 5, 'long': 20, 'min': 1, 'max': 250},"
                    + " 'psychology': {'min': 0, 'max': 0}, 'minRs': 1, 'maxGap': 0",
            "'candle': {'interval': 'week', 'within': 52, 'type': 'bearish', 'minCount': 52},"
                    + " 'volume': {'interval': 'week', 'within': 52, 'average': 120, 'minRatio': 2, 'candle': 'bearish'},"
                    + " 'goldenCross': {'interval': 'week', 'short': 60, 'long': 120, 'min': 52, 'max': 52},"
                    + " 'psychology': {'interval': 'week', 'min': 100, 'max': 100}, 'minRs': 99, 'maxGap': 100",
            "'candle': {'interval': 'month', 'within': 12, 'type': 'bullish', 'minCount': 12},"
                    + " 'volume': {'interval': 'month', 'within': 12, 'average': 60, 'minRatio': 2.5},"
                    + " 'goldenCross': {'interval': 'month', 'short': 20, 'long': 60, 'min': 12, 'max': 12},"
                    + " 'change': {'interval': 'month', 'within': 12, 'minRate': -0.5, 'minCount': 12}",
            "'market': null, 'sectorId': null, 'sort': null, 'page': null, 'candle': null, 'volume': null,"
                    + " 'change': null, 'bullishStreak': null, 'risingStreak': null, 'psychology': null,"
                    + " 'aboveMa50': null, 'goldenCross': null",
            "'candle': {'interval': null, 'within': 1, 'type': 'bullish', 'minCount': null},"
                    + " 'volume': {'within': 1, 'average': 5, 'minRatio': 1, 'candle': null},"
                    + " 'goldenCross': {'interval': null, 'short': 5, 'long': 20, 'min': null, 'max': null},"
                    + " 'psychology': {'min': null, 'max': 0}, 'aboveMa50': {'interval': null}",
            "'bullishStreak': {'min': 20, 'within': 250}, 'risingStreak': {'min': 20, 'within': 250},"
                    + " 'psychology': {'min': 0, 'within': 250}, 'aboveMa50': {'average': 120, 'within': 250},"
                    + " 'minRs': 1, 'minRsWithin': 250, 'maxGap': 0, 'maxGapWithin': 250",
            "'bullishStreak': {'interval': 'week', 'min': 20, 'within': 52},"
                    + " 'risingStreak': {'interval': 'month', 'min': 20, 'within': 12},"
                    + " 'psychology': {'interval': 'week', 'min': 0, 'within': 52},"
                    + " 'aboveMa50': {'interval': 'month', 'average': 60, 'within': 12},"
                    + " 'minRs': 1, 'minRsWithin': 1, 'maxGap': 0, 'maxGapWithin': 1",
            "'bullishStreak': {'min': 2, 'within': null}, 'psychology': {'min': 0, 'within': null},"
                    + " 'aboveMa50': {'average': null, 'within': null}, 'minRsWithin': null, 'maxGapWithin': null",
            "'volume': {'within': 1, 'average': 5, 'minRatio': 0.0001}, 'change': {'within': 1, 'minRate': 1000000}",
            "'volume': {'within': 1, 'average': 5, 'minRatio': 1000000}, 'change': {'within': 1, 'minRate': -1000000}"})
    void 범위의_양_끝과_null은_받는다(String fields) {
        assertCounts(search(fields.replace('\'', '"')), 0, 0);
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
