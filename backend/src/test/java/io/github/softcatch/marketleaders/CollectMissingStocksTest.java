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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** 월말 목록에 없던 종목의 추가 조회를 실제 PostgreSQL로 확인한다. 종목과 시세는 모두 지어냈다. */
@SpringBootTest
@Import({PostgresTestConfiguration.class, CollectMarketDataTest.Fakes.class})
class CollectMissingStocksTest {

    private static final LocalDate DEC_29 = LocalDate.of(2025, 12, 29);
    private static final LocalDate DEC_30 = LocalDate.of(2025, 12, 30);
    private static final LocalDate MON = LocalDate.of(2026, 1, 5);
    private static final LocalDate TUE = LocalDate.of(2026, 1, 6);
    private static final LocalDate WED = LocalDate.of(2026, 1, 7);
    private static final LocalDate THU = LocalDate.of(2026, 1, 8);
    private static final LocalDate FRI = LocalDate.of(2026, 1, 9);

    /** 거래된 날에는 상장종목 목록에도 있는 종목. 나머지는 어느 목록에도 없다. */
    private static final Set<String> LISTED = Set.of("000110", "000120", "000130");

    /** 월말 목록(12월 30일, 1월 7일)에 없는 종목과 거래된 날. 000010은 날마다 거래되고 목록에도 있다. */
    private final Map<String, List<LocalDate>> traded = new TreeMap<>(Map.of(
            "000110", List.of(DEC_29), // 보통주
            "000120", List.of(DEC_29), // 스팩
            "000130", List.of(DEC_29, MON, TUE), // 먼저 끝난 종목의 마지막 날 목록에도 있다.
            "000140", List.of(DEC_29), // 마지막 날 목록에도 없다.
            "000115", List.of(MON), // 우선주
            "900110", List.of(MON),
            "950110", List.of(MON)));

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private FakeClient api;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 월말_목록에_없는_종목을_둔다() {
        api.reset();
        api.tradingDays("100.5", DEC_29, DEC_30, MON, TUE, WED, THU, FRI);
        api.stockQuotes = date -> tradedOn(date).map(code -> quote(date, code, "시세이름", Market.KOSPI)).toList();
        api.listed = date -> tradedOn(date).filter(code -> code.equals("000010") || LISTED.contains(code))
                .map(code -> new ListedStock(date, code, "KR7" + code + "000", "목록" + date, Market.KOSPI,
                        code.equals("000120") ? "가짜제1호기업인수목적 주식회사" : "가짜 주식회사")).toList();
    }

    @AfterEach
    void 저장한_것을_지운다() {
        jdbc.execute("TRUNCATE market_index_daily, collection_log, stock CASCADE");
    }

    @Test
    void 마지막_시세_날짜의_목록을_한_번씩만_더_받아_종류를_채우고_없으면_그대로_둔다() {
        collect.run(DEC_29, WED);

        // 추가 조회는 최근 날짜부터 한다. 같은 날짜가 마지막인 종목이 셋이어도 한 번이고, 우선주와 900, 950만 끝난 월요일은 부르지 않는다.
        assertThat(api.listedCalls).containsExactly(DEC_30, WED, TUE, DEC_29);
        assertThat(completed("LISTED_STOCK")).containsExactly(DEC_29, DEC_30, TUE, WED);
        assertThat(stocks()).containsExactly(
                "000010 목록2026-01-07 COMMON 2026-01-07", // 더 최신 목록의 값
                "000110 목록2025-12-29 COMMON 2025-12-29",
                "000115 시세이름 PREFERRED",
                "000120 목록2025-12-29 SPAC 2025-12-29",
                "000130 목록2026-01-06 COMMON 2026-01-06",
                "000140 시세이름 UNKNOWN",
                "900110 시세이름 UNKNOWN",
                "950110 시세이름 UNKNOWN");

        api.listedCalls.clear();
        collect.run(DEC_29, WED);
        assertThat(api.listedCalls).isEmpty();

        traded.put("000140", List.of(DEC_29, THU)); // 더 최근 시세가 생기면 그 날짜로 다시 찾는다.
        collect.run(THU, FRI);
        assertThat(api.listedCalls).containsExactly(FRI, THU);
        assertThat(stocks()).contains("000140 시세이름 UNKNOWN");
    }

    @Test
    void 추가_조회에서_한도를_넘으면_바로_멈추고_다음_실행이_다른_기간이어도_이어서_찾아_멈추지_않은_것과_같다() {
        var normal = api.listed;
        api.listed = date -> {
            if (api.listedCalls.size() == 4) { // 두 번째 추가 조회. 클라이언트가 응답 코드 22를 바꿔 던지는 예외
                throw new MarketDataUnavailableException("가짜 한도 초과");
            }
            return normal.apply(date);
        };

        assertThatThrownBy(() -> collect.run(DEC_29, WED)).isInstanceOf(MarketDataUnavailableException.class);
        assertThat(api.listedCalls).containsExactly(DEC_30, WED, TUE, DEC_29);
        assertThat(completed("STOCK_QUOTE")).containsExactly(DEC_29, DEC_30, MON, TUE, WED);
        assertThat(stocks()).contains("000110 시세이름 UNKNOWN", "000130 목록2026-01-06 COMMON 2026-01-06");

        api.listedCalls.clear();
        api.listed = normal;
        collect.run(THU, FRI);
        assertThat(api.listedCalls).containsExactly(FRI, DEC_29);
        assertThat(stocks()).contains("000110 목록2025-12-29 COMMON 2025-12-29",
                "000130 목록2026-01-06 COMMON 2026-01-06");
    }

    @Test
    void 월말_목록이나_시세가_실패해도_추가_조회까지_하고_0건인_추가_조회도_함께_알리며_다음에_다시_받는다() {
        var listed = api.listed;
        var stockQuotes = api.stockQuotes;
        api.listed = date -> {
            if (date.equals(DEC_30)) {
                throw new IncompleteDataException("가짜 건수 다름");
            }
            return date.equals(DEC_29) ? List.of() : listed.apply(date);
        };
        api.stockQuotes = date -> date.equals(MON) ? List.of() : stockQuotes.apply(date);

        assertThatThrownBy(() -> collect.run(DEC_29, WED)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContainingAll("2025-12-30", "2026-01-05", "2025-12-29");
        assertThat(api.listedCalls).containsExactly(DEC_30, WED, TUE, DEC_29);
        assertThat(completed("LISTED_STOCK")).containsExactly(TUE, WED);
        assertThat(stocks()).contains("000110 시세이름 UNKNOWN", "000130 목록2026-01-06 COMMON 2026-01-06");

        api.listedCalls.clear();
        api.listed = listed;
        api.stockQuotes = stockQuotes;
        collect.run(DEC_29, WED);
        assertThat(api.listedCalls).containsExactly(DEC_30, DEC_29);
        assertThat(stocks()).contains("000110 목록2025-12-29 COMMON 2025-12-29");
    }

    @Test
    void 월말_목록이_실패한_날이_마지막_시세_날짜여도_한_번만_부르고_한_번만_알리며_다음_실행이_다른_기간이어도_받는다() {
        traded.put("000110", List.of(DEC_30));
        var listed = api.listed;
        api.listed = date -> {
            if (date.equals(DEC_30)) {
                throw new IncompleteDataException("가짜 건수 다름");
            }
            return listed.apply(date);
        };

        assertThatThrownBy(() -> collect.run(DEC_29, WED)).isInstanceOf(IncompleteDataException.class)
                .hasMessage("완료하지 못한 날짜: LISTED_STOCK 2025-12-30 (가짜 건수 다름)");
        assertThat(api.listedCalls).containsExactly(DEC_30, WED, TUE, DEC_29);
        assertThat(stocks()).contains("000110 시세이름 UNKNOWN");

        api.listedCalls.clear();
        api.listed = listed;
        collect.run(THU, FRI);
        assertThat(api.listedCalls).containsExactly(FRI, DEC_30);
        assertThat(stocks()).contains("000110 목록2025-12-30 COMMON 2025-12-30");
    }

    private Stream<String> tradedOn(LocalDate date) {
        return Stream.concat(Stream.of("000010"),
                traded.keySet().stream().filter(code -> traded.get(code).contains(date)));
    }

    private List<String> stocks() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, name, stock_type, last_listed_on)"
                + " FROM stock ORDER BY stock_code", String.class);
    }

    private List<LocalDate> completed(String dataset) {
        return jdbc.queryForList("SELECT base_date FROM collection_log WHERE dataset = ? ORDER BY 1",
                LocalDate.class, dataset);
    }
}
