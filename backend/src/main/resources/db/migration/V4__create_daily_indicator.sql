CREATE TABLE daily_indicator (
    stock_code    varchar REFERENCES stock,
    trade_date    date,
    rs_score      numeric,
    rs_rating     smallint CHECK (rs_rating BETWEEN 1 AND 99),
    is_new_high   boolean,
    high_gap_pct  numeric CHECK (high_gap_pct BETWEEN 0 AND 100),
    low_52w       numeric CHECK (low_52w > 0),
    high_52w      numeric CHECK (high_52w > 0),
    is_above_ma50 boolean,
    volume_ratio  numeric CHECK (volume_ratio >= 0),
    PRIMARY KEY (stock_code, trade_date),
    CHECK (low_52w <= high_52w)
);

-- 날짜 하나의 전 종목 조회와 다시 저장용. 종목 하나의 기간 조회는 기본 키가 맡는다.
CREATE INDEX daily_indicator_trade_date_idx ON daily_indicator (trade_date);

COMMENT ON TABLE daily_indicator IS
    '날짜별 종목 지표. 모든 값은 그 날짜까지의 기준가 변경만 반영한다. 구할 수 없는 값은 0이나 false가 아니라 NULL이다';
COMMENT ON COLUMN daily_indicator.rs_score IS 'RS 순위를 매기는 점수. 음수일 수 있다';
COMMENT ON COLUMN daily_indicator.rs_rating IS '그날의 서비스 대상 전체에서 매긴 RS(1~99)';
COMMENT ON COLUMN daily_indicator.is_new_high IS
    '오늘 고가가 오늘을 뺀 직전 252거래일 최고가보다 높은지. high_52w로 다시 구하지 않는다';
COMMENT ON COLUMN daily_indicator.high_gap_pct IS
    '오늘을 뺀 직전 252거래일 최고가에서 오늘 종가까지의 거리(%). 종가가 더 높으면 0. high_52w로 다시 구하지 않는다';
COMMENT ON COLUMN daily_indicator.low_52w IS
    '오늘을 포함한 최근 252거래일의 최저가. 252일이 안 되면 있는 날만 보고, 거래가 하루도 없으면 NULL';
COMMENT ON COLUMN daily_indicator.high_52w IS
    '오늘을 포함한 최근 252거래일의 최고가. 252일이 안 되면 있는 날만 보고, 거래가 하루도 없으면 NULL';
COMMENT ON COLUMN daily_indicator.is_above_ma50 IS '종가가 50일선보다 위인지. 50거래일보다 적으면 NULL';
COMMENT ON COLUMN daily_indicator.volume_ratio IS '오늘 거래량 / 직전 20거래일 평균 거래량';
