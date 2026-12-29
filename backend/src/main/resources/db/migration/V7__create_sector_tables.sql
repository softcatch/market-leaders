CREATE TABLE sector_category (
    category_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        varchar NOT NULL UNIQUE CHECK (name ~ '\S')
);

CREATE TABLE sector (
    sector_id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    category_id bigint  NOT NULL REFERENCES sector_category,
    name        varchar NOT NULL UNIQUE CHECK (name ~ '\S')
);

COMMENT ON COLUMN sector.sector_id IS '산업군 상세 주소에 쓴다. 다시 계산해도 이름이 같으면 바뀌지 않는다';

CREATE TABLE stock_sector (
    stock_code varchar PRIMARY KEY REFERENCES stock,
    sector_id  bigint REFERENCES sector
);

COMMENT ON TABLE stock_sector IS '지금의 분류. 과거 날짜에도 그대로 쓴다. 줄이 없으면 분류표에 없는 종목이다';
COMMENT ON COLUMN stock_sector.sector_id IS 'NULL은 확인했지만 미정';

CREATE TABLE sector_daily (
    sector_id        bigint REFERENCES sector,
    market_scope     varchar CHECK (market_scope IN ('ALL', 'KOSPI', 'KOSDAQ')),
    trade_date       date,
    index_value      numeric CHECK (index_value > 0),
    stock_count      smallint NOT NULL CHECK (stock_count >= 0),
    rs_rating        smallint CHECK (rs_rating BETWEEN 1 AND 99),
    rs_rank          smallint CHECK (rs_rank >= 1),
    top_stock_code   varchar,
    new_high_count   smallint CHECK (new_high_count BETWEEN 0 AND stock_count),
    volume_ratio     numeric CHECK (volume_ratio >= 0),
    above_ma50_count smallint CHECK (above_ma50_count BETWEEN 0 AND stock_count),
    PRIMARY KEY (sector_id, market_scope, trade_date),
    CHECK ((stock_count = 0) = (index_value IS NULL)),
    CHECK ((rs_rating IS NULL) = (rs_rank IS NULL)),
    CHECK (rs_rank IS NULL OR stock_count >= 3)
);

-- 날짜 하나의 전 산업군 조회용. 산업군 하나의 기간 조회는 기본 키가 맡는다.
CREATE INDEX sector_daily_trade_date_idx ON sector_daily (trade_date);

COMMENT ON TABLE sector_daily IS
    '산업군 × 시장 범위 × 날짜. 종목이 없는 날도 행이 있다. 종목 수와 순위는 그날의 서비스 대상으로 구한다';
COMMENT ON COLUMN sector_daily.index_value IS
    '소수 10자리로 반올림한 그룹 지수. 종목이 없는 날은 NULL이고, 다시 생기면 마지막 지수에 이어진다';
COMMENT ON COLUMN sector_daily.top_stock_code IS '대표 종목. 종목 지표가 없는 처음 252거래일은 종목이 있어도 NULL';
COMMENT ON COLUMN sector_daily.new_high_count IS '비율이 아니라 종목 수. 처음 252거래일은 NULL';
COMMENT ON COLUMN sector_daily.volume_ratio IS '소속 종목 거래량 배율의 중앙값';
COMMENT ON COLUMN sector_daily.above_ma50_count IS '비율이 아니라 종목 수. 처음 252거래일은 NULL';
