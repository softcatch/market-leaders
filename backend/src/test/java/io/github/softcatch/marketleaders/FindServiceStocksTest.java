package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.application.FindServiceStocks;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 기준일의 종류로 고르는 서비스 대상을 실제 PostgreSQL로 확인한다. 종목은 모두 지어냈고 시세는 넣지 않는다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class FindServiceStocksTest {

    private static final LocalDate MON = LocalDate.of(2026, 1, 5);

    @Autowired
    private FindServiceStocks serviceStocks;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void 해외_기업이_아닌_보통주만_코드_순으로_찾는다() {
        history("950010", MON, "COMMON");
        history("900010", MON, "COMMON");
        history("195010", MON, "COMMON");
        history("190950", MON, "COMMON");
        history("000900", MON, "COMMON");
        history("000015", MON, "PREFERRED");
        history("000040", MON, "SPAC");
        history("000050", MON, "REIT");
        history("000060", MON, "FUND");
        history("000010", MON, "COMMON");

        assertThat(serviceStocks.on(MON)).containsExactly("000010", "000900", "190950", "195010");
    }

    @Test
    void 스팩에서_보통주로_바뀐_종목은_전날에는_없고_그날부터_있다() {
        history("000010", MON, "SPAC");
        history("000010", MON.plusDays(2), "COMMON");

        assertThat(serviceStocks.on(MON.plusDays(1))).isEmpty();
        assertThat(serviceStocks.on(MON.plusDays(2))).containsExactly("000010");
        assertThat(serviceStocks.on(MON.plusDays(30))).containsExactly("000010");
    }

    @Test
    void 첫_행보다_앞_날짜와_UNKNOWN_기간과_이력이_없는_종목은_빠진다() {
        stock("000020", "COMMON"); // 이력이 없다.
        history("000010", MON, "COMMON");
        history("000010", MON.plusDays(1), "UNKNOWN");
        history("000010", MON.plusDays(3), "COMMON");

        assertThat(serviceStocks.on(MON.minusDays(1))).isEmpty();
        assertThat(serviceStocks.on(MON)).containsExactly("000010");
        assertThat(serviceStocks.on(MON.plusDays(1))).isEmpty();
        assertThat(serviceStocks.on(MON.plusDays(2))).isEmpty();
        assertThat(serviceStocks.on(MON.plusDays(3))).containsExactly("000010");
    }

    @Test
    void stock의_최신_종류가_달라도_그날의_종류를_따른다() {
        stock("000010", "SPAC");
        stock("000020", "COMMON");
        history("000010", MON, "COMMON");
        history("000020", MON, "SPAC");

        assertThat(serviceStocks.on(MON)).containsExactly("000010");
    }

    private void stock(String code, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type) VALUES (?, ?, '가짜', 'KOSPI', ?)"
                + " ON CONFLICT DO NOTHING", code, "KR7" + code + "000", type);
    }

    private void history(String code, LocalDate from, String type) {
        stock(code, type);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, from, type,
                type.equals("UNKNOWN") ? null : "가짜 주식회사");
    }
}
