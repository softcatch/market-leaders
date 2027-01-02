package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.softcatch.marketleaders.FakeDart.Mode;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.HtmlUtils;

/**
 * DART 보고서 API를 HTTP 응답, 가짜 DART, 실제 PostgreSQL로 확인한다. 회사와 글은 모두 지어냈다.
 * 동시 실행과 저장 실패를 보려고 트랜잭션으로 감싸지 않는다. 대신 테스트마다 다른 종목을 쓴다.
 */
@SpringBootTest(properties = {"DART_API_KEY=" + FakeDart.KEY, "market-leaders.dart.timeout=2s", "SLACK_WEBHOOK_URL="})
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class DartReportTest {

    private static final FakeDart dart = start();
    private static final String AS_OF = "2026-12-24";
    private static int used;

    /** 화면에서 실행될 수 없는 태그와 속성만 허용한다. */
    private static final String SAFE_TAG = "</?(p|br|div|span|b|strong|em|h[1-6]|ul|ol|li|table|caption|colgroup|col"
            + "|thead|tbody|tfoot|tr|th|td)( (colspan|rowspan)=\"\\d{1,4}\")*\\s*/?>";

    private static final String TWO_SECTIONS = section("1. 사업의 개요", "<P>첫 글</P>")
            + section("2. 주요 제품 및 서비스", "<P>둘째 글</P>");
    private static final List<String> TWO_SECTION_TEXTS = List.of("첫글", "둘째글");

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;

    private String stock;

    @DynamicPropertySource
    static void dartUrl(DynamicPropertyRegistry registry) {
        registry.add("market-leaders.dart.base-url", dart::url);
    }

    @AfterAll
    static void stop() {
        dart.close();
    }

    @BeforeEach
    void 기준일에_볼_수_있는_종목을_둔다() {
        dart.mode = Mode.NORMAL;
        dart.delayMillis = 0;
        dart.requests.clear();
        stock = "%05d0".formatted(++used);
        if (jdbc.queryForObject("SELECT count(*) FROM stock", Integer.class) > 0) {
            return;
        }
        // 회사 번호를 한 번에 저장하는 구현에서도 모든 테스트가 같은 조건이 되게 처음에 다 넣는다.
        String codes = " FROM (SELECT lpad(n::text, 5, '0') || '0' AS code FROM generate_series(1, 99) n) c";
        jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?::date, 100), ('KOSDAQ', ?::date, 100)",
                AS_OF, AS_OF);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?::date, 'COMPLETED', now())",
                AS_OF);
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " SELECT code, 'KR0000000000', '가짜종목', 'KOSPI', 'COMMON'" + codes);
        jdbc.update("INSERT INTO daily_price SELECT code, ?::date, 'KOSPI', 100, 100, 100, 100, 0, 1, 1, 1, 1" + codes,
                AS_OF);
        jdbc.update("INSERT INTO stock_type_history SELECT code, ?::date, 'COMMON', '가짜회사'" + codes, AS_OF);
        jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date) SELECT code, ?::date" + codes, AS_OF);
    }

    // ---- 목록

    /** 3월 결산 회사라 종류를 월로 짐작하면 틀린다. */
    @Test
    void 목록은_최근_것부터이고_같은_기간은_본문이_있는_가장_최근_접수본_하나다() {
        dart.file(stock, "반기보고서 (2026.09)", receipt("20261113"));
        dart.file(stock, "[첨부정정]분기보고서 (2026.06)", receipt("20260901"));
        dart.file(stock, "[기재정정]분기보고서 (2026.06)", receipt("20260820"));
        dart.file(stock, "분기보고서 (2026.06)", receipt("20260814"));
        dart.file(stock, "[첨부정정]사업보고서 (2026.03)", receipt("20260701"));
        dart.file(stock, "사업보고서 (2026.03)", receipt("20260629"));
        for (int year = 2025; year >= 2022; year--) {
            dart.file(stock, "분기보고서 (%d.12)".formatted(year), receipt(year + 1 + "0213"));
            dart.file(stock, "반기보고서 (%d.09)".formatted(year), receipt(year + "1113"));
            dart.file(stock, "분기보고서 (%d.06)".formatted(year), receipt(year + "0813"));
        }

        List<Map<String, Object>> reports = JsonPath.read(ok(""), "$.data.reports");

        assertThat(reports).hasSize(15);
        assertThat(reports.subList(0, 4)).containsExactly(
                Map.of("receiptNo", receipt("20261113"), "type", "HALF", "period", "2026-09", "receivedDate", "2026-11-13"),
                Map.of("receiptNo", receipt("20260820"), "type", "QUARTER", "period", "2026-06", "receivedDate", "2026-08-20"),
                Map.of("receiptNo", receipt("20260629"), "type", "ANNUAL", "period", "2026-03", "receivedDate", "2026-06-29"),
                Map.of("receiptNo", receipt("20260213"), "type", "QUARTER", "period", "2025-12", "receivedDate", "2026-02-13"));
        assertThat(reports).extracting(report -> report.get("period").toString())
                .isSortedAccordingTo((a, b) -> b.compareTo(a));
    }

    @Test
    void 보고서가_없는_종목은_빈_목록이다() {
        assertThat(JsonPath.<List<Object>>read(ok(""), "$.data.reports")).isEmpty();
    }

    /** 저장한 목록만 계속 주면 새 보고서가 나오지 않고, 그냥 더하면 정정 전 접수본이 함께 나온다. */
    @Test
    void 오래된_목록은_다시_받아_새_보고서와_정정본을_반영한다() {
        dart.file(stock, "사업보고서 (2025.12)", receipt("20260320"));
        assertThat(receipts()).containsExactly(receipt("20260320"));

        dart.file(stock, "[기재정정]사업보고서 (2025.12)", receipt("20260410"));
        dart.file(stock, "분기보고서 (2026.03)", receipt("20260515"));
        makeListsOld();

        assertThat(receipts()).containsExactly(receipt("20260515"), receipt("20260410"));
    }

    // ---- 본문

    /** 똠방의 똠은 EUC-KR에 없고 CP949에만 있다. 꺾쇠와 &는 이스케이프되지 않은 채로도 온다. */
    @ParameterizedTest
    @ValueSource(strings = {"UTF-8", "MS949"})
    void 소제목_태그가_있으면_번호가_겹쳐도_순서대로_나뉘고_글이_빠지지_않는다(String charset) {
        String no = filed("""
                <P USERMARK="F-14 B">안내 글은 R&D를 다룬다.</P>

                <LIBRARY>
                <SECTION-2 ACLASS="MANDATORY">
                <TITLE ATOC="Y" AASSOCNOTE="L-0-2-1-L1" ENG="1. Business overview" ATOCID="10">1. (제조서비스업)사업의 개요</TITLE>
                <P USERMARK="F-GL11 ">똠방공업은 <당기> R&D 비용을 늘렸다.&cr;AT&T &amp; 가짜사와 &lt;전기&gt; 계약했다.
                <SPAN USERMARK="F-12 B">불량률 < 3% 그리고 이익 > 0</SPAN></P>
                <SECTION-3 ACLASS="MANDATORY">
                <TITLE ATOC="N">가. 작은 제목</TITLE>
                <P>작은 제목의 글</P>
                </SECTION-3>
                </SECTION-2>
                </LIBRARY>
                <LIBRARY>
                <SECTION-2 ACLASS="MANDATORY">
                <TITLE ATOC="Y" AASSOCNOTE="L-0-2-1-L2" ENG="1. Business overview" ATOCID="11">1. (금융업)사업의 개요</TITLE>
                <TABLE ACLASS="NORMAL" BORDER="1" WIDTH="600">
                <COLGROUP>
                <COL WIDTH="300">
                <COL WIDTH="300">
                </COLGROUP>
                <TBODY>
                <TR ACOPY="Y">
                <TD WIDTH="600" COLSPAN="2" ALIGN="CENTER">합친 칸</TD>
                </TR>
                <TR ACOPY="Y">
                <TD WIDTH="300">왼쪽</TD>
                <TD WIDTH="300">오른쪽</TD>
                </TR>
                </TBODY>
                </TABLE>
                <P>표 뒤의 글</P>
                </SECTION-2>
                </LIBRARY>
                """, Charset.forName(charset));

        ok("");
        String report = ok("/" + no);

        assertThat(JsonPath.<Map<String, Object>>read(report, "$.data"))
                .containsEntry("receiptNo", no).containsEntry("type", "ANNUAL")
                .containsEntry("period", "2025-12").containsEntry("receivedDate", "2026-03-20");
        List<String> titles = JsonPath.read(report, "$.data.sections[*].title");
        assertThat(titles).hasSize(3).endsWith("1. (제조서비스업)사업의 개요", "1. (금융업)사업의 개요");
        assertThat(JsonPath.<List<Integer>>read(report, "$.data.sections[*].seq")).isSorted().doesNotHaveDuplicates();
        assertThat(texts(no)).containsExactly(
                "안내글은R&D를다룬다.",
                "똠방공업은<당기>R&D비용을늘렸다.AT&T&가짜사와<전기>계약했다.불량률<3%그리고이익>0가.작은제목작은제목의글",
                "합친칸왼쪽오른쪽표뒤의글");
        assertThat(sections(no).getLast().get("html").toString()).contains("<td colspan=\"2\">");
    }

    @Test
    void 소제목_태그가_없는_예전_양식은_전체가_한_조각이다() {
        String no = filed("""
                <P>
                <SPAN USERMARK="F-14 B">1. 사업의 개요</SPAN>
                </P>
                <P>예전 글</P>
                <P>2. 주요 제품</P>
                <P>제품 글</P>
                """, StandardCharsets.UTF_8);

        ok("");

        assertThat(texts(no)).containsExactly("1.사업의개요예전글2.주요제품제품글");
    }

    /** 다시 열 때마다 없는 원본을 물어보지도 않는다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 본문이_없는_접수본이면_그_기간의_직전_접수본을_쓴다(boolean auditOnly) {
        filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        String corrected = receipt("20260410");
        dart.file(stock, "[기재정정]사업보고서 (2025.12)", corrected);
        if (auditOnly) {
            dart.document(corrected, FakeDart.auditOnly(corrected));
        }
        ok("");

        assertThat(texts(corrected)).containsExactlyElementsOf(TWO_SECTION_TEXTS);

        int before = dart.requests.size();
        assertThat(texts(corrected)).containsExactlyElementsOf(TWO_SECTION_TEXTS);
        assertThat(dart.requests).hasSize(before);
    }

    // ---- 저장과 장애

    @Test
    void 저장한_보고서는_DART를_부르지_않고_DART가_멈춰도_목록과_함께_보인다() {
        String no = filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        String list = ok("");
        String report = ok("/" + no);
        assertThat(texts(no)).containsExactlyElementsOf(TWO_SECTION_TEXTS);

        dart.mode = Mode.HTTP_500;
        dart.requests.clear();
        assertThat(ok("/" + no)).isEqualTo(report);
        assertThat(texts(no)).containsExactlyElementsOf(TWO_SECTION_TEXTS);
        assertThat(dart.requests).isEmpty();

        makeListsOld();
        assertThat(ok("")).isEqualTo(list);
        assertThat(ok("/" + no)).isEqualTo(report);
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "NORMAL")
    void 저장하지_않았는데_DART에서_받지_못하면_REPORT_002이고_인증키가_새지_않고_다음에_다시_받는다(
            Mode failure, CapturedOutput output) {
        String no = filed(TWO_SECTIONS, StandardCharsets.UTF_8);

        dart.mode = failure;
        assertUnavailableSoon("");
        dart.mode = Mode.NORMAL;
        assertThat(receipts()).containsExactly(no);

        dart.mode = failure;
        assertUnavailableSoon("/" + no);
        dart.mode = Mode.NORMAL;
        assertThat(texts(no)).containsExactlyElementsOf(TWO_SECTION_TEXTS);

        assertThat(output.getAll()).doesNotContain(FakeDart.KEY);
    }

    /** 요청마다 재는 제한은 넘지 않아도 모두 더하면 전체 제한인 4초를 넘는다. */
    @Test
    void 여러_번_받느라_전체_시간을_넘기면_REPORT_002이고_다시_열면_이어_받는다() {
        filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        for (String date : List.of("20260410", "20260411", "20260412", "20260413")) {
            dart.file(stock, "[첨부정정]사업보고서 (2025.12)", receipt(date));
        }
        String latest = receipt("20260413");
        ok("");

        dart.delayMillis = 1200;
        assertUnavailableSoon("/" + latest);
        dart.delayMillis = 0;

        assertThat(texts(latest)).containsExactlyElementsOf(TWO_SECTION_TEXTS);
        assertThat(dart.requests).filteredOn(request -> latest.equals(request.query().get("rcept_no"))).hasSize(1);
    }

    @Test
    void 형식이_깨진_본문도_몇_초_안에_답한다() {
        String no = filed(section("1. 사업의 개요", "<COMMENT>".repeat(30_000) + "<P>첫 글</P>"), StandardCharsets.UTF_8);
        ok("");
        long start = System.nanoTime();

        assertThat(texts(no)).containsExactly("첫글");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void 압축을_풀면_지나치게_큰_원본은_저장하지_않고_REPORT_002다() {
        String no = receipt("20260320");
        dart.file(stock, "사업보고서 (2025.12)", no);
        dart.document(no, FakeDart.huge(no));
        ok("");
        int before = savedSections();

        assertError(503, "REPORT-002", stock, "/" + no);

        assertThat(savedSections()).isEqualTo(before);
    }

    @Test
    void 같은_보고서를_동시에_처음_열어도_모두_전체를_받고_조각은_한_벌만_남는다() throws Exception {
        String no = filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        int before = savedSections();
        dart.delayMillis = 300; // 먼저 온 요청이 끝나기 전에 나머지가 들어온다.

        try (var threads = Executors.newFixedThreadPool(5)) {
            Callable<List<String>> open = () -> {
                ok("");
                return texts(no);
            };
            for (Future<List<String>> texts : threads.invokeAll(List.of(open, open, open, open, open))) {
                assertThat(texts.get()).containsExactlyElementsOf(TWO_SECTION_TEXTS);
            }
        }
        assertThat(savedSections()).isEqualTo(before + 2);
    }

    /** 일부만 저장되거나 받은 것으로 표시되면 다음에 열어도 조각이 빠진 채 나온다. */
    @Test
    void 저장하다가_실패하면_다음에_열_때_전체를_받는다() {
        String no = filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        ok("");
        jdbc.execute("""
                CREATE FUNCTION fail_second() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
                    IF (SELECT count(*) FROM dart_report_section) > %d THEN RAISE 'test failure'; END IF;
                    RETURN NEW;
                END $$""".formatted(savedSections()));
        jdbc.execute("CREATE TRIGGER fail_second BEFORE INSERT ON dart_report_section"
                + " FOR EACH ROW EXECUTE FUNCTION fail_second()");
        try {
            assertThat(get(stock, "/" + no).status()).isGreaterThanOrEqualTo(500);
        } finally {
            jdbc.execute("DROP FUNCTION fail_second CASCADE");
        }

        assertThat(texts(no)).containsExactlyElementsOf(TWO_SECTION_TEXTS);
    }

    // ---- 보안

    @Test
    void 본문의_스크립트와_이벤트_속성과_모르는_태그는_태그로_나오지_않는다() {
        String no = filed("<P>머리글 <script>alert(1)</script></P>\n" + section("1. 사업의 개요", """
                <P ONCLICK="alert(1)">눌러 보는 글</P>
                <SCRIPT>alert(1)</SCRIPT>
                <IMG SRC="x" ONERROR="alert(1)">
                <svg/onload=alert(1)>
                <A HREF="javascript:alert(1)">연결</A>
                <UNKNOWN>모르는 태그의 글</UNKNOWN>
                <P>&lt;img src=x onerror=alert(1)&gt; &#60;script&#62;alert(1)&#60;/script&#62;</P>
                <P USERMARK="a>b<img src=x onerror=alert(1)>">속성에 숨긴 태그</P>
                <TABLE>
                <TR>
                <TD COLSPAN='2" onmouseover="alert(1)' STYLE="background:url(x)">칸</TD>
                </TR>
                </TABLE>
                """), StandardCharsets.UTF_8);
        ok("");

        List<Map<String, Object>> sections = sections(no);

        assertThat(sections).hasSize(2).allSatisfy(section ->
                assertThat(section.get("html").toString().replaceAll(SAFE_TAG, "")).doesNotContain("<"));
        assertThat(text(sections.getLast())).contains("눌러보는글", "모르는태그의글", "속성에숨긴태그", "칸");
    }

    @Test
    void 그_종목의_목록에_없는_접수번호와_없는_순서는_REPORT_001이고_DART에_본문을_요청하지_않는다() {
        String mine = filed(TWO_SECTIONS, StandardCharsets.UTF_8);
        String others = "20260320999999";
        dart.file("000990", "사업보고서 (2025.12)", others);
        dart.document(others, FakeDart.report(others, StandardCharsets.UTF_8, TWO_SECTIONS));
        ok("");
        assertThat(get("000990", "").status()).isEqualTo(200);

        for (String path : List.of("/" + others, "/" + others + "/sections/1", "/20260320888888", "/abc")) {
            assertError(404, "REPORT-001", stock, path);
        }
        assertThat(dart.requests).noneMatch(request -> request.path().endsWith("document.xml"));

        ok("/" + mine);
        assertError(404, "REPORT-001", stock, "/" + mine + "/sections/99");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/20260320000001", "/20260320000001/sections/1"})
    void 없는_종목은_STOCK_001이고_DART를_부르지_않는다(String path) {
        assertError(404, "STOCK-001", "999999", path);
        assertThat(dart.requests).isEmpty();
    }

    @Nested
    class 주소_설정이_틀린_앱 {

        @DynamicPropertySource
        static void wrongUrl(DynamicPropertyRegistry registry) {
            registry.add("market-leaders.dart.base-url", () -> dart.url() + "/a b");
        }

        @Test
        void REPORT_002이고_인증키가_새지_않는다(CapturedOutput output) {
            assertError(503, "REPORT-002", stock, "");
            assertThat(output.getAll()).contains("base-url").doesNotContain(FakeDart.KEY);
        }
    }

    // ---- 도구

    private record Response(int status, String body) {
    }

    private static FakeDart start() {
        try {
            return new FakeDart();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Response get(String code, String path) {
        var result = client.get().uri("/api/stocks/" + code + "/reports" + path).exchange().expectBody().returnResult();
        byte[] body = result.getResponseBody();
        return new Response(result.getStatus().value(), body == null ? "" : new String(body, StandardCharsets.UTF_8));
    }

    private String ok(String path) {
        Response response = get(stock, path);
        assertThat(response.status()).as("GET %s %s", path, response.body()).isEqualTo(200);
        return response.body();
    }

    private void assertError(int status, String code, String stockCode, String path) {
        Response response = get(stockCode, path);
        assertThat(response.status()).as(path).isEqualTo(status);
        assertThat(response.body()).as(path).contains("\"" + code + "\"").doesNotContain(FakeDart.KEY);
    }

    /** 멈춘 DART는 20초 동안 연결을 붙잡는다. 시간 제한은 2초로 두었다. */
    private void assertUnavailableSoon(String path) {
        long start = System.nanoTime();
        assertError(503, "REPORT-002", stock, path);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    /** 테스트마다 다른 접수번호. */
    private String receipt(String date) {
        return date + stock;
    }

    /** 2025년 사업보고서 하나를 DART에 올린다. */
    private String filed(String business, Charset charset) {
        String no = receipt("20260320");
        dart.file(stock, "사업보고서 (2025.12)", no);
        dart.document(no, FakeDart.report(no, charset, business));
        return no;
    }

    private static String section(String title, String body) {
        return """
                <SECTION-2 ACLASS="MANDATORY">
                <TITLE ATOC="Y" AASSOCNOTE="L-0-2-1-L1">%s</TITLE>
                %s
                </SECTION-2>
                """.formatted(title, body);
    }

    private List<String> receipts() {
        return JsonPath.read(ok(""), "$.data.reports[*].receiptNo");
    }

    private List<Map<String, Object>> sections(String no) {
        List<Integer> seqs = JsonPath.read(ok("/" + no), "$.data.sections[*].seq");
        return seqs.stream().map(seq -> JsonPath.<Map<String, Object>>read(ok("/" + no + "/sections/" + seq), "$.data"))
                .toList();
    }

    private List<String> texts(String no) {
        return sections(no).stream().map(DartReportTest::text).toList();
    }

    /** 태그와 공백을 뺀 글. 제목을 본문에 다시 넣을지는 정하지 않았으므로 맨 앞의 제목은 뺀다. */
    private static String text(Map<String, Object> section) {
        String text = squeeze(HtmlUtils.htmlUnescape(section.get("html").toString().replaceAll(SAFE_TAG, "")));
        for (String title : Stream.of("II. 사업의 내용", section.get("title").toString()).map(DartReportTest::squeeze)
                .collect(Collectors.toSet())) {
            text = text.startsWith(title) ? text.substring(title.length()) : text;
        }
        return text;
    }

    private static String squeeze(String text) {
        return text.replaceAll("[\\s\\u00a0]+", "");
    }

    private int savedSections() {
        return jdbc.queryForObject("SELECT count(*) FROM dart_report_section", Integer.class);
    }

    /** 목록을 확인한 시각을 30일 전으로 돌린다. 열 이름은 정하지 않았으므로 시각 열을 찾아 바꾼다. */
    private void makeListsOld() {
        List<String> columns = jdbc.queryForList("SELECT column_name FROM information_schema.columns"
                + " WHERE table_name = 'dart_company' AND data_type LIKE 'timestamp%'", String.class);
        assertThat(columns).hasSize(1);
        jdbc.update("UPDATE dart_company SET %1$s = %1$s - interval '30 days'".formatted(columns.getFirst()));
    }
}
