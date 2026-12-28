package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import io.github.softcatch.marketleaders.price.application.FindAdjustedPrices;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.price.domain.AdjustedPrice;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기준가 변경의 저장과 수정주가를 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다.
 * 행이 다시 쓰였는지 보려고 트랜잭션을 실제로 커밋한다.
 */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class PriceAdjustmentTest {

    private static final String A = "000010";
    private static final String B = "000020";
    private static final String C = "000030";
    private static final String D = "000040";
    private static final String E = "000050";

    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private FindAdjustedPrices adjustedPrices;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void 비운다() {
        jdbc.execute("TRUNCATE price_adjustment, stock CASCADE");
    }

    @Test
    void 테이블의_열과_기본_키가_정한_것과_같다() {
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns"
                + " WHERE table_schema = current_schema() AND table_name = 'price_adjustment'", String.class))
                .containsExactlyInAnyOrder("stock_code", "trade_date", "base_price", "prev_close");
        assertThat(jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                + " WHERE contype = 'p' AND conrelid = to_regclass('price_adjustment')", String.class))
                .containsExactly("PRIMARY KEY (stock_code, trade_date)");
    }

    // ---- 사건 찾기와 계수

    @Test
    void 재개일에_기준가가_바뀌면_거래정지일을_포함한_앞선_날에만_적용한다() {
        save(A, 1, "980", "1100", "900", "1000", "50", 100); // 첫 거래일의 전일대비는 사건이 아니다.
        save(A, 2, null, null, null, "1000", "0", 0);
        save(A, 3, null, null, null, "1000", "0", 0);
        save(A, 4, "200", "220", "190", "210", "10", 3000); // 기준가 200, 직전 종가 1000
        save(A, 5, "210", "230", "205", "220", "10.0", 2000); // 기준가 210.0, 직전 종가 210. 사건이 아니다.

        refresh();

        assertThat(events()).containsExactly("000010 2026-01-04 200 1000");
        assertThat(find(A, 1, 5, 5)).containsExactly(
                "2026-01-01 196 220 180 200 500",
                "2026-01-02 null null null 200 0",
                "2026-01-03 null null null 200 0",
                "2026-01-04 200 220 190 210 3000",
                "2026-01-05 210 230 205 220 2000");
    }

    @Test
    void 사건이_여러_번이면_뒤의_계수를_모두_곱하고_마지막에_한_번만_반올림한다() {
        saveThreeEvents(A);
        save(B, 1, "100", "0", 100);
        save(B, 2, "300", "0", 10); // 주식을 합쳐 기준가가 3배가 됐다.

        refresh();

        assertThat(events()).containsExactly("000010 2026-01-02 1000 3000", "000010 2026-01-03 700 1100",
                "000010 2026-01-04 200 700", "000020 2026-01-02 300 100");
        assertThat(find(A, 1, 4, 4)).containsExactly(
                "2026-01-01 181.818182 181.818182 181.818182 181.818182 1650", // × 2/33
                "2026-01-02 200 200 200 200 550", // × 2/11
                "2026-01-03 200.285714 200.571429 199.714286 200 350", // × 2/7
                "2026-01-04 200 200 200 200 100");
        assertThat(find(B, 1, 1, 2)).containsExactly("2026-01-01 300 300 300 300 33.333333");
    }

    @Test
    void 수정주가의_등락률이_원본_전일대비의_등락률과_같다() {
        saveThreeEvents(A);
        save(A, 5, "207", "7", 100);
        refresh();

        List<AdjustedPrice> prices = adjustedPrices.find(List.of(A), day(1), day(5), day(5)).get(A);

        assertThat(prices).hasSize(5);
        // 전일대비 / 기준가: 100/1000, 0/700, 0/200, 7/200
        List<String> official = List.of("0.1", "0", "0", "0.035");
        for (int i = 1; i < prices.size(); i++) {
            BigDecimal rate = prices.get(i).closePrice()
                    .divide(prices.get(i - 1).closePrice(), MathContext.DECIMAL64).subtract(BigDecimal.ONE);
            assertThat(rate).as("%s", prices.get(i).tradeDate())
                    .isCloseTo(new BigDecimal(official.get(i - 1)), within(new BigDecimal("0.000001"))); // 0.0001%p
        }
    }

    @Test
    void 직전_종가는_같은_종목의_바로_앞_시세_행에서_찾는다() {
        save(A, 1, "500", "0", 10);
        save(A, 4, "260", "10", 10); // 2일과 3일 시세가 빠졌다. 기준가 250
        save(B, 1, "900", "0", 10);
        save(B, 2, "250", "-650", 10);
        save(B, 3, "250", "0", 10);
        save(C, 3, "700", "70", 10); // 하루만 거래했다.

        refresh();

        assertThat(events()).containsExactly("000010 2026-01-04 250 500");
        var found = adjustedPrices.find(List.of(A, B, C), day(1), day(4), day(4));
        assertThat(found).containsOnlyKeys(A, B, C);
        assertThat(text(found.get(A))).containsExactly("2026-01-01 250 250 250 250 20", "2026-01-04 260 260 260 260 10");
        assertThat(text(found.get(B))).containsExactly("2026-01-01 900 900 900 900 10",
                "2026-01-02 250 250 250 250 10", "2026-01-03 250 250 250 250 10");
        assertThat(text(found.get(C))).containsExactly("2026-01-03 700 700 700 700 10");
    }

    // ---- 기준 날짜와 조회 구간

    @Test
    void 기준_날짜_당일의_사건까지만_반영하고_뒤의_사건과_시세는_결과를_바꾸지_않는다() {
        save(A, 4, "250", "0", 10); // 기준가 250, 직전 종가 500. 저장 순서는 날짜순이 아니다.
        save(A, 3, "500", "0", 10);
        save(A, 1, "1000", "0", 10);
        save(A, 2, "500", "0", 10); // 기준가 500, 직전 종가 1000
        refresh();
        List<String> beforeEvent = List.of("2026-01-02 500 500 500 500 10", "2026-01-03 500 500 500 500 10");
        List<String> onEventDay = List.of("2026-01-02 250 250 250 250 20", "2026-01-03 250 250 250 250 20");
        assertThat(find(A, 2, 3, 3)).isEqualTo(beforeEvent);
        assertThat(find(A, 2, 3, 4)).isEqualTo(onEventDay); // 조회 구간 뒤의 사건도 기준 날짜까지면 반영한다.

        save(A, 5, "50", "0", 10);
        save(A, 6, "70", "20", 10);
        refresh();

        assertThat(events()).contains("000010 2026-01-05 50 250");
        assertThat(find(A, 2, 3, 3)).isEqualTo(beforeEvent);
        assertThat(find(A, 2, 3, 4)).isEqualTo(onEventDay);
        assertThat(find(A, 2, 3, 6)).containsExactly("2026-01-02 50 50 50 50 100", "2026-01-03 50 50 50 50 100");
    }

    @Test
    void 구간에_시세가_없는_종목은_결과에_없고_기준_날짜가_종료일보다_앞이면_거절한다() {
        save(A, 1, "1000", "0", 10);
        save(B, 5, "1000", "0", 10);
        save(D, 1, "1000", "0", 10); // 구간에 시세가 있지만 요청하지 않아 결과에 없어야 한다.

        assertThat(adjustedPrices.find(List.of(A, B, C), day(1), day(4), day(4))).containsOnlyKeys(A);
        assertThat(adjustedPrices.find(List.of(), day(1), day(4), day(4))).isEmpty();
        assertThatThrownBy(() -> adjustedPrices.find(List.of(A), day(1), day(4), day(3)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- 다시 실행

    @Test
    void 다시_실행하면_달라진_사건만_추가_수정_삭제하고_원본은_그대로다() {
        for (String code : List.of(A, B, C, D, E)) {
            save(code, 1, "1000", "0", 10);
            save(code, 2, "500", code.equals(D) ? "-500" : "0", 10); // D만 사건이 아니다.
        }
        List<String> originals = versions("daily_price");
        refresh();
        List<String> first = versions("price_adjustment");
        List<String> firstPrices = find(A, 1, 2, 2);
        assertThat(events()).containsExactly("000010 2026-01-02 500 1000", "000020 2026-01-02 500 1000",
                "000030 2026-01-02 500 1000", "000050 2026-01-02 500 1000");

        refresh();

        assertThat(versions("price_adjustment")).isEqualTo(first); // 같은 값으로 다시 쓰지도 않는다.
        assertThat(find(A, 1, 2, 2)).isEqualTo(firstPrices);
        assertThat(versions("daily_price")).isEqualTo(originals);

        change(B, 2, "price_change = 100"); // 기준가 400
        change(C, 2, "price_change = -500"); // 기준가 1000. 사건이 없어진다.
        change(D, 2, "price_change = 0"); // 기준가 500. 사건이 생긴다.
        change(E, 1, "close_price = 800"); // 직전 종가가 바뀐다.
        originals = versions("daily_price");
        refresh();

        assertThat(events()).containsExactly("000010 2026-01-02 500 1000", "000020 2026-01-02 400 1000",
                "000040 2026-01-02 500 1000", "000050 2026-01-02 500 800");
        assertThat(versions("price_adjustment")).contains(first.getFirst()); // A의 행
        assertThat(versions("daily_price")).isEqualTo(originals);
    }

    // ---- 도구

    /** 계수는 차례로 1000/3000, 700/1100, 200/700이다. */
    private void saveThreeEvents(String code) {
        save(code, 1, "3000", "0", 100);
        save(code, 2, "1100", "100", 100);
        save(code, 3, "701", "702", "699", "700", "0", 100);
        save(code, 4, "200", "0", 100);
    }

    /** 시가, 고가, 저가가 종가와 같은 날. */
    private void save(String code, int day, String close, String change, long volume) {
        save(code, day, close, close, close, close, change, volume);
    }

    private void save(String code, int day, String open, String high, String low, String close, String change,
            long volume) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSPI', 'COMMON') ON CONFLICT DO NOTHING", code);
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                VALUES (?, ?, 'KOSPI', ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?, 1, 1, 1)
                """, code, day(day), open, high, low, close, change, volume);
    }

    private void change(String code, int day, String assignment) {
        assertThat(jdbc.update("UPDATE daily_price SET " + assignment + " WHERE stock_code = ? AND trade_date = ?",
                code, day(day))).isOne();
    }

    private void refresh() {
        transaction.executeWithoutResult(status -> adjustments.refresh());
    }

    private List<String> events() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, trade_date, trim_scale(base_price),"
                + " trim_scale(prev_close)) FROM price_adjustment ORDER BY stock_code, trade_date", String.class);
    }

    /** 행을 다시 쓰면 값이 같아도 xmin과 ctid가 바뀐다. */
    private List<String> versions(String table) {
        return jdbc.queryForList("SELECT concat_ws(' ', xmin, ctid, t) FROM " + table
                + " t ORDER BY stock_code, trade_date", String.class);
    }

    private List<String> find(String code, int from, int to, int asOf) {
        return text(adjustedPrices.find(List.of(code), day(from), day(to), day(asOf)).get(code));
    }

    private static LocalDate day(int day) {
        return LocalDate.of(2026, 1, day);
    }

    /** 날짜 시가 고가 저가 종가 거래량 */
    private static List<String> text(List<AdjustedPrice> prices) {
        return prices.stream().map(p -> p.tradeDate() + " "
                + Stream.of(p.openPrice(), p.highPrice(), p.lowPrice(), p.closePrice(), p.volume())
                        .map(value -> value == null ? "null" : value.stripTrailingZeros().toPlainString())
                        .collect(Collectors.joining(" "))).toList();
    }
}
