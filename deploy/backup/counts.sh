#!/usr/bin/env bash
# 테이블별 "이름<탭>행 수"를 출력한다. 원본과 복원한 DB를 비교할 때 쓴다.
set -euo pipefail

db=$(docker ps -q --filter "label=com.docker.compose.project=${COMPOSE_PROJECT_NAME:-market-leaders-prod}" \
    --filter label=com.docker.compose.service=postgres)
[ -n "$db" ] || { echo "실행 중인 DB 컨테이너가 없다." >&2; exit 1; }

docker exec -i "$db" psql -XqAt -F $'\t' -v ON_ERROR_STOP=1 -U market_leaders -d market_leaders <<'SQL'
SELECT format('SELECT %L, count(*) FROM public.%I', tablename, tablename)
FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename \gexec
SQL
