package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Transactional;

/** 주도주 보드와 종목 상세를 HTTP 응답과 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class LeadersAndStockDetailTest {

    /** 금요일과 월요일은 공개했고 화요일은 거래일이지만 공개 전이다. */
    private static final LocalDate FRI = LocalDate.of(2025, 3, 7);
    private static final LocalDate MON = LocalDate.of(2025, 3, 10);
    private static final LocalDate TUE = LocalDate.of(2025, 3, 11);

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 거래일과_공개된_날짜를_둔다() {
        for (LocalDate day : List.of(FRI, MON, TUE)) {
            jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?, 100), ('KOSDAQ', ?, 100)", day, day);
        }
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " VALUES (?, 'COMPLETED', now()), (?, 'COMPLETED', now())", FRI, MON);
    }

    /** 근접은 5%인 종목만 세고 5.004%는 세지 않는다. 000020은 기준가가 0이다. */
    @Test
    void 생략하면_전체_시장의_돌파_탭과_5퍼센트이고_모든_필드가_문서와_같다() {
        price("000010", MON, "KOSPI", 8150, -100, null, null);
        indicator("000010", MON, 97, true, "1.235", 4100, 9000, "2.345");
        price("000020", MON, "KOSDAQ", 500, 500, null, null);
        indicator("000020", MON, 80, true, "0", 400, 500, null);
        leader("000030", MON, "KOSDAQ", 90, false, "5");
        leader("000040", MON, "KOSPI", 90, false, "5.004");
        long sector = sector("조선");
        classify("000010", sector);

        client.get().uri("/api/leaders").exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-03-10", "data": {"counts": {"breakout": 2, "near": 1}, "stocks": [
                          {"code": "000010", "name": "가짜종목", "market": "KOSPI",
                           "sector": {"id": %d, "name": "조선"},
                           "closePrice": 8150, "changeRate": -1.21, "rs": 97, "isDelisted": false,
                           "volumeRatio": 2.35, "highGapPct": 1.24, "low52w": 4100},
                          {"code": "000020", "name": "가짜종목", "market": "KOSDAQ", "sector": null,
                           "closePrice": 500, "changeRate": null, "rs": 80, "isDelisted": false,
                           "volumeRatio": null, "highGapPct": 0, "low52w": 400}]}}
                        """.formatted(sector), JsonCompareMode.STRICT);
    }

    /** 000020과 000070은 RS 79다. 000080은 직전 252거래일에 거래가 없어 신고가를 판정하지 않은 종목이다. */
    @ParameterizedTest
    @CsvSource({"maxGap=0, 3, 91", "maxGap=5, 53, 91", "maxGap=100, 6453, 91", "maxGap=100&market=KOSPI, 45, 1",
            "maxGap=0&market=KOSPI, '', 1"})
    void RS_80_이상을_돌파와_근접으로_나눠_RS_순으로_주고_어느_탭이든_개수가_같다(String query, String near, String breakout) {
        leader("000010", MON, "KOSPI", 80, true, "0");
        leader("000020", MON, "KOSPI", 79, true, "0");
        leader("000030", MON, "KOSDAQ", 80, false, "0");
        leader("000040", MON, "KOSPI", 95, false, "5.004");
        leader("000050", MON, "KOSPI", 90, false, "5");
        leader("000060", MON, "KOSDAQ", 99, false, "100");
        leader("000070", MON, "KOSPI", 79, false, "0");
        leader("000080", MON, "KOSPI", 85, null, null);
        leader("000090", MON, "KOSDAQ", 98, true, "2");

        assertLeaders(leaders("tab=near&" + query), near, breakout.length(), near.length());
        assertLeaders(leaders("tab=breakout&" + query), breakout, breakout.length(), near.length());
    }

    /** 토요일을 부르면 금요일이다. 000010은 뒤에 코스피로 옮겼고, 000020은 월요일 목록에서 빠져 시세만 남았다. */
    @Test
    void 지난_날짜는_그날의_시장과_RS이고_상장폐지된_종목은_지난_날짜에만_있다() {
        leader("000010", FRI, "KOSDAQ", 80, true, "0");
        leader("000010", MON, "KOSPI", 81, true, "0");
        delisted("000020");

        String past = leaders("date=2025-03-08&market=KOSDAQ");
        assertThat(JsonPath.<String>read(past, "$.asOf")).isEqualTo("2025-03-07");
        assertLeaders(past, "21", 2, 0);
        assertThat(JsonPath.<List<String>>read(past, "$.data.stocks[*].market")).containsExactly("KOSDAQ", "KOSDAQ");
        assertThat(JsonPath.<List<Integer>>read(past, "$.data.stocks[*].rs")).containsExactly(90, 80);
        assertThat(JsonPath.<List<Boolean>>read(past, "$.data.stocks[*].isDelisted")).containsExactly(true, false);

        assertLeaders(leaders("market=ALL"), "1", 1, 0);
        assertBadRequest("DATE-002", "/api/leaders?date=2025-03-11");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/leaders", "/api/stocks/000010"})
    void 공개된_날짜가_하나도_없으면_DATE_002다(String uri) {
        leader("000010", MON, "KOSPI", 90, true, "0");
        jdbc.update("DELETE FROM batch_run");

        assertBadRequest("DATE-002", uri);
    }

    /** 이름만 있고 값이 빈 요청은 생략이 아니다. */
    @ParameterizedTest
    @ValueSource(strings = {"market=NYSE", "market=", "tab=newHigh", "tab=", "maxGap=-1", "maxGap=101", "maxGap=5.5",
            "maxGap=abc", "maxGap="})
    void 허용하지_않은_값과_빈_값은_COMMON_001이다(String query) {
        assertBadRequest("COMMON-001", "/api/leaders?" + query);
    }

    /** 화요일은 공개 전이라 시세, 지표, 목록에서 빠진 이력을 모두 쓰지 않는다. 000020은 기준가가 0이고 거래가 없다. */
    @Test
    void 상세는_공개된_최근_날짜의_값이고_모든_필드가_문서와_같다() {
        price("000010", MON, "KOSPI", 801, 1, 790, 810);
        indicator("000010", MON, 97, true, "0", 400, 900, "2.345");
        price("000010", TUE, "KOSDAQ", 1000, 199, 300, 1100);
        indicator("000010", TUE, 50, false, "1", 300, 1100, "9");
        history("000010", FRI, "COMMON");
        history("000010", TUE, "UNKNOWN");
        price("000020", MON, "KOSDAQ", 8150, 8150, null, null);
        indicator("000020", MON, null, null, null, null, null, null);
        long sector = sector("조선");
        classify("000010", sector);
        classify("000020", null);

        assertDetail("000010", """
                {"success": true, "asOf": "2025-03-10", "data": {
                  "code": "000010", "name": "가짜종목", "market": "KOSPI",
                  "sector": {"id": %d, "name": "조선"}, "closePrice": 801,
                  "changeRate": 0.13, "rs": 97, "isDelisted": false, "volumeRatio": 2.35, "priceChange": 1,
                  "lowPrice": 790, "highPrice": 810, "low52w": 400, "high52w": 900,
                  "tradingValue": 94760000000, "marketCap": 2403000000000}}
                """.formatted(sector));
        assertDetail("000020", """
                {"success": true, "asOf": "2025-03-10", "data": {
                  "code": "000020", "name": "가짜종목", "market": "KOSDAQ", "sector": null, "closePrice": 8150,
                  "changeRate": null, "rs": null, "isDelisted": false, "volumeRatio": null, "priceChange": 8150,
                  "lowPrice": null, "highPrice": null, "low52w": null, "high52w": null,
                  "tradingValue": 94760000000, "marketCap": 24450000000000}}
                """);
    }

    /** 000020은 상장폐지, 000030은 시세만 있고 서비스 대상이 아닌 종목, 999999는 없는 종목이다. */
    @ParameterizedTest
    @ValueSource(strings = {"000020", "000030", "999999"})
    void 볼_수_없는_종목의_상세는_이유와_관계없이_똑같이_STOCK_001이다(String code) {
        delisted("000020");
        price("000030", MON, "KOSPI", 100, 0, null, null);

        client.get().uri("/api/stocks/" + code).exchange()
                .expectStatus().isNotFound()
                .expectBody().json("""
                        {"success": false, "error": {"code": "STOCK-001", "message": "볼 수 없는 종목입니다."}}
                        """, JsonCompareMode.STRICT);
    }

    // ---- 도구

    private String leaders(String query) {
        byte[] body = client.get().uri("/api/leaders?" + query).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    /** 000010, 000030의 순서를 13으로 줄여 쓴다. */
    private static void assertLeaders(String body, String order, int breakout, int near) {
        assertThat(JsonPath.<List<?>>read(body, "$.data.stocks")).hasSize(order.length());
        assertThat(JsonPath.<List<String>>read(body, "$.data.stocks[*].code").stream()
                .map(code -> code.substring(4, 5)).collect(Collectors.joining())).isEqualTo(order);
        assertThat(JsonPath.<Integer>read(body, "$.data.counts.breakout")).isEqualTo(breakout);
        assertThat(JsonPath.<Integer>read(body, "$.data.counts.near")).isEqualTo(near);
    }

    private void assertDetail(String code, String expected) {
        client.get().uri("/api/stocks/" + code).exchange()
                .expectStatus().isOk()
                .expectBody().json(expected, JsonCompareMode.STRICT);
    }

    private void assertBadRequest(String code, String uri) {
        client.get().uri(uri).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    private void delisted(String code) {
        leader(code, FRI, "KOSDAQ", 90, true, "0");
        price(code, MON, "KOSDAQ", 100, 0, null, null);
        history(code, FRI, "COMMON");
        history(code, MON, "UNKNOWN");
    }

    private void leader(String code, LocalDate day, String market, int rs, Boolean newHigh, String gap) {
        price(code, day, market, 100, 0, null, null);
        indicator(code, day, rs, newHigh, gap, 50, 100, "1");
    }

    /** stock.market은 모두 KOSPI로 두어 그날의 시장을 쓰는지 드러나게 한다. 저장된 market_cap은 모두 1이다. */
    private void price(String code, LocalDate day, String market, long close, long change, Integer low, Integer high) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSPI', 'COMMON') ON CONFLICT DO NOTHING", code);
        jdbc.update("INSERT INTO daily_price VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 94760000000, 3000000000, 1)",
                code, day, market, low, high, low, close, change);
    }

    private void indicator(String code, LocalDate day, Integer rs, Boolean newHigh, String gap, Integer low52w,
            Integer high52w, String volumeRatio) {
        jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date, rs_rating, is_new_high, high_gap_pct,"
                + " low_52w, high_52w, volume_ratio) VALUES (?, ?, ?, ?, ?::numeric, ?, ?, ?::numeric)",
                code, day, rs, newHigh, gap, low52w, high52w, volumeRatio);
    }

    /** sectorId가 null이면 확인했지만 미정인 종목이다. 부르지 않은 종목은 분류표에 없다. */
    private void classify(String code, Long sectorId) {
        jdbc.update("INSERT INTO stock_sector VALUES (?, ?)", code, sectorId);
    }

    private long sector(String name) {
        jdbc.update("INSERT INTO sector_category (name) VALUES ('가짜대분류') ON CONFLICT DO NOTHING");
        return jdbc.queryForObject("INSERT INTO sector (category_id, name) SELECT category_id, ? FROM sector_category"
                + " RETURNING sector_id", Long.class, name);
    }

    private void history(String code, LocalDate from, String type) {
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, from, type,
                type.equals("UNKNOWN") ? null : "가짜 주식회사");
    }
}
