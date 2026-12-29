package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * 차트 시세를 HTTP 응답과 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다.
 * 요청 뒤에 DB를 바꾸면 MyBatis가 앞에서 읽은 값을 다시 쓰므로 첫 요청 전에 모두 바꾼다.
 */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class StockCandlesTest {

    /** 목요일. 다음 날인 금요일은 거래일이지만 공개 전이다. */
    private static final String AS_OF = "2025-01-09";
    private static final String UNPUBLISHED = "2025-01-10";
    private static final String SPLIT = "000010";

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;

    /** 1월 6일에 기준가가 700원에서 300원이 됐다. 그 앞의 가격에는 3/7, 거래량에는 7/3을 곱한다. */
    @BeforeEach
    void 액면분할한_종목을_둔다() {
        for (String day : List.of(AS_OF, UNPUBLISHED)) {
            jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?::date, 100), ('KOSDAQ', ?::date, 100)",
                    day, day);
        }
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?::date, 'COMPLETED', now())",
                AS_OF);

        price(SPLIT, "2024-11-29", 600, 700, 560, 630, 30);
        halted(SPLIT, "2024-12-16", 630);
        price(SPLIT, "2024-12-24", 700, 770, 690, 710, 10);
        price(SPLIT, "2024-12-26", 720, 770, 690, 730, 10);
        halted(SPLIT, "2024-12-30", 730);
        price(SPLIT, "2025-01-02", 740, 800, 735, 750, 10);
        price(SPLIT, "2025-01-03", 745, 790, 650, 700, 20);
        price(SPLIT, "2025-01-06", 300, 320, 290, 310, 100);
        price(SPLIT, "2025-01-07", 310, 350, 305, 340, 200);
        price(SPLIT, AS_OF, 340, 345, 285, 330, 50);
        adjustment(SPLIT, "2025-01-06", 300, 700);
        history(SPLIT, "2024-11-29", "COMMON");
        listed(SPLIT);

        price(SPLIT, UNPUBLISHED, 33, 9999, 1, 40, 7000);
        adjustment(SPLIT, UNPUBLISHED, 33, 330);
    }

    @Test
    void 일봉의_모든_필드가_문서와_같고_거래가_없는_날은_종가와_거래량_0만_있다() {
        client.get().uri(uri(SPLIT, "interval=day&from=2024-12-30&to=2025-01-02&warmup=0")).exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-01-09", "data": {"candles": [
                          {"date": "2024-12-30", "openPrice": null, "highPrice": null, "lowPrice": null,
                           "closePrice": 312.86, "volume": 0, "highDate": null, "lowDate": null},
                          {"date": "2025-01-02", "openPrice": 317.14, "highPrice": 342.86, "lowPrice": 315,
                           "closePrice": 321.43, "volume": 23, "highDate": "2025-01-02", "lowDate": "2025-01-02"}]}}
                        """, JsonCompareMode.STRICT);
    }

    /** 12월 24일이 있는 주의 거래량은 20 × 7/3 = 46.67이다. 날마다 반올림해서 더하면 46이 된다. */
    @Test
    void 주_월_연봉이_손으로_계산한_수정주가와_같고_끝나지_않은_봉은_공개된_날까지의_값이다() {
        assertThat(candles(SPLIT, "interval=week")).containsExactly(
                "2024-11-29 257.14 300 240 270 70 2024-11-29 2024-11-29",
                "2024-12-16 null null null 270 0 null null",
                "2024-12-24 300 330 295.71 312.86 47 2024-12-24 2024-12-24",
                "2024-12-30 317.14 342.86 278.57 300 70 2025-01-02 2025-01-03",
                "2025-01-06 300 350 285 330 350 2025-01-07 2025-01-09");
        assertThat(candles(SPLIT, "interval=month")).containsExactly(
                "2024-11-29 257.14 300 240 270 70 2024-11-29 2024-11-29",
                "2024-12-16 300 330 295.71 312.86 47 2024-12-24 2024-12-24",
                "2025-01-02 317.14 350 278.57 330 420 2025-01-07 2025-01-03");
        assertThat(candles(SPLIT, "interval=year")).containsExactly(
                "2024-11-29 257.14 330 240 312.86 117 2024-12-24 2024-11-29",
                "2025-01-02 317.14 350 278.57 330 420 2025-01-07 2025-01-03");
    }

    /** 1월 2일까지만 불러도 1월 6일의 액면분할이 반영된다. */
    @Test
    void to가_기간_중간이면_그날까지의_값이고_from이_중간이면_그_봉은_자르지_않고_warmup에_들어간다() {
        assertThat(candles(SPLIT, "interval=week&from=2024-12-30&to=2025-01-02&warmup=0")).containsExactly(
                "2024-12-30 317.14 342.86 315 321.43 23 2025-01-02 2025-01-02");
        assertThat(candles(SPLIT, "interval=week&from=2025-01-03&to=2025-01-07&warmup=1")).containsExactly(
                "2024-12-30 317.14 342.86 278.57 300 70 2025-01-02 2025-01-03",
                "2025-01-06 300 350 290 340 300 2025-01-07 2025-01-06");
    }

    /** 1월 8일은 시세가 없다. from=2025-01-07의 주봉은 1월 6일 봉이라 요청 구간에 봉이 없다. */
    @ParameterizedTest
    @CsvSource({
            "interval=day, 11-29 12-16 12-24 12-26 12-30 01-02 01-03 01-06 01-07 01-09",
            "interval=day&to=2024-12-24&warmup=1, 11-29 12-16 12-24",
            "interval=day&from=2025-01-07&to=2025-12-31&warmup=2, 01-03 01-06 01-07 01-09",
            "interval=day&from=2025-01-07&warmup=0, 01-07 01-09",
            "interval=day&from=2024-12-16&to=2024-12-24&warmup=300, 11-29 12-16 12-24",
            "interval=week&from=2024-12-28&warmup=2, 12-16 12-24 12-30 01-06",
            "interval=day&from=2025-01-08&to=2025-01-08&warmup=5, ''",
            "interval=day&from=2025-01-10&warmup=5, ''",
            "interval=week&from=2025-01-07&warmup=5, ''"})
    void 요청_구간_앞에_warmup_개수만큼_더_주고_모자라면_있는_만큼_구간에_봉이_없으면_빈_배열이다(String query, String days) {
        assertThat(dates(SPLIT, query)).isEqualTo(days);
    }

    @Test
    void warmup을_생략하면_120개를_더_준다() {
        stock("000020");
        jdbc.update("INSERT INTO daily_price SELECT '000020', day::date, 'KOSPI', 100, 100, 100, 100, 0, 1, 1, 1, 1"
                + " FROM generate_series(?::date - 129, ?::date, interval '1 day') day", AS_OF, AS_OF);
        history("000020", "2024-01-01", "COMMON");
        listed("000020");

        assertThat(candles("000020", "interval=day&from=" + AS_OF)).hasSize(121);
    }

    /** 1월 7일에 합병했다. 스팩 기간의 값이 섞이면 시가, 고가, 저가, 거래량이 모두 달라진다. */
    @Test
    void 합병한_스팩은_합병_전_시세를_어느_봉과_warmup에도_쓰지_않는다() {
        price("000030", "2024-12-30", 7777, 99999, 1, 5555, 88888);
        price("000030", "2025-01-06", 8888, 99999, 1, 6666, 99999);
        price("000030", "2025-01-07", 3000, 3100, 2900, 3050, 100);
        price("000030", AS_OF, 3050, 3300, 3000, 3200, 200);
        adjustment("000030", "2025-01-07", 3000, 6666);
        history("000030", "2024-12-30", "SPAC");
        history("000030", "2025-01-07", "COMMON");
        listed("000030");

        for (String interval : List.of("week", "month", "year")) {
            assertThat(candles("000030", "interval=" + interval)).as(interval).containsExactly(
                    "2025-01-07 3000 3300 2900 3200 300 2025-01-09 2025-01-07");
        }
        assertThat(dates("000030", "interval=day&from=2024-12-30")).isEqualTo("01-07 01-09");
        assertThat(dates("000030", "interval=day&from=2025-01-09&warmup=5")).isEqualTo("01-07 01-09");
    }

    /** 000040은 상장폐지, 000050은 시세만 있고 서비스 대상이 아닌 종목, 999999는 없는 종목이다. */
    @ParameterizedTest
    @ValueSource(strings = {"000040", "000050", "999999"})
    void 볼_수_없는_종목의_차트는_이유와_관계없이_똑같이_STOCK_001이다(String code) {
        price("000040", "2025-01-07", 100, 100, 100, 100, 1);
        history("000040", "2025-01-07", "COMMON");
        history("000040", AS_OF, "UNKNOWN");
        price("000050", AS_OF, 100, 100, 100, 100, 1);

        client.get().uri(uri(code, "interval=day")).exchange()
                .expectStatus().isNotFound()
                .expectBody().json("""
                        {"success": false, "error": {"code": "STOCK-001", "message": "볼 수 없는 종목입니다."}}
                        """, JsonCompareMode.STRICT);
    }

    @Test
    void 공개된_날짜가_하나도_없으면_DATE_002이고_날짜_형식이_틀렸으면_DATE_001이_먼저다() {
        jdbc.update("DELETE FROM batch_run");

        assertBadRequest("DATE-002", "interval=day");
        assertBadRequest("DATE-001", "interval=day&from=2025-13-01");
        assertBadRequest("DATE-001", "interval=day&to=abc");
    }

    /** 이름만 있고 값이 빈 요청은 생략이 아니다. */
    @ParameterizedTest
    @CsvSource({"DATE-001, interval=day&from=", "DATE-001, interval=day&to=",
            "COMMON-001, interval=hour", "COMMON-001, interval=",
            "COMMON-001, interval=day&warmup=-1", "COMMON-001, interval=day&warmup=301",
            "COMMON-001, interval=day&warmup=abc", "COMMON-001, interval=day&warmup="})
    void 허용하지_않은_값과_빈_값은_거절한다(String code, String query) {
        assertBadRequest(code, query);
    }

    // ---- 도구

    private static String uri(String code, String query) {
        return "/api/stocks/" + code + "/candles?" + query;
    }

    /** 날짜 시가 고가 저가 종가 거래량 최고가일 최저가일 */
    private List<String> candles(String code, String query) {
        byte[] body = client.get().uri(uri(code, query)).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        List<Map<String, Object>> candles = JsonPath.read(new String(body, StandardCharsets.UTF_8), "$.data.candles");
        return candles.stream().map(candle -> Stream.of("date", "openPrice", "highPrice", "lowPrice", "closePrice",
                        "volume", "highDate", "lowDate")
                .map(field -> candle.get(field) instanceof Number number
                        ? new BigDecimal(number.toString()).stripTrailingZeros().toPlainString()
                        : String.valueOf(candle.get(field)))
                .collect(Collectors.joining(" "))).toList();
    }

    /** 봉의 날짜를 월-일로 줄여 쓴다. */
    private String dates(String code, String query) {
        return candles(code, query).stream().map(candle -> candle.substring(5, 10)).collect(Collectors.joining(" "));
    }

    private void assertBadRequest(String code, String query) {
        client.get().uri(uri(SPLIT, query)).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    private void stock(String code) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSPI', 'COMMON') ON CONFLICT DO NOTHING", code);
    }

    private void halted(String code, String day, int close) {
        price(code, day, null, null, null, close, 0);
    }

    private void price(String code, String day, Integer open, Integer high, Integer low, int close, long volume) {
        stock(code);
        jdbc.update("INSERT INTO daily_price VALUES (?, ?::date, 'KOSPI', ?, ?, ?, ?, 0, ?, 1, 1, 1)",
                code, day, open, high, low, close, volume);
    }

    private void adjustment(String code, String day, int basePrice, int prevClose) {
        jdbc.update("INSERT INTO price_adjustment VALUES (?, ?::date, ?, ?)", code, day, basePrice, prevClose);
    }

    /** 기준일의 서비스 대상으로 둔다. */
    private void listed(String code) {
        jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date) VALUES (?, ?::date)", code, AS_OF);
    }

    private void history(String code, String from, String type) {
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?::date, ?, ?)", code, from, type,
                type.equals("UNKNOWN") ? null : "가짜 주식회사");
    }
}
