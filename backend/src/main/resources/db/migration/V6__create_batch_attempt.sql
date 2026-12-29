CREATE TABLE batch_attempt (
    scheduled_at timestamptz PRIMARY KEY,
    status       varchar NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    finished_at  timestamptz,
    failure      varchar CHECK (failure ~ '\S'),
    CHECK ((status = 'RUNNING') = (finished_at IS NULL)),
    CHECK ((status = 'FAILED') = (failure IS NOT NULL))
);

COMMENT ON TABLE batch_attempt IS
    '예약 실행 한 번의 결과. 예약 시각의 행을 먼저 넣은 앱만 실행한다. 되돌려지는 트랜잭션과 따로 저장한다';
COMMENT ON COLUMN batch_attempt.scheduled_at IS '예약 시각. 실제로 시작한 시각이 아니다';
COMMENT ON COLUMN batch_attempt.status IS
    '도중에 꺼져 RUNNING으로 남은 행은 다음 실행이 FAILED로 바꾼다. 끝난 실행은 자기 행을 실제 결과로 덮어쓴다';
COMMENT ON COLUMN batch_attempt.finished_at IS '끝난 시각. 실행 중이면 NULL';
COMMENT ON COLUMN batch_attempt.failure IS '실패한 날짜, 단계, 오류 종류. 실패가 아니면 NULL';
