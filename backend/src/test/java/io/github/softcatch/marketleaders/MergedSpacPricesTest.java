package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.indicator.domain.GroupIndex;
import io.github.softcatch.marketleaders.indicator.domain.NewHigh;
import io.github.softcatch.marketleaders.indicator.domain.RelativeStrength;
import io.github.softcatch.marketleaders.indicator.domain.VolumeRatio;
import io.github.softcatch.marketleaders.price.application.FindAdjustedPrices;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.price.domain.AdjustedPrice;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 합병한 스팩의 수정주가와 그 값으로 계산한 지표를 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다.
 * 한 트랜잭션에서 같은 조회를 되풀이하면 MyBatis가 앞의 결과를 다시 주므로 실제로 커밋한다.
 */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class MergedSpacPricesTest {

    private static final String SPAC = "000010";
    private static final String B = "000020";
    private static final String C = "000030";
    private static final String D = "000040";
    private static final String E = "000050";

    /** 지표 테스트의 합병한 날. 앞에 스팩 기간이 259일 있어, 빼지 않으면 합병 첫날에도 지표가 나온다. */
    private static final int MERGER = 260;

    @Autowired
    private FindAdjustedPrices adjustedPrices;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void 비운다() {
        jdbc.execute("TRUNCATE price_adjustment, stock CASCADE");
    }

    // ---- 수정주가

    @Test
    void 합병한_날부터만_주고_구간_전체가_합병_전이면_종목이_없다() {
        saveMerged();

        assertThat(find(SPAC, 1, 6, 6)).containsExactly("4 3000 100", "5 3100 200", "6 3200 300");
        assertThat(find(SPAC, 1, 4, 4)).containsExactly("4 3000 100");
        assertThat(find(SPAC, 4, 5, 6)).containsExactly("4 3000 100", "5 3100 200");
        assertThat(find(SPAC, 5, 6, 6)).containsExactly("5 3100 200", "6 3200 300");
        assertThat(adjustedPrices.find(List.of(SPAC), day(1), day(3), day(4))).isEmpty();
    }

    @Test
    void 기준_날짜_뒤의_합병은_반영하지_않는다() {
        saveMerged();

        assertThat(find(SPAC, 1, 3, 3)).containsExactly("1 2000 10", "2 2010 20", "3 2020 30");
    }

    @Test
    void 종목마다_자기_합병일을_쓰고_합병하지_않은_종목은_전과_같다() {
        saveMerged();
        type(B, 1, "SPAC");
        type(B, 2, "COMMON");
        type(C, 1, "COMMON");
        type(C, 2, "UNKNOWN");
        type(C, 3, "COMMON");
        type(D, 1, "SPAC");
        type(D, 2, "SPAC"); // 법인명만 바뀌었다. E는 이력이 없다.
        for (String code : List.of(B, C, D, E)) {
            save(code, 1, "1000", "0", 10);
            save(code, 2, "500", "0", 10); // 기준가 500, 직전 종가 1000
            save(code, 3, "510", "10", 10);
        }
        refresh();

        var found = adjustedPrices.find(List.of(SPAC, B, C, D, E), day(1), day(6), day(6));

        assertThat(found).containsOnlyKeys(SPAC, B, C, D, E);
        assertThat(text(found.get(SPAC))).containsExactly("4 3000 100", "5 3100 200", "6 3200 300");
        assertThat(text(found.get(B))).containsExactly("2 500 10", "3 510 10");
        for (String code : List.of(C, D, E)) {
            assertThat(text(found.get(code))).as(code).containsExactly("1 500 20", "2 500 10", "3 510 10");
        }
    }

    @Test
    void 합병_뒤의_기준가_변경은_합병한_날_이후의_가격에_그대로_반영한다() {
        saveMerged();
        save(SPAC, 7, "1600", "0", 400); // 기준가 1600, 직전 종가 3200
        refresh();

        assertThat(find(SPAC, 1, 7, 7))
                .containsExactly("4 1500 200", "5 1550 400", "6 1600 600", "7 1600 400");
        assertThat(find(SPAC, 1, 6, 6)).containsExactly("4 3000 100", "5 3100 200", "6 3200 300");
    }

    @Test
    void 합병한_날이나_그_전의_기준가_변경은_합병한_날_이후의_가격을_바꾸지_않는다() {
        saveMerged();
        change(SPAC, 2, "price_change = 1000"); // 기준가 1010, 직전 종가 2000
        change(SPAC, 4, "price_change = 500"); // 기준가 2500, 직전 종가 2020
        save(SPAC, 7, "1600", "0", 400);
        refresh();
        assertThat(jdbc.queryForList("SELECT trade_date FROM price_adjustment ORDER BY trade_date", LocalDate.class))
                .containsExactly(day(2), day(4), day(7));

        assertThat(find(SPAC, 1, 6, 6)).containsExactly("4 3000 100", "5 3100 200", "6 3200 300");
        assertThat(find(SPAC, 1, 7, 7))
                .containsExactly("4 1500 200", "5 1550 400", "6 1600 600", "7 1600 400");
    }

    @Test
    void 조회해도_저장된_시세와_기준가_변경과_종류_이력은_그대로다() {
        saveMerged();
        save(SPAC, 7, "1600", "0", 400);
        refresh();
        List<String> before = stored();

        assertThat(find(SPAC, 1, 7, 7)).hasSize(4);

        assertThat(stored()).isEqualTo(before);
    }

    // ---- 지금 있는 계산식에 넣은 결과

    @Test
    void 합병한_날을_1일째로_세어_RS와_신고가는_253번째_거래일부터_있다() {
        saveLongHistory();
        int day252 = MERGER + 251;
        int day253 = MERGER + 252;

        assertThat(score(day252)).isNull();
        assertThat(newHigh(day252)).isNull();
        // 합병 뒤 줄곧 100이다가 253번째 날만 110이다. 모든 구간의 수익률이 10%다.
        assertThat(score(day253)).isEqualByComparingTo("0.1");
        // 스팩 때의 고가 9000이 아니라 합병 뒤의 고가 100을 넘었는지 본다.
        assertThat(newHigh(day253).broken()).isTrue();
        assertThat(newHigh(day253).gapPct()).isEqualByComparingTo("0");
    }

    @Test
    void 합병한_날을_1일째로_세어_거래량_배율은_21번째_거래일부터_있다() {
        saveLongHistory();

        assertThat(volumeRatio(MERGER + 19)).isNull();
        assertThat(volumeRatio(MERGER + 20)).isEqualByComparingTo("3"); // 20일 내내 100이다가 300
    }

    @Test
    void 그룹_지수에_합병_첫날의_등락률을_넣지_않는다() {
        type(SPAC, 1, "SPAC");
        type(SPAC, 3, "COMMON");
        saveCloses(SPAC, "1000", "1000", "5000", "6500");
        saveCloses(B, "100", "100", "110", "110");
        saveCloses(C, "200", "200", "220", "220");
        refresh();

        GroupIndex index = groupIndex(4);

        assertThat(index.stockCounts()).containsExactly(2, 2, 3, 3);
        // 3일은 두 종목의 평균 10%, 4일은 세 종목의 평균 (30 + 0 + 0) / 3 = 10%
        assertThat(index.values()).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("110"),
                        new BigDecimal("121"));
    }

    @Test
    void 합병_전_시세와_합병_첫날의_전일대비를_바꿔도_지표가_같다() {
        saveLongHistory();
        for (String code : List.of(B, C)) {
            type(code, 1, "COMMON");
            savePeriod(code, 1, MERGER + 252, "700", "700", 50);
        }
        refresh();
        List<String> before = indicators();

        jdbc.update("""
                UPDATE daily_price
                SET open_price = NULL, high_price = 77777, low_price = 1,
                    close_price = 3 + extract(day FROM trade_date), volume = 987654321
                WHERE stock_code = ? AND trade_date < ?
                """, SPAC, day(MERGER));
        change(SPAC, MERGER, "price_change = 55");
        refresh();

        assertThat(indicators()).isEqualTo(before);
    }

    // ---- 도구

    /** 1~3일은 스팩, 4일에 합병. 합병한 날의 기준가는 직전 종가와 같아 기준가 변경이 없다. */
    private void saveMerged() {
        type(SPAC, 1, "SPAC");
        type(SPAC, 4, "COMMON");
        save(SPAC, 1, "2000", "0", 10);
        save(SPAC, 2, "2010", "10", 20);
        save(SPAC, 3, "2020", "10", 30);
        save(SPAC, 4, "3000", "980", 100);
        save(SPAC, 5, "3100", "100", 200);
        save(SPAC, 6, "3200", "100", 300);
        refresh();
    }

    /** 스팩 기간의 고가 9000, 종가 5000, 거래량 7. 합병 뒤 가격 100, 거래량 100. 21번째 날의 거래량은 300, 253번째 날의 가격은 110. */
    private void saveLongHistory() {
        type(SPAC, 1, "SPAC");
        type(SPAC, MERGER, "COMMON");
        savePeriod(SPAC, 1, MERGER - 1, "9000", "5000", 7);
        savePeriod(SPAC, MERGER, MERGER + 251, "100", "100", 100);
        save(SPAC, MERGER + 252, "110", "10", 100);
        change(SPAC, MERGER, "price_change = -4900"); // 기준가가 직전 종가와 같아 기준가 변경이 없다.
        change(SPAC, MERGER + 20, "volume = 300");
        refresh();
    }

    private List<String> indicators() {
        List<String> values = new ArrayList<>();
        for (int day : List.of(MERGER, MERGER + 19, MERGER + 20, MERGER + 251, MERGER + 252)) {
            values.add(day + " " + score(day) + " " + newHigh(day) + " " + volumeRatio(day) + " " + groupIndex(day));
        }
        return values;
    }

    private BigDecimal score(int day) {
        return RelativeStrength.score(aligned(SPAC, day, AdjustedPrice::closePrice), day - 1).orElse(null);
    }

    private NewHigh newHigh(int day) {
        return NewHigh.at(aligned(SPAC, day, AdjustedPrice::highPrice),
                aligned(SPAC, day, AdjustedPrice::closePrice), day - 1).orElse(null);
    }

    /** 거래량 배율은 시세가 있는 날의 거래량만 받는다. */
    private BigDecimal volumeRatio(int day) {
        List<BigDecimal> volumes = prices(SPAC, day).stream().map(AdjustedPrice::volume).toList();
        return VolumeRatio.at(volumes, volumes.size() - 1).orElse(null);
    }

    private GroupIndex groupIndex(int day) {
        return GroupIndex.of(Stream.of(SPAC, B, C)
                .map(code -> aligned(code, day, AdjustedPrice::closePrice)).toList());
    }

    /** 1일부터 day까지 거래일에 맞춘 값. 시세가 없는 날은 null이다. */
    private List<BigDecimal> aligned(String code, int day, Function<AdjustedPrice, BigDecimal> value) {
        Map<LocalDate, AdjustedPrice> byDate = prices(code, day).stream()
                .collect(Collectors.toMap(AdjustedPrice::tradeDate, Function.identity()));
        return IntStream.rangeClosed(1, day).mapToObj(n -> byDate.get(day(n)))
                .map(price -> price == null ? null : value.apply(price)).toList();
    }

    /** 그날 배치가 읽는 것처럼 day를 종료일과 기준 날짜로 쓴다. */
    private List<AdjustedPrice> prices(String code, int day) {
        return adjustedPrices.find(List.of(code), day(1), day(day), day(day)).getOrDefault(code, List.of());
    }

    private void saveCloses(String code, String... closes) {
        for (int i = 0; i < closes.length; i++) {
            BigDecimal previous = new BigDecimal(closes[Math.max(i - 1, 0)]);
            save(code, i + 1, closes[i], new BigDecimal(closes[i]).subtract(previous).toPlainString(), 10);
        }
    }

    private void save(String code, int day, String close, String change, long volume) {
        savePeriod(code, day, day, close, close, volume);
        change(code, day, "price_change = " + change);
    }

    /** from일부터 to일까지 값이 같은 시세. 전일 대비는 0이다. */
    private void savePeriod(String code, int from, int to, String high, String close, long volume) {
        stock(code);
        jdbc.update("""
                INSERT INTO daily_price (stock_code, trade_date, market, open_price, high_price, low_price, close_price,
                                         price_change, volume, trading_value, listed_shares, market_cap)
                SELECT ?, ?::date + n, 'KOSDAQ', ?::numeric, ?::numeric, ?::numeric, ?::numeric, 0, ?, 1, 1, 1
                FROM generate_series(0, ?) n
                """, code, day(from), close, high, close, close, volume, to - from);
    }

    private void change(String code, int day, String assignment) {
        assertThat(jdbc.update("UPDATE daily_price SET " + assignment + " WHERE stock_code = ? AND trade_date = ?",
                code, day(day))).isOne();
    }

    private void type(String code, int from, String type) {
        stock(code);
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, day(from), type,
                type.equals("UNKNOWN") ? null : "가짜 법인 " + from);
    }

    private void stock(String code) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSDAQ', 'COMMON') ON CONFLICT DO NOTHING", code);
    }

    private void refresh() {
        transaction.executeWithoutResult(status -> adjustments.refresh());
    }

    /** 행을 다시 쓰면 값이 같아도 xmin과 ctid가 바뀐다. */
    private List<String> stored() {
        return Stream.of("daily_price", "price_adjustment", "stock_type_history")
                .flatMap(table -> jdbc.queryForList("SELECT concat_ws(' ', xmin, ctid, t) FROM " + table
                        + " t ORDER BY t", String.class).stream()).toList();
    }

    private List<String> find(String code, int from, int to, int asOf) {
        var found = adjustedPrices.find(List.of(code), day(from), day(to), day(asOf));
        assertThat(found).containsOnlyKeys(code);
        return text(found.get(code));
    }

    /** 1은 2025-01-01이다. 주말도 거래일로 친다. */
    private static LocalDate day(int day) {
        return LocalDate.of(2024, 12, 31).plusDays(day);
    }

    /** 며칠째 종가 거래량 */
    private static List<String> text(List<AdjustedPrice> prices) {
        return prices.stream().map(p -> day(0).until(p.tradeDate(), ChronoUnit.DAYS) + " "
                + p.closePrice().stripTrailingZeros().toPlainString() + " "
                + p.volume().stripTrailingZeros().toPlainString()).toList();
    }
}
