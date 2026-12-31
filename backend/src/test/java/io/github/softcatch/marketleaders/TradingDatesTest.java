package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.common.RequestValues;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 기준 날짜 해석, 공통 입력 검증, 오류 응답을 실제 PostgreSQL로 확인한다. 휴장일과 지수 값은 모두 지어냈다. */
@SpringBootTest(properties = "SLACK_WEBHOOK_URL=")
@AutoConfigureRestTestClient
@Import({PostgresTestConfiguration.class, TradingDatesTest.ProbeConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class TradingDatesTest {

    @Autowired
    private FindTradingDates tradingDates;
    @Autowired
    private RestTestClient client;
    @Autowired
    private JdbcTemplate jdbc;

    /**
     * 공개된 날짜는 2025-02-27, 02-28, 03-04, 03-10, 03-14다. 03-05는 보류, 02-26, 03-07, 03-17은 계산 전이다.
     * 02-28과 03-14를 공개해 두어야 02-30이나 2025-3-14를 너그럽게 읽는 잘못이 범위 밖 오류에 가려지지 않는다.
     */
    @BeforeEach
    void 거래일과_공개된_날짜를_둔다() {
        for (String day : List.of("2025-02-26", "2025-02-27", "2025-02-28", "2025-03-04", "2025-03-05", "2025-03-07",
                "2025-03-10", "2025-03-14", "2025-03-17")) {
            jdbc.update("INSERT INTO market_index_daily VALUES ('KOSPI', ?::date, 100), ('KOSDAQ', ?::date, 100)",
                    day, day);
        }
        for (String day : List.of("2025-03-14", "2025-02-27", "2025-03-10", "2025-02-28", "2025-03-04")) {
            jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES (?::date, 'COMPLETED', now())",
                    day);
        }
        jdbc.update("INSERT INTO batch_run (trade_date, status, finished_at) VALUES ('2025-03-05', 'HELD', now())");
    }

    /** 순서대로 생략, 첫날, 마지막 날, 연휴 첫날과 마지막 날이다. */
    @ParameterizedTest
    @CsvSource({", 2025-03-14", "2025-02-27, 2025-02-27", "2025-03-14, 2025-03-14", "2025-03-01, 2025-02-28",
            "2025-03-03, 2025-02-28"})
    void 생략하면_최근_날짜_거래일이면_그날_휴장일이면_바로_앞_거래일이다(String date, LocalDate asOf) {
        assertThat(tradingDates.resolve(date)).isEqualTo(asOf);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2025-3-14", "20250314", "abc", "", "2025-02-30", "+12025-01-01"})
    void 형식이_틀리거나_없는_날짜는_date도_from과_to도_DATE_001이다(String value) {
        assertFailure(400, "DATE-001", "/probe/date?date={value}", value);
        assertFailure(400, "DATE-001", "/probe/from-to?value={value}", value);
    }

    /** 02-26은 첫날보다 앞인 거래일, 03-18은 최근 날짜보다 뒤인 휴장일이다. */
    @ParameterizedTest
    @ValueSource(strings = {"2025-02-26", "2025-03-18"})
    void 고를_수_있는_범위_밖은_DATE_001이다(String date) {
        assertFailure(400, "DATE-001", "/probe/date?date={date}", date);
    }

    /** 순서대로 보류된 날, 그 뒤의 휴장일, 계산 전인 날, 최근 날짜보다 뒤인 거래일이다. */
    @ParameterizedTest
    @ValueSource(strings = {"2025-03-05", "2025-03-06", "2025-03-07", "2025-03-17"})
    void 계산이_끝나지_않은_거래일은_앞_날짜로_답하지_않고_DATE_002다(String date) {
        assertFailure(400, "DATE-002", "/probe/date?date={date}", date);
    }

    @Test
    void 거래일_목록은_공개된_날짜만_오래된_순서로_한_번씩_준다() {
        client.get().uri("/api/trading-dates").exchange()
                .expectStatus().isOk()
                .expectBody().json("""
                        {"success": true, "asOf": "2025-03-14",
                         "data": {"dates": ["2025-02-27", "2025-02-28", "2025-03-04", "2025-03-10", "2025-03-14"]}}
                        """, JsonCompareMode.STRICT);
    }

    @Test
    void 공개된_날짜가_하나도_없으면_DATE_002이고_형식이_틀리면_DATE_001이_먼저다() {
        jdbc.update("DELETE FROM batch_run WHERE status = 'COMPLETED'");

        assertFailure(400, "DATE-002", "/api/trading-dates");
        assertFailure(400, "DATE-002", "/probe/date");
        assertFailure(400, "DATE-002", "/probe/date?date=2025-03-04");
        assertFailure(400, "DATE-001", "/probe/date?date=2025-02-30");
    }

    @ParameterizedTest
    @CsvSource({", ALL", "ALL, ALL", "KOSPI, KOSPI", "KOSDAQ, KOSDAQ"})
    void 시장을_생략하면_ALL이고_허용한_값은_그대로_쓴다(String market, String expected) {
        assertThat(RequestValues.market(market)).isEqualTo(expected);
    }

    /** 마지막은 필수 값이 빠진 요청이다. 첫 구현에서는 400에 본문이 없었다. */
    @ParameterizedTest
    @ValueSource(strings = {"?market=NYSE", "?market=kospi", "?market=", ""})
    void 허용하지_않은_시장과_빠진_필수_값은_COMMON_001이다(String query) {
        assertFailure(400, "COMMON-001", "/probe/market" + query);
    }

    @Test
    void 예상하지_못한_예외는_COMMON_002이고_원인은_로그에만_남는다(CapturedOutput output) {
        assertFailure(500, "COMMON-002", "/probe/unexpected");

        assertThat(output).contains(ProbeController.CAUSE);
    }

    private void assertFailure(int status, String code, String uri, Object... values) {
        byte[] body = client.get().uri(uri, values).exchange()
                .expectStatus().isEqualTo(status)
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo(code)
                .jsonPath("$.error.message").isNotEmpty()
                .returnResult().getResponseBody();
        assertThat(new String(body, StandardCharsets.UTF_8))
                .doesNotContain("Exception", "java.", "parse", "SELECT", "/srv/");
    }

    static class ProbeConfiguration {

        @Bean
        ProbeController probeController() {
            return new ProbeController() {};
        }
    }

    /** date를 받는 조회 API가 아직 없어 대신 쓴다. abstract라 다른 테스트가 띄운 앱의 자동 검색에 걸리지 않는다. */
    @RestController
    abstract static class ProbeController {

        static final String CAUSE = "SELECT fake FROM stock at /srv/fake/Probe";

        @Autowired
        private FindTradingDates tradingDates;

        @GetMapping("/probe/date")
        String date(@RequestParam(required = false) String date) {
            return tradingDates.resolve(date).toString();
        }

        @GetMapping("/probe/from-to")
        String fromTo(@RequestParam String value) {
            return RequestValues.date(value).toString();
        }

        @GetMapping("/probe/market")
        String market(@RequestParam String market) {
            return RequestValues.market(market);
        }

        @GetMapping("/probe/unexpected")
        String unexpected() {
            throw new IllegalStateException(CAUSE);
        }
    }
}
