package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.softcatch.marketleaders.stock.application.FindMergerDates;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 종목 종류 이력에서 찾는 합병한 날을 실제 PostgreSQL로 확인한다. 종목은 모두 지어냈다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class FindMergerDatesTest {

    private static final String A = "000010";
    private static final String B = "000020";

    @Autowired
    private FindMergerDates mergerDates;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void 스팩이_스팩이_아닌_종류로_바뀐_날을_그날부터_준다() {
        history(A, 1, "SPAC");
        history(A, 5, "COMMON");

        assertThat(mergerDates.on(List.of(A), day(4))).isEmpty();
        assertThat(mergerDates.on(List.of(A), day(5))).containsOnlyKeys(A).containsEntry(A, day(5));
        assertThat(mergerDates.on(List.of(A), day(6))).containsOnlyKeys(A).containsEntry(A, day(5));
    }

    @Test
    void 스팩과_새_종류_사이의_UNKNOWN은_건너뛴다() {
        history(A, 1, "SPAC");
        history(A, 3, "UNKNOWN");
        history(A, 5, "COMMON");

        assertThat(mergerDates.on(List.of(A), day(3))).isEmpty();
        assertThat(mergerDates.on(List.of(A), day(4))).isEmpty();
        assertThat(mergerDates.on(List.of(A), day(5))).containsOnlyKeys(A).containsEntry(A, day(5));
    }

    @Test
    void 합병한_뒤의_법인명_변경과_UNKNOWN은_합병한_날을_바꾸지_않는다() {
        history(A, 1, "SPAC");
        history(A, 3, "COMMON");
        history(A, 5, "COMMON");
        history(A, 7, "UNKNOWN");
        history(A, 8, "COMMON");

        for (int asOf : List.of(3, 5, 7, 8, 9)) {
            assertThat(mergerDates.on(List.of(A), day(asOf))).as("%d일", asOf)
                    .containsOnlyKeys(A).containsEntry(A, day(3));
        }
    }

    @Test
    void 두_번_합병하면_기준_날짜까지의_가장_최근_날을_준다() {
        history(A, 1, "SPAC");
        history(A, 3, "COMMON");
        history(A, 5, "SPAC");
        history(A, 7, "COMMON");

        assertThat(mergerDates.on(List.of(A), day(6))).containsOnlyKeys(A).containsEntry(A, day(3));
        assertThat(mergerDates.on(List.of(A), day(7))).containsOnlyKeys(A).containsEntry(A, day(7));
    }

    @Test
    void 스팩이_아닌_종류면_보통주가_아니어도_합병이다() {
        List<String> types = List.of("REIT", "FUND", "PREFERRED");
        for (String type : types) {
            String code = code(types.indexOf(type) + 1);
            history(code, 1, "SPAC");
            history(code, 4, type);
            assertThat(mergerDates.on(List.of(code), day(9))).as(type)
                    .containsOnlyKeys(code).containsEntry(code, day(4));
        }
    }

    @Test
    void 합병이_아닌_변경과_이력이_없는_종목은_결과에_없다() {
        String renamedSpac = code(1);
        history(renamedSpac, 1, "SPAC");
        history(renamedSpac, 3, "SPAC");
        String returnedSpac = code(2);
        history(returnedSpac, 1, "SPAC");
        history(returnedSpac, 3, "UNKNOWN");
        history(returnedSpac, 4, "SPAC");
        String missingSpac = code(3);
        history(missingSpac, 1, "SPAC");
        history(missingSpac, 3, "UNKNOWN");
        String common = code(4);
        history(common, 1, "COMMON");
        history(common, 3, "COMMON");
        String returnedCommon = code(5);
        history(returnedCommon, 1, "COMMON");
        history(returnedCommon, 3, "UNKNOWN");
        history(returnedCommon, 4, "COMMON");
        String firstUnknown = code(6);
        history(firstUnknown, 1, "UNKNOWN");
        history(firstUnknown, 3, "COMMON");
        String becameSpac = code(7);
        history(becameSpac, 1, "COMMON");
        history(becameSpac, 3, "SPAC");
        String noHistory = code(8);

        assertThat(mergerDates.on(List.of(renamedSpac, returnedSpac, missingSpac, common, returnedCommon, firstUnknown,
                becameSpac, noHistory), day(9))).isEmpty();
    }

    @Test
    void 요청한_종목만_각자의_날짜로_주고_빈_목록이면_비어_있다() {
        history(A, 1, "SPAC");
        history(A, 3, "COMMON");
        history(B, 2, "SPAC");
        history(B, 6, "COMMON");
        history(code(3), 1, "SPAC");
        history(code(3), 4, "COMMON"); // 요청하지 않는다.

        assertThat(mergerDates.on(List.of(B, A), day(9))).containsOnlyKeys(A, B)
                .containsEntry(A, day(3)).containsEntry(B, day(6));
        assertThat(mergerDates.on(List.of(), day(9))).isEmpty();
    }

    @Test
    void 종목이_3000개여도_모두_찾는다() {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " SELECT lpad(n || '0', 6, '0'), 'KR0000000000', '가짜', 'KOSDAQ', 'COMMON'"
                + " FROM generate_series(1, 3000) n");
        jdbc.update("INSERT INTO stock_type_history SELECT stock_code, ?, 'SPAC', '가짜기업인수목적' FROM stock", day(1));
        jdbc.update("INSERT INTO stock_type_history SELECT stock_code, ?, 'COMMON', '가짜 주식회사' FROM stock", day(2));
        List<String> codes = IntStream.rangeClosed(1, 3000).mapToObj(FindMergerDatesTest::code).toList();

        assertThat(mergerDates.on(codes, day(2))).hasSize(3000).containsOnlyKeys(codes)
                .allSatisfy((code, date) -> assertThat(date).isEqualTo(day(2)));
    }

    private void history(String code, int from, String type) {
        jdbc.update("INSERT INTO stock (stock_code, isin_code, name, market, stock_type)"
                + " VALUES (?, 'KR0000000000', '가짜', 'KOSDAQ', 'COMMON') ON CONFLICT DO NOTHING", code);
        // 종류가 같은 행은 법인명만 바뀐 것이라 날짜마다 다른 이름을 넣는다.
        jdbc.update("INSERT INTO stock_type_history VALUES (?, ?, ?, ?)", code, day(from), type,
                type.equals("UNKNOWN") ? null : "가짜 법인 " + from);
    }

    private static String code(int n) {
        return "%05d0".formatted(n);
    }

    private static LocalDate day(int day) {
        return LocalDate.of(2026, 1, day);
    }
}
