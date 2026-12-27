package io.github.softcatch.marketleaders.collector.infra;

import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.index;
import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.items;
import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.listed;
import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.padded;
import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.quote;
import static io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.status;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.Reply;
import io.github.softcatch.marketleaders.collector.infra.FakeDataGoKr.Request;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

@Timeout(20)
@ExtendWith(OutputCaptureExtension.class)
class DataGoKrClientTest {

    private static final LocalDate DATE = LocalDate.of(2025, 1, 31);

    // 가짜 키. KEY_PART는 인코딩해도 모양이 그대로라서, 원래 키와 인코딩한 키를 한 번에 찾는다.
    private static final String KEY_PART = "notARealKey";
    private static final String KEY = KEY_PART + "+a/b==";
    // 서버가 요청 주소를 오류 본문에 되돌려 보내는 경우
    private static final String ECHO = "serviceKey=" + URLEncoder.encode(KEY, StandardCharsets.UTF_8) + " " + KEY;

    // 서버가 보낸 비정상적으로 긴 코드나 숫자를 그대로 남긴 흔적
    private static final String LONG_DIGITS = "\\d{20}";

    // 도착 시각은 네트워크와 스레드 전환만큼 흔들린다.
    private static final long JITTER_MILLIS = 30;

    private static DataGoKrClient client(URI url, String key, long minInterval, long initialBackoff) {
        return new DataGoKrClient(url, key, Duration.ofMillis(minInterval), Duration.ofMillis(initialBackoff),
                Duration.ofMillis(300), 100);
    }

    private static DataGoKrClient client(FakeDataGoKr server) {
        return client(server.url(), KEY, 1, 20);
    }

    private static final String GOOD_KOSPI = quote("000010", "KOSPI", "1000", "50", "1");
    private static final String GOOD_KOSDAQ = quote("000020", "KOSDAQ", "1000", "50", "1");

    /** 두 시장의 멀쩡한 시세 뒤에 rows를 붙인다. 시장이 빠져서 나는 오류와 섞이지 않게 한다. */
    private static Reply withGood(String... rows) {
        return items(rows.length + 2, Stream.concat(Stream.of(GOOD_KOSPI, GOOD_KOSDAQ), Stream.of(rows))
                .toArray(String[]::new));
    }

    // ---- 요청과 재시도

    @Test
    void 재시도와_다른_API_사이에도_1초_이상_띄운다() throws IOException {
        try (var warmUp = new FakeDataGoKr(items(0)); var server = new FakeDataGoKr(status(503, ""),
                withGood(), items(0))) {
            client(warmUp).fetchListedStocks(DATE); // 첫 요청이 느린 만큼 간격이 짧게 재지는 것을 막는다.
            var client = client(server.url(), KEY, 1000, 1);

            assertThat(client.fetchStockQuotes(DATE)).hasSize(2); // 다시 시도해 받은 결과를 돌려준다.
            client.fetchListedStocks(DATE);

            assertThat(server.gapsMillis()).hasSize(2).allMatch(gap -> gap >= 1000 - JITTER_MILLIS);
        }
    }

    @Test
    void 여러_스레드가_불러도_요청이_겹치지_않고_간격을_지킨다() throws Exception {
        Reply slow = exchange -> {
            Thread.sleep(200);
            items(0).send(exchange);
        };
        try (var server = new FakeDataGoKr(slow, items(0)); var threads = Executors.newFixedThreadPool(5)) {
            var client = client(server.url(), KEY, 100, 1);
            List<Future<?>> calls = IntStream.range(0, 5).<Future<?>>mapToObj(i -> threads.submit(() ->
                    i % 2 == 0 ? client.fetchStockQuotes(DATE) : client.fetchListedStocks(DATE))).toList();
            for (Future<?> call : calls) {
                call.get();
            }

            assertThat(server.maxConcurrent).hasValue(1);
            assertThat(server.gapsMillis()).hasSize(4).allMatch(gap -> gap >= 100 - JITTER_MILLIS);
        }
    }

    @Test
    void 다시_시도할_때마다_간격이_늘어난다() throws IOException {
        try (var server = new FakeDataGoKr(status(503, ""))) {
            catchThrowable(() -> client(server.url(), KEY, 1, 150).fetchStockQuotes(DATE));

            List<Long> gaps = server.gapsMillis();
            assertThat(gaps).hasSize(3);
            assertThat(gaps.get(0)).isGreaterThanOrEqualTo(150 - JITTER_MILLIS);
            assertThat(gaps.get(1)).isGreaterThan(gaps.get(0) + JITTER_MILLIS);
            assertThat(gaps.get(2)).isGreaterThan(gaps.get(1) + JITTER_MILLIS);
        }
    }

    /** minRequests와 maxRequests는 서버에 실제로 도착해야 하는 요청 수다. */
    record Failure(String name, Class<? extends RuntimeException> exception, int minRequests, int maxRequests,
            Reply reply) {

        static Failure retried(String name, Reply reply) {
            return new Failure(name, MarketDataUnavailableException.class, 4, 4, reply);
        }

        static Failure stopped(String name, Reply reply) {
            return new Failure(name, MarketDataUnavailableException.class, 1, 1, reply);
        }

        // 이 날짜만 실패한다. 다시 시도할지는 완료 조건에 없으므로 상한만 본다.
        static Failure incomplete(String name, Reply reply) {
            return new Failure(name, IncompleteDataException.class, 1, 4, reply);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Failure> 실패_종류() {
        return Stream.of(
                Failure.retried("시간 초과", exchange -> Thread.sleep(1000)),
                Failure.retried("본문을 보내다 멈춤", exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write('{');
                    exchange.getResponseBody().flush();
                    Thread.sleep(1000);
                }),
                Failure.retried("응답 없이 연결 끊김", exchange -> { }),
                Failure.retried("HTTP 500", status(500, ECHO)),
                Failure.retried("HTTP 503", status(503, ECHO)),
                Failure.retried("01 포털 오류", status(200, errorJson("APPLICATION_ERROR", "01"))),
                Failure.retried("04 HTTP 오류", status(200, errorJson("HTTP_ERROR", "04"))),
                Failure.retried("05 시간 초과", status(200, errorXml("SERVICETIMEOUT_ERROR", "05"))),

                Failure.retried("99 HTTP 500", status(500, errorJson("UNKNOWN_ERROR", "99"))),
                Failure.retried("02 XML, HTTP 503", status(503, errorXml("DB_ERROR", "02"))),
                // 앞의 두 자리만 잘라 읽으면 정상 코드 00이 된다.
                Failure.stopped("긴 코드", status(200, errorJson("UNKNOWN_ERROR", "0".repeat(1000)))),
                Failure.retried("긴 코드, HTTP 500", status(500, errorJson("UNKNOWN_ERROR", "9".repeat(1000)))),

                // 코드 근거: https://www.data.go.kr/data/15094808/openapi.do 의 "오픈API 에러코드 안내"
                Failure.stopped("20 권한 없음", status(200, errorJson("SERVICE_ACCESS_DENIED_ERROR", "20"))),
                Failure.stopped("22 하루 한도 초과",
                        status(200, errorJson("LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR", "22"))),
                Failure.stopped("23 초당 한도 초과",
                        status(200, errorJson("LIMITED_NUMBER_OF_SERVICE_REQUESTS_PER_SECOND_EXCEEDS_ERROR", "23"))),
                Failure.stopped("30 등록되지 않은 키", status(200, errorJson("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "30"))),
                Failure.stopped("30 HTTP 403", status(403, errorJson("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "30"))),
                Failure.stopped("30 XML", status(200, errorXml("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "30"))),
                Failure.stopped("22 XML, HTTP 403",
                        status(403, errorXml("LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR", "22"))),
                Failure.stopped("31 기한이 지난 키", status(200, errorJson("DEADLINE_HAS_EXPIRED_ERROR", "31"))),
                Failure.stopped("20 HTTP 500", status(500, errorJson("ERROR", "20"))),
                Failure.stopped("22 HTTP 500",
                        status(500, errorJson("LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR", "22"))),
                Failure.stopped("23 HTTP 500", status(500, errorJson("ERROR", "23"))),
                Failure.stopped("29 HTTP 500", status(500, errorJson("ERROR", "29"))),
                Failure.stopped("31 HTTP 500", status(500, errorJson("ERROR", "31"))),
                Failure.stopped("30 XML, HTTP 503", status(503, errorXml("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "30"))),
                Failure.stopped("99 모르는 코드", status(200, errorJson("UNKNOWN_ERROR", "99"))),
                // 코드만 빼면 정상인 0건 응답이다.
                Failure.stopped("숫자가 아닌 코드", status(200, emptyWithCode("ERROR"))),
                Failure.stopped("빈 코드", status(200, emptyWithCode(""))),
                Failure.stopped("00-ERR", status(200, emptyWithCode("00-ERR"))),
                Failure.stopped("코드 항목 없음", status(200, "{\"response\":{\"body\":{\"totalCount\":0}}}")),
                Failure.stopped("HTTP 401", status(401, ECHO)),
                Failure.stopped("HTTP 429", status(429, ECHO)),

                // 응답 코드는 정상이고 본문만 잘못됐다.
                Failure.incomplete("깨진 JSON", status(200, "{\"response\":{\"header\":{\"resultCode\":\"00\"},\"body\": " + ECHO)),
                Failure.incomplete("형식이 다른 JSON",
                        status(200, "{\"response\":{\"header\":{\"resultCode\":\"00\"},\"other\":\"" + ECHO + "\"}}")),
                Failure.incomplete("받은 건수가 적음", items(3, GOOD_KOSPI, GOOD_KOSDAQ)),
                Failure.incomplete("받은 건수가 많음", items(1, GOOD_KOSPI, GOOD_KOSDAQ)),
                Failure.incomplete("숫자가 아닌 값", withGood(quote("000010", "KOSPI", ECHO, "50", "1"))),
                Failure.incomplete("지수 표기", withGood(quote("000010", "KOSPI", "1E+999", "50", "1"))),
                Failure.incomplete("정수부 21자리", withGood(quote("000010", "KOSPI", "1".repeat(21), "50", "1"))),
                Failure.incomplete("소수부 11자리",
                        withGood(quote("000010", "KOSPI", "0." + "1".repeat(11), "50", "1"))),
                Failure.incomplete("모르는 시장", withGood(quote("000010", ECHO, "1000", "50", "1"))),
                // 멀쩡한 행이 함께 와도 일부만 돌려주지 않는다.
                Failure.incomplete("요청하지 않은 날짜", withGood(GOOD_KOSPI.replace("20250131", "20250203"))),
                Failure.incomplete("빈 날짜", withGood(GOOD_KOSPI.replace("20250131", ""))),
                Failure.incomplete("빈 종목명", withGood(GOOD_KOSPI.replace("가짜종목", ""))),
                Failure.incomplete("항목 없음", withGood("{\"basDt\":\"20250131\",\"srtnCd\":\"000010\"}")));
    }

    @ParameterizedTest
    @MethodSource("실패_종류")
    void 실패하면_정해진_횟수만_요청하고_인증키를_남기지_않는다(Failure failure, CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(failure.reply())) {
            assertFailsWithoutKey(client(server), failure.exception(), output);

            assertThat(server.requests).hasSizeBetween(failure.minRequests(), failure.maxRequests());
        }
    }

    @Test
    void 재시도를_포함해_상한만큼_보내면_더_보내지_않고_멈춘다(CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(items(0), status(503, ECHO))) {
            var client = new DataGoKrClient(server.url(), KEY, Duration.ofMillis(1), Duration.ofMillis(1),
                    Duration.ofSeconds(5), 7);
            client.fetchListedStocks(DATE); // 1번

            assertFailsWithoutKey(client, MarketDataUnavailableException.class, output); // 4번
            assertFailsWithoutKey(client, MarketDataUnavailableException.class, output); // 2번 보내고 상한
            assertFailsWithoutKey(client, MarketDataUnavailableException.class, output); // 0번

            assertThat(server.requests).hasSize(7);
        }
    }

    @Test
    void 운영_상한은_3000번이다() {
        assertThat(ReflectionTestUtils.getField(new DataGoKrClient(KEY), "maxRequests")).isEqualTo(3000);
    }

    @Test
    void 연결을_거부당하면_다시_시도한_뒤_멈추고_인증키를_남기지_않는다(CapturedOutput output) throws IOException {
        URI closed;
        try (var server = new FakeDataGoKr(items(0))) {
            closed = server.url();
        }
        long start = System.nanoTime();

        assertFailsWithoutKey(client(closed, KEY, 1, 50), MarketDataUnavailableException.class, output);

        // 요청이 서버에 닿지 않아 셀 수 없다. 세 번 기다린 시간으로 재시도를 확인한다.
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(3 * 50));
    }

    // 상한은 16MB. 실제 하루치와 지수 전체 기간 응답은 약 1MB다.
    private static final String EMPTY_WITH_ECHO =
            "{\"echo\":\"" + ECHO + "\",\"response\":{\"header\":{\"resultCode\":\"00\"},\"body\":{\"totalCount\":0}}}";

    private static DataGoKrClient patientClient(FakeDataGoKr server) { // 큰 응답이 시간 초과로 끊기지 않게 한다.
        return new DataGoKrClient(server.url(), KEY, Duration.ofMillis(1), Duration.ofMillis(20),
                Duration.ofSeconds(5), 100);
    }

    @ParameterizedTest(name = "HTTP {0}, Content-Length {1}")
    @CsvSource({"200, false", "200, true", "503, false"})
    void 응답이_16MB를_넘으면_끊고_멈추며_다음_요청은_성공한다(int status, boolean withLength, CapturedOutput output)
            throws Exception {
        try (var server = new FakeDataGoKr(padded(status, withLength, EMPTY_WITH_ECHO, 64L << 20),
                withGood())) {
            var client = patientClient(server);

            assertFailsWithoutKey(client, MarketDataUnavailableException.class, output);

            assertThat(server.requests).hasSize(1);
            assertThat(server.disconnected.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(client.fetchStockQuotes(DATE)).hasSize(2);
        }
    }

    @Test
    void 응답_크기_상한은_16MB다(CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(padded(200, false, EMPTY_WITH_ECHO, 15L << 20),
                padded(200, false, EMPTY_WITH_ECHO, 17L << 20))) {
            var client = patientClient(server);

            assertThat(client.fetchStockQuotes(DATE)).isEmpty();
            assertFailsWithoutKey(client, MarketDataUnavailableException.class, output);
            assertThat(server.requests).hasSize(2);
        }
    }

    @Test
    void 시간이_초과되면_이전_연결을_끊는다() throws Exception {
        Reply dripping = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            for (int i = 0; i < 150; i++) { // 3초. 끊긴 연결에 쓰면 IOException이 난다.
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                Thread.sleep(20);
            }
        };
        try (var server = new FakeDataGoKr(dripping, items(0))) {
            assertThat(client(server).fetchStockQuotes(DATE)).isEmpty();

            assertThat(server.requests).hasSize(2);
            assertThat(server.disconnected.await(1, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static void assertFailsWithoutKey(DataGoKrClient client, Class<? extends RuntimeException> expected,
            CapturedOutput output) {
        assertFailsWithoutKey(() -> client.fetchStockQuotes(DATE), expected, output);
    }

    /** @return 예외 메시지와 원인 예외가 모두 든 스택 추적 */
    private static String assertFailsWithoutKey(ThrowingCallable call, Class<? extends RuntimeException> expected,
            CapturedOutput output) {
        // DEBUG로 켜도 남지 않아야 하므로 모든 로그를 켠다.
        var root = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var level = root.getLevel();
        root.setLevel(ch.qos.logback.classic.Level.ALL);
        Throwable thrown;
        try {
            root.trace("로그 캡처 확인");
            thrown = catchThrowable(call);
        } finally {
            root.setLevel(level);
        }

        assertThat(thrown).isInstanceOf(expected).hasMessageContaining(DATE.toString());
        var stackTrace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(stackTrace));
        assertThat(stackTrace.toString()).doesNotContain(KEY_PART, "serviceKey=").doesNotContainPattern(LONG_DIGITS);
        assertThat(output.getAll()).contains("로그 캡처 확인").doesNotContain(KEY_PART, "serviceKey=")
                .doesNotContainPattern(LONG_DIGITS);
        return stackTrace.toString();
    }

    private static String emptyWithCode(String code) {
        return "{\"response\":{\"body\":{\"totalCount\":0},\"header\":{\"resultCode\":\"%s\"}}}".formatted(code);
    }

    private static String errorJson(String message, String code) {
        return """
                {"OpenAPI_ServiceResponse":{"cmmMsgHeader":{"errMsg":"%s","returnAuthMsg":"%s","returnReasonCode":"%s"}}}
                """.formatted(message, ECHO, code);
    }

    private static String errorXml(String message, String code) {
        return """
                <OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>%s</errMsg><returnAuthMsg>%s</returnAuthMsg>\
                <returnReasonCode>%s</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>
                """.formatted(message, ECHO, code);
    }

    // ---- 응답

    @Test
    void 지수는_시리즈까지_맞는_행만_바꾸고_마지막_날을_포함해_요청한다() throws IOException {
        try (var server = new FakeDataGoKr(items(4, index("KOSPI시리즈", ".51"), index("다른시리즈", "9999.99"),
                dayBefore(index("다른시리즈", "9999.99")), dayBefore(index("KOSPI시리즈", "1.5"))))) {
            assertThat(client(server).fetchIndex(Market.KOSPI, LocalDate.of(2025, 1, 2), DATE))
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(new IndexQuote(Market.KOSPI, DATE, new BigDecimal("0.51")),
                            new IndexQuote(Market.KOSPI, DATE.minusDays(1), new BigDecimal("1.5")));

            assertRequest(server, "/1160100/GetMarketIndexInfoService_V3/getStockMarketIndex_V3");
            // endBasDt는 그 날짜를 포함하지 않으므로 다음 날을 보낸다.
            assertThat(server.requests.getFirst().query())
                    .containsEntry("idxNm", "코스피")
                    .containsEntry("beginBasDt", "20250102")
                    .containsEntry("endBasDt", "20250201");
        }
    }

    private static String dayBefore(String item) {
        return item.replace("20250131", "20250130");
    }

    static Stream<Failure> 지수_실패_종류() {
        String right = index("KOSPI시리즈", "1");
        return Stream.of(
                Failure.incomplete("맞는 행이 없음",
                        items(2, index(ECHO, "1"), right.replace("코스피", "다른지수"))),
                Failure.incomplete("하루만 시리즈가 다름", items(2, dayBefore(right), index(ECHO, "1"))),
                Failure.incomplete("같은 날짜에 맞는 행이 둘", items(3, right, right, index(ECHO, "1"))),
                // 전체 개수만 세면 이틀에 두 행이라 맞아 보인다.
                Failure.incomplete("하루는 둘, 하루는 없음", items(3, right, right, dayBefore(index(ECHO, "1")))));
    }

    @ParameterizedTest
    @MethodSource("지수_실패_종류")
    void 지수는_날짜마다_맞는_행이_하나가_아니면_실패한다(Failure failure, CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(failure.reply())) {
            var client = client(server);

            assertFailsWithoutKey(() -> client.fetchIndex(Market.KOSPI, DATE.minusDays(1), DATE),
                    failure.exception(), output);
        }
    }

    @Test
    void 코넥스_지수는_요청하지_않고_거절한다() throws IOException {
        try (var server = new FakeDataGoKr(items(0))) {
            assertThat(catchThrowable(() -> client(server).fetchIndex(Market.KONEX, DATE, DATE)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(server.requests).isEmpty();
        }
    }

    @Test
    void 상장종목은_종목코드_앞의_A만_떼고_바꾼다() throws IOException {
        try (var server = new FakeDataGoKr(items(3, listed("A0004Y0", "KOSDAQ"), listed("A900110", "KONEX"),
                listed("A000010", "KOSPI")))) {
            assertThat(client(server).fetchListedStocks(DATE)).containsExactly(
                    new ListedStock(DATE, "0004Y0", "KR7000000000", "가짜종목", Market.KOSDAQ, "가짜종목 주식회사"),
                    new ListedStock(DATE, "900110", "KR7000000000", "가짜종목", Market.KONEX, "가짜종목 주식회사"),
                    new ListedStock(DATE, "000010", "KR7000000000", "가짜종목", Market.KOSPI, "가짜종목 주식회사"));

            assertRequest(server, "/1160100/GetKrxListedInfoService_V3/getItemInfo_V3");
            assertThat(server.requests.getFirst().query()).containsEntry("basDt", "20250131");
        }
    }

    @Test
    void 시세의_문자열_숫자를_그대로_읽는다() throws IOException {
        String longest = "12345678901234567890.0123456789"; // 정수부 20자리, 소수부 10자리까지 받는다.
        try (var server = new FakeDataGoKr(items(3, quote("000020", "KOSPI", longest, "-.51", "1"),
                quote("0004Y0", "KOSPI", "1000", ".51", "8000000000"), quote("000010", "KOSDAQ", "0", "-50", "0")))) {
            assertThat(client(server).fetchStockQuotes(DATE)).containsExactly(
                    expectedQuote("000020", Market.KOSPI, longest, "-0.51", 1),
                    expectedQuote("0004Y0", Market.KOSPI, "1000", "0.51", 8_000_000_000L),
                    expectedQuote("000010", Market.KOSDAQ, "0", "-50", 0));

            assertRequest(server, "/1160100/GetStockSecuritiesInfoService_V3/getStockPriceInfo_V3");
            assertThat(server.requests.getFirst().query()).containsEntry("basDt", "20250131");
        }
    }

    private static StockQuote expectedQuote(String code, Market market, String open, String change, long volume) {
        return new StockQuote(DATE, code, "KR7000000000", "가짜종목", market, new BigDecimal(open),
                new BigDecimal("1100"), new BigDecimal("990"), new BigDecimal("1050"), new BigDecimal(change),
                volume, 9_000_000_000L, 3_000_000_000L, 3_150_000_000_000L);
    }

    /** 경로와 공통 쿼리를 본다. 인증키의 특수문자가 원래 값으로 도착하는지도 여기서 확인한다. */
    private static void assertRequest(FakeDataGoKr server, String path) {
        assertThat(server.requests).hasSize(1);
        Request request = server.requests.getFirst();
        assertThat(request.path()).isEqualTo(path);
        assertThat(request.query())
                .containsEntry("serviceKey", KEY)
                .containsEntry("resultType", "json")
                .containsEntry("numOfRows", "5000")
                .containsEntry("pageNo", "1");
    }

    @Test
    void 자료가_0건이면_빈_목록이고_휴장일이라고_하지_않는다(CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(items(0))) {
            var client = client(server);

            assertThat(client.fetchIndex(Market.KOSDAQ, DATE, DATE)).isEmpty();
            assertThat(client.fetchListedStocks(DATE)).isEmpty();
            assertThat(client.fetchStockQuotes(DATE)).isEmpty();
            assertThat(server.requests).hasSize(3);
            assertThat(output.getAll()).doesNotContain("휴장");
        }
    }

    @ParameterizedTest
    @CsvSource({"KOSPI KONEX, KOSDAQ", "KOSDAQ KONEX, KOSPI", "KONEX, KOSPI KOSDAQ"})
    void 건수가_맞아도_코스피나_코스닥_행이_없으면_빠진_시장만_알리고_실패한다(String received, String missing,
            CapturedOutput output) throws IOException {
        String[] markets = received.split(" ");
        try (var server = new FakeDataGoKr(
                items(markets.length, Stream.of(markets).map(market -> listed("A000010", market)).toArray(String[]::new)),
                items(markets.length, Stream.of(markets).map(market -> quote("000010", market, "1000", "50", "1"))
                        .toArray(String[]::new)))) {
            var client = client(server);

            for (ThrowingCallable call : List.<ThrowingCallable>of(() -> client.fetchListedStocks(DATE),
                    () -> client.fetchStockQuotes(DATE))) {
                assertThat(assertFailsWithoutKey(call, IncompleteDataException.class, output))
                        .contains(missing.split(" ")).doesNotContain(markets).doesNotContain("000010", "가짜종목");
            }
            assertThat(server.requests).hasSize(2);
        }
    }

    // ---- 읽지 못한 항목

    private static final String SECRET = "서버가보낸값";

    static Stream<Arguments> 읽지_못하는_항목() {
        List<String> common = List.of("basDt", "isinCd", "itmsNm", "mrktCtg");
        List<String> numbers = List.of("clpr", "vs", "mkp", "hipr", "lopr", "trqu", "trPrc", "lstgStCnt", "mrktTotAmt");
        return Stream.of("상장종목", "주식시세").flatMap(api -> {
            boolean isQuote = api.equals("주식시세");
            Stream<Arguments> everyField = Stream.concat(common.stream(), isQuote ? numbers.stream() : Stream.of("corpNm"))
                    .flatMap(field -> Stream.of(null, "\"\"", "{\"" + SECRET + "\":1}")
                            .map(value -> Arguments.of(api, field, value)));
            Stream<Arguments> wrongText = Stream.concat(Stream.of("basDt", "mrktCtg"),
                    isQuote ? numbers.stream() : Stream.empty()).map(field -> Arguments.of(api, field, "\"" + SECRET + "\""));
            Stream<Arguments> wrongNumber = isQuote // 숫자 모양이지만 정수로 읽을 수 없다.
                    ? Stream.of(Arguments.of(api, "trqu", "\"98765432109876543210\""), Arguments.of(api, "trPrc", "\"77.77\""))
                    : Stream.empty();
            Stream<Arguments> negative = isQuote // 전일대비만 음수가 정상이다.
                    ? numbers.stream().filter(field -> !field.equals("vs")).map(field -> Arguments.of(api, field, "\"-98765\""))
                    : Stream.empty();
            return Stream.of(everyField, wrongText, wrongNumber, negative, Stream.of(Arguments.of(api, "basDt", "\"20250203\"")))
                    .flatMap(rows -> rows);
        });
    }

    @ParameterizedTest
    @MethodSource("읽지_못하는_항목")
    void 읽지_못하면_종목코드와_항목_이름만_알린다(String api, String field, String value, CapturedOutput output)
            throws IOException {
        assertThat(unreadable(api, "A0004Y0", field, value, output)).contains("종목 0004Y0", field)
                .doesNotContain("000020", SECRET, "가짜종목", "KR7000000000", "77.77", "98765", "20250203", "2025-02-03");
    }

    @ParameterizedTest
    @CsvSource({"A0004Y0, 0004Y0", "000010, 000010", "abcdeF, abcdeF", "A12345, A12345", "AA12345, A12345",
            "12345, 모름", "1234567, 모름", "AA123456, 모름", "12345/, 모름", "1234\\n5, 모름", "가나다라마바, 모름",
            "A가나다라마바, 모름", "１２３４５６, 모름"})
    void 종목코드는_영문과_숫자_6자리일_때만_적는다(String raw, String shown, CapturedOutput output) throws IOException {
        for (String api : List.of("상장종목", "주식시세")) {
            String error = unreadable(api, raw, "itmsNm", null, output);
            assertThat(error).contains("종목 " + shown, "itmsNm");
            if (shown.equals("모름")) {
                assertThat(error).doesNotContain(raw.replace("\\n", "\n"));
            }
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"\"\"", "{\"" + SECRET + "\":1}"})
    void 종목코드를_읽지_못하면_모름과_항목_이름을_알린다(String value, CapturedOutput output) throws IOException {
        for (String api : List.of("상장종목", "주식시세")) {
            assertThat(unreadable(api, "000010", "srtnCd", value, output)).contains("종목 모름", "srtnCd")
                    .doesNotContain(SECRET);
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "없음", quoteCharacter = '`', value = {"idxNm, 없음", "idxCsf, 없음", "basDt, 없음", "clpr, 없음",
            "clpr, \"\"", "clpr, \"" + SECRET + "\"", "basDt, \"" + SECRET + "\"", "basDt, \"20250203\""})
    void 지수는_읽지_못한_항목_이름만_알린다(String field, String value, CapturedOutput output) throws IOException {
        try (var server = new FakeDataGoKr(items(1, broken(index("KOSPI시리즈", "1"), field, value)))) {
            assertThat(assertFailsWithoutKey(() -> client(server).fetchIndex(Market.KOSPI, DATE, DATE),
                    IncompleteDataException.class, output))
                    .contains(field).doesNotContain("종목 ", SECRET, "20250203", "2025-02-03");
        }
    }

    /** 두 시장의 멀쩡한 행 뒤에 항목 하나가 잘못된 행을 보내고, 나온 오류를 돌려준다. */
    private static String unreadable(String api, String code, String field, String value, CapturedOutput output)
            throws IOException {
        boolean isQuote = api.equals("주식시세");
        String good = isQuote ? quote("000020", "KOSPI", "1000", "50", "1") : listed("A000020", "KOSPI");
        String bad = broken(good.replaceFirst("A?000020", Matcher.quoteReplacement(code)), field, value);
        try (var server = new FakeDataGoKr(items(3, good, good.replace("KOSPI", "KOSDAQ"), bad))) {
            var client = client(server);
            return assertFailsWithoutKey(() -> {
                if (isQuote) {
                    client.fetchStockQuotes(DATE);
                } else {
                    client.fetchListedStocks(DATE);
                }
            }, IncompleteDataException.class, output);
        }
    }

    /** value는 JSON 값이고, null이면 항목을 없앤다. */
    private static String broken(String item, String field, String value) {
        String name = "\"" + field + "\":";
        assertThat(item).contains(name);
        return value == null ? item.replace(name, "\"other\":")
                : item.replaceFirst(name + "\"[^\"]*\"", Matcher.quoteReplacement(name + value));
    }

    // ---- 인증키

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void 인증키가_없으면_만들_때가_아니라_부를_때_요청_없이_실패한다(String key) throws IOException {
        try (var server = new FakeDataGoKr(items(0))) {
            var client = client(server.url(), key, 1, 1);

            assertThat(catchThrowable(() -> client.fetchStockQuotes(DATE)))
                    .isInstanceOf(MarketDataUnavailableException.class)
                    .hasMessageContaining("인증키");
            assertThat(server.requests).isEmpty();
        }
    }
}
