CREATE TABLE stock (
    stock_code     varchar PRIMARY KEY,
    isin_code      varchar NOT NULL,
    name           varchar NOT NULL,
    market         varchar NOT NULL CHECK (market IN ('KOSPI', 'KOSDAQ')),
    stock_type     varchar NOT NULL
        CHECK (stock_type IN ('COMMON', 'PREFERRED', 'SPAC', 'REIT', 'FUND', 'UNKNOWN')),
    last_listed_on date
);

COMMENT ON COLUMN stock.market IS '현재 시장';
COMMENT ON COLUMN stock.last_listed_on IS
    '상장종목정보에서 마지막으로 확인한 날. NULL은 한 번도 없던 종목이며 상장폐지가 아니다';

CREATE TABLE market_index_daily (
    index_code  varchar CHECK (index_code IN ('KOSPI', 'KOSDAQ')),
    trade_date  date,
    close_value numeric NOT NULL,
    PRIMARY KEY (index_code, trade_date)
);

CREATE TABLE daily_price (
    stock_code    varchar REFERENCES stock,
    trade_date    date,
    market        varchar NOT NULL CHECK (market IN ('KOSPI', 'KOSDAQ')),
    open_price    numeric CHECK (open_price > 0),
    high_price    numeric CHECK (high_price > 0),
    low_price     numeric CHECK (low_price > 0),
    close_price   numeric NOT NULL,
    price_change  numeric NOT NULL,
    volume        bigint  NOT NULL,
    trading_value bigint  NOT NULL,
    listed_shares bigint  NOT NULL,
    market_cap    bigint  NOT NULL,
    PRIMARY KEY (stock_code, trade_date)
);

-- 날짜 하나의 전 종목 조회용. 종목 하나의 기간 조회는 기본 키가 맡는다.
CREATE INDEX daily_price_trade_date_idx ON daily_price (trade_date);

COMMENT ON COLUMN daily_price.market IS '그날의 시장. 시장을 옮긴 종목은 stock.market과 다를 수 있다';
COMMENT ON COLUMN daily_price.open_price IS '거래가 없던 날은 NULL';
COMMENT ON COLUMN daily_price.high_price IS '거래가 없던 날은 NULL';
COMMENT ON COLUMN daily_price.low_price IS '거래가 없던 날은 NULL';
COMMENT ON COLUMN daily_price.price_change IS '전일 대비';

CREATE TABLE collection_log (
    dataset        varchar CHECK (dataset IN ('LISTED_STOCK', 'STOCK_QUOTE')),
    base_date      date,
    received_count integer     NOT NULL CHECK (received_count >= 1),
    saved_count    integer     NOT NULL,
    completed_at   timestamptz NOT NULL,
    PRIMARY KEY (dataset, base_date),
    CHECK (saved_count BETWEEN 0 AND received_count)
);

COMMENT ON TABLE collection_log IS '수집을 끝낸 자료와 기준일. 0건 응답은 휴장일인지 확정할 수 없어 기록하지 않는다';
