#!/usr/bin/env bash
# 백업 파일을 빈 DB에 복원한다. 앱을 켜기 전에 실행한다: bash restore.sh <파일>
set -euo pipefail

die() { echo "$*" >&2; exit 1; }
[ $# -eq 1 ] && [ -f "$1" ] || die "사용법: bash restore.sh <백업 파일>"

db=$(docker ps -q --filter "label=com.docker.compose.project=${COMPOSE_PROJECT_NAME:-market-leaders-prod}" \
    --filter label=com.docker.compose.service=postgres)
[ -n "$db" ] || die "실행 중인 DB 컨테이너가 없다."
sql() { docker exec "$db" psql -XqAt -v ON_ERROR_STOP=1 -U market_leaders -d market_leaders -c "$1"; }

tables=$(sql "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'")
[ "$tables" = 0 ] || die "DB에 테이블이 ${tables}개 있어 복원하지 않는다. 빈 DB에만 복원한다."

docker exec -i "$db" pg_restore --single-transaction --exit-on-error -U market_leaders -d market_leaders <"$1" \
    || die "복원하지 못했다. DB는 빈 상태 그대로다."
# 복원 직후에는 통계가 없어 느리다.
sql "VACUUM (ANALYZE)" || die "자료는 복원했지만 VACUUM ANALYZE가 실패했다. 앱을 켜기 전에 다시 실행한다(README.md)."

echo "복원 완료. 테이블별 행 수:"
bash "$(dirname "$0")/counts.sh"
