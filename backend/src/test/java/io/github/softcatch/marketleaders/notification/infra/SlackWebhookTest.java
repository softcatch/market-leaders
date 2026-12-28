package io.github.softcatch.marketleaders.notification.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.softcatch.marketleaders.notification.application.NotifyOperator;
import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

/** 실제 NotifyOperator와 SlackWebhook으로 내 PC 안의 가짜 서버에만 보낸다. */
@Timeout(20)
@ExtendWith(OutputCaptureExtension.class)
class SlackWebhookTest {

    // 가짜 비밀값. 웹훅 주소가 통째로 남아도, 경로만 남아도 이 글자로 찾는다.
    private static final String SECRET = "notARealSecret";
    private static final Duration TIMEOUT = Duration.ofMillis(300);
    // 시간 제한에 스레드 전환과 첫 연결 준비에 걸리는 여유를 더한 값
    private static final Duration RETURNS_WITHIN = Duration.ofSeconds(3);
    // 운영에서 보이는 단계의 로그만 센다.
    private static final String VISIBLE_LOG = "(INFO|WARN|ERROR) .*(SlackWebhook|NotifyOperator)";
    private static final String FAILURE_LOG = "(WARN|ERROR) .*(SlackWebhook|NotifyOperator)";

    interface Reply {
        void send(HttpExchange exchange) throws IOException, InterruptedException;
    }

    record Request(String method, String path, String contentType, String body) {
    }

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch arrived = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private HttpServer server;
    private String url;
    private Reply reply;

    @BeforeEach
    void startServer() throws IOException {
        // 가짜 서버가 받은 주소를 스스로 DEBUG로 남긴다. 우리 코드의 로그만 검사하도록 끈다.
        ((Logger) LoggerFactory.getLogger("com.sun.net.httpserver")).setLevel(Level.OFF);
        // 운영에서 DEBUG를 켜도 주소가 남지 않아야 하므로 알림 코드의 로그는 모든 단계를 검사한다.
        ((Logger) LoggerFactory.getLogger("io.github.softcatch.marketleaders.notification")).setLevel(Level.ALL);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            arrived.countDown();
            try {
                reply.send(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/fake-hook/" + SECRET;
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        executor.shutdownNow();
    }

    /** NotifyOperator의 생성자는 정해진 형태에 없으므로 Spring이 조립하게 한다. */
    private static NotifyOperator operator(SlackWebhook webhook) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(OperatorChannel.class, () -> webhook);
            context.register(NotifyOperator.class);
            context.refresh();
            return context.getBean(NotifyOperator.class);
        }
    }

    /** 서버가 요청 주소를 본문에 되돌려 보낸다. */
    private static Reply status(int status) {
        return exchange -> {
            byte[] echo = ("cannot post " + exchange.getRequestURI()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, echo.length);
            exchange.getResponseBody().write(echo);
        };
    }

    @Test
    void 환경_변수의_주소로_문구를_그대로_보낸다(CapturedOutput output) {
        String message = "배치 \"완료\" C:\\logs\n<!channel> A&B, 이미 바꾼 글자 &lt;&amp;";
        reply = status(200);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(new MockEnvironment().withProperty("SLACK_WEBHOOK_URL", url));
            context.scan("io.github.softcatch.marketleaders.notification");
            context.refresh();

            context.getBean(NotifyOperator.class).send(message);
        }

        assertThat(requests).hasSize(1);
        Request request = requests.getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/fake-hook/" + SECRET);
        assertThat(request.contentType()).startsWith("application/json");
        String text = new JsonMapper().readTree(request.body()).required("text").asString();
        assertThat(text).doesNotContain("<", ">");
        assertThat(text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")).isEqualTo(message);
        assertThat(output.getAll()).doesNotContain(SECRET).doesNotContainPattern(FAILURE_LOG);
    }

    static Stream<Arguments> failures() {
        Reply redirect = exchange -> {
            exchange.getResponseHeaders().set("Location", exchange.getRequestURI() + "/moved");
            exchange.sendResponseHeaders(307, -1); // POST와 본문을 유지하는 리다이렉트
        };
        Reply silent = exchange -> Thread.sleep(60_000);
        Reply unfinishedBody = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(exchange.getRequestURI().toString().getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            Thread.sleep(60_000);
        };
        Reply disconnect = exchange -> { };
        return Stream.of(Arguments.of("4xx", status(404)), Arguments.of("5xx", status(503)),
                Arguments.of("리다이렉트", redirect), Arguments.of("응답 없음", silent),
                Arguments.of("본문이 끝나지 않음", unfinishedBody), Arguments.of("응답 없이 끊김", disconnect));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    void 실패해도_한_번만_요청하고_제한_시간_안에_정상으로_끝난다(String name, Reply failure, CapturedOutput output) {
        reply = failure;
        var webhook = new SlackWebhook(url, TIMEOUT);

        assertSendFailsQuietly(webhook, output);

        assertThat(requests).hasSize(1);
        assertPostThrowsWithoutSecret(webhook);
    }

    @Test
    void 연결을_거부당해도_정상으로_끝난다(CapturedOutput output) {
        server.stop(0);
        var webhook = new SlackWebhook(url, TIMEOUT);

        assertSendFailsQuietly(webhook, output);

        assertPostThrowsWithoutSecret(webhook);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1/fake hook/" + SECRET, "127.0.0.1/fake-hook/" + SECRET,
            "ftp://127.0.0.1/fake-hook/" + SECRET})
    void 주소_형식이_틀려도_만들어지고_정상으로_끝난다(String wrongUrl, CapturedOutput output) {
        var webhook = new SlackWebhook(wrongUrl);

        assertSendFailsQuietly(webhook, output);

        assertPostThrowsWithoutSecret(webhook);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://example.invalid/", "http://127.0.0.1@example.invalid/",
            "http://127.0.0.1.example.invalid/"})
    void https가_아닌_주소로는_보내지_않는다(String httpUrl, CapturedOutput output) {
        var webhook = new SlackWebhook(httpUrl + SECRET, TIMEOUT);

        assertSendFailsQuietly(webhook, output);

        // 도메인을 찾지 못한 실패와 구분한다.
        assertThat(catchThrowable(() -> webhook.post("문구"))).hasMessageContaining("SLACK_WEBHOOK_URL 형식이 틀렸다");
        assertPostThrowsWithoutSecret(webhook);
    }

    /** JDK는 잘못된 상태 줄을 예외 메시지에 그대로 넣는다. HttpServer로는 이런 응답을 보낼 수 없다. */
    @Test
    void 잘못된_상태_줄에_주소가_있어도_남기지_않는다(CapturedOutput output) throws IOException {
        try (var socketServer = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            executor.submit(() -> {
                while (true) { // 서버 소켓이 닫히면 예외로 끝난다.
                    try (var socket = socketServer.accept()) {
                        // 본문을 남기고 닫으면 응답 대신 연결 재설정이 전달될 수 있어 JSON이 끝나는 }까지 읽는다.
                        var request = new StringBuilder();
                        for (int c; (c = socket.getInputStream().read()) != -1 && c != '}'; ) {
                            request.append((char) c);
                        }
                        String path = request.toString().split(" ")[1];
                        socket.getOutputStream().write(("garbage " + path + "\r\n\r\n")
                                .getBytes(StandardCharsets.UTF_8));
                    }
                }
            });
            var webhook = new SlackWebhook(
                    "http://127.0.0.1:" + socketServer.getLocalPort() + "/fake-hook/" + SECRET,
                    Duration.ofSeconds(5)); // 느린 CI에서도 시간 초과가 되지 않게 넉넉히 준다.

            assertSendFailsQuietly(webhook, output);

            assertThat(output.getAll()).doesNotContain("시간 초과"); // 응답을 실제로 받았는지 확인한다.
            assertPostThrowsWithoutSecret(webhook);
        }
    }

    @Test
    void 연결_실패의_종류를_로그에서_구분할_수_있다(CapturedOutput output) {
        reply = exchange -> { };
        // 도메인 조회가 느려도 시간 초과가 되지 않게 넉넉히 준다.
        Duration enough = Duration.ofSeconds(5);
        operator(new SlackWebhook(url, enough)).send("응답 없이 끊김");
        server.stop(0);
        operator(new SlackWebhook(url, enough)).send("연결 거부");
        operator(new SlackWebhook("https://example.invalid/" + SECRET, enough)).send("모르는 도메인");

        // 클래스 이름 뒤에 원인 메시지가 붙으면 줄 끝까지 맞지 않는다.
        List<String> causes = Pattern.compile("연결 오류 (\\w+)\\R").matcher(output.getAll()).results()
                .map(match -> match.group(1)).toList();
        assertThat(causes).hasSize(3).doesNotHaveDuplicates();
        assertThat(output.getAll()).doesNotContain(SECRET);
    }

    @Test
    void 시간이_초과되면_연결을_끊는다() throws InterruptedException {
        var disconnected = new CountDownLatch(1);
        reply = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try {
                for (int i = 0; i < 150; i++) { // 3초. 끊긴 연결에 쓰면 IOException이 난다.
                    exchange.getResponseBody().write(' ');
                    exchange.getResponseBody().flush();
                    Thread.sleep(20);
                }
            } catch (IOException e) {
                disconnected.countDown();
            }
        };

        assertThat(catchThrowable(() -> new SlackWebhook(url, TIMEOUT).post("문구"))).hasMessage("시간 초과");

        assertThat(disconnected.await(1, TimeUnit.SECONDS)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void 주소가_비어_있으면_보내지_않았다는_로그만_남긴다(String blank, CapturedOutput output) {
        operator(new SlackWebhook(blank)).send("문구");

        assertThat(requests).isEmpty();
        assertThat(output.getAll()).containsPattern(VISIBLE_LOG).doesNotContainPattern(FAILURE_LOG);
    }

    @Test
    void 문구가_null이어도_예외를_던지지_않는다() {
        reply = status(200);

        operator(new SlackWebhook(url, TIMEOUT)).send(null);
    }

    @Test
    void 응답을_기다리다_중단되면_중단_상태를_유지한다(CapturedOutput output) throws InterruptedException {
        reply = exchange -> Thread.sleep(60_000);
        var operator = operator(new SlackWebhook(url, Duration.ofSeconds(10)));
        var interrupted = new AtomicBoolean();
        Thread caller = Thread.ofPlatform().start(() -> {
            operator.send("문구");
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        arrived.await();

        caller.interrupt();
        caller.join();

        assertThat(interrupted).isTrue();
        assertThat(output.getAll()).containsPattern(FAILURE_LOG).doesNotContain(SECRET);
    }

    /** send가 예외를 던지면 테스트도 실패한다. */
    private static void assertSendFailsQuietly(SlackWebhook webhook, CapturedOutput output) {
        NotifyOperator operator = operator(webhook);
        long start = System.nanoTime();
        operator.send("문구");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(RETURNS_WITHIN);
        assertThat(output.getAll()).containsPattern(FAILURE_LOG).doesNotContain(SECRET);
    }

    private static void assertPostThrowsWithoutSecret(SlackWebhook webhook) {
        Throwable thrown = catchThrowable(() -> webhook.post("문구"));

        assertThat(thrown).isNotNull();
        var stack = new StringWriter();
        thrown.printStackTrace(new PrintWriter(stack, true)); // 원인 예외의 메시지까지 나온다.
        assertThat(stack.toString()).doesNotContain(SECRET);
    }
}
