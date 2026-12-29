package io.github.softcatch.marketleaders.collector.infra;

import static java.time.format.DateTimeFormatter.BASIC_ISO_DATE;

import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 금융위원회 공공데이터 API. 요청을 한 번에 하나씩, 정해진 간격으로 보낸다.
 *
 * <p>요청 주소에 인증키가 들어 있고 오류 본문이 주소를 되돌려 보낼 수 있다. 그래서 주소, 본문, 원인 예외를 로그와 예외에 넣지 않는다.
 */
@Component
class DataGoKrClient implements MarketDataClient {

    static {
        // 서버가 응답 없이 연결을 끊으면 HttpClient가 간격 없이 한 번 더 보낸다. 요청별로 끄는 방법이 없어 JVM 전체에서 끈다.
        // JVM의 첫 HttpClient 요청보다 먼저 실행돼야 한다. 다른 HttpClient의 자동 리다이렉트 횟수도 함께 제한된다.
        System.setProperty("jdk.httpclient.redirects.retrylimit", "1");
    }

    private static final Logger log = LoggerFactory.getLogger(DataGoKrClient.class);
    private static final int MAX_ATTEMPTS = 4;
    /** 수집 한 번에 재시도를 포함해 보내는 요청의 상한. */
    private static final int MAX_REQUESTS = 3000;
    private static final int ROWS = 5000;
    /** 하루치와 지수 전체 기간 응답은 약 1MB다. */
    private static final long MAX_BODY_BYTES = 16L << 20;

    /** 정상 응답의 resultCode와 오류 응답(JSON, XML)의 returnReasonCode를 함께 찾는다. 따옴표, 태그, 숫자의 끝까지 값 전체를 읽는다. */
    private static final Pattern RESULT_CODE = Pattern.compile("(?:resultCode|returnReasonCode)"
            + "(?:\"\\s*:\\s*\"?+|>)((?<=\")[^\"]*|(?<=>)[^<]*|[^,}\\s]*)");
    /** 포털의 일시 장애와 시간 초과. */
    private static final Set<String> TEMPORARY_CODES = Set.of("01", "04", "05");
    /** 키, 권한, 한도 오류. 5xx로 와도 다시 시도하지 않는다. */
    private static final Set<String> STOP_CODES = Set.of("20", "22", "23", "29", "30", "31");
    /** 정수부 20자리, 소수부 10자리까지. 지수 표기는 받지 않는다. */
    private static final Pattern NUMBER = Pattern.compile("-?(?:\\d{1,20}(?:\\.\\d{1,10})?|\\.\\d{1,10})");

    private static final Pattern STOCK_CODE = Pattern.compile("[A-Za-z0-9]{6}");

    private final URI baseUrl;
    private final String serviceKey;
    private final Duration minInterval;
    private final Duration initialBackoff;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = new JsonMapper();
    private final int maxRequests;
    private int requests;
    private long lastStart;

    /** @param serviceKey 포털의 일반 인증키(Decoding). 여기서 인코딩하므로 Encoding 키를 넣으면 거절당한다. */
    @Autowired
    DataGoKrClient(@Value("${DATA_GO_KR_KEY:}") String serviceKey) {
        this(URI.create("https://apis.data.go.kr"), serviceKey,
                Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(60), MAX_REQUESTS);
    }

    /** 테스트에서 주소와 시간을 바꿀 때만 직접 쓴다. */
    DataGoKrClient(URI baseUrl, String serviceKey, Duration minInterval, Duration initialBackoff, Duration timeout,
            int maxRequests) {
        this.baseUrl = baseUrl;
        this.serviceKey = serviceKey;
        this.minInterval = minInterval;
        this.initialBackoff = initialBackoff;
        this.timeout = timeout;
        this.maxRequests = maxRequests;
        this.lastStart = System.nanoTime() - minInterval.toNanos();
    }

    @Override
    public List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to) {
        String name = switch (market) {
            case KOSPI -> "코스피";
            case KOSDAQ -> "코스닥";
            case KONEX -> throw new IllegalArgumentException("코넥스 지수는 받지 않는다");
        };
        // endBasDt는 그 날짜를 포함하지 않는다.
        String query = "idxNm=" + encode(name) + "&beginBasDt=" + from.format(BASIC_ISO_DATE)
                + "&endBasDt=" + to.plusDays(1).format(BASIC_ISO_DATE);
        // 지수 이름은 시리즈끼리 겹친다.
        return fetch(name + " 지수", "GetMarketIndexInfoService_V3/getStockMarketIndex_V3", query, from, to,
                items -> {
                    List<JsonNode> rows = items.stream().filter(item -> text(item, "idxNm").equals(name)
                            && text(item, "idxCsf").equals(market + "시리즈")).toList();
                    // 빠진 날짜가 휴장일로 처리되지 않게, 응답에 있는 날짜마다 정확히 하나인지 본다.
                    if (!rows.stream().map(item -> date(item, from, to)).sorted().toList()
                            .equals(items.stream().map(item -> date(item, from, to)).distinct().sorted().toList())) {
                        throw new IncompleteDataException("맞는 지수가 없거나 여러 개인 날짜가 있다");
                    }
                    return rows.stream()
                            .map(item -> new IndexQuote(market, date(item, from, to), decimal(item, "clpr"))).toList();
                });
    }

    @Override
    public List<ListedStock> fetchListedStocks(LocalDate date) {
        return fetchStocks("상장종목", "GetKrxListedInfoService_V3/getItemInfo_V3", date,
                (item, code) -> new ListedStock(date(item, date, date), code, text(item, "isinCd"),
                        text(item, "itmsNm"), market(item), text(item, "corpNm")));
    }

    @Override
    public List<StockQuote> fetchStockQuotes(LocalDate date) {
        return fetchStocks("주식시세", "GetStockSecuritiesInfoService_V3/getStockPriceInfo_V3", date,
                (item, code) -> new StockQuote(date(item, date, date), code, text(item, "isinCd"),
                        text(item, "itmsNm"), market(item),
                        price(item, "mkp"), price(item, "hipr"), price(item, "lopr"), price(item, "clpr"),
                        decimal(item, "vs"), number(item, "trqu"), number(item, "trPrc"), number(item, "lstgStCnt"),
                        number(item, "mrktTotAmt")));
    }

    @Override
    public synchronized void startRun() {
        requests = 0;
    }

    /** 하루치 전 종목. 읽지 못한 행은 종목코드와 항목 이름만 알린다. */
    private <T> List<T> fetchStocks(String name, String path, LocalDate date,
            BiFunction<JsonNode, String, T> toDomain) {
        String query = "basDt=" + date.format(BASIC_ISO_DATE);
        return fetch(name, path, query, date, date, items -> {
            List<T> rows = items.stream().map(item -> {
                String code = optionalText(item, "srtnCd").replaceFirst("^A(?=.{6}$)", "");
                boolean valid = STOCK_CODE.matcher(code).matches();
                try {
                    T row = toDomain.apply(item, code);
                    if (!valid) {
                        throw unreadable("srtnCd");
                    }
                    return row;
                } catch (IncompleteDataException e) {
                    throw new IncompleteDataException("종목 " + (valid ? code : "모름") + ": " + e.getMessage());
                }
            }).toList();
            // 건수가 맞아도 한쪽 시장이 통째로 빠졌을 수 있다. 0건은 자료 없음이라 그대로 돌려준다.
            List<Market> missing = Stream.of(Market.KOSPI, Market.KOSDAQ)
                    .filter(market -> items.stream().noneMatch(item -> market(item) == market)).toList();
            if (!items.isEmpty() && !missing.isEmpty()) {
                throw new IncompleteDataException("행이 없는 시장 " + missing);
            }
            return rows;
        });
    }

    private <T> List<T> fetch(String name, String path, String query, LocalDate from, LocalDate to,
            Function<List<JsonNode>, List<T>> toDomain) {
        String label = name + " " + from + (from.equals(to) ? "" : "~" + to);
        if (serviceKey == null || serviceKey.isBlank()) {
            throw unavailable(label + ": 인증키가 없다. 환경 변수 DATA_GO_KR_KEY를 넣는다");
        }
        String body = request(label, URI.create(baseUrl + "/1160100/" + path + "?serviceKey=" + encode(serviceKey)
                + "&resultType=json&numOfRows=" + ROWS + "&pageNo=1&" + query));
        try {
            JsonNode content = json.readTree(body).required("response").required("body");
            JsonNode items = content.path("items").path("item"); // 0건이면 없을 수 있다.
            long total = number(content, "totalCount");
            if (total != items.size()) {
                throw new IncompleteDataException("전체 " + total + "건인데 " + items.size() + "건을 받았다");
            }
            return toDomain.apply(StreamSupport.stream(items.spliterator(), false).toList());
        } catch (IncompleteDataException e) { // 우리가 쓴 메시지라 그대로 넣어도 된다.
            throw new IncompleteDataException(label + ": " + e.getMessage());
        } catch (JacksonException e) {
            throw new IncompleteDataException(label + ": 응답을 읽을 수 없다 (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** 재시도까지 끝날 때까지 다른 스레드를 기다리게 한다. */
    private synchronized String request(String label, URI uri) {
        try {
            for (int attempt = 1; ; attempt++) {
                if (requests >= maxRequests) {
                    throw unavailable(label + ": 요청 상한 " + maxRequests + "번에 닿아 멈춘다");
                }
                waitForTurn();
                requests++;
                String failure;
                boolean temporary;
                var future = http.sendAsync(HttpRequest.newBuilder(uri).build(), LimitedBody::new);
                try {
                    // HttpRequest.timeout은 본문이 멈춘 경우를 막지 못하므로 본문까지 받는 시간을 여기서 잰다.
                    HttpResponse<String> response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                    int status = response.statusCode();
                    var matcher = RESULT_CODE.matcher(response.body());
                    String code = matcher.find() ? matcher.group(1) : "";
                    if (status == 200 && code.equals("00")) {
                        return response.body();
                    }
                    // 두 자리 숫자가 아니면 서버가 보낸 값을 남기지 않는다.
                    failure = "HTTP " + status + ", 응답 코드 "
                            + (code.isEmpty() ? "없음" : code.matches("\\d{2}") ? code : "모름");
                    temporary = status >= 500 ? !STOP_CODES.contains(code)
                            : status == 200 && TEMPORARY_CODES.contains(code);
                } catch (TimeoutException e) {
                    failure = "시간 초과";
                    temporary = true;
                } catch (ExecutionException e) {
                    boolean tooLarge = e.getCause() instanceof BodyTooLargeException;
                    failure = tooLarge ? "응답이 너무 크다" : "연결 오류 " + e.getCause().getClass().getSimpleName();
                    temporary = !tooLarge;
                } finally {
                    future.cancel(true); // 시간 초과나 중단이면 연결을 끊는다. 끝난 요청에는 영향이 없다.
                }
                if (!temporary || attempt == MAX_ATTEMPTS) {
                    throw unavailable(label + ": " + failure + " (요청 " + attempt + "번)");
                }
                log.warn("{}: {}. 다시 시도한다 ({}/{})", label, failure, attempt, MAX_ATTEMPTS - 1);
                Thread.sleep(initialBackoff.multipliedBy(1L << (attempt - 1)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(label + ": 수집이 중단됐다");
        }
    }

    /** 배치는 예외 메시지를 남기지 않으므로 원인을 여기서 남긴다. reason에는 서버가 보낸 글자나 주소를 넣지 않는다. */
    private static MarketDataUnavailableException unavailable(String reason) {
        log.error("자료를 받지 못해 멈춘다. {}", reason);
        return new MarketDataUnavailableException(reason);
    }

    private void waitForTurn() throws InterruptedException {
        TimeUnit.NANOSECONDS.sleep(lastStart + minInterval.toNanos() - System.nanoTime());
        lastStart = System.nanoTime();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 서버가 보낸 값을 남기지 않는다. 원인 예외의 메시지에도 값이 들어 있어 붙이지 않는다. */
    private static IncompleteDataException unreadable(String field) {
        return new IncompleteDataException("읽을 수 없는 항목 " + field);
    }

    /** 항목이 없거나 객체, 배열이면 빈 문자열. 숫자는 글자로 읽는다. */
    private static String optionalText(JsonNode item, String field) {
        return item.path(field).asString("").strip();
    }

    private static String text(JsonNode item, String field) {
        String value = optionalText(item, field);
        if (value.isEmpty()) {
            throw unreadable(field);
        }
        return value;
    }

    private static Market market(JsonNode item) {
        try {
            return Market.valueOf(text(item, "mrktCtg"));
        } catch (IllegalArgumentException e) {
            throw unreadable("mrktCtg");
        }
    }

    private static LocalDate date(JsonNode item, LocalDate from, LocalDate to) {
        LocalDate date;
        try {
            date = LocalDate.parse(text(item, "basDt"), BASIC_ISO_DATE);
        } catch (DateTimeException e) {
            throw unreadable("basDt");
        }
        if (date.isBefore(from) || date.isAfter(to)) {
            throw new IncompleteDataException("요청하지 않은 날짜가 왔다. 항목 basDt");
        }
        return date;
    }

    private static BigDecimal decimal(JsonNode item, String field) {
        return new BigDecimal(numeric(item, field));
    }

    /** 음수면 읽을 수 없는 항목으로 본다. */
    private static BigDecimal price(JsonNode item, String field) {
        BigDecimal value = decimal(item, field);
        if (value.signum() < 0) {
            throw unreadable(field);
        }
        return value;
    }

    /** 건수, 수량, 금액. 음수면 읽을 수 없는 항목으로 본다. */
    private static long number(JsonNode item, String field) {
        long value;
        try {
            value = Long.parseLong(numeric(item, field));
        } catch (NumberFormatException e) {
            throw unreadable(field);
        }
        if (value < 0) {
            throw unreadable(field);
        }
        return value;
    }

    private static String numeric(JsonNode item, String field) {
        String value = text(item, field);
        if (!NUMBER.matcher(value).matches()) {
            throw unreadable(field);
        }
        return value;
    }

    private static class BodyTooLargeException extends IOException {
    }

    /** 본문을 문자열로 모으다가 상한을 넘으면 연결을 끊는다. Content-Length를 믿지 않고 받은 바이트를 센다. */
    private static class LimitedBody implements BodySubscriber<String> {

        private final BodySubscriber<String> body;
        private Flow.Subscription subscription;
        private long received;

        LimitedBody(ResponseInfo info) {
            body = BodyHandlers.ofString().apply(info);
        }

        @Override
        public CompletionStage<String> getBody() {
            return body.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            received += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (received <= MAX_BODY_BYTES) {
                body.onNext(buffers);
            } else {
                body.onError(new BodyTooLargeException()); // 끊어서 생기는 오류보다 먼저 알린다.
                subscription.cancel();
            }
        }

        @Override
        public void onError(Throwable error) {
            body.onError(error);
        }

        @Override
        public void onComplete() {
            body.onComplete();
        }
    }
}
