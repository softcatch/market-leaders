package io.github.softcatch.marketleaders.notification.infra;

import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영자 슬랙 웹훅. 시간 초과여도 슬랙이 이미 받았을 수 있어 다시 보내지 않는다.
 *
 * <p>주소 자체가 비밀값이다. 주소, 응답 본문, 원인 예외를 로그와 예외에 넣지 않는다.
 */
@Component
class SlackWebhook implements OperatorChannel {

    static {
        // JVM의 첫 HttpClient 요청 때 한 번만 읽는 값이다. 여기서 먼저 요청해도 DataGoKrClient가 끈 자동 재전송이 꺼져 있게 한다.
        // POST는 이 값과 상관없이 자동으로 다시 보내지 않는다.
        System.setProperty("jdk.httpclient.redirects.retrylimit", "1");
    }

    private static final Logger log = LoggerFactory.getLogger(SlackWebhook.class);

    private final String url;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newHttpClient(); // 리다이렉트를 따라가지 않는 것이 기본값이다.
    private final JsonMapper json = new JsonMapper();

    @Autowired
    SlackWebhook(@Value("${SLACK_WEBHOOK_URL:}") String url) {
        this(url, Duration.ofSeconds(5));
    }

    /** 테스트에서 시간을 바꿀 때만 직접 쓴다. */
    SlackWebhook(String url, Duration timeout) {
        this.url = url;
        this.timeout = timeout;
    }

    @Override
    public void post(String text) {
        if (url.isBlank()) {
            log.info("SLACK_WEBHOOK_URL이 비어 있어 운영자 알림을 보내지 않는다");
            return;
        }
        String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String body = json.writeValueAsString(Map.of("text", escaped));
        HttpRequest request;
        try {
            URI uri = URI.create(url);
            // 주소가 암호화되지 않은 채 나가지 않게 한다. 127.0.0.1은 테스트용 가짜 서버다.
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !"127.0.0.1".equals(uri.getHost())) {
                throw new IllegalArgumentException();
            }
            request = HttpRequest.newBuilder(uri)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(BodyPublishers.ofString(body)).build();
        } catch (IllegalArgumentException e) { // 메시지에 주소가 들어 있다.
            throw new IllegalStateException("SLACK_WEBHOOK_URL 형식이 틀렸다");
        }
        var future = http.sendAsync(request, BodyHandlers.discarding());
        try {
            // HttpRequest.timeout은 본문이 멈춘 경우를 막지 못하므로 본문까지 받는 시간을 여기서 잰다.
            int status = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS).statusCode();
            if (status != 200) {
                throw new IllegalStateException("HTTP " + status);
            }
        } catch (TimeoutException e) {
            throw new IllegalStateException("시간 초과");
        } catch (ExecutionException e) {
            Throwable cause = e;
            while (cause.getCause() != null) { // 재전송 한도 때문에 바깥은 모두 IOException이라 가장 안쪽을 본다.
                cause = cause.getCause();
            }
            throw new IllegalStateException("연결 오류 " + cause.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("기다리는 중 중단됐다");
        } finally {
            future.cancel(true); // 시간 초과나 중단이면 연결을 끊는다. 끝난 요청에는 영향이 없다.
        }
    }
}
