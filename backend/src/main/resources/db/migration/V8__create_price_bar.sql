CREATE TABLE price_bar (
    bar_interval    varchar CHECK (bar_interval IN ('WEEK', 'MONTH')),
    stock_code      varchar REFERENCES stock,
    period_start    date,
    last_trade_date date    NOT NULL,
    open_price      numeric,
    close_price     numeric NOT NULL,
    volume          numeric NOT NULL,
    PRIMARY KEY (bar_interval, stock_code, period_start)
);

COMMENT ON TABLE price_bar IS
    '끝난 주봉과 월봉. 값은 last_trade_date 기준 수정값이라, 읽을 때 그 뒤부터 기준일까지의 기준가 변경만 곱한다. 스팩과 합병한 종목은 합병한 날부터 만든다';
COMMENT ON COLUMN price_bar.period_start IS '그 주 월요일 또는 그 달 1일. 거래일이 아닐 수 있다';
COMMENT ON COLUMN price_bar.last_trade_date IS '봉의 마지막 거래일';
COMMENT ON COLUMN price_bar.open_price IS '봉 안에서 거래가 있던 첫날의 시가. 거래가 없던 봉은 NULL';
COMMENT ON COLUMN price_bar.volume IS '봉 중간에 기준가가 바뀌면 소수가 된다';
