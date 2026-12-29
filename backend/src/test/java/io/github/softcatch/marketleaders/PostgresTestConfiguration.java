package io.github.softcatch.marketleaders;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 필요한 테스트만 @Import로 쓴다. @TestConfiguration을 붙이면 테스트가 따로 띄운 앱이 자동으로 찾아 컨테이너를 또 만든다.
public class PostgresTestConfiguration {

    // compose.yaml과 같은 태그를 쓴다.
    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.7");
    }
}
