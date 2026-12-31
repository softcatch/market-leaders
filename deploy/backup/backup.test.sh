#!/usr/bin/env bash
# backup.sh, restore.sh, counts.sh 테스트. bash와 docker만 쓴다: bash deploy/backup/backup.test.sh
# 가짜 행을 넣은 DB와 빈 DB를 띄운다. 앞 단계의 상태를 이어 쓰므로 순서를 바꾸지 않는다.
# ml166-으로 시작하는 것만 만들고 끝나면 지운다. 진짜 AWS와 슬랙에는 연결하지 않는다.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
source_db=ml166-$$-source empty_db=ml166-$$-empty
work=$(mktemp -d)
cleanup() { docker rm -fv "$source_db" "$empty_db"; rm -rf "$work"; } >/dev/null 2>&1
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---- 준비

mkdir -p "$work/bin" "$work/tmp" "$work/s3"
SLACK=https://hooks.invalid/fake-slack-address
echo "$SLACK" >"$work/slack"
touch "$work/unexpected" "$work/all-output" "$work/all-args"

# 설계에 있는 두 호출만 받는다. 임시 파일이 남는지 볼 수 있게 올릴 파일은 TMPDIR 아래여야 한다.
cat >"$work/bin/aws" <<'SHIM'
#!/usr/bin/env bash
if [ "$*" = "ssm get-parameter --name /ml166/test/SLACK_WEBHOOK_URL --with-decryption --query Parameter.Value --output text" ]; then
    cat "$work/slack"
elif [ "${1-} ${2-}" = "s3 cp" ] && [[ ${3-} == "$TMPDIR"/* && -f $3 ]] \
    && [[ ${4-} =~ ^s3://ml166-bucket/db/([0-9]{8}T[0-9]{6}Z\.dump)$ ]]; then
    [ ! -e "$work/upload-fails" ] || exit 1
    cp "$3" "$work/s3/${BASH_REMATCH[1]}"
else
    [ "${1-}" = ssm ] || echo "aws $*" >>"$work/unexpected"
    exit 98
fi
SHIM
# 표준 입력이나 <(...)로 받은 설정과 본문을 인자와 나눠 적는다.
cat >"$work/bin/curl" <<'SHIM'
#!/usr/bin/env bash
printf '%s\n' "$*" | tee -a "$work/all-args" >>"$work/alert"
{ cat; for arg in "$@"; do case $arg in /dev/fd/* | @/dev/fd/*) cat "${arg#@}" ;; esac; done; } >>"$work/alert"
[ ! -e "$work/alert-fails" ]
SHIM
chmod +x "$work/bin/"*

image=$(sed -n 's/^ *image: \(postgres:.*\)/\1/p' "$here/../compose.yaml")
for name in "$source_db" "$empty_db"; do
    docker run -d --name "$name" --network none --tmpfs /var/lib/postgresql \
        --label "com.docker.compose.project=$name" --label com.docker.compose.service=postgres \
        -e POSTGRES_DB=market_leaders -e POSTGRES_USER=market_leaders -e POSTGRES_PASSWORD=fake "$image" >/dev/null || exit 1
done
for name in "$source_db" "$empty_db"; do
    for _ in {1..60}; do # 초기화 중에 뜨는 임시 서버는 소켓으로만 받으므로 TCP로 확인한다.
        docker exec "$name" pg_isready -q -h 127.0.0.1 -U market_leaders && continue 2
        sleep 1
    done
    echo "DB가 뜨지 않았다"; exit 1
done
sql() { docker exec -i "$1" psql -qAt -v ON_ERROR_STOP=1 -U market_leaders -d market_leaders; } # DB, SQL은 표준 입력

migrations=$here/../../backend/src/main/resources/db/migration
for file in $(ls "$migrations" | sort -t V -k 2n); do
    sql "$source_db" <"$migrations/$file" || exit 1
done
sql "$source_db" <<'SQL' || exit 1
INSERT INTO stock SELECT 'F' || n, 'FAKE' || n, E'가짜 \\ "종목"\t\n' || n, 'KOSPI', 'COMMON', NULL FROM generate_series(1, 20) n;
INSERT INTO daily_price SELECT 'F' || s, date '2020-01-01' + d, 'KOSPI', NULL, 9.5, 1.25, 3 + d, -1, d, d, d, 9000000000000000000
    FROM generate_series(1, 20) s, generate_series(1, 300) d;
INSERT INTO batch_run VALUES ('2020-01-02', 'HELD', '2020-01-02 14:00:00.123456+09', '가짜 이유', now());
INSERT INTO data_quality_check VALUES ('2020-01-02', 'MISSING_STOCK', 2, 1, false, '[{"stockCode": "F1", "hasQuote": true}]');
INSERT INTO sector_category (name) VALUES ('가짜 분류');
INSERT INTO sector (category_id, name) VALUES (1, '가짜 산업군'), (1, '지울 산업군');
DELETE FROM sector WHERE sector_id = 2;
INSERT INTO stock_sector VALUES ('F1', 1), ('F2', NULL);
SQL

# ---- 도구

run() { # DB, 스크립트, 인자. 출력은 $work/out에, 종료 코드는 그대로.
    local db=$1 script=$2 code
    shift 2
    env -i HOME="$HOME" PATH="$work/bin:$PATH" TMPDIR="$work/tmp" work="$work" ${DOCKER_HOST:+DOCKER_HOST="$DOCKER_HOST"} \
        COMPOSE_PROJECT_NAME="$db" BACKUP_BUCKET="${bucket-ml166-bucket}" SSM_PATH="${ssm_path-/ml166/test}" \
        bash "$here/$script" "$@" >"$work/out" 2>&1 </dev/null
    code=$?
    cat "$work/out" >>"$work/all-output"
    return $code
}
fails() { # 스크립트가 없어서 난 실패(126, 127)는 세지 않는다.
    run "$@"
    local code=$?
    [ $code -ne 0 ] && [ $code -ne 126 ] && [ $code -ne 127 ]
}
failures=0
check() {
    local name=$1
    shift
    if "$@"; then echo "통과: $name (${SECONDS}초)"; return; fi
    echo "실패: $name"
    sed "s|$SLACK|(슬랙 주소)|g" "$work/out" | tail -15 | sed 's/^/    | /'
    failures=$((failures + 1))
}

tables() { echo "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY 1" | sql "$1"; }
row_counts() { # DB에서 직접 센 "테이블이름<탭>행수"
    local table
    for table in $(tables "$1"); do printf '%s\t%s\n' "$table" "$(echo "SELECT count(*) FROM $table" | sql "$1")"; done | LC_ALL=C sort
}
contents() { # 구조, 내용, 다음 번호까지. PostgreSQL은 복원할 때 IN 조건의 형 변환 표기를 바꾸므로 그 표기만 빼고 비교한다.
    docker exec "$1" pg_dump --restrict-key=test -U market_leaders market_leaders |
        sed -E '/ = ANY \(/s/::character varying|::text|[][()]//g'
}
printed_counts() { grep "$(printf '\t')" "$work/out" | LC_ALL=C sort; }
uploaded() { (cd "$work/s3" && cksum -- *); }
no_temp_files() { [ -z "$(ls -A "$work/tmp")" ] && [ "$(docker exec "$source_db" ls -A /tmp 2>/dev/null)" = "" ]; }

# ---- 테스트

backed_up() {
    local from to file
    from=$(date -u +%Y%m%dT%H%M%SZ)
    run "$source_db" backup.sh && grep -q 완료 "$work/out" || return 1
    to=$(date -u +%Y%m%dT%H%M%SZ)
    file=$(ls "$work/s3" | tail -1)
    [[ $file && ! ${file%.dump} < $from && ! ${file%.dump} > $to ]] && no_temp_files && [ ! -e "$work/alert" ]
}
check "백업하면 UTC 시각 이름으로 올리고, 임시 파일과 알림이 없다" backed_up
first=$(uploaded 2>/dev/null)
sleep 1
second_kept_first() { backed_up && [ "$(uploaded | wc -l)" -eq 2 ] && uploaded | grep -qxF "$first"; }
check "다시 백업해도 이전 백업이 그대로다" second_kept_first

# 복원 테스트가 backup.sh의 결과를 쓴다. 없으면 직접 만들어 나머지를 계속 확인한다.
good=$(ls "$work/s3"/*.dump 2>/dev/null | tail -1)
[ -n "$good" ] || { good=$work/good.dump; docker exec "$source_db" pg_dump -Fc -U market_leaders market_leaders >"$good"; }
head -c $(($(wc -c <"$good") - 20)) "$good" >"$work/cut.dump"
docker exec -i "$source_db" pg_restore -l <"$work/cut.dump" >/dev/null 2>&1 \
    && ! docker exec -i "$source_db" pg_restore -f /dev/null <"$work/cut.dump" 2>/dev/null \
    || { echo "목록만 읽히는 잘린 파일을 만들지 못했다"; exit 1; }

missing_settings() { bucket='' fails "$source_db" backup.sh && ssm_path='' fails "$source_db" backup.sh; }
before=$(uploaded 2>/dev/null)
check "버킷이나 SSM 경로가 없으면 실패한다" missing_settings

fails_safely() { # 실패하고, 완료라고 하지 않고, S3와 임시 파일이 그대로다.
    rm -f "$work/alert"
    fails "$source_db" backup.sh && ! grep -q 완료 "$work/out" && [ "$(uploaded 2>/dev/null)" = "$before" ] && no_temp_files
}
fails_with_alert() { fails_safely && grep -qF "$SLACK" "$work/alert" && grep -q text "$work/alert"; }

touch "$work/upload-fails"
check "올리지 못하면 실패를 알린다" fails_with_alert
touch "$work/alert-fails"
check "알림까지 실패해도 실패로 끝난다" fails_with_alert
echo "  " >"$work/slack"
blank_slack() { fails_safely && [ ! -e "$work/alert" ]; }
check "슬랙 주소가 공백이면 알리지 않고 실패로 끝난다" blank_slack
echo "$SLACK" >"$work/slack"
rm "$work/upload-fails" "$work/alert-fails"

# 표준 출력이 잘렸는데 종료 코드는 0인 pg_dump. PATH에서 진짜보다 앞선다.
docker exec -i "$source_db" sh -c 'cat >/usr/local/bin/pg_dump && chmod +x /usr/local/bin/pg_dump' <<'SHIM'
#!/bin/sh
/usr/bin/pg_dump "$@" | head -c -20
SHIM
check "덤프가 잘리면 올리지 않고 실패를 알린다" fails_with_alert
docker exec "$source_db" rm /usr/local/bin/pg_dump

echo "CREATE TABLE leftover (id int)" | sql "$empty_db"
refused() { fails "$empty_db" restore.sh "$good" && [ "$(tables "$empty_db")" = leftover ]; }
check "빈 테이블 하나만 있어도 복원을 거절한다" refused
echo "DROP TABLE leftover" | sql "$empty_db"

cut_refused() { fails "$empty_db" restore.sh "$work/cut.dump" && [ -z "$(tables "$empty_db")" ]; }
check "잘린 파일을 복원하면 실패하고 테이블이 남지 않는다" cut_refused

restored() {
    run "$empty_db" restore.sh "$good" && [ "$(printed_counts)" = "$(row_counts "$source_db")" ] \
        && [ "$(contents "$empty_db")" = "$(contents "$source_db")" ]
}
check "빈 DB에 복원하면 구조, 내용, 출력한 행 수가 원본과 같다" restored
vacuumed() {
    [ "$(echo "SELECT count(*) > 0 AND bool_and(last_vacuum IS NOT NULL AND last_analyze IS NOT NULL) FROM pg_stat_user_tables" | sql "$empty_db")" = t ]
}
check "복원이 끝나면 모든 테이블에 VACUUM ANALYZE가 되어 있다" vacuumed
counted() { run "$source_db" counts.sh && [ "$(printed_counts)" = "$(row_counts "$source_db")" ]; }
check "counts.sh가 원본의 테이블별 행 수를 출력한다" counted

docker stop "$source_db" >/dev/null
check "DB가 꺼져 있으면 실패를 알린다" fails_with_alert

not_leaked() { [ -s "$work/all-args" ] && ! grep -qF "$SLACK" "$work/all-output" "$work/all-args"; }
check "슬랙 주소가 출력과 curl 인자에 남지 않는다" not_leaked
cp "$work/unexpected" "$work/out"
only_uploads() { [ -n "$first" ] && [ ! -s "$work/unexpected" ]; }
check "S3에는 올리기만 하고 지우지 않는다" only_uploads

[ $failures -eq 0 ] && echo "모두 통과 (${SECONDS}초)" || { echo "실패 ${failures}건 (${SECONDS}초)"; exit 1; }
