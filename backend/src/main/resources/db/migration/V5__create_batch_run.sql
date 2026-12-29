CREATE TABLE batch_run (
    trade_date     date PRIMARY KEY,
    status         varchar     NOT NULL CHECK (status IN ('COMPLETED', 'HELD')),
    finished_at    timestamptz NOT NULL,
    release_reason varchar CHECK (release_reason ~ '\S'),
    released_at    timestamptz,
    CHECK ((release_reason IS NULL) = (released_at IS NULL))
);

COMMENT ON TABLE batch_run IS
    '지표 계산과 검사를 끝낸 날짜와 공개 여부. 지표, data_quality_check와 한 트랜잭션으로 저장한다. 계산에 실패한 날짜는 행이 없다';
COMMENT ON COLUMN batch_run.status IS
    'COMPLETED는 공개, HELD는 보류. 보류 이유는 data_quality_check에서 passed가 false인 행이다';
COMMENT ON COLUMN batch_run.finished_at IS '계산과 검사를 끝낸 시각';
COMMENT ON COLUMN batch_run.release_reason IS '보류를 직접 공개한 이유. 직접 공개하지 않았으면 NULL';
COMMENT ON COLUMN batch_run.released_at IS '보류를 직접 공개한 시각. 직접 공개하지 않았으면 NULL';

CREATE TABLE data_quality_check (
    trade_date     date,
    check_name     varchar
        CHECK (check_name IN ('MISSING_STOCK', 'INCONSISTENT_PRICE', 'MARKET_CAP', 'PRICE_ADJUSTMENT')),
    checked_count  integer NOT NULL,
    failed_count   integer NOT NULL,
    passed         boolean NOT NULL,
    failed_samples jsonb   NOT NULL,
    PRIMARY KEY (trade_date, check_name),
    CHECK (failed_count BETWEEN 0 AND checked_count)
);

COMMENT ON TABLE data_quality_check IS '날짜별 정확성 검사 결과. 날짜마다 검사 네 개의 행이 모두 있다';
COMMENT ON COLUMN data_quality_check.checked_count IS
    '검사한 수. MISSING_STOCK은 전날까지 목록에 있던 종목, 나머지는 그날의 시세 행';
COMMENT ON COLUMN data_quality_check.failed_count IS '걸린 수. PRICE_ADJUSTMENT는 그날 생긴 기준가 변경';
COMMENT ON COLUMN data_quality_check.passed IS
    '이 검사가 공개를 막지 않는지. MARKET_CAP과 PRICE_ADJUSTMENT는 걸린 수가 있어도 true다';
COMMENT ON COLUMN data_quality_check.failed_samples IS
    '걸린 종목코드 최대 20개. MISSING_STOCK은 {"stockCode", "hasQuote"}이고 그날 시세가 있는 종목이 먼저 온다';
