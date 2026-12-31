#!/usr/bin/env bash
# release.sh 테스트. bash와 docker만 쓴다: bash deploy/release.test.sh
# 실제 compose.yaml과 Nginx 설정에 가짜 앱을 붙인다. 앞 단계의 상태를 이어 쓰므로 순서를 바꾸지 않는다.
# ml165-로 시작하는 것만 만들고 끝나면 지운다. 진짜 AWS와 이미지 저장소에는 연결하지 않는다.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
docker=$(command -v docker) || { echo "docker가 없다"; exit 1; }
project=ml165-$$
repo=localhost:1/$project/backend # 구현이 잘못돼도 밖에서 내려받지 못하는 주소
work=$(mktemp -d)
dir=$work/deploy
export project docker work

ids() { "$docker" ps -aq --no-trunc --filter "label=com.docker.compose.project=$project" "$@"; }
service() { ids --filter "label=com.docker.compose.service=$1"; }

cleanup() {
    local list
    list=$(ids) && [ -n "$list" ] && "$docker" rm -fv $list
    list=$("$docker" volume ls -q --filter "label=com.docker.compose.project=$project") && [ -n "$list" ] && "$docker" volume rm $list
    list=$("$docker" network ls -q --filter "label=com.docker.compose.project=$project") && [ -n "$list" ] && "$docker" network rm $list
    list=$("$docker" images -q --filter "reference=$repo" | sort -u) && [ -n "$list" ] && "$docker" rmi -f $list
    rm -rf "$work"
} >/dev/null 2>&1
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---- 준비

mkdir -p "$dir" "$work/bin" "$work/tmp"
cp "$here/compose.yaml" "$here/.env.example" "$dir/"
cp -R "$here/nginx" "$dir/"
[ ! -f "$here/release.sh" ] || cp "$here/release.sh" "$dir/"
nginx_image=$(sed -n 's/^ *image: \(nginx:.*\)/\1/p' "$dir/compose.yaml")

# 내려받기만 흉내 낸다. 운영 프로젝트 이름을 직접 지정하면 막는다.
cat >"$work/bin/docker" <<'SHIM'
#!/usr/bin/env bash
for arg in "$@"; do
    case $arg in
        -p | --project-name | --project-name=* | *market-leaders-prod*) echo "테스트에서 막은 인자" >&2; exit 97 ;;
        pull) [ ! -e "$work/pull-fails" ]; exit ;;
    esac
done
exec "$docker" "$@"
SHIM

# 이름과 값을 탭으로 나눈 한 줄씩 돌려준다. 실제 aws의 --query 'Parameters[].[Name,Value]' --output text와 같다.
cat >"$work/bin/aws" <<'SHIM'
#!/usr/bin/env bash
args=" $* "
for part in " ssm get-parameters-by-path " " --path /ml165/test " " --with-decryption " \
    " --query Parameters[].[Name,Value] " " --output text "; do
    [[ $args == *"$part"* ]] || { echo "가짜 aws가 모르는 호출: $part 없음" >&2; exit 98; }
done
cat "$work/ssm"
SHIM
chmod +x "$work/bin/docker" "$work/bin/aws"

sha() { printf "%040d" "$1" | tr 0 "$2"; }
FIRST=$(sha 1 a) SECOND=$(sha 2 b) THIRD=$(sha 3 c) CRASHES=$(sha 4 d) API_FAILS=$(sha 5 e)

image() { # SHA, /api/의 상태 코드
    "$docker" build -q -t "$repo:$1" --build-arg "VERSION=$1" --build-arg "STATUS=$2" - >/dev/null <<DOCKERFILE
FROM $nginx_image
ARG VERSION STATUS
RUN printf '%s\n' 'pid /tmp/nginx.pid; events {} http { access_log off; server { listen 8080;' \
    'location = /actuator/health { return 200 UP; }' \
    "location /api/ { return \$STATUS \$VERSION; } } }" > /app.conf \
 && printf '%s\n' '[ "\$1" != hold ] || exec sleep 600' "[ \$STATUS != crash ] || exit 1" \
    'exec nginx -c /app.conf -e stderr -g "daemon off;"' > /app.sh \
 && chown nginx /var/cache/nginx
USER nginx
ENTRYPOINT ["sh", "/app.sh"]
DOCKERFILE
}
# 첫 배포 때는 공개된 날짜가 없어 400이 온다.
image "$FIRST" 400 && image "$SECOND" 200 && image "$THIRD" 200 && image "$CRASHES" crash && image "$API_FAILS" 500 \
    || { echo "가짜 앱 이미지를 만들지 못했다"; exit 1; }

set_env() { # 이름, 값. 있으면 바꾸고 없으면 덧붙인다.
    grep -v "^$1=" "$dir/.env" >"$work/env"
    printf "%s=%s\n" "$1" "$2" >>"$work/env"
    cat "$work/env" >"$dir/.env"
}
env_of() { sed -n "s/^$1=//p" "$dir/.env" | tr -d "'\""; }

port=$((18200 + $$ % 1000)) # 동시에 실행해도 겹치지 않게 다르게 시작한다
while (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; do port=$((port + 1)); done

# 셸이나 sed가 해석하기 쉬운 글자를 넣는다.
PASSWORD='fake-pw $HOME&|\x"=#1' KEY='fake-key+/$(id)&==' SLACK='https://hooks.invalid/fake-slack' ORIGIN=fakeorigin0123456789
cp "$dir/.env.example" "$dir/.env"
chmod 600 "$dir/.env"
set_env HTTP_BIND "127.0.0.1:$port"
set_env IMAGE_REPO "$repo"
set_env SSM_PATH ""
set_env POSTGRES_PASSWORD "'$PASSWORD'"
set_env DATA_GO_KR_KEY "'$KEY'"
set_env SLACK_WEBHOOK_URL "'$SLACK'"
set_env ORIGIN_SECRET "$ORIGIN"

# ---- 도구

release() { # 출력은 $work/out에, 종료 코드는 그대로. 5분 안에 끝나지 않으면 124.
    local pid waited=0
    set -m
    (cd "$dir" && exec env -i HOME="$HOME" PATH="$work/bin:$PATH" TMPDIR="$work/tmp" ${DOCKER_HOST:+DOCKER_HOST="$DOCKER_HOST"} \
        COMPOSE_PROJECT_NAME="$project" project="$project" docker="$docker" work="$work" \
        bash ./release.sh "$@") >"$work/out" 2>&1 </dev/null &
    pid=$!
    set +m
    while kill -0 "$pid" 2>/dev/null; do
        [ $((waited += 1)) -le 300 ] || { kill -KILL -- "-$pid"; wait "$pid" 2>/dev/null; echo "5분을 넘겼다" >>"$work/out"; return 124; }
        sleep 1
    done
    wait "$pid"
    local code=$?
    cat "$work/out" >>"$work/all-output"
    return $code
}

hide() { # 실패를 보여 줄 때도 비밀값은 가린다.
    local text value
    text=$(cat "$work/out")
    for value in "$PASSWORD" "$KEY" "$SLACK" "$ORIGIN"; do text=${text//"$value"/(비밀값)}; done
    printf '%s\n' "$text" | tail -15 | sed 's/^/    | /'
}
failures=0
ok() { echo "통과: $1 (${SECONDS}초)"; }
fail() { echo "실패: $1"; hide; failures=$((failures + 1)); }
check() { local name=$1; shift; if "$@"; then ok "$name"; else fail "$name"; fi; }

# Nginx를 거친 답. "상태 코드 버전"
api() {
    "$docker" exec "$(service nginx)" sh -c 'printf "%s: %s" "$ORIGIN_SECRET_HEADER" "$ORIGIN_SECRET" |
        curl -s -w " %{http_code}" -H @- http://127.0.0.1/api/sector-categories'
}
serves() { [ "$(api)" = "$1 $2" ]; }
points_to() { # 지금 SHA, 되돌릴 SHA
    [ "$(env_of APP_BLUE_IMAGE)" = "$repo:$1" ] && [ "$(env_of JOB_IMAGE)" = "$repo:$1" ] && [ "$(env_of PREVIOUS_IMAGE)" = "$repo:$2" ]
}
state() { # 운영 명령을 뺀 컨테이너와 .env
    local name
    for name in app-blue nginx postgres; do "$docker" inspect -f '{{.Id}} {{.State.StartedAt}}' $(service $name); done
    cksum <"$dir/.env"
}
rejected() { # 실패하고 아무것도 바뀌지 않는다.
    local before code
    before=$(state)
    release "$@"
    code=$?
    [ $code -ne 0 ] && [ $code -ne 124 ] && [ "$(state)" = "$before" ]
}
both_rejected() { rejected deploy "$THIRD" && rejected rollback; }
other_lines() { grep -vE '^(APP_BLUE_IMAGE|JOB_IMAGE|PREVIOUS_IMAGE)=' "$dir/.env"; ls -l "$dir/.env" | cut -c1-10; }
sql() { "$docker" exec "$(service postgres)" psql -qAt -v ON_ERROR_STOP=1 -U market_leaders -d market_leaders -c "$1" >/dev/null; }
running_batch() { sql "DELETE FROM batch_attempt; INSERT INTO batch_attempt VALUES ($1, 'RUNNING')"; }

# ---- 테스트

lines=$(other_lines)
if release deploy "$FIRST" && serves "$FIRST" 400; then
    ok "첫 배포: 앱과 batch_attempt가 없어도 뜨고, 공개된 날짜가 없는 400도 정상으로 본다"
else
    fail "첫 배포"
    echo "첫 배포가 되지 않아 나머지는 실행하지 않았다."
    exit 1
fi
database=$(service postgres)

invalid_shas_rejected() {
    local value
    for value in "" abc123 "$(sha 1 g)" "${SECOND}0" latest; do rejected deploy "$value" || return 1; done
}
check "틀린 SHA는 거절한다" invalid_shas_rejected
check "되돌릴 이미지가 없으면 rollback은 실패한다" rejected rollback

sql "$(cat "$here/../backend/src/main/resources/db/migration/V6__create_batch_attempt.sql")" || { echo "batch_attempt를 만들지 못했다"; exit 1; }

second_deployed() { release deploy "$SECOND" && serves "$SECOND" 200 && points_to "$SECOND" "$FIRST"; }
check "새 SHA를 배포하면 새 버전이 답하고 이전 이미지를 기록한다" second_deployed
same_deployed() { release deploy "$SECOND" && serves "$SECOND" 200 && points_to "$SECOND" "$FIRST"; }
check "같은 SHA를 다시 배포해도 되돌릴 이미지가 그대로다" same_deployed

running_batch "now()"
check "배치가 실행 중이면 deploy와 rollback 모두 아무것도 바꾸지 않는다" both_rejected

# 앱이 시작하기 1초 전의 예약. 지금 앱이 실행한 것일 수 없다.
running_batch "timestamptz '$("$docker" inspect -f '{{.State.StartedAt}}' "$(service app-blue)")' - interval '1 second'"
"$docker" stop "$(service postgres)" >/dev/null
check "DB에 물어볼 수 없으면 배포하지 않는다" both_rejected
"$docker" start "$(service postgres)" >/dev/null
for _ in {1..60}; do
    [ "$("$docker" inspect -f "{{.State.Health.Status}}" "$(service postgres)")" != healthy ] || break
    sleep 1
done

touch "$work/pull-fails"
check "내려받지 못하면 아무것도 바꾸지 않는다" rejected deploy "$THIRD"
rm "$work/pull-fails"

third_deployed() { release deploy "$THIRD" && serves "$THIRD" 200 && points_to "$THIRD" "$SECOND"; }
check "앱이 꺼져 남은 RUNNING은 넘기고 배포한다" third_deployed
rolled_back() { release rollback && serves "$SECOND" 200 && [ "$(env_of APP_BLUE_IMAGE)" = "$repo:$SECOND" ] && [ "$(env_of JOB_IMAGE)" = "$repo:$SECOND" ]; }
check "rollback하면 이전 버전이 답한다" rolled_back

fails_with_guide() {
    release deploy "$1"
    local code=$?
    [ $code -ne 0 ] && [ $code -ne 124 ] && grep -qF "$SECOND" "$work/out" && grep -qF "release.sh rollback" "$work/out"
}
check "새 버전이 뜨지 않으면 실패하고 되돌릴 태그와 명령을 알려 준다" fails_with_guide "$CRASHES"
check "상태 확인은 되지만 API가 500이어도 실패하고, 되돌릴 태그는 앞의 실패한 버전이 아니다" fails_with_guide "$API_FAILS"
check "실패가 이어진 뒤에도 rollback하면 마지막으로 정상이던 버전이 답한다" rolled_back

check ".env의 다른 줄, 주석, 권한이 그대로다" [ "$(other_lines)" = "$lines" ]

# 여기부터 비밀값을 가짜 SSM에서만 받는다.
set_env SSM_PATH /ml165/test
for name in POSTGRES_PASSWORD DATA_GO_KR_KEY SLACK_WEBHOOK_URL ORIGIN_SECRET; do set_env $name ""; done
parameter() { printf '/ml165/test/%s\t%s\n' "$1" "$2"; }
{ parameter DATA_GO_KR_KEY "$KEY"; parameter ORIGIN_SECRET "$ORIGIN"; parameter POSTGRES_PASSWORD "$PASSWORD"; parameter SLACK_WEBHOOK_URL "$SLACK"; } >"$work/ssm-all"

missing_rejected() {
    local name
    for name in POSTGRES_PASSWORD DATA_GO_KR_KEY SLACK_WEBHOOK_URL ORIGIN_SECRET; do
        grep -v "/$name" "$work/ssm-all" >"$work/ssm"
        rejected deploy "$THIRD" || return 1
    done
}
check "SSM에서 하나라도 받지 못하면 아무것도 바꾸지 않는다" missing_rejected
cp "$work/ssm-all" "$work/ssm"

has_secrets() { # 컨테이너가 받은 값
    [ "$("$docker" exec "$1" printenv POSTGRES_PASSWORD)" = "$PASSWORD" ] && [ "$("$docker" exec "$1" printenv DATA_GO_KR_KEY)" = "$KEY" ] \
        && [ "$("$docker" exec "$1" printenv SLACK_WEBHOOK_URL)" = "$SLACK" ]
}
ssm_deployed() { release deploy "$THIRD" && serves "$THIRD" 200 && has_secrets "$(service app-blue)"; }
check "SSM의 값이 특수문자까지 그대로 앱에 들어간다" ssm_deployed

job_started() { release compose run -d --rm job hold && has_secrets "$(service job)"; }
check "release.sh compose로 비밀값을 넣어 운영 명령을 실행한다" job_started
check "운영 명령이 실행 중이면 deploy와 rollback 모두 아무것도 바꾸지 않는다" both_rejected

not_leaked() {
    local value
    for value in "$PASSWORD" "$KEY" "$SLACK" "$ORIGIN"; do
        ! grep -rqF -- "$value" "$dir" "$work/tmp" "$work/all-output" || return 1
    done
}
check "SSM의 값이 출력과 파일에 남지 않는다" not_leaked
check "DB 컨테이너는 처음부터 끝까지 같다" [ "$(service postgres)" = "$database" ]

[ $failures -eq 0 ] && echo "모두 통과 (${SECONDS}초)" || { echo "실패 ${failures}건 (${SECONDS}초)"; exit 1; }
