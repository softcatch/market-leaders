#!/usr/bin/env bash
# 앱을 배포하고 되돌린다. 쓰는 방법과 주의할 점은 README.md에 있다.
set -euo pipefail
cd "$(dirname "$0")"

die() { echo "$*" >&2; exit 1; }
usage() { die "사용법: bash release.sh deploy <커밋 SHA 40자> | rollback | compose <인자...>"; }

case ${1:-} in
    deploy) [ $# -eq 2 ] && [[ $2 =~ ^[0123456789abcdef]{40}$ ]] || usage ;;
    rollback) [ $# -eq 1 ] || usage ;;
    compose) [ $# -ge 2 ] || usage ;;
    *) usage ;;
esac
[ -f .env ] || die ".env가 없다. .env.example을 복사해 채운다."

# .env의 따옴표와 주석을 compose와 똑같이 읽는다. 오류에는 .env의 내용이 섞일 수 있어 숨긴다.
environment=$(echo 'services: {}' | docker compose --env-file .env -f - config --environment 2>/dev/null) \
    || die "docker compose로 .env를 읽지 못했다. 특수문자가 든 값은 작은따옴표로 감싼다."
env_value() { printf '%s\n' "$environment" | sed -n "s/^$1=//p"; }

# 비밀값은 환경 변수로만 넘긴다. <<<는 임시 파일을 만들 수 있어 쓰지 않는다.
# SSM_PATH가 비면 compose가 .env의 값을 쓰고, 빠진 이름은 compose.yaml이 막는다.
ssm_path=$(env_value SSM_PATH)
if [ -n "$ssm_path" ]; then
    parameters=$(aws ssm get-parameters-by-path --path "$ssm_path" --with-decryption \
        --query 'Parameters[].[Name,Value]' --output text) || die "SSM에서 비밀값을 받지 못했다."
    for name in POSTGRES_PASSWORD DATA_GO_KR_KEY SLACK_WEBHOOK_URL ORIGIN_SECRET; do
        value=$(printf '%s\n' "$parameters" | sed -n "s|^.*/$name$(printf '\t')||p")
        [ -n "$value" ] || die "SSM의 $ssm_path 아래에 $name 값이 없다."
        export "$name=$value"
    done
fi

if [ "$1" = compose ]; then
    shift
    # --no-deps가 없으면 DB 설정이 바뀌었을 때 운영 명령이 DB를 다시 만든다.
    [ "$1" != run ] || { shift; set -- run --no-deps "$@"; }
    exec docker compose "$@"
fi

# 프로세스가 어떻게 끝나도 잠금이 풀린다. macOS에는 flock 대신 lockf가 있다.
exec 9<.
lock=$(command -v flock || command -v lockf) || die "flock이 없다. util-linux를 설치한다."
case $lock in *flock) flock -n 9 ;; *) lockf -s -t 0 9 ;; esac || die "다른 배포나 되돌리기가 실행 중이다."

[ "$(env_value ACTIVE_APP)" = app-blue ] || die "ACTIVE_APP이 app-blue가 아니다. 이 스크립트는 app-blue만 바꾼다."
recorded=$(env_value PREVIOUS_IMAGE)
if [ "$1" = deploy ]; then
    repo=$(env_value IMAGE_REPO)
    [ -n "$repo" ] || die "IMAGE_REPO가 비었다."
    image=$repo:$2
else
    image=$recorded
    [ -n "$image" ] || die "되돌릴 이미지가 없다(PREVIOUS_IMAGE가 비었다)."
fi
# 환경 변수가 .env보다 우선하므로 .env를 바꾸기 전에도 새 이미지로 검사하고 내려받는다.
export APP_BLUE_IMAGE=$image JOB_IMAGE=$image PREVIOUS_IMAGE=$recorded
docker compose config -q

app_id() { docker compose ps -q app-blue; } # 멈춰 있으면 비어 있다

# 매일 배치나 운영 명령이 실행 중이면 끝낸다.
require_idle() {
    local id started running
    running=$(docker compose ps -aq --status running job) # -a가 없으면 run으로 띄운 것이 빠진다
    [ -z "$running" ] || die "운영 명령(job)이 실행 중이다. 끝난 뒤 다시 한다. 아무것도 바꾸지 않았다."

    id=$(app_id)
    [ -n "$id" ] || return 0
    # 앱이 멈춰 있거나, 예약 시각이 앱이 시작하기 전이면 도중에 꺼져 남은 행이다.
    started=$(docker inspect -f '{{.State.StartedAt}}' "$id")
    running=$(docker compose exec -T postgres psql -XqAt -v ON_ERROR_STOP=1 -v started="$started" \
        -U market_leaders -d market_leaders <<'SQL'
SELECT to_regclass('batch_attempt') IS NOT NULL AS migrated \gset
\if :migrated
SELECT count(*) FROM batch_attempt WHERE status = 'RUNNING' AND scheduled_at >= :'started'::timestamptz;
\else
SELECT 0;
\endif
SQL
    ) || die "DB에서 배치가 실행 중인지 확인하지 못했다. 아무것도 바꾸지 않았다."
    [ "$running" = 0 ] || die "매일 배치가 실행 중이다. 끝난 뒤 다시 한다. 아무것도 바꾸지 않았다.
앱 로그(bash release.sh compose logs --since 3h app-blue)에 '결과를 기록하지 못했다'가 있거나 결과 알림이 와서 끝난 것이 확실하면
bash release.sh compose restart app-blue 뒤에 다시 한다."
}

# 컨테이너의 상태 확인과 Nginx를 거친 API를 확인한다. 400은 공개된 날짜가 없을 때의 정상 답이다.
app_works() {
    local id bind header secret health="" code=""
    bind=$(env_value HTTP_BIND)
    case $bind in *:*) ;; *) bind=127.0.0.1:$bind ;; esac
    header=$(env_value ORIGIN_SECRET_HEADER)
    secret=${ORIGIN_SECRET:-$(env_value ORIGIN_SECRET)}
    id=$(app_id)
    # 방금 다시 시작한 앱은 뜨는 데 오래 걸린다. 상태 확인의 결과가 나올 때까지 150초쯤만 기다린다.
    for _ in {1..75}; do
        [ "$(docker inspect -f '{{.State.Health.Status}}' "$id")" = starting ] || break
        sleep 2
    done
    for _ in {1..10}; do
        health=$(docker inspect -f '{{.State.Health.Status}}' "$id") || return 1
        code=$(printf '%s: %s' "$header" "$secret" |
            curl -s -o /dev/null -m 10 -w '%{http_code}' -H @- "http://$bind/api/sector-categories") || true
        case "$health $code" in "healthy 200" | "healthy 400") return 0 ;; esac
        sleep 2
    done
    echo "상태 확인: $health, API($bind): $code" >&2
    [ "$code" != 403 ] || echo "ORIGIN_SECRET을 바꿨다면 Nginx를 다시 만들어야 한다(README.md)." >&2
    return 1
}

# 복사본에 다 쓴 뒤 이름을 바꾸므로 도중에 끊겨도 .env는 옛것이거나 새것이다.
write_env() {
    trap 'rm -f .env.new' EXIT
    cp -p .env .env.new
    awk '
        BEGIN { count = split("APP_BLUE_IMAGE JOB_IMAGE PREVIOUS_IMAGE", names, " ")
                for (i = 1; i <= count; i++) ours[names[i]] }
        { name = $0; sub(/=.*/, "", name) }
        name in ours { print name "=" ENVIRON[name]; written[name]; next }
        { print }
        END { for (i = 1; i <= count; i++) if (!(names[i] in written)) print names[i] "=" ENVIRON[names[i]] }
    ' .env >.env.new
    sync
    mv -f .env.new .env
}

replace_app() {
    # 첫 배포에서만 새로 만들어진다. 이미 있으면 설정이 달라졌어도 다시 만들지 않는다.
    docker compose up -d --no-recreate --wait postgres &&
        docker compose up -d --no-recreate --no-deps nginx &&
        docker compose up -d --no-deps --wait --wait-timeout 150 app-blue
}

require_idle
# 되돌릴 때는 서버에 남은 이미지를 써서 이미지 저장소가 멈춰도 되돌린다.
if [ "$1" = deploy ] || ! docker image inspect "$image" >/dev/null 2>&1; then
    docker pull -q "$image" || die "이미지를 내려받지 못했다: $image. 아무것도 바꾸지 않았다."
fi

if [ "$1" = deploy ]; then
    id=$(app_id)
    current=
    [ -z "$id" ] || current=$(docker inspect -f '{{.Config.Image}}' "$id")
    if [ -n "$current" ] && [ "$current" != "$image" ]; then
        if app_works; then
            PREVIOUS_IMAGE=$current
        else
            echo "지금 앱이 정상이 아니어서 되돌릴 이미지로 기록하지 않는다: $current" >&2
        fi
    fi
fi

require_idle # 내려받는 동안 시작했을 수 있다. 이 뒤로 교체까지 몇 초의 틈은 남는다.
write_env
if replace_app && app_works; then
    echo "완료: $image"
    [ "$1" != deploy ] || echo "되돌릴 이미지: ${PREVIOUS_IMAGE:-없음}"
    exit
fi

echo "실패: $image 가 정상으로 답하지 않는다. 자동으로 되돌리지 않는다." >&2
echo "로그: bash release.sh compose logs --tail 100 app-blue" >&2
if [ -n "$PREVIOUS_IMAGE" ] && [ "$PREVIOUS_IMAGE" != "$image" ]; then
    die "되돌릴 이미지: $PREVIOUS_IMAGE
되돌리는 명령: bash release.sh rollback"
fi
die "되돌릴 다른 이미지가 없다. 정상이던 커밋의 SHA로 bash release.sh deploy <SHA>를 실행한다."
