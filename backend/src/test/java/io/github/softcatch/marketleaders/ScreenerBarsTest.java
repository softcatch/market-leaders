package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.softcatch.marketleaders.price.application.RefreshPriceAdjustments;
import io.github.softcatch.marketleaders.price.application.SavePriceBars;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * 조건 검색의 봉 단위와 기간 조건을 HTTP 응답과 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다.
 *
 * <p>같은 봉을 일봉, 주봉, 월봉으로 만들어 결과가 같은지 본다. 주봉과 월봉 하나는 이틀이고 DAY는 그 주와 달의 둘째 날이다.
 * 첫날은 시가와 종가가 같고 둘째 날은 늘 음봉이라, 일봉으로 계산하면 결과가 달라진다.
 */
@SpringBootTest
@AutoConfigureRestTestClient
@Import(PostgresTestConfiguration.class)
@Transactional
class ScreenerBarsTest {

    /** 수요일. 그 주의 월요일은 지난달이다. */
    private static final LocalDate DAY = LocalDate.of(2025, 7, 2);

    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RefreshPriceAdjustments adjustments;
    @Autowired
    private SavePriceBars priceBars;

    private String interval;
    /** 요청에 붙이는 날짜. 보류일 때는 공개된 최근 날짜가 DAY라 생략한다. */
    private String date;

    /** 4는 음봉 사이에 거래 없는 봉이 있다. 5는 상장 첫 봉이다. */
    @ParameterizedTest
    @ValueSource(strings = {"day", "week", "month"})
    void 기간_안에_양봉이나_음봉이_정한_횟수_이상인_종목만_나온다(String interval) {
        past(interval, "^ ^ v", "^ ^ v v", "v ^ = ^", "v - v", "^");

        check("'candle': {$, 'within': 3, 'type': 'bullish', 'minCount': 2}", "13");
        check("'candle': {$, 'within': 4, 'type': 'bullish', 'minCount': 2}", "123");
        check("'candle': {$, 'within': 3, 'type': 'bearish', 'minCount': 2}", "24");
        check("'candle': {$, 'within': 1, 'type': 'bullish'}", "35");
        check("'candle': {$, 'within': 3, 'type': 'bullish'}", "1235");
    }

    /**
     * 직전 5봉 평균은 1, 2가 100이다. 3은 터진 양봉 뒤, 7은 터진 음봉 뒤의 봉이라 평균이 280이다. 4는 평균이 0, 5는 직전 봉이 4개다.
     * 6은 거래 없는 봉을 0으로 세어 80이다. 8은 액면분할로 200이고, 고치지 않으면 3배가 된다.
     * 9는 정확히 18이라 딱 2배다. 거래량마다 9/7을 곱해 소수 6자리로 반올림하면 합이 90.000001이 되어 2배에 못 미친다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"day", "week", "month"})
    void 거래량이_직전_평균의_정한_배수_이상인_봉을_캔들과_같은_봉에서_센다(String interval) {
        past(interval, "5#= ^*200", "5#= ^*199", "5#= ^*1000 v", "5#- ^*1000", "4#= ^*1000", "- 4#= ^*160",
                "5#= v*1000 ^", "5#200>200 @100:100>110*300",
                "900>900*10 900>900*20 900>900*10 900>900*20 900>900*10 @700:700>710*36");

        check("'volume': {$, 'within': 1, 'average': 5, 'minRatio': 2}", "169");
        check("'volume': {$, 'within': 1, 'average': 5, 'minRatio': 1.99}", "1269");
        check("'volume': {$, 'within': 1, 'average': 5, 'minRatio': 1.5}", "12689");
        check("'volume': {$, 'within': 2, 'average': 5, 'minRatio': 2}", "13679");
        check("'volume': {$, 'within': 2, 'average': 5, 'minRatio': 2, 'candle': 'bullish'}", "1369");
        check("'volume': {$, 'within': 2, 'average': 5, 'minRatio': 2, 'candle': 'bearish'}", "7");
        check("'volume': {$, 'within': 2, 'average': 5, 'minRatio': 0.3, 'minCount': 2}", "37");
    }

    /**
     * 2는 2.9%, 8은 -3%다. 3은 1000에서 1030으로 딱 3% 오른 다음 봉에 기준가가 343으로 바뀐다. 1000을 고친 333.0097...을
     * 소수 6자리로 반올림하면 3%에 못 미친다. 5는 액면분할한 봉에서 3% 오른다. 4는 상장 첫 봉, 6은 합병 첫 봉이라 직전 봉이 없다.
     * 9는 5% 오른 음봉이다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"day", "week", "month"})
    void 직전_봉의_수정_종가보다_정한_비율_이상_오른_봉을_센다(String interval) {
        past(interval, "100>100 100>103 103>103", "1000>1000 1000>1029", "1000>1000 1000>1030 @343:343>343", "100>150",
                "200>200 @100:100>103", "3#= M:100>110", "1000>1000 1000>1030 1030>1061", "1000>1000 1000>970",
                "100>100 110>105");

        check("'change': {$, 'within': 1, 'minRate': 3}", "579");
        check("'change': {$, 'within': 2, 'minRate': 3}", "13579");
        check("'change': {$, 'within': 2, 'minRate': 3, 'minCount': 2}", "7");
        check("'change': {$, 'within': 1, 'minRate': 2.9}", "2579");
        check("'change': {$, 'within': 1, 'minRate': -3}", "1235789");
        check("'change': {$, 'within': 1, 'minRate': -2.99}", "123579");
    }

    /** 2는 음봉으로 오르고 3은 양봉으로 내린다. 4는 끊겼고 5는 상장한 지 두 봉째다. 6은 액면분할한 봉에도 올랐고 7은 합병 첫 봉이다. */
    @ParameterizedTest
    @ValueSource(strings = {"week", "month"})
    void 주봉과_월봉의_연속_양봉과_연속_상승을_센다(String interval) {
        past(interval, "= ^ ^", "100>100 120>110 130>120", "100>100 90>95 80>85", "^ ^ v ^", "^ ^",
                "200>200 200>210 @105:105>110", "^ M:110>120");

        check("'bullishStreak': {$, 'min': 2}", "1356");
        check("'risingStreak': {$, 'min': 2}", "126");
    }

    /** 1은 9/12, 2는 8/12다. 3은 봉이 12개뿐이고 4는 기준일에만 거래가 없다. */
    @ParameterizedTest
    @ValueSource(strings = {"week", "month"})
    void 주봉과_월봉의_투자심리도는_봉이_모자라거나_기준일에_거래가_없던_종목을_뺀다(String interval) {
        past(interval, "= 3#v 9#^", "= 4#v 8#^", "3#v 9#^", "= 3#v 8#^ h:^");

        check("'psychology': {$, 'min': 75}", "1");
        check("'psychology': {$, 'max': 75}", "12");
    }

    /** 2는 봉이 49개, 3은 종가가 평균과 같다. 4는 액면병합, 5는 액면분할로 고치지 않으면 판정이 반대다. 6은 합병 첫 봉이다. */
    @ParameterizedTest
    @ValueSource(strings = {"week", "month"})
    void 주봉과_월봉의_50봉_평균보다_종가가_위인_종목만_나온다(String interval) {
        past(interval, "49#100>100 100>101", "48#100>100 100>101", "50#100>100", "49#100>100 @200:200>199",
                "49#200>200 @100:100>101", "49#100>100 M:100>101");

        check("'aboveMa50': {$}", "15");
    }

    /**
     * 정한 수 이상 이어진 날이 1은 3봉째뿐이고 그 연속은 기간 전에 시작했다. 2는 1봉째뿐이다. 3은 끊겨서 기간 안의 양봉을 모두 세야 3개다.
     * 4는 음봉으로 오른다. 5는 상장 첫 봉부터 양봉이라 오른 봉은 둘뿐이다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"day", "week", "month"})
    void 기간_전에_시작했어도_기간_안에_정한_봉_수_이상_이어진_날이_있으면_나온다(String interval) {
        past(interval, "v ^ ^ ^ v v", "v ^ ^ ^", "v ^ ^ v ^ ^ v", "100>100 120>110 130>120 140>130 v v", "^ ^ ^ v v");

        check("'bullishStreak': {$, 'min': 3, 'within': 3}", "125");
        check("'bullishStreak': {$, 'min': 3, 'within': 2}", "2");
        check("'risingStreak': {$, 'min': 3, 'within': 3}", "124");
        check("'risingStreak': {$, 'min': 3, 'within': 2}", "2");
    }

    /**
     * 9/12인 봉이 1은 2봉째, 2는 3봉째뿐이고 나머지 봉은 그보다 낮다. 3은 2봉째에 직전 봉이 11개다. 4는 기준일에, 5는 9/12인 2봉째에
     * 거래가 없다. 6은 9/12인 2봉째의 마지막 날만, 7은 9/12인 기준일만 거래가 없다. 일봉에는 둘째 날이 없어 6과 7도 거래가 있다.
     */
    @ParameterizedTest
    @CsvSource({"day, 1467, 12467", "week, 146, 1246", "month, 146, 1246"})
    void 투자심리도는_기간_안의_거래가_있던_봉에서_찾는다(String interval, String within2, String within3) {
        past(interval, "= 9#^ 3#v v", "= 9#^ 3#v v v", "9#^ 3#v v", "= 9#^ 3#v -", "= 9#^ v v - v", "= 9#^ v v h:v v",
                "= 3#v 8#^ h:^");

        check("'psychology': {$, 'min': 75, 'within': 2}", within2);
        check("'psychology': {$, 'min': 75, 'within': 3}", within3);
        // 1은 2봉째가 75%, 1봉째가 66.7%다. 하한과 상한을 다른 봉에서 만족하면 안 된다.
        check("'psychology': {$, 'min': 70, 'max': 74, 'within': 2}", "");
    }

    /**
     * 선보다 위인 봉이 1과 7은 1봉째, 4는 2봉째, 5는 3봉째뿐이다. 2와 6은 그 봉에서 봉이 하나 모자라고, 3은 종가가 평균과 같다.
     * 7은 액면분할이라 고치지 않으면 아래가 되고, 8은 합병 첫 봉이다.
     */
    @ParameterizedTest
    @CsvSource({"day, 5", "day, 50", "day, 120", "week, 20", "week, 50", "month, 60"})
    void 기간_안에_종가가_고른_이동평균선보다_위인_봉이_있는_종목만_나온다(String interval, int average) {
        String flat = (average - 1) + "#= ";
        String oneShort = (average - 2) + "#= ";
        past(interval, flat + "^", oneShort + "^", flat + "=", flat + "^ v", flat + "^ v v", oneShort + "^ v",
                (average - 1) + "#1900>1900 @950:950>960", flat + "M:950>960");
        if (interval.equals("day") && average == 50) {
            // 일봉의 50일선은 저장된 값으로 걸러도 되므로 시세와 같은 값을 둔다.
            jdbc.update("UPDATE daily_indicator SET is_above_ma50 = stock_code IN ('000010', '000070')");
            jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date, is_above_ma50)"
                    + " VALUES ('000040', ?, true), ('000050', ?, true)", DAY.minusDays(1), DAY.minusDays(2));
        }

        check("'aboveMa50': {$, 'average': " + average + "}", "17");
        check("'aboveMa50': {$, 'average': " + average + ", 'within': 2}", "147");
        check("'aboveMa50': {$, 'average': " + average + ", 'within': 3}", "1457");
    }

    /**
     * 정상은 끝난 봉만 저장한 때다. 보류와 지난 날짜는 DAY 뒤에 폭락, 거래량 급증, 기준가 변경이 있고, DAY가 든 봉도 그 값으로 저장돼 있다.
     *
     * <p>2는 그 주 둘째 날 액면분할해 시가 50, 종가 52, 거래량 200이고 직전 평균도 200이다. 3은 그 주 첫날 1030으로 3% 오르고 둘째 날
     * 기준가가 343으로 바뀌어 보합이라, 반올림하면 3%에 못 미친다. 5는 그 주 첫날 거래가 없다. 6은 둘째 날 합병했다.
     */
    @ParameterizedTest
    @CsvSource({"week, 정상", "week, 보류", "week, 지난 날짜", "month, 정상", "month, 보류", "month, 지난 날짜"})
    void 진행_중인_주와_달은_기준일까지의_값으로_한_번만_들어간다(String interval, String state) {
        data(interval, state, "5#= ^*200", "5#100>100 ~50:100>52*200", "5#1000>1000 ~343:1030>343", "5#= ^ ^",
                "5#= d:^", "M:100>110");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_bar WHERE bar_interval = upper(?)"
                + " AND period_start = date_trunc(?, ?::timestamp)", Integer.class, interval, interval, DAY))
                .as("DAY가 든 저장된 봉").matches(count -> count > 0 != state.equals("정상"));

        check("'candle': {$, 'within': 1, 'type': 'bullish'}", "12456");
        check("'candle': {$, 'within': 1, 'type': 'bearish'}", "");
        check("'candle': {$, 'within': 2, 'type': 'bullish', 'minCount': 2}", "4");
        check("'volume': {$, 'within': 1, 'average': 5, 'minRatio': 2}", "1");
        check("'volume': {$, 'within': 1, 'average': 5, 'minRatio': 1}", "1245");
        check("'change': {$, 'within': 1, 'minRate': 3}", "23");
        check("'change': {$, 'within': 1, 'minRate': 3.01}", "2");
    }

    /** 기준일의 일봉이 음봉인 것은 1과 3, 두 주 연속 양봉인 것은 1과 2다. */
    @Test
    void 조건마다_봉_단위가_다를_수_있고_생략하면_일봉이다() {
        past("week", "= ^ ^", "= ^ d:^", "= v v");

        check("'candle': {'within': 1, 'type': 'bearish'}", "13");
        check("'candle': {'within': 1, 'type': 'bearish'}, 'bullishStreak': {'interval': 'week', 'min': 2}", "1");
    }

    /**
     * 1, 2, 3은 발생한 지 1, 5, 10봉째다. 4는 4봉째에 내려왔다가 다시 발생해 2봉째다. 5는 두 선이 다시 같고 8은 단기선이 아래다.
     * 6은 두 선을 계산할 수 있는 첫 봉부터 위라 발생일을 모른다. 19봉의 합을 장기선으로 쓰면 그 봉에 발생한 것이 된다.
     * 9도 첫 봉부터 위지만 내려왔다가 다시 발생했다. 7은 봉이 19개다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"day", "week", "month"})
    void 골든크로스는_가장_최근에_발생한_봉부터_센다(String interval) {
        past(interval, "20#= ^", "20#= 5#^", "20#= 10#^", "20#= 3#^ 980>500 500>2000 ^", "20#= ^ 20#=",
                "14#1100>1100 5#950>950 950>2000 ^", "18#= ^", "20#= 3#^ 980>500", "19#= ^ 960>500 500>2000");

        check("'goldenCross': {$, 'short': 5, 'long': 20}", "12349");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'max': 1}", "19");
        // 다른 조건 때문에 봉을 더 읽어도 max가 그대로다.
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'max': 4},"
                + " 'volume': {$, 'within': 12, 'average': 20, 'minRatio': 1}", "149");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'max': 5}", "1249");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'min': 5}", "23");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'min': 6}", "3");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'min': 2, 'max': 5}", "24");
    }

    /** 1은 봉이 61개, 2는 121개다. 3은 내리다가 조금 올라 5봉 평균만 20봉 평균보다 위고, 60봉 평균보다는 아래다. */
    @ParameterizedTest
    @CsvSource({"day, 5, 20, 123", "day, 20, 60, 12", "day, 60, 120, 2", "week, 60, 120, 2", "month, 20, 60, 12"})
    void 골든크로스는_고른_두_기간으로_계산한다(String interval, int shorter, int longer, String expected) {
        past(interval, "60#= ^", "120#= ^", "100#= 20#v 8#^");

        check("'goldenCross': {$, 'short': " + shorter + ", 'long': " + longer + ", 'max': 5}", expected);
    }

    /**
     * 보류와 지난 날짜에는 DAY 뒤에 폭락이 있어, 섞이면 모두 단기선이 아래로 내려간다.
     *
     * <p>1은 DAY가 든 봉, 2는 그 직전 봉에 발생했다. 3은 발생한 뒤 액면분할해 고치지 않으면 끝난 것이 되고, 4는 내린 뒤 액면병합해
     * 고치지 않으면 발생한 것이 된다. 5는 수정 종가의 평균 차이가 소수 6자리로 반올림하면 없어진다.
     * 6은 합병한 날부터 20봉이라 발생일을 모르지만, 비쌌던 스팩 시세가 섞이면 발생한 것이 된다.
     */
    @ParameterizedTest
    @CsvSource({"day, 보류", "day, 지난 날짜", "week, 정상", "week, 보류", "week, 지난 날짜", "month, 정상", "month, 보류",
            "month, 지난 날짜"})
    void 골든크로스는_기준일까지의_수정_종가로_계산하고_합병_전_시세를_쓰지_않는다(String interval, String state) {
        data(interval, state, "20#= ^", "20#= ^ ^", "20#= 3#^ @490:490>500", "20#= v @1880:1880>1870",
                "20#1000000>1000000 1000000>1000001 @1:1>1", "5#2000>2000 1000>1000 M:950>950 18#= ^");

        check("'goldenCross': {$, 'short': 5, 'long': 20}", "1235");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'max': 1}", "1");
        check("'goldenCross': {$, 'short': 5, 'long': 20, 'min': 2, 'max': 2}", "25");
    }

    /**
     * 주말만 쉬는 달력이다. 1은 2024-05-31(금요일이고 그 달의 마지막 날), 2는 다음 거래일에 발생해 계속 위에 있다. 일봉, 주봉, 월봉 모두
     * 그날이 든 봉에서 발생한다. 2025-05-15가 1의 발생일부터 250일째, 다음 날이 251일째다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            'short': 60, 'long': 120                                | 12 | 2
            'short': 60, 'long': 120, 'min': 249                    | 12 | 2
            'interval': 'week', 'short': 60, 'long': 120            | 12 | 2
            'interval': 'week', 'short': 60, 'long': 120, 'min': 50 | 12 | 2
            'interval': 'month', 'short': 20, 'long': 60            | 12 | 2
            'interval': 'month', 'short': 20, 'long': 60, 'min': 12 | 12 | 2
            'interval': 'month', 'short': 20, 'long': 60, 'max': 12 | 2  | 2
            """)
    void 골든크로스는_발생한_봉의_마지막_거래일이_최근_250거래일_안이어야_한다(String fields, String on250, String on251) {
        LocalDate day250 = LocalDate.of(2025, 5, 15);
        LocalDate day251 = day250.plusDays(1);
        jdbc.update("INSERT INTO market_index_daily SELECT code, day, 100 FROM unnest(ARRAY['KOSPI', 'KOSDAQ']) code,"
                + " generate_series('2019-03-01'::date, ?, '1 day') day WHERE extract(isodow FROM day) < 6", day251);
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at)"
                + " VALUES (?, 'COMPLETED', now()), (?, 'COMPLETED', now())", day250, day251);
        List<LocalDate> crossed = List.of(LocalDate.of(2024, 5, 31), LocalDate.of(2024, 6, 3));
        for (int n = 1; n <= 2; n++) {
            String code = "0000" + n + "0";
            save(code, "COMMON", List.of(), null, null);
            jdbc.update("""
                    INSERT INTO daily_price
                    SELECT ?, day, 'KOSPI', price, price, price, price, change, 100, 1, 1, 1
                    FROM (SELECT day, change, 1000 + sum(change) OVER (ORDER BY day) AS price
                          FROM (SELECT trade_date AS day, CASE WHEN trade_date >= ? THEN 10 ELSE 0 END AS change
                                FROM market_index_daily WHERE index_code = 'KOSPI') daily) quote
                    """, code, crossed.get(n - 1));
            jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date) VALUES (?, ?), (?, ?)", code, day250, code,
                    day251);
        }
        priceBars.saveFinished(day251);

        date = ", 'date': '" + day250 + "'";
        check("'goldenCross': {" + fields + "}", on250);
        date = ", 'date': '" + day251 + "'";
        check("'goldenCross': {" + fields + "}", on251);
    }

    // ---- 도구

    /** $는 봉 단위, expected는 나와야 하는 종목의 번호다. 우선주나 스팩이 나오면 종목코드가 그대로 붙는다. */
    private void check(String conditions, String expected) {
        String body = "{" + conditions.replace("$", "'interval': '" + interval + "'") + date + "}";
        byte[] response = client.post().uri("/api/screener").contentType(MediaType.APPLICATION_JSON)
                .body(body.replace('\'', '"')).exchange()
                .expectStatus().isOk().expectBody().returnResult().getResponseBody();
        List<String> codes = JsonPath.read(new String(response, StandardCharsets.UTF_8), "$.data.stocks[*].code");
        assertThat(codes.stream().sorted().map(code -> code.matches("0000\\d0") ? code.substring(4, 5) : code)
                .collect(Collectors.joining())).as(conditions).isEqualTo(expected);
    }

    private void past(String interval, String... stocks) {
        data(interval, "지난 날짜", stocks);
    }

    /**
     * 첫 종목이 000010이다. 종목마다 시세가 똑같은 우선주와 스팩도 둔다. 이 둘은 daily_indicator에 없다.
     *
     * <p>봉은 빈칸으로 나누고 마지막이 DAY가 든 봉이다. 첫 봉의 직전 종가는 950이다.
     * <pre>
     * 100>110*200  시가>종가*거래량. 거래량을 생략하면 100
     * ^ v = -      직전 종가에서 10 오른 양봉, 10 내린 음봉, 보합, 거래 없음
     * 5#           다섯 번 되풀이
     * @343:        봉의 첫날 기준가가 343으로 바뀐다
     * ~343:        봉의 둘째 날 기준가가 343으로 바뀐다. 시가는 바뀌기 전 값이고 거래량은 바뀐 뒤로 고친 값이다. 주봉과 월봉만
     * M:           봉의 마지막 날 합병한다. 앞은 스팩이다
     * h: d:        봉의 둘째 날, 첫날에 거래가 없다. 주봉과 월봉만
     * </pre>
     */
    private void data(String interval, String state, String... stocks) {
        this.interval = interval;
        boolean later = !state.equals("정상");
        LocalDate sameBar = DAY.plusDays(1);
        LocalDate nextBar = switch (interval) {
            case "day" -> DAY.plusDays(2);
            case "week" -> DAY.plusDays(6);
            default -> LocalDate.of(2025, 8, 1);
        };
        List<List<LocalDate>> calendar = new ArrayList<>();
        for (int n = 0; n < 130; n++) {
            calendar.add(switch (interval) {
                case "day" -> List.of(DAY.minusDays(n));
                case "week" -> List.of(DAY.minusWeeks(n).minusDays(1), DAY.minusWeeks(n));
                default -> List.of(DAY.minusMonths(n).minusDays(1), DAY.minusMonths(n));
            });
        }
        Collections.reverse(calendar);
        List<LocalDate> days = new ArrayList<>(calendar.stream().flatMap(List::stream).toList());
        if (later) {
            days.addAll(List.of(sameBar, nextBar));
        }
        jdbc.batchUpdate("INSERT INTO market_index_daily VALUES ('KOSPI', ?, 100), ('KOSDAQ', ?, 100)",
                days.stream().map(day -> new Object[] {day, day}).toList());
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, 'COMPLETED', now())", DAY);
        if (later) {
            jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?, ?, now()), (?, ?, now())",
                    sameBar, state.equals("보류") ? "HELD" : "COMPLETED",
                    nextBar, state.equals("보류") ? "HELD" : "COMPLETED");
        }
        date = state.equals("보류") ? "" : ", 'date': '" + DAY + "'";

        for (int n = 1; n <= stocks.length; n++) {
            List<String> bars = new ArrayList<>();
            for (String bar : stocks[n - 1].split(" ")) {
                int repeat = bar.contains("#") ? Integer.parseInt(bar.substring(0, bar.indexOf('#'))) : 1;
                bars.addAll(Collections.nCopies(repeat, bar.substring(bar.indexOf('#') + 1)));
            }
            Quotes quotes = new Quotes();
            LocalDate merger = null;
            List<List<LocalDate>> periods = calendar.subList(calendar.size() - bars.size(), calendar.size());
            for (int i = 0; i < bars.size(); i++) {
                quotes.add(periods.get(i), bars.get(i));
                merger = bars.get(i).startsWith("M:") ? periods.get(i).getLast() : merger;
            }
            if (later) {
                double close = quotes.close;
                quotes.add(sameBar, close * 3, close * 3, close * 0.3, 9_999_999);
                quotes.add(nextBar, close * 0.3, close * 0.3, close * 0.3, 100);
            }
            save("0000" + n + "0", "COMMON", quotes.rows, periods.getFirst().getFirst(), merger);
            save("0000" + n + "5", "PREFERRED", quotes.rows, null, null);
            save("1000" + n + "0", "SPAC", quotes.rows, null, null);
            jdbc.update("INSERT INTO daily_indicator (stock_code, trade_date) VALUES (?, ?)", "0000" + n + "0", DAY);
        }
        adjustments.refresh();
        priceBars.saveFinished(later ? nextBar : DAY);
    }

    private void save(String code, String type, List<Object[]> rows, LocalDate first, LocalDate merger) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜종목', 'KOSPI', ?)", code, type);
        jdbc.batchUpdate("INSERT INTO daily_price VALUES ('" + code + "', ?, 'KOSPI', ?, ?, ?, ?, ?, ?, 1, 1, 1)", rows);
        if (merger != null) {
            jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, 'SPAC', '가짜 스팩'), (?, ?, 'COMMON', '가짜 회사')",
                    code, first, code, merger);
        }
    }

    /** 봉을 일봉으로 나눈다. */
    private static class Quotes {

        final List<Object[]> rows = new ArrayList<>();
        double close = 950;

        void add(List<LocalDate> days, String bar) {
            int colon = bar.indexOf(':');
            char mark = colon < 0 ? ' ' : bar.charAt(0);
            double base = mark == '@' || mark == '~' ? Double.parseDouble(bar.substring(1, colon)) : close;
            String[] values = bar.substring(colon + 1).split("[>*]");
            double open = close;
            double end = switch (values[0]) {
                case "^" -> close + 10;
                case "v" -> close - 10;
                case "=", "-" -> close;
                default -> {
                    open = Double.parseDouble(values[0]);
                    yield Double.parseDouble(values[1]);
                }
            };
            boolean relative = "^v=-".contains(values[0]);
            long volume = values.length == (relative ? 1 : 2) ? 100 : Long.parseLong(values[values.length - 1]);
            LocalDate last = days.getLast();
            if (values[0].equals("-")) {
                days.forEach(this::halt);
            } else if (mark == 'M') {
                // 시가와 종가가 같으면 스팩의 시가가 진행 중인 봉에 섞여도 드러나지 않는다.
                days.stream().filter(day -> !day.equals(last)).forEach(day -> add(day, close, 18000, 9000, 1_000_000));
                add(last, end - 10, open, end, volume);
            } else if (days.size() == 1) {
                add(last, base, open, end, volume);
            } else if (mark == 'h') {
                add(days.getFirst(), base, open, end, volume);
                halt(last);
            } else if (mark == 'd') {
                halt(days.getFirst());
                add(last, base, open, end, volume);
            } else {
                long half = volume / 4;
                boolean second = mark == '~';
                add(days.getFirst(), second ? close : base, open, open, second ? (long) (half * base / open) : half);
                add(last, second ? base : open, end + 5, end, volume - half);
            }
        }

        void add(LocalDate day, double base, double open, double end, long volume) {
            rows.add(new Object[] {day, number(open), number(Math.max(open, end)), number(Math.min(open, end)), number(end),
                    number(end).subtract(number(base)), volume});
            close = end;
        }

        private void halt(LocalDate day) {
            rows.add(new Object[] {day, null, null, null, number(close), 0, 0});
        }

        /** 0.3을 곱한 값의 이진 소수 오차를 없앤다. */
        private static BigDecimal number(double value) {
            return BigDecimal.valueOf(Math.round(value * 10), 1);
        }
    }
}
