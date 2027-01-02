package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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

/** 종목 목록 조회를 HTTP 응답과 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class StockListTest {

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

    /** 0.125%와 2.345배는 0.13과 2.35가, 신고가까지 1.235%는 주도주 보드처럼 1.24가 된다. 시가총액은 801 × 30억이고, 저장된 market_cap은 모두 1이다. 000020은 기준가가 0이다. */
    @Test
    void 모든_필드가_문서와_같고_구할_수_없는_값은_null이다() {
        stock("000010", "가짜중공업", "KOSPI");
        price("000010", MON, "KOSPI", 801, 1, 1_840_000, 94_760_000_000L, 3_000_000_000L);
        indicator("000010", MON, 97, true, "2.345");
        gap("000010", "1.235");
        stock("000020", "가짜바이오", "KOSDAQ");
        price("000020", MON, "KOSDAQ", 8150, 8150, 0, 0, 1000);
        indicator("000020", MON, null, null, null);
        long sector = sector("조선");
        classify("000010", sector);
        classify("000020", null);

        client.get().uri("/api/stocks").exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-03-10", "data": {"totalCount": 2, "totalPages": 1, "stocks": [
                          {"code": "000010", "name": "가짜중공업", "market": "KOSPI",
                           "sector": {"id": %d, "name": "조선"},
                           "closePrice": 801, "changeRate": 0.13, "rs": 97, "isDelisted": false, "volumeRatio": 2.35,
                           "volume": 1840000, "tradingValue": 94760000000, "marketCap": 2403000000000,
                           "isNewHigh": true, "highGapPct": 1.24},
                          {"code": "000020", "name": "가짜바이오", "market": "KOSDAQ", "sector": null,
                           "closePrice": 8150, "changeRate": null, "rs": null, "isDelisted": false,
                           "volumeRatio": null, "volume": 0, "tradingValue": 0, "marketCap": 8150000,
                           "isNewHigh": null, "highGapPct": null}]}}
                        """.formatted(sector), JsonCompareMode.STRICT);
    }

    @Test
    void 휴장일이면_바로_앞_거래일의_결과이고_공개하지_않은_거래일은_DATE_002다() {
        simple("000010", FRI, 90);
        simple("000020", MON, 80);

        String saturday = get("date=2025-03-08");
        assertThat(JsonPath.<String>read(saturday, "$.asOf")).isEqualTo("2025-03-07");
        assertThat(codes(saturday)).containsExactly("000010");
        assertFailure("DATE-002", "date=2025-03-11");
    }

    /** 한 테스트의 요청들은 같은 트랜잭션이라 MyBatis가 앞 요청의 공개 날짜를 다시 쓴다. 그래서 첫 요청 전에 지운다. */
    @Test
    void 공개된_날짜가_하나도_없으면_DATE_002다() {
        jdbc.update("DELETE FROM batch_run");

        assertFailure("DATE-002", "");
    }

    @Test
    void 지난_날짜의_시장과_시장_필터는_그날의_시장이다() {
        stock("000010", "가짜이전", "KOSPI");
        price("000010", FRI, "KOSDAQ", 100, 0, 1, 1, 1);
        indicator("000010", FRI, 90, false, "1");

        String kosdaq = get("date=2025-03-07&market=KOSDAQ");
        assertThat(codes(kosdaq)).containsExactly("000010");
        assertThat(JsonPath.<String>read(kosdaq, "$.data.stocks[0].market")).isEqualTo("KOSDAQ");
        assertCounts(get("date=2025-03-07&market=KOSPI"), 0, 0);
    }

    /** 000020은 월요일 목록에서 빠져 지표가 없다. 시세는 남아 있어도 나오면 안 된다. */
    @Test
    void 상장폐지된_종목은_최근_날짜에는_없고_지난_날짜에는_그날의_RS로_있다() {
        simple("000010", FRI, 80);
        simple("000010", MON, 80);
        simple("000020", FRI, 90);
        price("000020", MON, "KOSPI", 100, 0, 1, 1, 1);
        history("000020", FRI, "COMMON");
        history("000020", MON, "UNKNOWN");
        long sector = sector("조선");
        classify("000010", sector);
        classify("000020", sector);

        for (String query : List.of("", "&codes=000010,000020", "&query=가짜", "&sectorId=" + sector)) {
            String latest = get("market=ALL" + query);
            assertThat(codes(latest)).containsExactly("000010");
            assertCounts(latest, 1, 1);

            String past = get("date=2025-03-07" + query);
            assertThat(codes(past)).containsExactly("000020", "000010");
            assertCounts(past, 2, 1);
            assertThat(JsonPath.<List<Boolean>>read(past, "$.data.stocks[*].isDelisted")).containsExactly(true, false);
            assertThat(JsonPath.<List<Integer>>read(past, "$.data.stocks[*].rs")).containsExactly(90, 80);
        }
    }

    @Test
    void 아직_공개하지_않은_다음_날_목록에서_빠진_종목은_상장폐지가_아니다() {
        simple("000010", MON, 90);
        history("000010", FRI, "COMMON");
        history("000010", TUE, "UNKNOWN");

        String body = get("");

        assertThat(codes(body)).containsExactly("000010");
        assertThat(JsonPath.<Boolean>read(body, "$.data.stocks[0].isDelisted")).isFalse();
    }

    /** 105개 중 15개는 RS가 없고 나머지는 세 값 중 하나다. 거래대금은 모두 같다. */
    @ParameterizedTest
    @ValueSource(strings = {"sort=rs&dir=desc", "sort=rs&dir=asc", "sort=tradingValue"})
    void 끝까지_넘기면_모든_종목이_한_번씩_나오고_RS가_없는_종목은_맨_뒤다(String sort) {
        List<String> all = 종목_105개를_둔다();

        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            String body = get(sort + "&page=" + page);
            assertCounts(body, 105, 3);
            assertThat(codes(body)).hasSize(page == 3 ? 5 : 50);
            seen.addAll(codes(body));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
        assertThat(seen.subList(90, 105)).allMatch(code -> Integer.parseInt(code) % 7 == 0);
        for (String page : List.of("4", "2147483647")) {
            String body = get(sort + "&page=" + page);
            assertCounts(body, 105, 3);
            assertThat(codes(body)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"asc", "desc"})
    void 값이_같으면_방향과_관계없이_RS_시가총액이_높은_순_종목코드_순이다(String dir) {
        tied("000001", null, 99);
        tied("000002", 80, 10);
        tied("000003", 80, 20);
        tied("000005", 90, 5);
        tied("000004", 90, 5);

        assertThat(codes(get("sort=tradingValue&dir=" + dir)))
                .containsExactly("000004", "000005", "000003", "000002", "000001");
    }

    /**
     * 열마다 순서가 다르다. 000010과 000020의 등락률은 1.001%와 1.004%로, 반올림하면 같아져 RS 순으로 뒤집힌다.
     * 신고가까지 1.001%와 1.004%도 마찬가지다. 000040은 기준가가 0이라 등락률이 없고 신고가까지의 거리도 없다.
     */
    @ParameterizedTest
    @CsvSource({"'', 1324", "sort=rs, 1324", "sort=rs&dir=asc, 2314", "sort=changeRate, 2134",
            "sort=changeRate&dir=asc, 3124", "sort=tradingValue, 4123", "sort=volume, 3412", "sort=volumeRatio, 3214",
            "sort=volumeRatio&dir=asc, 1234", "sort=marketCap, 4231", "sort=market, 2413", "sort=name, 4321",
            "sort=name&dir=desc, 1234", "sort=closePrice, 1432",
            "sort=highGapPct, 3214", "sort=highGapPct&dir=desc, 1234"})
    void 허용한_열마다_반올림하기_전의_값으로_정렬하고_dir을_생략하면_이름과_시장과_신고가까지의_거리만_asc다(String query, String expected) {
        네_종목을_둔다();

        assertThat(order(get(query))).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"minRs=1, 132", "minRs=80, 13", "minRs=81, 1", "minRs=99, ''", "newHigh=true, 32",
            "newHigh=false, 1324", "newHigh=true&minRs=80, 3"})
    void RS와_신고가로_거르고_개수도_거른_뒤의_수다(String query, String expected) {
        네_종목을_둔다();

        String body = get(query);

        assertThat(order(body)).isEqualTo(expected);
        assertCounts(body, expected.length(), expected.isEmpty() ? 0 : 1);
    }

    @Test
    void codes는_100개까지_페이지를_나누지_않고_빈_값이면_0건이며_101개는_COMMON_001이다() {
        List<String> all = 종목_105개를_둔다();

        String body = get("page=abc&codes=" + String.join(",", all.subList(0, 100)));
        assertThat(codes(body)).containsExactlyInAnyOrderElementsOf(all.subList(0, 100));
        assertCounts(body, 100, 1);

        String empty = get("codes=");
        assertThat(codes(empty)).isEmpty();
        assertCounts(empty, 0, 0);

        assertFailure("COMMON-001", "codes=" + String.join(",", all.subList(0, 101)));
    }

    /** 105개 중 60개만 분류했다. 검색은 Java에서 거르므로 함께 보내 본다. */
    @Test
    void sectorId가_있으면_page를_무시하고_소속_종목을_모두_주며_없는_번호는_0건이다() {
        List<String> members = 종목_105개를_둔다().subList(0, 60);
        long sector = sector("조선");
        members.forEach(code -> classify(code, sector));

        for (String query : List.of("", "&query=가짜")) {
            String body = get("page=abc&sectorId=" + sector + query);
            assertThat(codes(body)).containsExactlyInAnyOrderElementsOf(members);
            assertCounts(body, 60, 1);
        }

        String unknown = get("sectorId=" + (sector + 1000));
        assertThat(codes(unknown)).isEmpty();
        assertCounts(unknown, 0, 0);
    }

    /** 산업군의 번호 순서와 글자 수 순서는 이름순과 반대다. 000030은 미정이고 000040은 분류표에 없다. */
    @ParameterizedTest
    @CsvSource({"sort=sector, 2134", "sort=sector&dir=asc, 2134", "sort=sector&dir=desc, 1234"})
    void 산업군은_이름순이고_dir을_생략하면_asc이며_산업군이_없는_종목은_방향과_관계없이_맨_뒤다(
            String query, String expected) {
        네_종목을_둔다();
        classify("000010", sector("조선"));
        classify("000020", sector("가짜반도체"));
        classify("000030", null);

        assertThat(order(get(query))).isEqualTo(expected);
    }

    /** 이름만 있고 값이 빈 요청은 생략이 아니다. */
    @ParameterizedTest
    @ValueSource(strings = {"market=NYSE", "sort=isin_code", "sort=", "dir=up", "dir=", "sectorId=", "sectorId=abc",
            "sectorId=0", "sectorId=-1", "sectorId=99999999999999999999", "page=0", "page=-1", "page=abc", "page=", "page=2147483648",
            "minRs=0", "minRs=100", "minRs=abc", "minRs=", "newHigh=abc", "newHigh=", "query=가\0"})
    void 허용하지_않은_값과_빈_값은_COMMON_001이다(String query) {
        assertFailure("COMMON-001", query);
    }

    @Test
    void query는_공백을_포함해_50자까지_받고_51자는_COMMON_001이다() {
        String fifty = "가".repeat(49) + " ";

        assertCounts(get("query=" + fifty), 0, 0);
        assertFailure("COMMON-001", "query=" + fifty + " ");
    }

    /** dir까지 보내 본다. 검색으로 여기면 dir을 무시하고 시가총액 순이 된다. */
    @ParameterizedTest
    @ValueSource(strings = {"query=", "query=  "})
    void 공백만_있는_query는_생략한_것과_같다(String query) {
        네_종목을_둔다();

        assertThat(get(query + "&dir=asc")).isEqualTo(get("dir=asc"));
    }

    /**
     * 000010은 받침까지 그대로, 000020과 000030은 받침을 넘겨 맞고, 000040과 000050은 이름의 중간이 맞는다.
     * 시가총액은 뒤의 묶음일수록 크고, RS 순서는 검색 순서와 다르다. 000060은 맞지 않는다.
     */
    @ParameterizedTest
    @CsvSource({"'', 13254", "&dir=asc, 13254", "&dir=desc, 13254", "&sort=rs, 52413", "&sort=rs&dir=asc, 31425"})
    void 검색은_앞부분_받침_시가총액_순이고_sort가_있으면_그_정렬을_따른다(String query, String expected) {
        named("000010", "깅스", 60, 1);
        named("000020", "기아", 80, 10);
        named("000030", "기운", 50, 20);
        named("000040", "대깅", 70, 100);
        named("000050", "대기아", 90, 200);
        named("000060", "나라", 99, 300);

        String body = get("query=깅" + query);

        assertThat(order(body)).isEqualTo(expected);
        assertCounts(body, 5, 1);
    }

    /** 0000은 000001부터 000099까지의 종목코드에만 있다. 순위와 시가총액은 모두 같다. */
    @Test
    void 검색_결과가_50개를_넘으면_거른_뒤의_수로_페이지를_나눈다() {
        List<String> all = 종목_105개를_둔다();

        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 2; page++) {
            String body = get("query=0000&page=" + page);
            assertCounts(body, 99, 2);
            assertThat(codes(body)).hasSize(page == 2 ? 49 : 50);
            seen.addAll(codes(body));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all.subList(0, 99));
        for (String page : List.of("3", "2147483647")) {
            String body = get("query=0000&page=" + page);
            assertCounts(body, 99, 2);
            assertThat(codes(body)).isEmpty();
        }
    }

    // ---- 도구

    private String get(String query) {
        byte[] body = client.get().uri("/api/stocks?" + query).exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBody();
        return new String(body, StandardCharsets.UTF_8);
    }

    private void assertFailure(String code, String query) {
        client.get().uri("/api/stocks?" + query).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error.code").isEqualTo(code);
    }

    private static void assertCounts(String body, int totalCount, int totalPages) {
        assertThat(JsonPath.<Integer>read(body, "$.data.totalCount")).isEqualTo(totalCount);
        assertThat(JsonPath.<Integer>read(body, "$.data.totalPages")).isEqualTo(totalPages);
    }

    private static List<String> codes(String body) {
        return JsonPath.read(body, "$.data.stocks[*].code");
    }

    /** 000010, 000030의 순서를 13으로 줄여 쓴다. */
    private static String order(String body) {
        return codes(body).stream().map(code -> code.substring(4, 5)).collect(Collectors.joining());
    }

    /** stock.market은 모두 KOSPI로 두어 그날의 시장으로 정렬하는지 드러나게 한다. */
    private void 네_종목을_둔다() {
        stock("000010", "SK가나", "KOSPI");
        price("000010", MON, "KOSPI", 101_001, 1001, 200, 3000, 1);
        indicator("000010", MON, 90, false, "1");
        gap("000010", "1.004");
        stock("000020", "하늘", "KOSPI");
        price("000020", MON, "KOSDAQ", 50_502, 502, 100, 2000, 100);
        indicator("000020", MON, 70, true, "2");
        gap("000020", "1.001");
        stock("000030", "나라", "KOSPI");
        price("000030", MON, "KOSPI", 58_800, -1200, 400, 1000, 50);
        indicator("000030", MON, 80, true, "3");
        gap("000030", "0");
        stock("000040", "가나다라", "KOSPI");
        price("000040", MON, "KOSDAQ", 80_000, 80_000, 300, 4000, 100);
        indicator("000040", MON, null, null, null);
    }

    /** 코드 순서와 다르게 넣는다. 2를 곱해 105로 나눈 나머지는 1~105를 한 번씩 돈다. */
    private List<String> 종목_105개를_둔다() {
        for (int i = 1; i <= 105; i++) {
            int n = i * 2 % 105 + 1;
            tied("%06d".formatted(n), n % 7 == 0 ? null : 80 + n % 3, 1);
        }
        return IntStream.rangeClosed(1, 105).mapToObj("%06d"::formatted).toList();
    }

    private void tied(String code, Integer rs, long shares) {
        named(code, "가짜종목", rs, shares);
    }

    private void named(String code, String name, Integer rs, long shares) {
        stock(code, name, "KOSPI");
        price(code, MON, "KOSPI", 100, 0, 1, 1, shares);
        indicator(code, MON, rs, false, "1");
    }

    private void simple(String code, LocalDate day, int rs) {
        stock(code, "가짜종목", "KOSPI");
        price(code, day, "KOSPI", 100, 0, 1, 1, 1);
        indicator(code, day, rs, false, "1");
    }

    private void stock(String code, String name, String market) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', ?, ?, 'COMMON') ON CONFLICT DO NOTHING", code, name, market);
    }

    private void price(String code, LocalDate day, String market, long close, long change, long volume, long value,
            long shares) {
        jdbc.update("INSERT INTO daily_price VALUES (?, ?, ?, NULL, NULL, NULL, ?, ?, ?, ?, ?, 1)",
                code, day, market, close, change, volume, value, shares);
    }

    private void indicator(String code, LocalDate day, Integer rs, Boolean newHigh, String volumeRatio) {
        jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date, rs_rating, is_new_high, volume_ratio)"
                + " VALUES (?, ?, ?, ?, ?::numeric)", code, day, rs, newHigh, volumeRatio);
    }

    /** 부르지 않은 종목은 신고가까지의 거리가 없다. */
    private void gap(String code, String highGapPct) {
        jdbc.update("UPDATE daily_indicator SET high_gap_pct = ?::numeric WHERE stock_code = ?", highGapPct, code);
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
