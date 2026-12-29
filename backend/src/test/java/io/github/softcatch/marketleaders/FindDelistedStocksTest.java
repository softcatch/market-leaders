package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.application.FindDelistedStocks;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 공개된 최근 날짜의 종류로 판단하는 상장폐지를 실제 PostgreSQL로 확인한다. 종목은 모두 지어냈다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class FindDelistedStocksTest {

    private static final String RETURNED = "000010";
    private static final String GONE = "000020";
    private static final String NEVER_LISTED = "000030";
    private static final LocalDate MON = LocalDate.of(2026, 1, 5);

    @Autowired
    private FindDelistedStocks delistedStocks;
    @Autowired
    private JdbcTemplate jdbc;

    /** 수요일 이력까지 받아 둔 채 공개된 최근 날짜만 월, 화, 수로 옮긴다. */
    @Test
    void 공개된_최근_날짜의_종류가_UNKNOWN인_종목만_상장폐지다() {
        stock(RETURNED, "COMMON");
        stock(GONE, "UNKNOWN");
        stock(NEVER_LISTED, "UNKNOWN");
        history(RETURNED, MON, "COMMON");
        history(RETURNED, MON.plusDays(1), "UNKNOWN");
        history(RETURNED, MON.plusDays(2), "COMMON");
        history(GONE, MON, "COMMON");
        history(GONE, MON.plusDays(1), "UNKNOWN");

        assertThat(delistedStocks.on(MON)).isEmpty();
        assertThat(delistedStocks.on(MON.plusDays(1))).containsExactlyInAnyOrder(RETURNED, GONE);
        assertThat(delistedStocks.on(MON.plusDays(2))).containsExactly(GONE);
    }

    private void stock(String code, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type) VALUES (?, ?, '가짜', 'KOSPI', ?)",
                code, "KR7" + code + "000", type);
    }

    private void history(String code, LocalDate from, String type) {
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, from, type,
                type.equals("UNKNOWN") ? null : "가짜 주식회사");
    }
}
