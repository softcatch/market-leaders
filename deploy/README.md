# 배포와 되돌리기

명령은 서버의 `deploy/`에서 실행한다. AWS에서 하는 일(SSM에서 비밀값 받기, S3에 올리기, CloudShell)은 자동 배포 권한 등록을 빼고 아직 AWS에서 확인하지 않았다.

## 처음 준비

1. 서버에 docker, docker compose, curl, aws, flock(util-linux)이 있어야 한다. Docker Compose는 v5.3.0과 v5.8.1에서 확인했다.
2. SSM Parameter Store의 한 경로 아래에 `POSTGRES_PASSWORD`, `DATA_GO_KR_KEY`, `SLACK_WEBHOOK_URL`, `ORIGIN_SECRET`을 SecureString으로 등록한다. 넷 중 하나라도 없으면 배포하지 않는다.
3. 서버의 IAM 역할에 그 경로의 `ssm:GetParametersByPath`를 허용한다. 직접 만든 KMS 키로 암호화했으면 `kms:Decrypt`도 필요하다.
4. `.env.example`을 `.env`로 복사하고 `chmod 600 .env`를 한다. `SSM_PATH`, `IMAGE_REPO`, `HTTP_BIND`, `BATCH_ENABLED`를 채운다.

`POSTGRES_PASSWORD`는 DB를 처음 만들 때만 적용된다. 나중에 SSM의 값만 바꾸면 앱이 DB에 접속하지 못한다.

## 배포

```shell
bash release.sh deploy <커밋 SHA 40자>
```

첫 배포도 같은 명령이며 DB와 Nginx를 함께 띄운다. 그다음부터는 앱만 바꾸고 그동안 잠시 끊긴다. DB 구조가 바뀌는 버전이면 먼저 백업한다.

- **평일 14시와 16시 앞뒤에는 배포하지 않는다.** 앱이 정각에 꺼져 있으면 그 예약은 실행되지 않고, 기록도 알림도 남지 않는다. 스크립트는 이 시각을 막지 않는다.
- 매일 배치나 운영 명령이 실행 중이면 거절한다. 확인한 뒤 앱을 바꾸기까지 몇 초의 틈은 있다.
- 접속이 끊겨 결과를 못 봤으면 같은 명령을 다시 실행한다.
- 앱이 멈춰 있으면(`bash release.sh compose ps`에 `app-blue`가 없으면) 먼저 `bash release.sh compose up -d --no-recreate`로 켠 뒤 배포한다. 멈춘 채 배포하면 직전 버전이 기록되지 않아, 되돌릴 때 그보다 더 이전 버전으로 간다.
- `compose.yaml`이나 Nginx 설정이 바뀌어도 DB와 Nginx는 다시 만들지 않는다. Nginx는 [아래](#nginx-설정-반영)처럼 직접 반영한다.

이미지는 `backend/`나 `.github/workflows/backend.yml`이 바뀐 `main` 커밋에만 있다. 그래서 `main`의 마지막 SHA에는 없을 수 있다. 저장소에서 후보를 찾고, 내려받을 수 있는지 확인한다.

```shell
git fetch origin && git log -5 --format='%H %s' origin/main -- backend .github/workflows/backend.yml
docker manifest inspect <Docker ID>/market-leaders-backend:<SHA> >/dev/null && echo 있음
```

**배치가 끝났는데도 막힐 때**: 앱이 결과를 기록하지 못하면 실행 중으로 남는다. 앱 로그에 "결과를 기록하지 못했다"가 있거나 그 예약의 결과 알림이 슬랙에 왔으면 끝난 것이다. 화면의 최근 날짜는 배치가 끝나기 전에 바뀔 수 있어 그것만으로 판단하지 않는다. 확실할 때만 앱을 다시 시작하고 배포한다. 앱이 뜨는 중이면 배포가 결과를 150초쯤까지 기다린다.

```shell
bash release.sh compose logs --since 3h app-blue
bash release.sh compose restart app-blue
```

## 되돌리기

```shell
bash release.sh rollback
```

- `.env`의 `PREVIOUS_IMAGE`로 바꾼다. 배포할 때 정상으로 답하던 버전만 여기에 기록된다. 앞 버전으로 다시 가려면 그 SHA로 `deploy`를 실행한다.
- **DB 구조는 되돌아가지 않는다.** 그래서 이전 버전 앱도 동작하는 DB 변경만 배포한다.
- 되돌렸다가 새 버전으로 다시 올렸고 그동안 과거 시세를 다시 받았으면 주봉과 월봉이 틀릴 수 있다. 배치가 없는 시간에 `price_bar`를 비우면 다음 배치가 다시 채운다. 자세한 절차는 운영 문서의 "보류된 날짜 처리"에 있다.

## 운영 명령

```shell
bash release.sh compose ps
bash release.sh compose run -d job --spring.profiles.active=collect --from=2026-01-06 --to=2026-01-06
docker logs -f <출력된 컨테이너 이름>
```

- `docker compose`를 직접 쓰지 않는다. 비밀값이 들어가지 않고, `run`이 DB를 다시 만들 수 있다. `release.sh`는 `run`에 `--no-deps`를 붙여 이를 막는다.
- `-d`로 실행하면 접속이 끊겨도 계속 돈다. 끝나면 `docker rm <컨테이너 이름>`으로 지운다.
- `compose config`는 비밀값을 화면에 그대로 보여 주므로 쓰지 않는다. `-q`를 붙이면 검사만 한다.

**`ORIGIN_SECRET`을 바꿨을 때**: Nginx는 배포로 바뀌지 않으므로 직접 다시 만든다. 하지 않으면 API가 모두 403이다. CloudFront가 보내는 값도 함께 바꾼다.

```shell
bash release.sh compose up -d nginx
```

## Nginx 설정 반영

`nginx/`가 바뀐 PR을 병합한 뒤 서버의 `deploy/`에서 실행한다. 검사를 통과할 때만 Nginx를 다시 만들고, 그동안 `/api`가 몇 초 끊긴다. 앱과 DB는 그대로다.

```shell
git rev-parse HEAD   # 되돌릴 때 쓸 지금 커밋
git fetch origin && git checkout --detach <커밋 SHA 40자> &&
  bash release.sh compose run --rm nginx nginx -t &&
  bash release.sh compose up -d --no-deps --force-recreate --wait nginx
```

- `syntax is ok`, `test is successful`이 나오고 마지막에 `Healthy`여야 한다. Nginx가 앱까지 닿아야 `Healthy`다.
- 되돌릴 때는 처음에 나온 커밋으로 둘째 줄부터 다시 실행한다.
- 저장소를 git으로 받지 않았으면 `git` 대신 그 커밋의 `deploy/nginx/default.conf.template`만 바꾼다. 파일만 바꾸거나 `--force-recreate`를 빼면 반영되지 않는다.

## 화면 파일 올리기

화면 코드(`frontend/`)나 `.github/workflows/frontend.yml`이 바뀐 PR을 `main`에 병합하면 GitHub Actions의 `frontend`가 빌드와 테스트를 한 뒤 S3에 올린다. 실패하면 올리지 않아 이전 화면이 남는다.

- **화면이 새 API를 쓰면 앱을 먼저 배포하고 화면 PR을 병합한다.** 앱은 저절로 배포되지 않는다.
- 병합이 겹치면 하나씩 실행하고, 기다리던 실행은 더 새 병합이 오면 취소된다. 앞 배포가 끝난 뒤 다음 화면 PR을 병합한다.

**되돌리기**: Actions > frontend에서 되돌아갈 커밋의 실행을 열고 `deploy` job만 다시 실행한다(job 이름 옆의 Re-run 단추). 그때 만든 파일을 그대로 올린다.

- `Re-run all jobs`는 빌드와 취약점 검사를 지금 기준으로 다시 해서 실패할 수 있으니 쓰지 않는다.
- 첫 실행부터 [30일까지, 50번까지](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs) 다시 실행할 수 있다. 그보다 오래됐거나 자동 배포 전의 버전이면 되돌리는 PR을 병합하거나 아래처럼 손으로 올린다.
- 다음 화면 병합 때 `main`의 내용이 다시 올라간다. 계속 되돌려 두려면 되돌리는 PR도 병합한다.

### 처음 한 번: 자동 배포 권한

자동 배포를 병합하기 전에 순서대로 끝낸다. AWS 계정을 옮기면 새 계정에서 2번과 3번을 다시 한다. 그 뒤 `main` push로 돈 마지막 실행의 `deploy`를 다시 실행하거나 손으로 올려야 새 계정에 화면이 올라간다.

1. GitHub 저장소의 Settings > Environments에서 `frontend-production`을 만든다. Deployment branches and tags를 Selected branches and tags로 바꾸고 브랜치 `main`만 추가한다. 아래 결과가 `[["branch","main"]]` 하나면 정상이다.

   ```shell
   gh api repos/softcatch/market-leaders/environments/frontend-production/deployment-branch-policies --jq '[.branch_policies[]|[.type,.name]]'
   ```

2. CloudShell에서 아래를 통째로 붙여 넣는다. GitHub가 쓸 IAM 역할을 만들고 화면 파일을 올리는 권한만 준다. 실패하면 고친 뒤 다시 실행해도 된다.
3. 나온 두 값을 1번 환경의 Environment secrets에 `AWS_ROLE_ARN`, `WEB_BUCKET`으로 등록한다. **값을 채팅, 이슈, PR에 붙이지 않는다.**

```bash
(
set -euo pipefail
export AWS_PAGER="" AWS_REGION=ap-southeast-2
ROLE=market-leaders-web-deploy
ISSUER=token.actions.githubusercontent.com
SUB="repo:softcatch@268078210/market-leaders@1507342272:environment:frontend-production"
tmp=$(mktemp -d)
trap 'r=$?; rm -rf "$tmp"; [ $r = 0 ] && echo "완료" || echo "실패: 위 오류를 확인한다"; printf -- "-----\n%.0s" 1 2 3 4 5' EXIT

origins=$(aws cloudfront list-distributions --query "DistributionList.Items[].Origins.Items[].DomainName" --output text)
BUCKET=$(tr -s '[:space:]' '\n' <<< "$origins" | sed -n 's/\.s3\.ap-southeast-2\.amazonaws\.com$//p' | sort -u)
[[ $BUCKET =~ ^[a-z0-9.-]+$ ]] || { echo "화면 버킷이 하나가 아니라 멈춘다"; exit 1; }
ACCOUNT=$(aws sts get-caller-identity --query Account --output text)
PROVIDER="arn:aws:iam::$ACCOUNT:oidc-provider/$ISSUER"

cat > "$tmp/trust.json" <<JSON
{"Version": "2012-10-17", "Statement": [{
  "Effect": "Allow", "Action": "sts:AssumeRoleWithWebIdentity", "Principal": {"Federated": "$PROVIDER"},
  "Condition": {"StringEquals": {"$ISSUER:aud": "sts.amazonaws.com", "$ISSUER:sub": "$SUB", "$ISSUER:ref": "refs/heads/main"}}}]}
JSON
cat > "$tmp/upload.json" <<JSON
{"Version": "2012-10-17", "Statement": [{
  "Effect": "Allow", "Action": "s3:PutObject",
  "Resource": ["arn:aws:s3:::$BUCKET/index.html", "arn:aws:s3:::$BUCKET/assets/*"]}]}
JSON

found=$(aws iam list-open-id-connect-providers --query "OpenIDConnectProviderList[?Arn=='$PROVIDER'].Arn" --output text)
if [[ $found == *"$PROVIDER"* ]]; then
  aws iam add-client-id-to-open-id-connect-provider --open-id-connect-provider-arn "$PROVIDER" --client-id sts.amazonaws.com
else
  aws iam create-open-id-connect-provider --url "https://$ISSUER" --client-id-list sts.amazonaws.com > /dev/null
fi
found=$(aws iam list-roles --query "Roles[?RoleName=='$ROLE'].RoleName" --output text)
if [[ $found == *"$ROLE"* ]]; then
  aws iam update-assume-role-policy --role-name "$ROLE" --policy-document "file://$tmp/trust.json"
else
  aws iam create-role --role-name "$ROLE" --assume-role-policy-document "file://$tmp/trust.json" > /dev/null
fi
aws iam put-role-policy --role-name "$ROLE" --policy-name upload-web --policy-document "file://$tmp/upload.json"
echo "AWS_ROLE_ARN: arn:aws:iam::$ACCOUNT:role/$ROLE"
echo "WEB_BUCKET: $BUCKET"
)
```

`SUB`는 GitHub가 이 저장소에서 보내는 이름이다. 저장소 이름이나 소유자를 바꾸면 `gh api repos/<소유자>/<저장소>/actions/oidc/customization/sub`의 `sub_claim_prefix`에 맞춰 고치고 다시 실행한다.

### 자동 배포가 안 될 때

개발자의 Mac에서 정한 SHA로 빌드해 묶는다.

```shell
SHA=<커밋 SHA>
git worktree add --detach "/tmp/web-$SHA" "$SHA"
(cd "/tmp/web-$SHA/frontend" && npm ci --ignore-scripts && npm run build) &&
  tar --no-xattrs --no-mac-metadata -czf ~/Downloads/web-$SHA.tgz -C "/tmp/web-$SHA/frontend/dist" .
git worktree remove --force "/tmp/web-$SHA"
```

시드니 리전의 CloudShell을 열고 Actions > Upload file로 올린 뒤 실행한다. `index.html`이 새 파일을 가리키므로 마지막에 올린다.

```shell
SHA=<커밋 SHA> BUCKET=<화면 버킷>
mkdir "web-$SHA" && tar -xzf "web-$SHA.tgz" -C "web-$SHA" &&
  aws s3 cp "web-$SHA/assets" "s3://$BUCKET/assets" --recursive --cache-control "public, max-age=31536000, immutable" &&
  aws s3 cp "web-$SHA/index.html" "s3://$BUCKET/index.html" --cache-control no-cache
```

이전 `assets`는 지우지 않는다. 이미 열린 화면이 쓰고 있을 수 있다. 되돌릴 때는 이전 SHA로 같은 일을 한다.
