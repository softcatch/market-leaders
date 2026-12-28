CREATE TABLE stock_type_history (
    stock_code       varchar REFERENCES stock,
    valid_from       date,
    stock_type       varchar NOT NULL
        CHECK (stock_type IN ('COMMON', 'PREFERRED', 'SPAC', 'REIT', 'FUND', 'UNKNOWN')),
    corporation_name varchar,
    PRIMARY KEY (stock_code, valid_from),
    CHECK (corporation_name IS NOT NULL OR stock_type = 'UNKNOWN')
);

COMMENT ON TABLE stock_type_history IS
    '종류나 법인명이 바뀐 날에만 행이 있다. 다음 행 전날까지 유효하고, 첫 행보다 앞선 날의 종류는 모른다';
COMMENT ON COLUMN stock_type_history.stock_type IS '그날의 종류. UNKNOWN은 목록에서 빠진 날부터';

-- LISTED_STOCK은 월말 목록만 받던 때의 기록이 남아 있어 그대로 둔다.
ALTER TABLE collection_log
    DROP CONSTRAINT collection_log_dataset_check,
    ADD CONSTRAINT collection_log_dataset_check
        CHECK (dataset IN ('LISTED_STOCK', 'STOCK_QUOTE', 'STOCK_TYPE_HISTORY'));
