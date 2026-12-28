package io.github.softcatch.marketleaders;

import static io.github.softcatch.marketleaders.CollectMarketDataTest.FakeClient.quote;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.CollectMarketDataTest.FakeClient;
import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** 종목 종류와 법인명 이력 수집을 실제 PostgreSQL로 확인한다. 거래일은 월요일부터 금요일까지이고, 종목은 모두 지어냈다. */
@SpringBootTest
@Import({PostgresTestConfiguration.class, CollectMarketDataTest.Fakes.class})
class CollectStockTypeHistoryTest {

    private static final LocalDate MON = LocalDate.of(2026, 1, 5);
    private static final LocalDate TUE = LocalDate.of(2026, 1, 6);
    private static final LocalDate WED = LocalDate.of(2026, 1, 7);
    private static final LocalDate THU = LocalDate.of(2026, 1, 8);
    private static final LocalDate FRI = LocalDate.of(2026, 1, 9);

    private static final String COMPANY = "가짜전자 주식회사";
    private static final String SPAC = "가짜제1호기업인수목적 주식회사";

    /** {@link #일주일치_변경을_둔다}의 결과. */
    private static final List<String> WEEK = List.of(
            "000010 2026-01-05 COMMON 가짜전자 주식회사",
            "000020 2026-01-05 SPAC 가짜제1호기업인수목적 주식회사",
            "000020 2026-01-07 COMMON 가짜합병 주식회사",
            "000030 2026-01-05 COMMON 가짜잠깐 주식회사",
            "000030 2026-01-06 UNKNOWN -",
            "000030 2026-01-07 COMMON 가짜잠깐 주식회사",
            "000040 2026-01-08 COMMON 가짜신규 주식회사");

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private FakeClient api;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 가짜를_처음_상태로_둔다() {
        api.reset();
    }

    @AfterEach
    void 저장한_것을_지운다() {
        jdbc.execute("TRUNCATE market_index_daily, collection_log, stock CASCADE");
    }

    // ---- 행이 생기는 날

    @Test
    void 종류와_법인명이_같으면_이름과_시장이_바뀌고_날짜가_지나도_행이_늘지_않는다() {
        api.listed = date -> List.of(new ListedStock(date, "000010", "KR7000010000", "이름" + date,
                date.isBefore(WED) ? Market.KOSDAQ : Market.KOSPI, COMPANY));

        collect.run(MON, FRI);

        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY);
    }

    @Test
    void 법인명만_바뀌면_그날_행이_생긴다() {
        api.listed = date -> List.of(stock(date, "000010", date.isBefore(WED) ? COMPANY : "가짜새이름 주식회사"));

        collect.run(MON, TUE);
        collect.run(WED, WED); // 매일 배치처럼 다음 실행에서 바뀐 것도 안다.
        collect.run(THU, FRI);

        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY,
                "000010 2026-01-07 COMMON 가짜새이름 주식회사");
    }

    /** 종류는 코드와 법인명으로 정하므로, 구분 기준을 고친 뒤에만 종류 혼자 바뀐다. 전에 펀드로 저장된 것으로 만든다. */
    @Test
    void 종류만_바뀌면_그날_행이_생긴다() {
        api.listed = date -> List.of(stock(date, "000010", COMPANY));
        collect.run(MON, MON);
        jdbc.update("UPDATE stock_type_history SET stock_type = 'FUND'");

        collect.run(TUE, WED);

        assertThat(history()).containsExactly("000010 2026-01-05 FUND " + COMPANY,
                "000010 2026-01-06 COMMON " + COMPANY);
    }

    @Test
    void 목록에서_빠진_날부터_UNKNOWN_한_행이고_다시_나온_날_행이_생긴다() {
        api.listed = date -> date.equals(TUE) || date.equals(WED) || date.equals(FRI)
                ? List.of(stock(date, "000010", COMPANY))
                : List.of(stock(date, "000010", COMPANY), stock(date, "000020", SPAC));

        collect.run(MON, FRI);

        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY,
                "000020 2026-01-05 SPAC " + SPAC,
                "000020 2026-01-06 UNKNOWN -", // 수요일에도 없지만 행은 하나다.
                "000020 2026-01-08 SPAC " + SPAC,
                "000020 2026-01-09 UNKNOWN -");
    }

    @Test
    void 처음부터_목록에_없던_종목과_코넥스_종목은_행이_없고_코넥스에서_옮겨_온_날_행이_생긴다() {
        api.listed = date -> List.of(stock(date, "000010", COMPANY),
                new ListedStock(date, "000020", "KR7000020000", "가짜이전",
                        date.isBefore(WED) ? Market.KONEX : Market.KOSDAQ, "가짜이전 주식회사"),
                new ListedStock(date, "000030", "KR7000030000", "가짜코넥스", Market.KONEX, "가짜코넥스 주식회사"));
        api.stockQuotes = date -> List.of(quote(date, "000010", "가짜전자", Market.KOSPI),
                quote(date, "000040", "목록에없음", Market.KOSPI));

        collect.run(MON, FRI);

        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY,
                "000020 2026-01-07 COMMON 가짜이전 주식회사");
    }

    /** 합병을 정하는 기능은 이 이슈에 없다. 저장된 이력만으로 PR의 SQL과 같은 기준을 쓸 수 있는지 본다. */
    @Test
    void 직전에_알려진_종류가_스팩일_때만_합병이고_하루_빠졌던_일반_회사는_합병이_아니다() {
        api.listed = date -> {
            List<ListedStock> stocks = new ArrayList<>();
            stocks.add(stock(date, "000010", date.isBefore(WED) ? SPAC : "가짜합병가 주식회사")); // 바로 합병
            stocks.add(stock(date, "000040", date.isBefore(WED) ? SPAC : "가짜제2호기업인수목적 주식회사")); // 스팩의 이름 변경
            if (!date.equals(TUE)) {
                stocks.add(stock(date, "000020", COMPANY)); // 하루 빠졌던 일반 회사
                stocks.add(stock(date, "000030", date.equals(MON) ? SPAC : "가짜합병나 주식회사")); // 빠졌다가 합병
            }
            return stocks;
        };

        collect.run(MON, FRI);

        assertThat(jdbc.queryForList("""
                SELECT stock_code || ' ' || valid_from
                FROM (SELECT stock_code, valid_from, stock_type,
                             lag(stock_type) OVER (PARTITION BY stock_code ORDER BY valid_from) AS previous
                      FROM stock_type_history WHERE stock_type <> 'UNKNOWN') known
                WHERE previous = 'SPAC' AND stock_type <> 'SPAC'
                ORDER BY 1""", String.class)).containsExactly("000010 2026-01-07", "000030 2026-01-07");
        assertThat(typeOn("000010", TUE)).isEqualTo("SPAC"); // 합병 전날
        assertThat(typeOn("000010", WED)).isEqualTo("COMMON"); // 합병한 날
        assertThat(typeOn("000020", TUE)).isEqualTo("UNKNOWN");
    }

    // ---- 받는 날짜와 이어받기

    @Test
    void 월말_목록으로_완료한_날짜도_다시_받고_옛_기록은_그대로_둔다() {
        jdbc.update("INSERT INTO collection_log VALUES ('LISTED_STOCK', ?, 7, 6, now()), ('LISTED_STOCK', ?, 7, 6, now())",
                TUE, FRI);

        collect.run(MON, FRI);

        assertThat(api.listedCalls).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(jdbc.queryForList("SELECT concat_ws(' ', base_date, received_count, saved_count) FROM collection_log"
                + " WHERE dataset = 'LISTED_STOCK' ORDER BY 1", String.class))
                .containsExactly("2026-01-06 7 6", "2026-01-09 7 6");
    }

    @Test
    void 과거가_비어_있으면_최근_하루만_지정해도_저장된_가장_오래된_거래일부터_받고_시세는_그날만_받는다() {
        일주일치_변경을_둔다();
        for (LocalDate date : List.of(MON, TUE, WED, THU)) { // 지수만 있고 이력은 받은 적이 없다.
            jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?, 100.5), ('KOSDAQ', ?, 100.5)", date, date);
        }

        collect.run(FRI, FRI);

        assertThat(api.listedCalls).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(api.stockQuoteCalls).containsExactly(FRI);
        assertThat(history()).isEqualTo(WEEK);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 한_날짜가_실패하면_이력은_멈추고_시세는_끝까지_받으며_다시_실행하면_그_날짜부터_이어진다(boolean empty) {
        일주일치_변경을_둔다();
        var normal = api.listed;
        api.listed = date -> {
            if (!date.equals(WED)) {
                return normal.apply(date);
            }
            if (empty) {
                return List.of();
            }
            throw new IncompleteDataException("가짜 건수 다름");
        };

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("2026-01-07");

        assertThat(api.listedCalls).containsExactly(MON, TUE, WED);
        assertThat(completed()).containsExactly(MON, TUE);
        assertThat(history()).isEqualTo(WEEK.stream().filter(row -> row.compareTo(row.substring(0, 7) + WED) < 0).toList());
        assertThat(api.stockQuoteCalls).containsExactly(MON, TUE, WED, THU, FRI);

        api.listedCalls.clear();
        api.listed = normal;
        collect.run(FRI, FRI); // 다른 기간이어도 이어진다.
        assertThat(api.listedCalls).containsExactly(WED, THU, FRI);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(history()).isEqualTo(WEEK);
    }

    /** 그대로 저장하면 모든 종목이 UNKNOWN이 된다. */
    @Test
    void 코넥스만_있는_목록은_저장하지_않고_그_날짜를_실패로_알린다() {
        일주일치_변경을_둔다();
        var normal = api.listed;
        api.listed = date -> date.equals(WED)
                ? List.of(new ListedStock(date, "000050", "KR7000050000", "가짜코넥스", Market.KONEX, "가짜코넥스 주식회사"))
                : normal.apply(date);
        collect.run(MON, TUE);
        List<String> before = history();

        assertThatThrownBy(() -> collect.run(WED, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("STOCK_TYPE_HISTORY 2026-01-07");

        assertThat(completed()).containsExactly(MON, TUE);
        assertThat(history()).isEqualTo(before);
    }

    @Test
    void 최대_요청_수에_닿아_두_번_멈춰도_다시_실행하면_이어져_멈추지_않은_것과_같다() {
        일주일치_변경을_둔다();
        AtomicInteger requests = new AtomicInteger();
        api.duringCall = () -> { // 지수 2번, 목록 2번까지 된다. 클라이언트가 상한에서 던지는 예외다.
            if (requests.incrementAndGet() > 4) {
                throw new MarketDataUnavailableException("가짜 요청 상한");
            }
        };

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(MarketDataUnavailableException.class);
        assertThat(completed()).containsExactly(MON, TUE);
        assertThat(api.stockQuoteCalls).isEmpty();

        requests.set(0);
        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(MarketDataUnavailableException.class);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU);

        api.duringCall = () -> { };
        api.listedCalls.clear();
        collect.run(MON, FRI);
        assertThat(api.listedCalls).containsExactly(FRI);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(history()).isEqualTo(WEEK);
    }

    @Test
    void 끝난_뒤_다시_실행하면_부르지_않고_행_수와_값이_같다() {
        일주일치_변경을_둔다();
        collect.run(MON, FRI);
        assertThat(history()).isEqualTo(WEEK);
        api.listedCalls.clear();

        collect.run(MON, FRI);

        assertThat(api.listedCalls).isEmpty();
        assertThat(history()).isEqualTo(WEEK);
    }

    @Test
    void 마지막_날의_완료_기록만_지우고_다시_받아도_행이_늘지_않는다() {
        일주일치_변경을_둔다();
        collect.run(MON, THU); // 목요일에 생긴 행이 있다.
        api.listedCalls.clear();
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date = ?", THU);

        collect.run(THU, THU);

        assertThat(api.listedCalls).containsExactly(THU);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU);
        assertThat(history()).isEqualTo(WEEK);
    }

    @Test
    void 마지막_날의_완료_기록만_지우고_고쳐진_목록을_받으면_그날의_행도_새_목록에_맞는다() {
        api.listed = date -> date.isBefore(FRI)
                ? List.of(stock(date, "000010", COMPANY), stock(date, "000020", COMPANY))
                : List.of(stock(date, "000010", "가짜오류 주식회사"), stock(date, "000020", "가짜오류 주식회사"));
        collect.run(MON, FRI);
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date = ?", FRI);
        api.listed = date -> List.of(stock(date, "000010", "가짜새이름 주식회사"), stock(date, "000020", COMPANY));

        collect.run(FRI, FRI);

        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY,
                "000010 2026-01-09 COMMON 가짜새이름 주식회사", "000020 2026-01-05 COMMON " + COMPANY);
    }

    // ---- 뒤에 완료된 날이 있을 때

    /** 뒤 날짜에 행이 없어도 완료했다면 앞 날짜만 다시 받을 수 없다. 그날만 달랐다면 다음 날 되돌아온 행이 빠진다. */
    @Test
    void 뒤에_완료된_날이_있으면_이력_행이_없어도_저장하지_않고_알린다() {
        api.listed = date -> List.of(stock(date, "000010", COMPANY));
        collect.run(MON, FRI);
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date = ?", WED);
        api.listedCalls.clear();
        api.listed = date -> List.of(stock(date, "000010", "가짜새이름 주식회사"));

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("STOCK_TYPE_HISTORY 2026-01-07");

        assertThat(api.listedCalls).isEmpty();
        assertThat(history()).containsExactly("000010 2026-01-05 COMMON " + COMPANY);
    }

    @Test
    void 앞_기간의_지수를_나중에_받으면_이력을_저장하지_않고_다시_받을_첫날을_알리며_실패한다() {
        일주일치_변경을_둔다();
        collect.run(FRI, FRI);
        List<String> before = history();
        assertThat(before).hasSize(4);

        assertThatThrownBy(() -> collect.run(MON, TUE)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("2026-01-05");

        assertThat(history()).isEqualTo(before);
        assertThat(completed()).containsExactly(FRI);
    }

    @Test
    void 완료_기록이_중간에_비면_저장하지_않고_알리며_그날부터_지우면_다시_받아_같아진다() {
        일주일치_변경을_둔다();
        collect.run(MON, FRI);
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date = ?", WED);

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("2026-01-07");
        assertThat(history()).isEqualTo(WEEK); // 자동으로 지우지 않는다.
        assertThat(completed()).containsExactly(MON, TUE, THU, FRI);

        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= ?", WED);
        jdbc.update("DELETE FROM stock_type_history WHERE valid_from >= ?", WED);
        api.listedCalls.clear();
        collect.run(MON, FRI);
        assertThat(api.listedCalls).containsExactly(WED, THU, FRI);
        assertThat(history()).isEqualTo(WEEK);
    }

    @Test
    void 완료_기록_없이_뒤_날짜의_이력_행만_남아도_이력을_받지_않고_알리며_시세는_저장한다() {
        일주일치_변경을_둔다();
        jdbc.update("INSERT INTO stock VALUES ('000010', 'KR7000010000', '가짜종목', 'KOSDAQ', 'COMMON', ?)", THU);
        jdbc.update("INSERT INTO stock_type_history VALUES ('000010', ?, 'COMMON', ?)", THU, COMPANY);

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContaining("STOCK_TYPE_HISTORY 2026-01-05");

        assertThat(api.listedCalls).isEmpty();
        assertThat(completed()).isEmpty();
        assertThat(history()).containsExactly("000010 2026-01-08 COMMON " + COMPANY);
        assertThat(jdbc.queryForList("SELECT trade_date FROM daily_price ORDER BY 1", LocalDate.class))
                .containsExactly(MON, TUE, WED, THU, FRI);
    }

    /** 지우는 SQL은 README의 "종목 종류 이력 다시 받기"와 같다. */
    @Test
    void README의_SQL로_지우고_다시_받으면_잘못_저장된_이력이_바로잡힌다() {
        일주일치_변경을_둔다();
        var normal = api.listed;
        api.listed = date -> date.equals(WED) ? List.of(stock(date, "000010", "가짜오류 주식회사")) : normal.apply(date);
        collect.run(MON, FRI);
        assertThat(history()).isNotEqualTo(WEEK);
        api.listed = normal;
        api.listedCalls.clear();

        jdbc.execute("DELETE FROM stock_type_history WHERE valid_from >= '2026-01-07'; DELETE FROM collection_log"
                + " WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= '2026-01-07'");
        collect.run(WED, WED); // README처럼 두 날짜에 같은 날을 넣는다.

        assertThat(api.listedCalls).containsExactly(WED, THU, FRI);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(history()).isEqualTo(WEEK);
    }

    /** 그대로인 회사, 수요일에 합병한 스팩, 화요일 하루 빠진 회사, 목요일에 상장한 회사. 결과는 {@link #WEEK}다. */
    private void 일주일치_변경을_둔다() {
        api.listed = date -> {
            List<ListedStock> stocks = new ArrayList<>();
            stocks.add(stock(date, "000010", COMPANY));
            stocks.add(stock(date, "000020", date.isBefore(WED) ? SPAC : "가짜합병 주식회사"));
            if (!date.equals(TUE)) {
                stocks.add(stock(date, "000030", "가짜잠깐 주식회사"));
            }
            if (!date.isBefore(THU)) {
                stocks.add(stock(date, "000040", "가짜신규 주식회사"));
            }
            return stocks;
        };
    }

    private static ListedStock stock(LocalDate date, String code, String corporation) {
        return new ListedStock(date, code, "KR7" + code + "000", "가짜종목", Market.KOSDAQ, corporation);
    }

    private List<String> history() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, valid_from, stock_type,"
                + " coalesce(corporation_name, '-')) FROM stock_type_history ORDER BY stock_code, valid_from", String.class);
    }

    private String typeOn(String code, LocalDate date) {
        return jdbc.queryForObject("SELECT stock_type FROM stock_type_history WHERE stock_code = ? AND valid_from <= ?"
                + " ORDER BY valid_from DESC LIMIT 1", String.class, code, date);
    }

    private List<LocalDate> completed() {
        return jdbc.queryForList("SELECT base_date FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' ORDER BY 1",
                LocalDate.class);
    }
}
