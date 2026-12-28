package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 수집 테이블의 제약을 실제 PostgreSQL로 확인한다. 값은 모두 가짜다. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class CollectorTablesTest {

    private static final String NOT_NULL = "23502";
    private static final String FOREIGN_KEY = "23503";
    private static final String UNIQUE = "23505";
    private static final String CHECK = "23514";

    // 거래량 등은 int 범위를 넘고, 가격은 소수점이 있는 정상 행이다.
    private static final Map<String, Map<String, String>> ROWS = Map.of(
            "stock", row("stock_code=000001", "isin_code=KR0000000001", "name=가짜종목", "market=KOSPI",
                    "stock_type=COMMON", "last_listed_on=2026-01-02"),
            "market_index_daily", row("index_code=KOSPI", "trade_date=2026-01-02", "close_value=1234.56"),
            "daily_price", row("stock_code=000001", "trade_date=2026-01-02", "market=KOSPI", "open_price=100.25",
                    "high_price=110.5", "low_price=90.75", "close_price=105.25", "price_change=-1.25",
                    "volume=3000000000", "trading_value=3000000001", "listed_shares=3000000002",
                    "market_cap=3000000003"),
            "stock_type_history", row("stock_code=000001", "valid_from=2026-01-02", "stock_type=COMMON",
                    "corporation_name=가짜종목 주식회사"),
            "collection_log", row("dataset=STOCK_QUOTE", "base_date=2026-01-02", "received_count=10",
                    "saved_count=9", "completed_at=2026-01-03T01:00:00Z"));

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            stock              | stock_code
            market_index_daily | index_code, trade_date
            daily_price        | stock_code, trade_date
            stock_type_history | stock_code, valid_from
            collection_log     | dataset, base_date
            """)
    void 마이그레이션한_테이블의_열과_기본_키가_정한_것과_같다(String table, String key) {
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns"
                + " WHERE table_schema = current_schema() AND table_name = ?", String.class, table))
                .containsExactlyInAnyOrderElementsOf(ROWS.get(table).keySet());
        assertThat(jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                + " WHERE contype = 'p' AND conrelid = to_regclass(?)", String.class, table))
                .containsExactly("PRIMARY KEY (" + key + ")");
    }

    @ParameterizedTest
    @ValueSource(strings = {"stock", "market_index_daily", "daily_price", "stock_type_history", "collection_log"})
    void 정상_행은_값_그대로_저장되고_같은_키는_거절된다(String table) {
        insertParent(table);
        insert(table, Map.of());

        String where = ROWS.get(table).entrySet().stream()
                .map(e -> e.getKey() + " = '" + e.getValue() + "'").collect(Collectors.joining(" AND "));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + where, Long.class)).isOne();
        assertRejected(UNIQUE, table, Map.of());
    }

    @ParameterizedTest
    @CsvSource({
        "stock, stock_code", "stock, isin_code", "stock, name", "stock, market", "stock, stock_type",
        "market_index_daily, index_code", "market_index_daily, trade_date", "market_index_daily, close_value",
        "daily_price, stock_code", "daily_price, trade_date", "daily_price, market", "daily_price, close_price",
        "daily_price, price_change", "daily_price, volume", "daily_price, trading_value",
        "daily_price, listed_shares", "daily_price, market_cap",
        "stock_type_history, stock_code", "stock_type_history, valid_from", "stock_type_history, stock_type",
        "collection_log, dataset", "collection_log, base_date", "collection_log, received_count",
        "collection_log, saved_count", "collection_log, completed_at"
    })
    void 필수_열의_NULL은_거절된다(String table, String column) {
        insertParent(table);
        assertRejected(NOT_NULL, table, row(column));
    }

    @ParameterizedTest
    @CsvSource({
        "stock, last_listed_on", "daily_price, open_price", "daily_price, high_price", "daily_price, low_price"
    })
    void 비어_있을_수_있는_열에는_NULL이_들어간다(String table, String column) {
        insertParent(table);
        insert(table, row(column));
    }

    @ParameterizedTest
    @CsvSource({
        "stock, market=KOSDAQ", "stock, stock_type=PREFERRED", "stock, stock_type=SPAC", "stock, stock_type=REIT",
        "stock, stock_type=FUND", "stock, stock_type=UNKNOWN", "market_index_daily, index_code=KOSDAQ",
        "daily_price, market=KOSDAQ", "collection_log, dataset=LISTED_STOCK",
        "collection_log, dataset=STOCK_TYPE_HISTORY", "stock_type_history, stock_type=UNKNOWN;corporation_name",
        "stock_type_history, stock_type=SPAC",
        "collection_log, saved_count=0", "collection_log, saved_count=10"
    })
    void 허용한_값은_들어간다(String table, String changes) {
        insertParent(table);
        insert(table, row(changes.split(";")));
    }

    @ParameterizedTest
    @CsvSource({
        "stock, market=KONEX", "stock, stock_type=ETF", "stock_type_history, stock_type=ETF", "market_index_daily, index_code=KONEX",
        "daily_price, market=KONEX", "daily_price, open_price=0", "daily_price, high_price=0",
        "daily_price, low_price=0", "collection_log, dataset=OTHER", "collection_log, saved_count=-1",
        "collection_log, saved_count=11", "collection_log, received_count=0;saved_count=0"
    })
    void 허용하지_않은_값은_거절된다(String table, String changes) {
        insertParent(table);
        assertRejected(CHECK, table, row(changes.split(";")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"daily_price", "stock_type_history"})
    void 종목이_없는_시세와_이력은_거절된다(String table) {
        assertRejected(FOREIGN_KEY, table, Map.of());
    }

    @Test
    void 일별_시세에_거래일_인덱스가_있다() {
        assertThat(jdbc.queryForList("SELECT indexdef FROM pg_indexes"
                + " WHERE schemaname = current_schema() AND tablename = 'daily_price'", String.class))
                .anyMatch(definition -> definition.endsWith("(trade_date)"));
    }

    private void insertParent(String table) {
        if (table.equals("daily_price") || table.equals("stock_type_history")) {
            insert("stock", Map.of());
        }
    }

    private void insert(String table, Map<String, String> changes) {
        Map<String, String> row = new LinkedHashMap<>(ROWS.get(table));
        row.putAll(changes);
        String values = row.values().stream().map(value -> value == null ? "NULL" : "'" + value + "'")
                .collect(Collectors.joining(", "));
        jdbc.execute("INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES (" + values + ")");
    }

    private void assertRejected(String sqlState, String table, Map<String, String> changes) {
        assertThatThrownBy(() -> insert(table, changes)).rootCause()
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(sqlState));
    }

    /** "열=값"을 행으로 바꾼다. "열"만 쓰면 NULL이다. */
    private static Map<String, String> row(String... columns) {
        Map<String, String> row = new LinkedHashMap<>();
        Arrays.stream(columns).map(column -> column.split("=", 2))
                .forEach(pair -> row.put(pair[0], pair.length == 1 ? null : pair[1]));
        return row;
    }
}
