package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class DatabaseConnectionTest {

    @Autowired
    private ProbeMapper mapper;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PostgreSQLContainer postgres;

    @Test
    void MyBatis로_SELECT_1을_실행한다() {
        assertThat(mapper.selectOne()).isEqualTo(1);
    }

    @Test
    void Flyway가_실행되어_이력_테이블이_있다() {
        assertThat(mapper.flywayHistoryExists()).isTrue();
    }

    @Test
    void 테스트_컨테이너의_PostgreSQL_18에_연결한다() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            var metaData = connection.getMetaData();
            assertThat(metaData.getURL()).isEqualTo(postgres.getJdbcUrl());
            assertThat(metaData.getDatabaseProductName()).isEqualTo("PostgreSQL");
            assertThat(metaData.getDatabaseMajorVersion()).isEqualTo(18);
        }
    }

    // 연결 확인용이라 XML 없이 애너테이션으로 둔다.
    @Mapper
    interface ProbeMapper {

        @Select("SELECT 1")
        int selectOne();

        @Select("SELECT to_regclass('flyway_schema_history') IS NOT NULL")
        boolean flywayHistoryExists();
    }
}
