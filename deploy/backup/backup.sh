#!/usr/bin/env bash
# DB를 백업해 S3의 db/에 올린다. BACKUP_BUCKET과 SSM_PATH를 환경 변수로 받는다. 쓰는 방법은 README.md에 있다.
set -euo pipefail

# 슬랙 주소는 curl의 표준 입력으로만 넘긴다. 인자로 넘기면 프로세스 목록에 보인다.
alert() {
    local url
    url=$(aws ssm get-parameter --name "$SSM_PATH/SLACK_WEBHOOK_URL" --with-decryption --query Parameter.Value --output text) \
        || { echo "슬랙 주소를 받지 못해 알리지 못했다." >&2; return; }
    url=${url//[[:space:]]/}
    [ -n "$url" ] || { echo "슬랙 주소가 비어 있어 알리지 않았다." >&2; return; }
    printf 'url = "%s"\n' "$url" | curl -sS --fail -m 10 -o /dev/null -K - -H 'Content-Type: application/json' \
        -d '{"text":"DB 백업에 실패했다. 서버에서 journalctl -u market-leaders-backup 을 확인한다."}' \
        || echo "슬랙 알림을 보내지 못했다." >&2
}

file=
finish() {
    local code=$?
    [ -z "$file" ] || rm -f "$file"
    [ $code -eq 0 ] || { echo "백업 실패" >&2; alert; }
    exit $code
}

[ -n "${SSM_PATH:-}" ] || { echo "SSM_PATH가 비었다." >&2; exit 1; }
trap finish EXIT
trap 'exit 143' HUP INT TERM
[ -n "${BACKUP_BUCKET:-}" ] || { echo "BACKUP_BUCKET이 비었다." >&2; exit 1; }

db=$(docker ps -q --filter "label=com.docker.compose.project=${COMPOSE_PROJECT_NAME:-market-leaders-prod}" \
    --filter label=com.docker.compose.service=postgres)
[ -n "$db" ] || { echo "실행 중인 DB 컨테이너가 없다." >&2; exit 1; }

name=$(date -u +%Y%m%dT%H%M%SZ).dump
file=$(mktemp "${TMPDIR:-/tmp}/market-leaders-backup.XXXXXX") # 권한 600으로 만들어진다
docker exec "$db" pg_dump -Fc -U market_leaders market_leaders >"$file"
# 끝까지 읽어 본다. 목록만 보는 -l은 잘린 파일도 통과시킨다.
docker exec -i "$db" pg_restore -f /dev/null <"$file"
aws s3 cp "$file" "s3://$BACKUP_BUCKET/db/$name" --only-show-errors
echo "완료: $name ($(($(wc -c <"$file") / 1024 / 1024))MB)"
