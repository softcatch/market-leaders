package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.application.PublishDailyIndicators;
import io.github.softcatch.marketleaders.collector.application.RunDailyBatch;
import io.github.softcatch.marketleaders.collector.domain.IndexQuote;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataClient;
import io.github.softcatch.marketleaders.collector.domain.StockQuote;
import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import io.github.softcatch.marketleaders.price.application.FindStockCandles;
import io.github.softcatch.marketleaders.price.domain.Candle;
import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 저장된 주봉과 월봉을 매일 배치와 실제 PostgreSQL로 확인한다. API와 슬랙은 가짜고 종목과 시세는 모두 지어냈다.
 *
 * <p>거래일은 2025-03-03부터 2025-05-09까지의 평일이고 월요일인 5월 5일만 휴장일이다.
 */
@SpringBootTest(properties = "SLACK_WEBHOOK_URL=")
@Import({PostgresTestConfiguration.class, PriceBarTest.Fakes.class})
class PriceBarTest {

    /** 수요일인 3월 19일과 5월 7일에 기준가가 바뀐다. */
    private static final String SPLIT = "000010";
    /** 4월 내내 거래가 없다. */
    private static final String HALTED = "000020";
    /** 목요일인 4월 10일에 합병한다. */
    private static final String SPAC = "000030";

    private static final LocalDate FIRST = LocalDate.of(2025, 3, 3);
    private static final LocalDate MERGER = LocalDate.of(2025, 4, 10);
    /** 목요일. 다음 날에도 새로 끝나는 봉이 없다. */
    private static final LocalDate THU = LocalDate.of(2025, 5, 8);
    private static final LocalDate LAST = THU.plusDays(1);
    private static final List<LocalDate> DAYS = FIRST.datesUntil(LAST.plusDays(1))
            .filter(date -> date.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0)
            .filter(date -> !date.equals(LocalDate.of(2025, 5, 5))).toList();

    private static final FakeClient API = new FakeClient();
    private static final List<String> ALERTS = new CopyOnWriteArrayList<>();

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private PublishDailyIndicators publish;
    @Autowired
    private RunDailyBatch batch;
    @Autowired
    private FindStockCandles candles;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 자료를_처음으로_되돌린다() {
        API.reset();
    }

    @AfterEach
    void 비운다() {
        jdbc.execute("ALTER TABLE batch_run DROP CONSTRAINT IF EXISTS fake_failure");
        jdbc.execute("ALTER TABLE IF EXISTS price_bar DROP CONSTRAINT IF EXISTS fake_failure");
        jdbc.execute("DROP FUNCTION IF EXISTS fake_skip CASCADE"); // 트리거도 함께 지워진다.
        clear();
    }

    /** 날마다 비교하므로 끝나지 않은 봉을 저장하거나, 끝난 봉을 하루라도 늦게 저장하면 걸린다. */
    @Test
    void 날마다_끝난_봉만_저장하고_기준일의_수정주가로_맞추면_차트의_주봉_월봉과_같다() {
        for (LocalDate day : DAYS) {
            runDay(day);
            for (String code : jdbc.queryForList("SELECT stock_code FROM daily_indicator WHERE trade_date = ?",
                    String.class, day)) {
                assertThat(adjustedBars(code, day)).as(code + " " + day).isEqualTo(finishedCandles(code, day));
            }
        }

        // 월, 화의 가격에는 3/4, 거래량에는 4/3을 곱한다. 5월 7일의 기준가 변경은 저장된 값에 넣지 않는다.
        assertThat(bars()).contains("WEEK 000010 2025-03-17 2025-03-21 765 1000 633.6667",
                "WEEK 000020 2025-04-07 2025-04-11 없음 1060 0", "MONTH 000020 2025-04-01 2025-04-30 없음 1060 0");
        assertThat(bars()).isEqualTo(builtAtOnce());
    }

    /** xmin은 행을 쓴 트랜잭션이라 같은 값으로 다시 써도 달라진다. */
    @Test
    void 같은_날_배치를_다시_실행해도_저장된_봉을_다시_쓰지_않는다() {
        runAllAtOnce(LAST);
        String rows = "SELECT xmin || ' ' || price_bar::text FROM price_bar ORDER BY bar_interval, stock_code, period_start";
        List<String> before = jdbc.queryForList(rows, String.class);
        assertThat(before).isNotEmpty();
        for (String table : List.of("batch_run", "data_quality_check")) {
            jdbc.update("DELETE FROM " + table + " WHERE trade_date = ?", LAST);
        }

        assertThat(publish.run().published()).containsExactly(LAST);

        assertThat(jdbc.queryForList(rows, String.class)).isEqualTo(before);
    }

    /** 바뀐 날은 매일 다시 만드는 직전 주와 직전 달보다 앞이다. 다시 받은 뒤 다음 배치까지 끝나면 맞아야 한다. */
    @ParameterizedTest
    @ValueSource(strings = {"시세", "거래량", "기준가", "합병일을 앞으로", "합병일을 뒤로", "합병 취소"})
    void 과거_자료를_다시_받으면_다음_배치_뒤의_봉이_전체를_새로_만든_것과_같다(String changed) {
        runAllAtOnce(THU);
        List<String> before = bars();

        switch (changed) {
            case "시세" -> { // 다음 날의 전일 대비는 그대로라 다음 날에 기준가 변경도 생긴다.
                LocalDate day = LocalDate.of(2025, 3, 13);
                API.closes.put(day, new BigDecimal(1030));
                receiveQuotesAgain(day);
            }
            case "거래량" -> { // 기준가 변경이 생기지 않아 다시 받은 날의 봉을 직접 고쳐야만 맞는다.
                LocalDate day = LocalDate.of(2025, 3, 13);
                API.volumes.put(day, 5000L);
                receiveQuotesAgain(day);
            }
            case "기준가" -> {
                LocalDate day = LocalDate.of(2025, 3, 26);
                API.ratios.put(day, new BigDecimal("0.5"));
                receiveQuotesAgain(day);
            }
            default -> {
                API.merger = switch (changed) {
                    case "합병일을 앞으로" -> LocalDate.of(2025, 3, 20);
                    case "합병일을 뒤로" -> LocalDate.of(2025, 4, 24);
                    default -> null;
                };
                deleteTypeHistoryFrom(LocalDate.of(2025, 3, 20)); // 다음 수집이 이날부터 다시 받는다.
            }
        }
        runDay(LAST);

        assertThat(bars()).isNotEqualTo(before).isEqualTo(builtAtOnce());
    }

    /** 보류된 날의 잘못된 합병으로 지난 봉을 지웠으면 다시 만들어야 한다. */
    @Test
    void 잘못된_합병이_온_날이_보류됐다가_지우고_다시_받으면_전체를_새로_만든_것과_같다() {
        API.merger = null;
        runAllAtOnce(THU);
        API.merger = LAST;
        API.contradictory = LAST;
        collect.run(LAST, LAST);
        assertThat(publish.run().held()).isEqualTo(LAST);

        // docs/09-operations.md의 보류된 날짜 처리
        deleteTypeHistoryFrom(LAST);
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = ?", LAST);
        for (String table : List.of("daily_price", "daily_indicator", "data_quality_check", "batch_run")) {
            jdbc.update("DELETE FROM " + table + " WHERE trade_date = ?", LAST);
        }
        API.merger = null;
        API.contradictory = null;
        runDay(LAST);

        assertThat(bars()).isNotEmpty().isEqualTo(builtAtOnce());
    }

    /** 5월 6일은 4월 28일 주가 끝난 것을 처음 아는 날이다. */
    @ParameterizedTest
    @CsvSource({"batch_run, trade_date <> '2025-05-06'", "price_bar, period_start <> '2025-04-28'"})
    void 저장하다_실패하면_지표와_봉이_모두_그대로이고_다시_실행하면_한_번에_만든_것과_같다(
            String table, String check) {
        LocalDate failing = LocalDate.of(2025, 5, 6);
        runAllAtOnce(LocalDate.of(2025, 5, 2));
        List<String> before = bars();
        jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT fake_failure CHECK (" + check + ") NOT VALID");
        collect.run(failing, failing);

        assertThatThrownBy(() -> publish.run()).hasStackTraceContaining("fake_failure");

        assertThat(bars()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_indicator WHERE trade_date = ?", Integer.class,
                failing)).isZero();

        jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT fake_failure");
        assertThat(publish.run().published()).containsExactly(failing);
        assertThat(bars()).isNotEqualTo(before).isEqualTo(builtAtOnce());
    }

    /** 지우는 봉은 매일 다시 만드는 직전 주와 직전 달보다 앞이고, 매일 전체를 다시 만드는 스팩 종목이 아니다. */
    @ParameterizedTest
    @CsvSource({"WEEK, 2025-03-10", "MONTH, 2025-03-01"})
    void 지난_봉이_빠져_있으면_배치가_다시_만들고_공개_완료_알림에_건수를_적는다(String interval, LocalDate start) {
        runAllAtOnce(THU);
        deleteBar(interval, start);

        batch.run();

        assertThat(ALERTS).singleElement().asString().contains("공개 완료: " + LAST, "빠진 봉 1건");
        assertThat(bars()).isNotEmpty().isEqualTo(builtAtOnce());
    }

    /** 트리거가 한 봉의 INSERT만 오류 없이 무시한다. */
    @Test
    void 다시_만들어도_봉이_빠져_있으면_공개하고_아직_빠진_건수를_알린다() {
        runAllAtOnce(THU);
        deleteBar("WEEK", LocalDate.of(2025, 3, 10));
        jdbc.execute("CREATE FUNCTION fake_skip() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END'");
        jdbc.execute("CREATE TRIGGER fake_skip BEFORE INSERT ON price_bar FOR EACH ROW WHEN (NEW.bar_interval = 'WEEK'"
                + " AND NEW.stock_code = '" + SPLIT + "' AND NEW.period_start = '2025-03-10')"
                + " EXECUTE FUNCTION fake_skip()");

        batch.run();

        assertThat(ALERTS).singleElement().asString().contains("공개 완료: " + LAST, "아직 1건 빠짐");
    }

    /** 이미 공개한 날짜가 있는 DB에 price_bar를 처음 추가한 때와 같다. */
    @Test
    void 비어_있는_price_bar를_처음_채울_때는_빠진_봉으로_알리지_않는다() {
        runAllAtOnce(THU);
        jdbc.update("DELETE FROM price_bar");

        batch.run();

        assertThat(ALERTS).singleElement().asString().contains("공개 완료: " + LAST).doesNotContain("빠진 봉", "빠짐");
        assertThat(bars()).isNotEmpty().isEqualTo(builtAtOnce());
    }

    // ---- 도구

    private void clear() {
        // price_bar는 stock을 참조하므로 함께 비워진다.
        jdbc.execute("TRUNCATE batch_attempt, batch_run, data_quality_check, daily_indicator, price_adjustment,"
                + " market_index_daily, collection_log, stock CASCADE");
        ALERTS.clear();
    }

    private void deleteBar(String interval, LocalDate start) {
        assertThat(jdbc.update("DELETE FROM price_bar WHERE bar_interval = ? AND stock_code = ? AND period_start = ?",
                interval, SPLIT, start)).isOne();
    }

    private void runDay(LocalDate day) {
        collect.run(day, day);
        assertThat(publish.run().published()).containsExactly(day);
    }

    /** 공개한 날짜가 없으면 to 하루만 계산하므로 봉은 과거 전체를 한 번에 채운다. */
    private void runAllAtOnce(LocalDate to) {
        collect.run(FIRST, to);
        assertThat(publish.run().published()).containsExactly(to);
    }

    /** 지금 API의 자료를 빈 DB에 처음부터 받아, 지금까지 공개한 날짜에 한 번에 만든 봉. */
    private List<String> builtAtOnce() {
        LocalDate latest = jdbc.queryForObject("SELECT max(trade_date) FROM batch_run", LocalDate.class);
        clear();
        runAllAtOnce(latest);
        return bars();
    }

    private void receiveQuotesAgain(LocalDate day) {
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = ?", day);
        collect.run(day, day);
    }

    private void deleteTypeHistoryFrom(LocalDate day) {
        jdbc.update("DELETE FROM stock_type_history WHERE valid_from >= ?", day);
        jdbc.update("DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= ?", day);
    }

    /** 봉 종목 시작일 마지막_거래일 시가 종가 거래량 */
    private List<String> bars() {
        return jdbc.queryForList("""
                SELECT concat_ws(' ', bar_interval, stock_code, period_start, last_trade_date,
                                 coalesce(trim_scale(round(open_price, 4))::text, '없음'),
                                 trim_scale(round(close_price, 4)), trim_scale(round(volume, 4)))
                FROM price_bar ORDER BY bar_interval, stock_code, period_start
                """, String.class);
    }

    /** 저장된 봉에 마지막 거래일 뒤부터 asOf까지의 계수만 곱한 값. */
    private List<String> adjustedBars(String code, LocalDate asOf) {
        return jdbc.query("SELECT * FROM price_bar WHERE stock_code = ? ORDER BY bar_interval DESC, period_start",
                (row, n) -> {
                    BigDecimal base = BigDecimal.ONE;
                    BigDecimal prev = BigDecimal.ONE;
                    for (var event : jdbc.queryForList("SELECT base_price, prev_close FROM price_adjustment"
                                    + " WHERE stock_code = ? AND trade_date > ? AND trade_date <= ?",
                            code, row.getObject("last_trade_date", LocalDate.class), asOf)) {
                        base = base.multiply((BigDecimal) event.get("base_price"));
                        prev = prev.multiply((BigDecimal) event.get("prev_close"));
                    }
                    return text(row.getString("bar_interval"), row.getObject("period_start", LocalDate.class),
                            scale(row.getBigDecimal("open_price"), base, prev, 2),
                            scale(row.getBigDecimal("close_price"), base, prev, 2),
                            scale(row.getBigDecimal("volume"), prev, base, 0));
                }, code);
    }

    /** 차트의 주봉과 월봉에서 asOf가 들어 있는 봉만 뺀 것. */
    private List<String> finishedCandles(String code, LocalDate asOf) {
        List<String> finished = new ArrayList<>();
        for (CandleInterval interval : List.of(CandleInterval.WEEK, CandleInterval.MONTH)) {
            for (Candle candle : candles.find(code, interval, null, null, 0).candles()) {
                LocalDate start = start(interval, candle.date());
                if (!start.equals(start(interval, asOf))) {
                    finished.add(text(interval.name(), start, candle.openPrice(), candle.closePrice(), candle.volume()));
                }
            }
        }
        return finished;
    }

    private static LocalDate start(CandleInterval interval, LocalDate date) {
        return interval == CandleInterval.WEEK ? date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : date.withDayOfMonth(1);
    }

    private static BigDecimal scale(BigDecimal value, BigDecimal numerator, BigDecimal denominator, int digits) {
        return value == null ? null : value.multiply(numerator).divide(denominator, digits, RoundingMode.HALF_UP);
    }

    private static String text(String interval, LocalDate start, BigDecimal open, BigDecimal close, BigDecimal volume) {
        return interval + " " + start + " " + open + " " + close + " " + volume;
    }

    // 다른 테스트가 자동으로 찾아 쓰지 않게 @TestConfiguration을 붙이지 않는다.
    static class Fakes {

        @Bean
        @Primary
        MarketDataClient fakeClient() {
            return API;
        }

        @Bean
        @Primary
        OperatorChannel fakeChannel() {
            return ALERTS::add;
        }
    }

    private static class FakeClient implements MarketDataClient {

        /** SPLIT의 고친 종가. 다음 날의 전일 대비는 바꾸지 않는다. */
        final Map<LocalDate, BigDecimal> closes = new HashMap<>();
        /** SPLIT의 고친 거래량. */
        final Map<LocalDate, Long> volumes = new HashMap<>();
        /** SPLIT의 기준가를 직전 종가로 나눈 값. 없으면 1이다. */
        final Map<LocalDate, BigDecimal> ratios = new HashMap<>();
        /** SPAC이 합병한 날. null이면 계속 스팩이다. */
        LocalDate merger;
        /** 이날 SPLIT의 저가가 시가보다 높아 보류된다. */
        LocalDate contradictory;

        void reset() {
            closes.clear();
            volumes.clear();
            ratios.clear();
            ratios.put(LocalDate.of(2025, 3, 19), new BigDecimal("0.75"));
            ratios.put(LocalDate.of(2025, 5, 7), new BigDecimal("0.5"));
            merger = MERGER;
            contradictory = null;
        }

        @Override
        public List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to) {
            return DAYS.stream().filter(date -> !date.isBefore(from) && !date.isAfter(to))
                    .map(date -> new IndexQuote(market, date, new BigDecimal(100))).toList();
        }

        @Override
        public List<ListedStock> fetchListedStocks(LocalDate date) {
            return List.of(SPLIT, HALTED, SPAC).stream().map(code -> new ListedStock(date, code, "KR7000000000",
                    "가짜종목", Market.KOSPI, code.equals(SPAC) && (merger == null || date.isBefore(merger))
                            ? "가짜기업인수목적" : "가짜 법인")).toList();
        }

        @Override
        public List<StockQuote> fetchStockQuotes(LocalDate date) {
            return List.of(SPLIT, HALTED, SPAC).stream().map(code -> quote(code, DAYS.indexOf(date))).toList();
        }

        /** 시가는 종가보다 10 낮고 거래량은 100에서 하루에 1씩 는다. */
        private StockQuote quote(String code, int day) {
            LocalDate date = DAYS.get(day);
            BigDecimal base = close(code, Math.max(0, day - 1));
            BigDecimal close = close(code, day);
            if (code.equals(SPLIT)) {
                base = base.multiply(ratios.getOrDefault(date, BigDecimal.ONE));
            }
            BigDecimal change = close.subtract(base);
            if (code.equals(SPLIT)) {
                close = closes.getOrDefault(date, close);
            }
            boolean traded = !halted(code, day);
            long volume = code.equals(SPLIT) ? volumes.getOrDefault(date, 100L + day) : 100 + day;
            BigDecimal open = traded ? close.subtract(BigDecimal.TEN) : BigDecimal.ZERO;
            BigDecimal low = code.equals(SPLIT) && date.equals(contradictory) ? open.add(BigDecimal.ONE) : open;
            return new StockQuote(date, code, "KR7000000000", "가짜종목", Market.KOSPI, open,
                    traded ? close : BigDecimal.ZERO, low, close, change, traded ? volume : 0, 1, 1,
                    close.longValueExact());
        }

        /** 1000에서 1060까지 10씩 오르기를 되풀이한다. 거래가 없는 날은 직전 종가다. */
        private static BigDecimal close(String code, int day) {
            int traded = day;
            while (halted(code, traded)) {
                traded--;
            }
            return new BigDecimal(1000 + traded % 7 * 10);
        }

        private static boolean halted(String code, int day) {
            return code.equals(HALTED) && DAYS.get(day).getMonthValue() == 4;
        }
    }
}
