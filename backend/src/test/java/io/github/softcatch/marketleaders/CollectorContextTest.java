package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class CollectorContextTest {

    // 운영 주소를 가진 빈이다. 절대 호출하지 않는다.
    @Autowired
    private MarketDataClient client;

    @Test
    void 인증키를_주지_않아도_앱이_뜬다() {
        assertThat(client).isNotNull();
    }

    @Test
    void 테스트에_실제_API_주소가_없다() throws IOException {
        String realHost = "apis." + "data.go.kr"; // 이 파일이 걸리지 않게 나눠 쓴다.
        try (var files = Files.walk(Path.of("src/test"))) {
            assertThat(files.filter(Files::isRegularFile)).isNotEmpty()
                    .allSatisfy(file -> assertThat(Files.readString(file)).doesNotContain(realHost));
        }
    }
}
