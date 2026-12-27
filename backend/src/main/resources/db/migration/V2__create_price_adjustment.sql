CREATE TABLE price_adjustment (
    stock_code varchar REFERENCES stock,
    trade_date date,
    base_price numeric NOT NULL CHECK (base_price > 0),
    prev_close numeric NOT NULL CHECK (prev_close > 0),
    PRIMARY KEY (stock_code, trade_date),
    CHECK (base_price <> prev_close)
);

COMMENT ON TABLE price_adjustment IS '기준가가 직전 종가와 다른 날. 이날보다 앞선 가격에 base_price / prev_close를 곱한다';
COMMENT ON COLUMN price_adjustment.base_price IS '그날의 기준가. 종가 - 전일 대비';
COMMENT ON COLUMN price_adjustment.prev_close IS '같은 종목의 바로 앞 시세 행의 종가';
