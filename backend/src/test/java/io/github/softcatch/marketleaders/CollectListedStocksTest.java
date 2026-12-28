package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.softcatch.marketleaders.CollectMarketDataTest.FakeClient;
import io.github.softcatch.marketleaders.collector.application.CollectMarketData;
import io.github.softcatch.marketleaders.collector.domain.CollectionLockLostException;
import io.github.softcatch.marketleaders.collector.domain.IncompleteDataException;
import io.github.softcatch.marketleaders.collector.domain.ListedStock;
import io.github.softcatch.marketleaders.collector.domain.Market;
import io.github.softcatch.marketleaders.collector.domain.MarketDataUnavailableException;
import java.time.LocalDate;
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
import org.springframework.jdbc.core.JdbcTemplate;

/** 종목 목록 수집을 실제 PostgreSQL로 확인한다. 종목은 펀드 코드 3개를 빼고 모두 지어냈다. */
@SpringBootTest
@Import({PostgresTestConfiguration.class, CollectMarketDataTest.Fakes.class})
@ExtendWith(OutputCaptureExtension.class)
class CollectListedStocksTest {

    private static final LocalDate START = LocalDate.of(2025, 11, 1);
    private static final LocalDate NOV_27 = LocalDate.of(2025, 11, 27);
    private static final LocalDate NOV_28 = LocalDate.of(2025, 11, 28);
    private static final LocalDate DEC_29 = LocalDate.of(2025, 12, 29);
    private static final LocalDate DEC_30 = LocalDate.of(2025, 12, 30);
    private static final LocalDate JAN_5 = LocalDate.of(2026, 1, 5);
    private static final LocalDate JAN_6 = LocalDate.of(2026, 1, 6);
    private static final LocalDate END = LocalDate.of(2026, 1, 10);

    @Autowired
    private CollectMarketData collect;
    @Autowired
    private FakeClient api;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void 석_달에_이틀씩_거래일을_둔다() {
        api.reset();
        api.tradingDays("100.5", NOV_27, NOV_28, DEC_29, DEC_30, JAN_5, JAN_6);
    }

    @AfterEach
    void 저장한_것을_지운다() {
        jdbc.execute("TRUNCATE market_index_daily, collection_log, stock CASCADE");
    }

    // ---- 구분

    @Test
    void 종류를_구분해_저장하고_코넥스는_뺀다() {
        api.listed = date -> List.of(
                stock(date, "000010", "가짜전자", Market.KOSPI, "가짜전자 주식회사"),
                stock(date, "0004Y0", "메리츠가짜", Market.KOSDAQ, "메리츠가짜 주식회사"),
                stock(date, "000020", "아인스팩가짜", Market.KOSDAQ, "아인스팩가짜 주식회사"),
                stock(date, "000015", "가짜전자우", Market.KOSPI, "가짜전자 주식회사"),
                stock(date, "000030", "가짜1호", Market.KOSDAQ, "가짜제1호기업인수목적 주식회사"),
                stock(date, "000040", "가짜부동산", Market.KOSPI, "가짜위탁관리부동산투자회사"),
                stock(date, "088980", "가짜펀드1", Market.KOSPI, "가짜인프라투융자회사"),
                stock(date, "000060", "가짜펀드2", Market.KOSPI, "가짜1호선박투자회사"),
                stock(date, "000050", "가짜코넥스", Market.KONEX, "가짜코넥스 주식회사"));

        collect.run(NOV_27, NOV_27);

        assertThat(stocks()).containsExactlyInAnyOrder(
                "000010 KR7000010000 가짜전자 KOSPI COMMON 2025-11-27",
                "0004Y0 KR70004Y0000 메리츠가짜 KOSDAQ COMMON 2025-11-27",
                "000020 KR7000020000 아인스팩가짜 KOSDAQ COMMON 2025-11-27",
                "000015 KR7000015000 가짜전자우 KOSPI PREFERRED 2025-11-27",
                "000030 KR7000030000 가짜1호 KOSDAQ SPAC 2025-11-27",
                "000040 KR7000040000 가짜부동산 KOSPI REIT 2025-11-27",
                "088980 KR7088980000 가짜펀드1 KOSPI FUND 2025-11-27",
                "000060 KR7000060000 가짜펀드2 KOSPI FUND 2025-11-27");
        assertThat(jdbc.queryForList("SELECT concat_ws(' ', dataset, base_date, received_count, saved_count,"
                + " completed_at = timestamptz '2026-01-09 15:30:00Z') FROM collection_log WHERE dataset = 'LISTED_STOCK'",
                String.class))
                .containsExactly("LISTED_STOCK 2025-11-27 9 8 t");
    }

    @Test
    void 하루치_2900종목을_한_번에_저장한다() {
        api.listed = date -> IntStream.rangeClosed(1, 2900)
                .mapToObj(i -> stock(date, "%05d0".formatted(i), "가짜" + i, Market.KOSDAQ, "가짜 주식회사")).toList();

        collect.run(NOV_27, NOV_27);

        assertThat(stocks()).isEqualTo(IntStream.rangeClosed(1, 2900).mapToObj(
                i -> "%1$05d0 KR7%1$05d0000 가짜%1$d KOSDAQ COMMON 2025-11-27".formatted(i)).toList());
        assertThat(completed()).containsExactly(NOV_27);
    }

    @Test
    void 법인명_때문에_처음_펀드가_된_종목만_한_번_알린다(CapturedOutput output) {
        jdbc.update("INSERT INTO stock VALUES ('700030', 'KR3', '시세만있던종목', 'KOSPI', 'UNKNOWN', NULL),"
                + " ('700040', 'KR4', '옛기준보통주', 'KOSPI', 'COMMON', '2025-11-28'),"
                + " ('700050', 'KR5', '이미펀드', 'KOSPI', 'FUND', '2025-10-31'),"
                + " ('700060', 'KR6', '더최신목록', 'KOSPI', 'COMMON', '2026-02-27'),"
                + " ('415640', 'KR7', '제외목록', 'KOSPI', 'COMMON', '2025-10-31')");
        api.listed = date -> List.of(
                stock(date, "700010", "가짜가", Market.KOSPI, "가짜1호선박투자회사"),
                stock(date, "700020", "가짜나", Market.KOSPI, "가짜기반시설투융자회사"),
                stock(date, "700030", "가짜다", Market.KOSPI, "가짜2호선박투자회사"),
                stock(date, "700040", "가짜라", Market.KOSPI, "가짜3호선박투자회사"),
                stock(date, "700050", "가짜마", Market.KOSPI, "가짜4호선박투자회사"),
                stock(date, "700060", "가짜바", Market.KOSPI, "가짜5호선박투자회사"),
                stock(date, "700070", "가짜투자회사", Market.KOSPI, "가짜전자 주식회사"),
                stock(date, "700080", "가짜사", Market.KOSPI, "가짜위탁관리부동산투자회사"),
                stock(date, "700095", "가짜아우", Market.KOSPI, "가짜6호선박투자회사"),
                stock(date, "088980", "가짜자", Market.KOSPI, "가짜인프라투융자회사"),
                stock(date, "415640", "가짜차", Market.KOSPI, "가짜인프라투융자회사"));

        collect.run(START, END); // 세 번 받는다.

        assertThat(List.of("700010", "700020", "700030", "700040"))
                .allSatisfy(code -> assertThat(warnings(output, code)).as(code).isEqualTo(1));
        assertThat(List.of("700050", "700060", "700070", "700080", "700095", "088980", "415640"))
                .allSatisfy(code -> assertThat(warnings(output, code)).as(code).isZero());
        assertThat(stocks()).contains("700040 KR7700040000 가짜라 KOSPI FUND 2026-01-06",
                "700060 KR6 더최신목록 KOSPI COMMON 2026-02-27");
    }

    private static long warnings(CapturedOutput output, String code) {
        return output.getAll().lines().filter(line -> line.contains("WARN") && line.contains(code)).count();
    }

    // ---- 받을 날짜와 다시 받기

    @Test
    void 달마다_마지막_거래일을_오름차순으로_받고_완료한_날짜는_다시_부르지_않는다() {
        collect.run(START, END);
        assertThat(api.listedCalls).containsExactly(NOV_28, DEC_30, JAN_6);

        api.listedCalls.clear();
        collect.run(START, END);
        assertThat(api.listedCalls).isEmpty();

        collect.run(NOV_27, NOV_27); // 하루만 지정하면 월말이 아니어도 받는다.
        assertThat(api.listedCalls).containsExactly(NOV_27);
    }

    @Test
    void 완료_기록을_지우고_다시_받아도_행이_늘지_않는다() {
        collect.run(DEC_30, DEC_30);
        List<String> first = stocks();
        assertThat(first).hasSize(1);

        jdbc.update("DELETE FROM collection_log");
        collect.run(DEC_30, DEC_30);

        assertThat(api.listedCalls).containsExactly(DEC_30, DEC_30);
        assertThat(stocks()).isEqualTo(first);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 받는_순서와_상관없이_최신_값이_남고_상장폐지를_구분할_수_있다(boolean oldListFirst) {
        api.tradingDays("100.5", NOV_28, DEC_30); // 두 실행 사이에 빠진 거래일이 없게 한다.
        jdbc.update("INSERT INTO stock VALUES ('000030', 'KR0', '임시', 'KOSPI', 'UNKNOWN', NULL),"
                + " ('000040', 'KR7000040000', '목록에없음', 'KOSPI', 'UNKNOWN', NULL)");
        api.listed = date -> date.equals(NOV_28)
                ? List.of(new ListedStock(date, "000010", "KR7999999999", "옛이름", Market.KOSDAQ, "가짜기업인수목적"),
                        stock(date, "000020", "사라진종목", Market.KOSPI, "가짜나"),
                        stock(date, "000030", "찾은종목", Market.KOSDAQ, "가짜다"))
                : List.of(stock(date, "000010", "새이름", Market.KOSPI, "가짜가"));

        LocalDate first = oldListFirst ? NOV_28 : DEC_30;
        LocalDate second = oldListFirst ? DEC_30 : NOV_28;
        collect.run(first, first);
        collect.run(second, second);

        assertThat(stocks()).containsExactly(
                "000010 KR7000010000 새이름 KOSPI COMMON 2025-12-30",
                "000020 KR7000020000 사라진종목 KOSPI COMMON 2025-11-28",
                "000030 KR7000030000 찾은종목 KOSDAQ COMMON 2025-11-28",
                "000040 KR7000040000 목록에없음 KOSPI UNKNOWN");
        // 상장폐지 기준. 이 구분을 쓰는 기능은 아직 없다.
        assertThat(jdbc.queryForList("SELECT stock_code FROM stock WHERE last_listed_on < (SELECT max(base_date)"
                + " FROM collection_log WHERE dataset = 'LISTED_STOCK') ORDER BY 1", String.class))
                .containsExactly("000020", "000030");
    }

    // ---- 실패

    @Test
    void 빠졌거나_0건인_날짜는_건너뛰고_끝에_모두_알리며_다음에_그_날짜만_받는다() {
        var normal = api.listed;
        api.listed = date -> {
            if (date.equals(NOV_28)) {
                throw new IncompleteDataException("가짜 누락");
            }
            return date.equals(DEC_30) ? List.of() : normal.apply(date);
        };

        assertThatThrownBy(() -> collect.run(START, END)).isInstanceOf(IncompleteDataException.class)
                .hasMessageContainingAll("2025-11-28", "2025-12-30");
        assertThat(api.listedCalls).containsExactly(NOV_28, DEC_30, JAN_6);
        assertThat(completed()).containsExactly(JAN_6);

        api.listedCalls.clear();
        api.listed = normal;
        collect.run(START, END);
        assertThat(api.listedCalls).containsExactly(NOV_28, DEC_30);
        assertThat(completed()).containsExactly(NOV_28, DEC_30, JAN_6);
    }

    @ParameterizedTest
    @ValueSource(classes = {MarketDataUnavailableException.class, CollectionLockLostException.class})
    void 출처를_쓸_수_없거나_잠금을_잃으면_바로_멈추고_완료한_날짜는_남는다(Class<? extends Exception> failure) {
        api.listed = date -> {
            if (date.equals(DEC_30)) {
                if (failure == MarketDataUnavailableException.class) {
                    throw new MarketDataUnavailableException("가짜 장애");
                }
                jdbc.queryForList("SELECT pg_terminate_backend(pid, 5000) FROM pg_locks WHERE locktype = 'advisory'");
            }
            return List.of(codeOf(date));
        };

        assertThatThrownBy(() -> collect.run(START, END)).isInstanceOf(failure);

        assertThat(api.listedCalls).containsExactly(NOV_28, DEC_30);
        assertThat(api.stockQuoteCalls).isEmpty();
        assertThat(completed()).containsExactly(NOV_28);
        assertThat(stocks()).singleElement().asString().startsWith("000110 ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"stock ADD CONSTRAINT fake_failure CHECK (stock_code <> '000120')",
            "collection_log ADD CONSTRAINT fake_failure CHECK (base_date <> '2025-12-30')"})
    void 저장_중_실패하면_그_날짜의_종목과_완료_기록과_펀드_로그가_모두_남지_않는다(String constraint, CapturedOutput output) {
        api.listed = date -> List.of(stock(date, "9%02d000".formatted(date.getMonthValue()), "가짜", Market.KOSPI,
                "가짜선박투자회사"), codeOf(date));
        jdbc.execute("ALTER TABLE " + constraint);
        try {
            assertThatThrownBy(() -> collect.run(START, END)).hasStackTraceContaining("fake_failure");
        } finally {
            jdbc.execute("ALTER TABLE " + constraint.split(" ")[0] + " DROP CONSTRAINT fake_failure");
        }

        assertThat(api.stockQuoteCalls).isEmpty();
        assertThat(completed()).contains(NOV_28).doesNotContain(DEC_30);
        assertThat(stocks()).anyMatch(row -> row.startsWith("000110 "))
                .noneMatch(row -> row.startsWith("000120 ") || row.startsWith("912000 "));
        assertThat(warnings(output, "911000")).isEqualTo(1);
        assertThat(warnings(output, "912000")).isZero();
    }

    /** 달마다 코드가 다른 종목. 11월은 000110, 12월은 000120이다. */
    private static ListedStock codeOf(LocalDate date) {
        return stock(date, "000%02d0".formatted(date.getMonthValue()), "가짜", Market.KOSPI, "가짜 주식회사");
    }

    private static ListedStock stock(LocalDate date, String code, String name, Market market, String corporation) {
        return new ListedStock(date, code, "KR7" + code + "000", name, market, corporation);
    }

    private List<String> stocks() {
        return jdbc.queryForList("SELECT concat_ws(' ', stock_code, isin_code, name, market, stock_type, last_listed_on)"
                + " FROM stock ORDER BY stock_code", String.class);
    }

    private List<LocalDate> completed() {
        return jdbc.queryForList("SELECT base_date FROM collection_log WHERE dataset = 'LISTED_STOCK' ORDER BY 1",
                LocalDate.class);
    }
}
