CREATE TABLE dart_company (
    stock_code         varchar PRIMARY KEY REFERENCES stock,
    corp_code          varchar NOT NULL CHECK (corp_code ~ '^[0-9]{8}$'),
    reports_checked_at timestamptz
);

COMMENT ON TABLE dart_company IS '종목코드와 DART 회사 번호의 연결. 줄이 없으면 연결된 회사를 모르는 종목이다';
COMMENT ON COLUMN dart_company.corp_code IS
    'DART 회사 번호. 종목코드가 바뀐 회사는 두 종목이 같은 번호를 쓸 수 있어 유일하지 않다';
COMMENT ON COLUMN dart_company.reports_checked_at IS '보고서 목록을 마지막으로 확인한 시각. 아직 확인하지 않았으면 NULL';

CREATE TABLE dart_report (
    receipt_no      varchar PRIMARY KEY CHECK (receipt_no ~ '^[0-9]{14}$'),
    corp_code       varchar NOT NULL CHECK (corp_code ~ '^[0-9]{8}$'),
    report_type     varchar NOT NULL CHECK (report_type IN ('ANNUAL', 'HALF', 'QUARTER')),
    period_month    date    NOT NULL CHECK (extract(DAY FROM period_month) = 1),
    title           varchar NOT NULL,
    received_date   date    NOT NULL,
    body_fetched_at timestamptz
);

-- 회사 하나의 보고서 목록 조회용. 접수번호 하나의 조회는 기본 키가 맡는다.
CREATE INDEX dart_report_corp_code_idx ON dart_report (corp_code);

COMMENT ON TABLE dart_report IS 'DART에 접수된 정기보고서. 정정본은 접수번호가 달라 같은 기간에 여러 행이 있을 수 있다';
COMMENT ON COLUMN dart_report.period_month IS '기준 연월의 1일. 2026년 9월이면 2026-09-01';
COMMENT ON COLUMN dart_report.title IS 'DART의 보고서 이름. [기재정정] 같은 머리말도 그대로 둔다';
COMMENT ON COLUMN dart_report.body_fetched_at IS
    '본문을 받은 시각. 아직 받지 않았으면 NULL. 시각이 있는데 dart_report_section에 조각이 0개면 본문이 없는 접수본이다. 조각과 한 트랜잭션으로 저장한다';

CREATE TABLE dart_report_section (
    receipt_no varchar REFERENCES dart_report,
    seq        smallint CHECK (seq >= 1),
    title      varchar NOT NULL,
    html       varchar NOT NULL,
    PRIMARY KEY (receipt_no, seq)
);

COMMENT ON TABLE dart_report_section IS
    '"사업의 내용"을 소제목별로 나눈 조각. 본문이 실제로 들어 있는 접수본의 접수번호로 저장한다. 본문이 없는 접수본은 조각 없이 dart_report.body_fetched_at만 채운다';
COMMENT ON COLUMN dart_report_section.seq IS '원문에 나온 순서. 1부터. 소제목 번호는 겹칠 수 있어 키로 쓰지 않는다';
COMMENT ON COLUMN dart_report_section.html IS '허용한 태그만 남기고 나머지는 이스케이프한 HTML';
