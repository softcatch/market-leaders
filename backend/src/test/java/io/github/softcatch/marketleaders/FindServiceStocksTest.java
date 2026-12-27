package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 서비스 대상 종목 기준을 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class FindServiceStocksTest {

    @Autowired
    private FindServiceStocks serviceStocks;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void 해외_기업이_아닌_보통주만_찾고_저장된_행은_그대로_둔다() {
        jdbc.execute("""
                INSERT INTO stock (stock_code, isin_code, name, market, stock_type, last_listed_on) VALUES
                    ('000010', 'KR0000000010', '일반',             'KOSPI',  'COMMON',    '2026-01-05'),
                    ('000020', 'KR0000000020', '상장폐지',         'KOSDAQ', 'COMMON',    '2020-01-31'),
                    ('190950', 'KR0000000030', '끝에 950',         'KOSDAQ', 'COMMON',    '2026-01-05'),
                    ('195010', 'KR0000000040', '중간에 950',       'KOSPI',  'COMMON',    '2026-01-05'),
                    ('009500', 'KR0000000050', '0 뒤에 950',       'KOSPI',  'COMMON',    '2026-01-05'),
                    ('190010', 'KR0000000060', '중간에 900',       'KOSPI',  'COMMON',    '2026-01-05'),
                    ('000900', 'KR0000000070', '끝에 900',         'KOSPI',  'COMMON',    '2026-01-05'),
                    ('900010', 'KR0000000080', '보통주인 900',     'KOSDAQ', 'COMMON',    '2026-01-05'),
                    ('950010', 'KR0000000090', '보통주인 950',     'KOSDAQ', 'COMMON',    '2026-01-05'),
                    ('000030', 'KR0000000100', '목록에 없음',      'KOSPI',  'UNKNOWN',   NULL),
                    ('900020', 'KR0000000110', '목록에 없는 900',  'KOSPI',  'UNKNOWN',   NULL),
                    ('000015', 'KR0000000120', '우선주',           'KOSPI',  'PREFERRED', '2026-01-05'),
                    ('000040', 'KR0000000130', '스팩',             'KOSDAQ', 'SPAC',      '2026-01-05'),
                    ('000050', 'KR0000000140', '리츠',             'KOSPI',  'REIT',      '2026-01-05'),
                    ('000060', 'KR0000000150', '펀드',             'KOSPI',  'FUND',      '2026-01-05')
                """);
        jdbc.execute("""
                INSERT INTO daily_price (stock_code, trade_date, market, close_price, price_change, volume,
                                         trading_value, listed_shares, market_cap)
                SELECT stock_code, '2020-01-31', market, 1000, 0, 1, 1000, 10, 10000 FROM stock
                """);
        var stocks = jdbc.queryForList("SELECT * FROM stock ORDER BY stock_code");
        var prices = jdbc.queryForList("SELECT * FROM daily_price ORDER BY stock_code");

        assertThat(serviceStocks.codes()).containsExactlyInAnyOrder(
                "000010", "000020", "190950", "195010", "009500", "190010", "000900");

        assertThat(jdbc.queryForList("SELECT * FROM stock ORDER BY stock_code")).isEqualTo(stocks);
        assertThat(jdbc.queryForList("SELECT * FROM daily_price ORDER BY stock_code")).isEqualTo(prices);
    }

    /** 다른 기능의 Mapper가 StockMapper보다 먼저 읽혀도 시작돼야 한다. NOT으로 조각 전체가 괄호로 묶였는지도 본다. */
    @Test
    void 다른_namespace의_Mapper에서도_서비스_대상_조각을_쓸_수_있다(@Autowired DataSource dataSource) throws Exception {
        jdbc.execute("""
                INSERT INTO stock (stock_code, isin_code, name, market, stock_type) VALUES
                    ('000010', 'KR0000000010', '일반',         'KOSPI',  'COMMON'),
                    ('000040', 'KR0000000130', '스팩',         'KOSDAQ', 'SPAC'),
                    ('950010', 'KR0000000090', '보통주인 950', 'KOSDAQ', 'COMMON')
                """);
        var other = new ByteArrayResource("""
                <!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "https://mybatis.org/dtd/mybatis-3-mapper.dtd">
                <mapper namespace="other">
                    <select id="codes" resultType="string">
                        SELECT stock_code FROM stock WHERE NOT
                        <include refid="io.github.softcatch.marketleaders.stock.infra.StockMapper.serviceStock"/>
                        ORDER BY stock_code
                    </select>
                </mapper>
                """.getBytes());
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(other,
                new ClassPathResource("io/github/softcatch/marketleaders/stock/infra/StockMapper.xml"));

        try (var session = factory.getObject().openSession()) {
            assertThat(session.<String>selectList("other.codes")).containsExactly("000040", "950010");
        }
    }
}
