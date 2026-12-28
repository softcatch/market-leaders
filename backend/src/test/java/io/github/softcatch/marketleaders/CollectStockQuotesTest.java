package io.github.softcatch.marketleaders;

import static io.github.softcatch.marketleaders.CollectMarketDataTest.FakeClient.quote;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.CollectMarketDataTest.FakeClient;
import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.domain.CollectionLockLostException;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 일별 시세 수집을 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@Import({PostgresTestConfiguration.class, CollectMarketDataTest.Fakes.class})
class CollectStockQuotesTest {

    private static final LocalDate DEC_29 = LocalDate.of(2025, 12, 29);
    private static final LocalDate DEC_30 = LocalDate.of(2025, 12, 30);
    private static final LocalDate MON = LocalDate.of(2026, 1, 5);
    private static final LocalDate TUE = LocalDate.of(2026, 1, 6);
    private static final LocalDate WED = LocalDate.of(2026, 1, 7);
    private static final LocalDate THU = LocalDate.of(2026, 1, 8);
    private static final LocalDate FRI = LocalDate.of(2026, 1, 9);

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private FakeClient api;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 가짜를_처음_상태로_둔다() {
        api.reset(); // 거래일은 월요일부터 금요일까지다.
    }

    @AfterEach
    void 저장한_것을_지운다() {
        jdbc.execute("TRUNCATE market_index_daily, collection_log, stock CASCADE");
    }

    // ---- 저장

    @Test
    void 종목_목록을_모두_받은_뒤_거래일마다_오름차순으로_시세를_받는다() {
        api.tradingDays("100.5", DEC_29, DEC_30, MON, TUE);
        List<String> order = new ArrayList<>();
        var listed = api.listed;
        var stockQuotes = api.stockQuotes;
        api.listed = date -> {
            order.add("목록 " + date);
            return listed.apply(date);
        };
        api.stockQuotes = date -> {
            order.add("시세 " + date);
            return stockQuotes.apply(date);
        };

        collect.run(DEC_29, TUE);

        assertThat(order).containsExactly("목록 2025-12-29", "목록 2025-12-30", "목록 2026-01-05", "목록 2026-01-06",
                "시세 2025-12-29", "시세 2025-12-30", "시세 2026-01-05", "시세 2026-01-06");
    }

    @Test
    void 종류와_관계없이_응답_값_그대로_저장하고_코넥스는_뺀다() {
        api.listed = date -> List.of(
                listed(date, "000010", "보통주", Market.KOSPI, "가짜전자 주식회사"),
                listed(date, "000015", "우선주", Market.KOSPI, "가짜전자 주식회사"),
                listed(date, "000020", "스팩", Market.KOSDAQ, "가짜제1호기업인수목적 주식회사"),
                listed(date, "000030", "리츠", Market.KOSPI, "가짜위탁관리부동산투자회사"),
                listed(date, "000040", "펀드", Market.KOSPI, "가짜1호선박투자회사"));
        api.stockQuotes = date -> List.of(
                quote(date, "000010", "보통주", Market.KOSPI),
                quote(date, "000015", "우선주", Market.KOSPI),
                quote(date, "000020", "스팩", Market.KOSDAQ),
                quote(date, "000030", "리츠", Market.KOSPI),
                quote(date, "000040", "펀드", Market.KOSPI),
                quote(date, "000050", "목록에없음", Market.KOSDAQ),
                quote(date, "000060", "코넥스", Market.KONEX));

        collect.run(MON, MON);

        String values = " 1010 1090 970 1050 -15 123456 9000000001 3000000002 3150000000003";
        assertThat(jdbc.queryForList("SELECT concat_ws(' ', stock_code, trade_date, market, open_price, high_price,"
                + " low_price, close_price, price_change, volume, trading_value, listed_shares, market_cap)"
                + " FROM daily_price ORDER BY stock_code", String.class)).containsExactly(
                        "000010 2026-01-05 KOSPI" + values, "000015 2026-01-05 KOSPI" + values,
                        "000020 2026-01-05 KOSDAQ" + values, "000030 2026-01-05 KOSPI" + values,
                        "000040 2026-01-05 KOSPI" + values, "000050 2026-01-05 KOSDAQ" + values);
        assertThat(stocks()).hasSize(6).noneMatch(row -> row.startsWith("000060"));
        assertThat(jdbc.queryForList("SELECT concat_ws(' ', base_date, received_count, saved_count,"
                + " completed_at = timestamptz '2026-01-09 15:30:00Z') FROM collection_log"
                + " WHERE dataset = 'STOCK_QUOTE'", String.class)).containsExactly("2026-01-05 7 6 t");
    }

    @Test
    void 시가_고가_저가는_거래량과_상관없이_0인_것만_비운다() {
        api.stockQuotes = date -> List.of(
                prices(date, "000010", 0, 0, 0, 0), // 거래정지일
                prices(date, "000020", 0, 0, 0, 500),
                prices(date, "000030", 0, 1090, 970, 500),
                prices(date, "000040", 1010, 0, 970, 500),
                prices(date, "000050", 1010, 1090, 0, 500),
                prices(date, "000060", 1010, 1090, 970, 0));

        collect.run(MON, MON);

        assertThat(jdbc.queryForList("SELECT concat_ws(' ', stock_code, coalesce(open_price::text, '-'),"
                + " coalesce(high_price::text, '-'), coalesce(low_price::text, '-'), close_price, volume)"
                + " FROM daily_price ORDER BY stock_code", String.class)).containsExactly(
                        "000010 - - - 1050 0", "000020 - - - 1050 500", "000030 - 1090 970 1050 500",
                        "000040 1010 - 970 1050 500", "000050 1010 1090 - 1050 500", "000060 1010 1090 970 1050 0");
    }

    @Test
    void 하루치_2900종목을_묶어_저장한다() {
        api.stockQuotes = date -> IntStream.rangeClosed(1, 2900)
                .mapToObj(i -> prices(date, "%05d0".formatted(i), 1010, 1090, 970, i)).toList();
        // INSERT 문이 실행될 때마다 센다. 행마다 한 번씩 보내면 2,900번이 된다.
        jdbc.execute("CREATE SEQUENCE fake_statements");
        jdbc.execute("CREATE FUNCTION fake_count() RETURNS trigger LANGUAGE plpgsql AS"
                + " 'BEGIN PERFORM nextval(''fake_statements''); RETURN NULL; END'");
        try {
            for (String table : List.of("stock", "daily_price")) {
                jdbc.execute("CREATE TRIGGER fake_count AFTER INSERT ON " + table + " EXECUTE FUNCTION fake_count()");
            }
            collect.run(MON, MON);

            assertThat(jdbc.queryForObject("SELECT last_value FROM fake_statements", int.class)).isLessThan(30);
        } finally {
            jdbc.execute("DROP FUNCTION fake_count() CASCADE");
            jdbc.execute("DROP SEQUENCE fake_statements");
        }

        assertThat(jdbc.queryForList("SELECT stock_code || ' ' || volume FROM daily_price ORDER BY stock_code",
                String.class)).isEqualTo(IntStream.rangeClosed(1, 2900).mapToObj("%1$05d0 %1$d"::formatted).toList());
    }

    @Test
    void 완료_기록을_지운_날짜만_다시_받아_행은_늘지_않고_새_값이_된다() {
        collect.run(MON, WED);
        assertThat(volumes()).containsExactly("2026-01-05 123456", "2026-01-06 123456", "2026-01-07 123456");

        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = '2026-01-06'");
        api.stockQuoteCalls.clear();
        api.stockQuotes = date -> List.of(new StockQuote(date, "000010", "KR7000010000", "가짜종목", Market.KOSDAQ,
                new BigDecimal("2010"), new BigDecimal("2090"), new BigDecimal("0"), new BigDecimal("2050"),
                new BigDecimal("25"), 21, 22, 23, 24));
        collect.run(MON, WED);

        assertThat(api.stockQuoteCalls).containsExactly(TUE);
        assertThat(volumes()).containsExactly("2026-01-05 123456", "2026-01-06 21", "2026-01-07 123456");
        assertThat(jdbc.queryForObject("SELECT concat_ws(' ', market, open_price, high_price, coalesce(low_price::text,"
                + " '-'), close_price, price_change, volume, trading_value, listed_shares, market_cap)"
                + " FROM daily_price WHERE trade_date = '2026-01-06'", String.class))
                .isEqualTo("KOSDAQ 2010 2090 - 2050 25 21 22 23 24");
        assertThat(completed()).containsExactly(MON, TUE, WED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"000010", "900010"}) // 목록에 있는 종목과 없는 종목
    void 한_응답에_같은_종목이_두_번_오면_그_날짜를_저장하지_않고_멈춘다(String code) {
        api.listed = date -> List.of(listed(date, "000010", "가짜종목", Market.KOSPI, "가짜전자 주식회사"));
        api.stockQuotes = date -> List.of(quote(date, code, "가짜종목", Market.KOSPI),
                quote(date, code, "가짜종목", Market.KOSPI));

        assertThatThrownBy(() -> collect.run(MON, TUE)).hasStackTraceContaining("a second time");

        assertThat(api.stockQuoteCalls).containsExactly(MON);
        assertThat(pricedDates()).isEmpty();
        assertThat(completed()).isEmpty();
        assertThat(stocks()).hasSize(1);
    }

    // ---- 이어받기와 실패

    @ParameterizedTest
    @ValueSource(classes = {MarketDataUnavailableException.class, CollectionLockLostException.class})
    void 한도_초과나_잠금_상실이면_바로_멈추고_다시_실행하면_남은_날짜만_받는다(Class<? extends Exception> failure) {
        var normal = api.stockQuotes;
        api.stockQuotes = date -> {
            if (date.equals(WED)) {
                if (failure == MarketDataUnavailableException.class) { // 클라이언트가 응답 코드 22를 바꿔 던지는 예외
                    throw new MarketDataUnavailableException("가짜 한도 초과");
                }
                jdbc.queryForList("SELECT pg_terminate_backend(pid, 5000) FROM pg_locks WHERE locktype = 'advisory'");
            }
            return normal.apply(date);
        };

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(failure);
        assertThat(api.stockQuoteCalls).containsExactly(MON, TUE, WED);
        assertThat(completed()).containsExactly(MON, TUE);
        assertThat(pricedDates()).containsExactly(MON, TUE);

        api.stockQuoteCalls.clear();
        api.stockQuotes = normal;
        collect.run(MON, FRI);
        assertThat(api.stockQuoteCalls).containsExactly(WED, THU, FRI);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(pricedDates()).containsExactly(MON, TUE, WED, THU, FRI);
    }

    @Test
    void 건수가_다르거나_0건인_날짜는_완료하지_않고_끝에_모두_알리며_다음에_그_날짜만_받는다() {
        var normal = api.stockQuotes;
        api.stockQuotes = date -> {
            if (date.equals(TUE)) {
                throw new IncompleteDataException("가짜 건수 다름");
            }
            return date.equals(WED) ? List.of() : normal.apply(date);
        };

        assertThatThrownBy(() -> collect.run(MON, FRI)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContainingAll("2026-01-06", "2026-01-07");
        assertThat(api.stockQuoteCalls).containsExactly(MON, TUE, WED, THU, FRI);
        assertThat(completed()).containsExactly(MON, THU, FRI);
        assertThat(pricedDates()).containsExactly(MON, THU, FRI);

        api.stockQuoteCalls.clear();
        api.stockQuotes = normal;
        collect.run(MON, FRI);
        assertThat(api.stockQuoteCalls).containsExactly(TUE, WED);
        assertThat(completed()).containsExactly(MON, TUE, WED, THU, FRI);
    }

    @ParameterizedTest
    @ValueSource(strings = {"daily_price ADD CONSTRAINT fake_failure CHECK (trade_date <> '2026-01-07')",
            "collection_log ADD CONSTRAINT fake_failure CHECK (dataset <> 'STOCK_QUOTE' OR base_date <> '2026-01-07')"})
    void 저장_중_실패하면_그_날짜의_것은_모두_되돌리고_날짜를_남긴_뒤_바로_멈춘다(String constraint, CapturedOutput output) {
        // 날마다 목록에 없던 종목이 하나씩 나온다. 수요일은 900070이다.
        api.stockQuotes = date -> List.of(quote(date, "000010", "가짜종목", Market.KOSPI),
                quote(date, "9000%d0".formatted(date.getDayOfMonth()), "새종목", Market.KOSPI));
        jdbc.execute("ALTER TABLE " + constraint);
        try {
            assertThatThrownBy(() -> collect.run(MON, FRI))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("fake_failure");
        } finally {
            jdbc.execute("ALTER TABLE " + constraint.split(" ")[0] + " DROP CONSTRAINT fake_failure");
        }

        assertThat(api.stockQuoteCalls).containsExactly(MON, TUE, WED);
        assertThat(completed()).containsExactly(MON, TUE);
        assertThat(pricedDates()).containsExactly(MON, TUE);
        assertThat(stocks()).extracting(row -> row.substring(0, 6)).containsExactly("000010", "900050", "900060");
        // DB 오류 문구에는 시세 행이 들어 있어 함께 남기지 않는다.
        assertThat(output.getAll().lines().filter(line -> line.contains("ERROR"))).singleElement().asString()
                .contains("STOCK_QUOTE", "2026-01-07").doesNotContain("fake_failure");
    }

    @Test
    void 종목_목록이_실패해도_시세를_끝까지_받고_실패한_날짜를_함께_알린다() {
        api.tradingDays("100.5", DEC_29, DEC_30, MON, TUE);
        var listed = api.listed;
        var stockQuotes = api.stockQuotes;
        api.listed = date -> date.equals(DEC_30) ? List.of() : listed.apply(date);
        api.stockQuotes = date -> date.equals(MON) ? List.of() : stockQuotes.apply(date);

        assertThatThrownBy(() -> collect.run(DEC_29, TUE)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContainingAll("2025-12-30", "2026-01-05");

        assertThat(api.stockQuoteCalls).containsExactly(DEC_29, DEC_30, MON, TUE);
        assertThat(completed()).containsExactly(DEC_29, DEC_30, TUE);
    }

    // ---- 종목 정보

    @Test
    void 목록에_없던_종목은_코드로만_구분하고_나중에_목록에_나오면_종류를_정한다() {
        api.stockQuotes = date -> List.of(quote(date, "900010", "가짜가", Market.KOSPI),
                quote(date, "900015", "가짜가우", Market.KOSDAQ), quote(date, "90001K", "가짜가우B", Market.KOSPI));
        collect.run(MON, MON);
        assertThat(stocks()).contains("900010 KR7900010000 가짜가 KOSPI UNKNOWN",
                "900015 KR7900015000 가짜가우 KOSDAQ PREFERRED", "90001K KR790001K000 가짜가우B KOSPI PREFERRED");

        api.listed = date -> List.of(listed(date, "900010", "가짜가", Market.KOSPI, "가짜가 주식회사"));
        collect.run(TUE, TUE);
        assertThat(stocks()).contains("900010 KR7900010000 가짜가 KOSPI COMMON 2026-01-06",
                "900015 KR7900015000 가짜가우 KOSDAQ PREFERRED");
    }

    @Test
    void 목록에_없는_종목의_이름과_시장은_그_종목의_마지막_거래일_이후_시세로만_바뀐다() {
        String isin = " KR7900010000 ";
        collectUnlisted(WED, quote(WED, "900010", "수요일이름", Market.KOSPI));

        collectUnlisted(MON, quote(MON, "900010", "옛이름", Market.KOSDAQ), quote(MON, "900020", "나옛이름", Market.KOSDAQ));
        assertThat(stocks()).contains("900010" + isin + "수요일이름 KOSPI UNKNOWN");

        // 900020의 마지막 거래일은 월요일이라 같은 화요일 시세로 바뀐다.
        collectUnlisted(TUE, quote(TUE, "900010", "옛이름", Market.KOSDAQ), quote(TUE, "900020", "나새이름", Market.KOSPI));
        assertThat(stocks()).contains("900010" + isin + "수요일이름 KOSPI UNKNOWN",
                "900020 KR7900020000 나새이름 KOSPI UNKNOWN");

        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = '2026-01-07'");
        collectUnlisted(WED, quote(WED, "900010", "고친이름", Market.KOSDAQ));
        assertThat(stocks()).contains("900010" + isin + "고친이름 KOSDAQ UNKNOWN");

        collectUnlisted(THU, quote(THU, "900010", "목요일이름", Market.KOSPI));
        assertThat(stocks()).contains("900010" + isin + "목요일이름 KOSPI UNKNOWN");
    }

    private void collectUnlisted(LocalDate date, StockQuote... quotes) {
        api.stockQuotes = any -> List.of(quotes);
        api.listed = any -> List.of(); // 이력까지 완료되면 앞 날짜의 지수를 나중에 받을 수 없다. 시세는 그래도 저장된다.
        assertThatThrownBy(() -> collect.run(date, date)).isInstanceOf(IncompleteDataException.class);
        assertThat(completed()).contains(date);
    }

    @Test
    void 목록에서_확인한_종목은_더_나중_시세로도_바뀌지_않고_시세에는_그날의_시장이_남는다() {
        api.listed = date -> {
            if (date.equals(TUE)) {
                throw new IncompleteDataException("가짜 누락");
            }
            return List.of(listed(date, "000010", "목록이름", Market.KOSPI, "가짜제1호기업인수목적 주식회사"));
        };
        api.stockQuotes = date -> List.of(quote(date, "000010", "시세이름", date.equals(MON) ? Market.KOSPI : Market.KOSDAQ));

        collect.run(MON, MON);
        assertThatThrownBy(() -> collect.run(TUE, TUE)).isInstanceOf(IncompleteDataException.class);

        assertThat(stocks()).containsExactly("000010 KR7000010000 목록이름 KOSPI SPAC 2026-01-05");
        assertThat(jdbc.queryForList("SELECT trade_date || ' ' || market FROM daily_price ORDER BY trade_date",
                String.class)).containsExactly("2026-01-05 KOSPI", "2026-01-06 KOSDAQ");
    }

    private static ListedStock listed(LocalDate date, String code, String name, Market market, String corporation) {
        return new ListedStock(date, code, "KR7" + code + "000", name, market, corporation);
    }

    private static StockQuote prices(LocalDate date, String code, int open, int high, int low, long volume) {
        return new StockQuote(date, code, "KR7" + code + "000", "가짜종목", Market.KOSPI, new BigDecimal(open),
                new BigDecimal(high), new BigDecimal(low), new BigDecimal("1050"), new BigDecimal("0"), volume,
                volume * 1000, 3_000_000, 3_150_000_000L);
    }

    private List<String> stocks() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, isin_code, name, market, stock_type, last_listed_on)"
                + " FROM stock ORDER BY stock_code", String.class);
    }

    private List<String> volumes() {
        return jdbc.queryForList("SELECT trade_date || ' ' || volume FROM daily_price ORDER BY trade_date", String.class);
    }

    private List<LocalDate> pricedDates() {
        return jdbc.queryForList("SELECT DISTINCT trade_date FROM daily_price ORDER BY 1", LocalDate.class);
    }

    private List<LocalDate> completed() {
        return jdbc.queryForList("SELECT base_date FROM collection_log WHERE dataset = 'STOCK_QUOTE' ORDER BY 1",
                LocalDate.class);
    }
}
