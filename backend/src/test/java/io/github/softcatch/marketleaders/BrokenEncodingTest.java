package io.github.softcatch.marketleaders;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** 깨진 인코딩은 Tomcat이 거절하므로 실제 포트가 필요하다. HTTP 클라이언트는 이런 주소를 막거나 고쳐서 소켓으로 보낸다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class BrokenEncodingTest {

    @LocalServerPort
    private int port;

    /** 순서대로 16진수가 아닌 값(앞에 줄바꿈을 넣어 가짜 로그 줄을 노린다), UTF-8이 아닌 바이트다. */
    @ParameterizedTest
    @ValueSource(strings = {"%0AFAKELOG%zz", "FAKELOG%FF"})
    void 깨진_퍼센트_인코딩은_COMMON_001이고_받은_값을_로그에_남기지_않는다(String value, CapturedOutput output)
            throws IOException {
        String response = get("/actuator/health?date=" + value);

        assertSoftly(softly -> {
            softly.assertThat(response).startsWith("HTTP/1.1 400 ")
                    .contains("\"success\":false", "\"code\":\"COMMON-001\"");
            softly.assertThat(output.getAll()).doesNotContain("FAKELOG");
        });
    }

    private String get(String rawTarget) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + rawTarget + " HTTP/1.1\r\nHost: localhost\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
