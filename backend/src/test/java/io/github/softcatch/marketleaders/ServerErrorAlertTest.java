package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import jakarta.servlet.Filter;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 서버 오류 알림을 HTTP 요청과 가짜 슬랙, 가짜 시계로 확인한다. 실제 슬랙으로 보내지 않는다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "SLACK_WEBHOOK_URL=")
@AutoConfigureRestTestClient
@Import({PostgresTestConfiguration.class, ServerErrorAlertTest.Fakes.class})
@Timeout(60)
class ServerErrorAlertTest {

    private static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final FakeClock CLOCK = new FakeClock();
    private static final BlockingQueue<String> ALERTS = new LinkedBlockingQueue<>();
    /** 큰 응답의 처리가 예외 처리까지 끝나면 연결이 끊겨 있었는지를 담는다. */
    private static final BlockingQueue<Boolean> DISCONNECTED = new LinkedBlockingQueue<>();
    private static volatile OperatorChannel slack;

    @Autowired
    private RestTestClient client;

    @LocalServerPort
    private int port;

    /** 앱이 기억하는 앞 테스트의 건수를 알림 한 번으로 비우고, 다음 알림을 보낼 수 있는 시각으로 옮긴다. */
    @BeforeEach
    void 앞_테스트의_건수를_비운다() throws InterruptedException {
        slack = ALERTS::add;
        CLOCK.now = CLOCK.now.plus(INTERVAL);
        ALERTS.clear();
        fail500();
        nextAlert();
        CLOCK.now = CLOCK.now.plus(INTERVAL);
    }

    /** 400이나 404에 알림이 가면 10분에 1건을 먼저 써서 첫 알림이 500의 것이 아니게 된다. 뒤쪽 행은 Spring이 500으로 정한 예외다. */
    @ParameterizedTest
    @CsvSource({"throw, IllegalArgumentException", "unwritable, HttpMessageNotWritableException"})
    void 응답이_500일_때만_알리고_문구에는_받은_값과_예외_메시지가_없다(String path, String exception)
            throws InterruptedException {
        CLOCK.now = CLOCK.now.atZone(CLOCK.getZone()).plusDays(1).withHour(14).withMinute(7).toInstant();
        client.get().uri("/probe/number?value=abc").exchange().expectStatus().isBadRequest();
        client.get().uri("/probe/none").exchange().expectStatus().isNotFound();

        client.get().uri("/probe/{code}/" + path + "?q=SECRETQUERY", "SECRETPATH").exchange()
                .expectStatus().isEqualTo(500);

        assertThat(nextAlert()).contains("14:07", "GET", "/probe/{code}/" + path, exception)
                .doesNotContain("SECRET");
        assertThat(ALERTS).isEmpty();
    }

    @Test
    void 동시에_몰려도_10분에_1건만_가고_다음_알림에_보내지_않은_건수가_나온다() throws InterruptedException {
        int count = 20;
        try (var executor = Executors.newFixedThreadPool(count)) {
            for (int round = 0; round < 30; round++) { // 한 번만 몰면 동시에 두 건이 가는 잘못이 드러나지 않을 때가 많다.
                CLOCK.now = CLOCK.now.plus(INTERVAL);
                CLOCK.readers = new CountDownLatch(count);
                CompletableFuture.allOf(IntStream.range(0, count)
                        .mapToObj(i -> CompletableFuture.runAsync(this::fail500, executor))
                        .toArray(CompletableFuture[]::new)).join();
                nextAlert();
            }
        }
        CLOCK.readers = new CountDownLatch(0);

        CLOCK.now = CLOCK.now.plus(INTERVAL).minusMillis(1);
        fail500();
        CLOCK.now = CLOCK.now.plusMillis(1);
        fail500();
        // 앞에서 1건보다 많이 갔다면 여기서 건수가 없는 알림이 먼저 나온다.
        assertThat(nextAlert()).containsPattern("(?<!\\d)20건"); // 몰린 19건과 10분 직전 1건

        CLOCK.now = CLOCK.now.plus(INTERVAL);
        fail500();
        assertThat(nextAlert()).doesNotContainPattern("(?<!\\d)20건"); // 이미 알린 건수는 다시 세지 않는다.
        assertThat(ALERTS).isEmpty();
    }

    @Test
    void 슬랙이_느리고_실패해도_같은_응답을_기다리지_않고_주고_다음_알림도_간다() throws InterruptedException {
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        slack = text -> {
            called.countDown();
            await(release, 5_000);
            finished.countDown();
            throw new IllegalStateException("가짜 전송 실패");
        };

        fail500(); // 응답이 슬랙을 기다리면 await가 끝난 뒤에야 돌아온다.

        assertThat(finished.getCount()).as("슬랙이 끝나기 전에 응답한다").isOne();
        assertThat(called.await(5, TimeUnit.SECONDS)).as("알림을 보낸다").isTrue();
        release.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();

        slack = ALERTS::add;
        CLOCK.now = CLOCK.now.plus(INTERVAL);
        fail500();
        nextAlert();
    }

    /** 끊은 것에 알림이 가면 10분에 1건을 먼저 써서, 이어서 난 진짜 500의 알림이 가지 않는다. */
    @Test
    void 사용자가_응답을_받다가_연결을_끊으면_알리지_않고_이어서_난_500을_알린다() throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoLinger(true, 0); // 닫는 즉시 서버의 쓰기가 실패하게 한다.
            socket.getOutputStream().write("GET /probe/large HTTP/1.1\r\nHost: localhost\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            assertThat(socket.getInputStream().read()).as("응답의 첫 바이트").isEqualTo('H');
        }
        assertThat(DISCONNECTED.poll(10, TimeUnit.SECONDS)).as("서버가 끊긴 연결의 처리를 끝낸다").isTrue();

        fail500();

        assertThat(nextAlert()).contains("/probe/{code}/throw", "IllegalArgumentException")
                .doesNotContain("보내지 않은"); // 끊은 것은 건수로도 세지 않는다.
        assertThat(ALERTS).isEmpty();
    }

    /** 500이 되면 로그인 없이 보낸 요청 하나가 10분에 1건을 먼저 써서, 이어서 난 진짜 500의 알림을 가린다. */
    @ParameterizedTest
    @CsvSource({
            "GET, /probe/none, multipart/form-data", // boundary가 없다.
            "POST, /probe/body, */*",
            "POST, /probe/body, */*;a=\"\u0085\""}) // 정규식의 .이 줄바꿈으로 보는 바이트다.
    void 잘못된_Content_Type은_400이고_알리지_않고_이어서_난_500을_알린다(String method, String path, String contentType)
            throws Exception {
        String response;
        try (Socket socket = new Socket("localhost", port)) { // HttpClient는 ASCII가 아닌 바이트를 "?"로 바꿔 보낸다.
            socket.getOutputStream().write("""
                    %s %s HTTP/1.1\r
                    Host: localhost\r
                    Connection: close\r
                    Content-Type: %s\r
                    Content-Length: 2\r
                    \r
                    {}""".formatted(method, path, contentType).getBytes(StandardCharsets.ISO_8859_1));
            response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(response).startsWith("HTTP/1.1 400").contains("\"COMMON-001\"");
        fail500();
        assertThat(nextAlert()).contains("/probe/{code}/throw").doesNotContain("보내지 않은");
        assertThat(ALERTS).isEmpty();
    }

    private void fail500() {
        client.get().uri("/probe/000010/throw").exchange()
                .expectStatus().isEqualTo(500)
                .expectBody().json("""
                        {"success": false, "error": {"code": "COMMON-002", "message": "서버에 문제가 생겼습니다."}}
                        """, JsonCompareMode.STRICT);
    }

    private static String nextAlert() throws InterruptedException {
        String alert = ALERTS.poll(5, TimeUnit.SECONDS);
        assertThat(alert).as("5초 안에 온 서버 오류 알림").isNotNull();
        return alert;
    }

    private static void await(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    // 다른 테스트가 자동으로 찾아 쓰지 않게 @TestConfiguration을 붙이지 않는다.
    static class Fakes {

        @Bean
        @Primary
        Clock fakeClock() {
            return CLOCK;
        }

        @Bean
        @Primary
        OperatorChannel fakeChannel() {
            return text -> slack.post(text);
        }

        /** 예외 처리까지 끝난 뒤 다시 써 보아 연결이 끊겼는지 확인한다. */
        @Bean
        FilterRegistrationBean<Filter> largeResponseFinished() {
            var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                try {
                    chain.doFilter(request, response);
                } finally {
                    boolean disconnected = false;
                    try {
                        response.getOutputStream().write(' ');
                        response.flushBuffer();
                    } catch (IOException e) {
                        disconnected = true;
                    }
                    DISCONNECTED.add(disconnected);
                }
            });
            registration.addUrlPatterns("/probe/large");
            return registration;
        }

        @Bean
        ProbeController probeController() {
            return new ProbeController() {};
        }
    }

    /** abstract라 다른 테스트가 띄운 앱의 자동 검색에 걸리지 않는다. */
    @RestController
    abstract static class ProbeController {

        @GetMapping("/probe/number")
        int number(@RequestParam int value) {
            return value;
        }

        @PostMapping("/probe/body")
        Map<String, Object> body(@RequestBody Map<String, Object> body) {
            return body;
        }

        /** 소켓 버퍼에 다 들어가지 않는 크기라, 받는 쪽이 읽지 않으면 끊길 때까지 쓰는 중이다. */
        @GetMapping("/probe/large")
        List<String> large() {
            return List.of("x".repeat(20_000_000));
        }

        /** 잘못된 Content-Type과 같은 종류의 예외다. 이 종류를 모두 400으로 바꾸면 진짜 500을 놓친다. */
        @GetMapping("/probe/{code}/throw")
        String fail(@PathVariable String code) {
            throw new IllegalArgumentException("SECRETMESSAGE " + code);
        }

        @GetMapping("/probe/{code}/unwritable")
        Unwritable unwritable(@PathVariable String code) {
            return new Unwritable(code);
        }
    }

    record Unwritable(String code) {

        public String getValue() {
            throw new IllegalStateException("SECRETMESSAGE " + code);
        }
    }

    private static class FakeClock extends Clock {

        volatile Instant now = Instant.parse("2026-01-05T00:00:00Z");
        /** 이 수만큼 시각을 읽을 때까지 서로 기다려 요청을 겹치게 한다. 잠근 채 읽는 구현도 있으므로 20ms만 기다린다. */
        volatile CountDownLatch readers = new CountDownLatch(0);

        @Override
        public Instant instant() {
            Instant read = now;
            readers.countDown();
            await(readers, 20);
            return read;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }
    }
}
