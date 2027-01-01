# 백업, 복원, 계정 이전

DB를 매일 S3에 백업하고 14일 보관합니다. 만료되거나 덮어쓴 백업은 이전 버전으로 7일 더 남습니다. 개발자가 실행합니다.

**AWS 명령은 아직 AWS에서 실행해 보지 않았습니다.** 입력 형식만 확인했습니다. 백업과 복원, 앱 켜기, systemd 예약은 로컬의 가짜 자료로 확인했습니다.

- `[승인]`이 붙은 단계는 실행 직전에 개발자의 승인을 다시 받습니다. 자원을 만들거나 요금이 생깁니다.
- 버킷 이름, 계정 번호, 비밀값, 내려받기 링크를 저장소, 이슈, PR에 적지 않습니다.
- 서버 명령은 root로(`sudo -i`) `/opt/market-leaders/deploy`에서 실행합니다. 저장소를 다른 곳에 뒀으면 `market-leaders-backup.service`의 `ExecStart`도 고칩니다.
- `release.sh`는 [배포와 되돌리기](../README.md)에 있습니다.

## 1. 백업 버킷 만들기 `[승인]`

화면 파일 버킷과 다른 버킷을 씁니다. 백업 1개가 270MB면 현재 버전 14개와 이전 버전 약 7개, 모두 5.7GB에 월 0.14달러쯤입니다([S3 가격](https://aws.amazon.com/s3/pricing/), 시드니). 시드니 CloudShell에서 실행합니다.

```bash
export AWS_PAGER="" AWS_REGION=ap-southeast-2
BACKUP_BUCKET=<새 백업 버킷 이름>
ROLE=<서버의 IAM 역할 이름>
SSM_PATH=<.env의 SSM_PATH와 같은 값. 예: /market-leaders/prod>
ACCOUNT=$(aws sts get-caller-identity --query Account --output text)
```

```bash
aws s3api create-bucket --bucket "$BACKUP_BUCKET" --create-bucket-configuration LocationConstraint=ap-southeast-2 --query Location &&
aws s3api put-bucket-versioning --bucket "$BACKUP_BUCKET" --versioning-configuration Status=Enabled &&
aws s3api put-public-access-block --bucket "$BACKUP_BUCKET" \
  --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true &&
aws s3api put-bucket-encryption --bucket "$BACKUP_BUCKET" \
  --server-side-encryption-configuration '{"Rules":[{"ApplyServerSideEncryptionByDefault":{"SSEAlgorithm":"AES256"}}]}' &&
aws s3api put-bucket-lifecycle-configuration --bucket "$BACKUP_BUCKET" --lifecycle-configuration '{"Rules":[{
  "ID":"db-14-days","Status":"Enabled","Filter":{"Prefix":"db/"},
  "Expiration":{"Days":14},"NoncurrentVersionExpiration":{"NoncurrentDays":7},
  "AbortIncompleteMultipartUpload":{"DaysAfterInitiation":1}}]}'
```

버전 관리를 켜면 14일 만료는 백업을 바로 지우지 않고 삭제 표시를 붙여 이전 버전으로 돌립니다. `NoncurrentVersionExpiration`이 7일 뒤에 완전히 지웁니다. 남은 삭제 표시는 [S3가 자동으로 정리합니다](https://docs.aws.amazon.com/AmazonS3/latest/userguide/lifecycle-configuration-examples.html).

`AbortIncompleteMultipartUpload`는 올리다 끊긴 조각을 지웁니다. 남겨 두면 목록에 보이지 않은 채 요금이 나옵니다.

서버에는 `db/`에 올리고 읽는 권한과 슬랙 주소를 읽는 권한만 줍니다. 지우기와 버킷 설정 변경 권한은 주지 않습니다.

```bash
aws iam put-role-policy --role-name "$ROLE" --policy-name market-leaders-backup --policy-document '{"Version":"2012-10-17","Statement":[
  {"Effect":"Allow","Action":["s3:PutObject","s3:GetObject"],"Resource":"arn:aws:s3:::'"$BACKUP_BUCKET"'/db/*"},
  {"Effect":"Allow","Action":"ssm:GetParameter","Resource":"arn:aws:ssm:ap-southeast-2:'"$ACCOUNT"':parameter'"$SSM_PATH"'/SLACK_WEBHOOK_URL"}]}'
```

중간에 실패하면 `create-bucket`부터 다시 하지 말고 실패한 명령부터 이어서 합니다. 아래 확인 결과가 맞고 버전 관리를 켠 지 15분이 지나기 전에는 백업을 올리지 않습니다. 설정이 퍼지는 데 [최대 15분이 걸립니다](https://docs.aws.amazon.com/AmazonS3/latest/userguide/manage-versioning-examples.html).

확인합니다. 차례로 `Enabled`, `true` 4개, `AES256`, 규칙 하나에 14일(`Expiration`), 7일(`NoncurrentVersionExpiration`), 1일(`AbortIncompleteMultipartUpload`)이 나와야 합니다.

```bash
aws s3api get-bucket-versioning --bucket "$BACKUP_BUCKET"
aws s3api get-public-access-block --bucket "$BACKUP_BUCKET"
aws s3api get-bucket-encryption --bucket "$BACKUP_BUCKET"
aws s3api get-bucket-lifecycle-configuration --bucket "$BACKUP_BUCKET"
```

## 2. 매일 백업 켜기 `[승인]`

서버에서 설정 파일을 만듭니다. 비밀값은 넣지 않습니다.

```bash
mkdir -p /etc/market-leaders
cat >/etc/market-leaders/backup.env <<'END'
BACKUP_BUCKET=<백업 버킷 이름>
SSM_PATH=<.env의 SSM_PATH와 같은 값>
AWS_REGION=ap-southeast-2
END
```

한 번 직접 실행해 확인한 뒤 예약을 켭니다.

```bash
cp backup/market-leaders-backup.{service,timer} /etc/systemd/system/ && systemctl daemon-reload
systemctl start market-leaders-backup; journalctl -u market-leaders-backup -n 5 -o cat
```

`완료: <시각>.dump`가 나오고, CloudShell에서 `aws s3 ls "s3://$BACKUP_BUCKET/db/"`에 같은 파일이 보여야 합니다.

```bash
systemctl enable --now market-leaders-backup.timer
systemctl list-timers market-leaders-backup.timer
```

매일 한국 시간 03:00에 실행합니다. 서버가 꺼져 있어 지나갔으면 켜진 뒤 실행합니다.

**실패하면** 슬랙으로 알리고 5분 간격으로 모두 3번까지 시도합니다. 알림은 실패할 때마다 오고, 다시 시도해 성공한 것은 알리지 않습니다. 이전 백업은 그대로 있습니다. 원인과 마지막 결과는 여기서 봅니다.

```bash
journalctl -u market-leaders-backup --since -1d -o short-iso
```

원인을 고치고 바로 다시 할 때는 시도 횟수를 먼저 지웁니다. 지우지 않으면 2시간 안에는 시작이 거절됩니다.

```bash
systemctl reset-failed market-leaders-backup; systemctl start market-leaders-backup
```

## 3. 복원

**앱을 켜기 전에 합니다.** 앱이 먼저 뜨면 테이블을 만들어 복원이 거절됩니다. 새 서버에서는 [처음 준비](../README.md#처음-준비)로 `.env`까지 만든 뒤 시작합니다.

1. DB만 띄웁니다. 아직 배포한 이미지가 없어 이미지 이름은 아무 값이나 넣습니다. `.env`에는 남지 않습니다.

   ```bash
   APP_BLUE_IMAGE=none JOB_IMAGE=none bash release.sh compose up -d --wait postgres
   ```

2. 백업을 받습니다. 파일 이름은 CloudShell의 `aws s3 ls "s3://<백업 버킷 이름>/db/"`에서 고릅니다.

   ```bash
   umask 077
   aws s3 cp "s3://<백업 버킷 이름>/db/<파일 이름>" /var/tmp/restore.dump
   ```

3. 복원합니다. 도중에 실패하면 아무것도 남지 않으므로 원인을 고치고 다시 실행합니다.

   ```bash
   bash backup/restore.sh /var/tmp/restore.dump
   ```

4. 출력된 테이블별 행 수를 원본의 `bash backup/counts.sh` 결과와 비교합니다. 원본이 없으면 `daily_price`가 0이 아닌지 봅니다.
5. 앱을 켜고 받은 파일을 지웁니다.

   ```bash
   bash release.sh deploy <커밋 SHA 40자>
   rm /var/tmp/restore.dump
   ```

`VACUUM ANALYZE가 실패했다`가 나오면 자료는 들어간 것입니다. 복원 직후에는 통계가 없어 느리므로 앱을 켜기 전에 다시 실행합니다.

```bash
APP_BLUE_IMAGE=none JOB_IMAGE=none bash release.sh compose exec postgres psql -U market_leaders -d market_leaders -c 'VACUUM (ANALYZE)'
```

**쓰던 서버의 자료가 망가졌을 때**는 앱을 멈추고, 지금 DB의 이름을 바꿔 남겨 둔 채 빈 DB를 만듭니다. 그다음 위의 2~4번을 하고 앱을 켠 뒤 받은 파일을 지웁니다.

```bash
bash release.sh compose stop app-blue
bash release.sh compose exec postgres psql -v ON_ERROR_STOP=1 -U market_leaders -d postgres \
  -c 'ALTER DATABASE market_leaders RENAME TO market_leaders_old' -c 'CREATE DATABASE market_leaders'
```

```bash
bash release.sh compose start app-blue
rm /var/tmp/restore.dump
```

디스크에 DB 두 벌이 들어갈 자리가 있는지 `df -h`로 먼저 봅니다. `market_leaders_old`는 개발자가 확인한 뒤 지웁니다.

**걸리는 시간**(2027-01-01, 개발용 Mac, DB 메모리 640MB, 가짜 시세와 지표 각 443만 행, DB 1.4GB): 백업 25초, 파일 270MB, 복원 28초. 서버는 더 느릴 수 있습니다.

### 덮어쓰거나 지워진 백업 받기

7일 안에만 됩니다. 서버에는 이전 버전을 읽는 권한이 없으므로 시드니 CloudShell에서 합니다. 파일 이름을 모르면 `--prefix`를 `db/`까지만 적습니다.

서버를 빼앗겼다면 먼저 그 서버 역할의 권한을 끊고, 새 서버와 새 이름의 역할로 복원합니다.

```bash
aws s3api list-object-versions --bucket "<백업 버킷 이름>" --prefix "db/<파일 이름>" \
  --query 'Versions[].[LastModified,VersionId,Size,IsLatest,Key]' --output table
```

목록과 파일 이름의 시각은 UTC입니다. 한국 시간은 9시간을 더합니다. 문제가 생기기 전 시각의 `VersionId`를 골라 받고, 새 이름으로 다시 올립니다.

```bash
aws s3api get-object --bucket "<백업 버킷 이름>" --key "db/<파일 이름>" --version-id "<VersionId>" old.dump &&
sha256sum old.dump &&
aws s3 cp old.dump "s3://<백업 버킷 이름>/db/restored-<파일 이름>"
rm -f old.dump
```

출력된 해시를 적어 둡니다. 받기나 올리기가 실패해도 `old.dump`는 지워지므로, 오류가 나오면 이 명령을 처음부터 다시 실행합니다.

그다음 `restored-<파일 이름>`으로 위의 복원을 합니다. 2단계로 받은 뒤 `restore.sh`를 실행하기 전에 서버에서 해시를 봅니다. 적어 둔 값과 다르면 복원하지 않습니다.

```bash
sha256sum /var/tmp/restore.dump
```

### 한 달에 한 번 연습

운영 DB가 아니라 개발자의 Mac에 따로 띄운 컨테이너에 복원합니다. S3 콘솔에서 최신 백업을 내려받고, 저장소의 `deploy/`에서 실행합니다.

```bash
docker run -d --name restore-drill --network none -m 640m \
  --label com.docker.compose.project=restore-drill --label com.docker.compose.service=postgres \
  -e POSTGRES_DB=market_leaders -e POSTGRES_USER=market_leaders -e POSTGRES_PASSWORD=drill postgres:18.7
until docker exec restore-drill pg_isready -q -h 127.0.0.1 -U market_leaders; do sleep 1; done
time COMPOSE_PROJECT_NAME=restore-drill bash backup/restore.sh <내려받은 파일>
```

같은 날 14시 전에 서버에서 `bash backup/counts.sh`를 실행해 행 수를 비교하고, 걸린 시간을 적어 둡니다. 끝나면 컨테이너와 파일을 지웁니다.

```bash
docker rm -fv restore-drill
rm <내려받은 파일>
```

## 4. 계정 이전

운영 문서의 "계정 이전" 8단계와 번호가 같습니다. 평일 14시와 16시 앞뒤를 피합니다.

1. `[승인]` 새 계정에 비용 알림, S3, EC2, SSM의 비밀값을 만들고 이 문서의 1번으로 백업 버킷을 만듭니다. 새 서버의 `.env`는 `BATCH_ENABLED=false`로 둡니다.
2. 이전 서버에서 `.env`를 `BATCH_ENABLED=false`로 고칩니다. 운영 명령이 실행 중이 아닌지 보고 앱을 다시 만든 뒤, 마지막 백업을 만들고 행 수를 적어 둡니다.

   ```bash
   bash release.sh compose ps -a job
   bash release.sh compose up -d --no-deps --wait app-blue
   bash release.sh compose exec app-blue printenv MARKETLEADERS_BATCH_ENABLED
   systemctl start market-leaders-backup; journalctl -u market-leaders-backup -n 5 -o cat
   bash backup/counts.sh
   ```

   `false`와 `완료`가 나와야 합니다.
3. 백업을 옮겨 복원합니다. 이전 계정의 CloudShell에서 한 시간짜리 내려받기 링크를 만듭니다. **링크를 가진 사람은 누구나 백업을 받을 수 있으니** 새 서버에만 붙여 넣습니다.

   ```bash
   aws s3 presign "s3://<이전 백업 버킷 이름>/db/<파일 이름>" --expires-in 3600 --region ap-southeast-2
   ```

   새 서버에서 3번의 1단계로 DB를 띄우고, 2단계 대신 아래로 받습니다. 링크는 화면과 명령 기록에 남지 않습니다.

   ```bash
   umask 077; read -rs -p '링크: ' URL; echo
   printf 'url = "%s"\n' "$URL" | curl -sS --fail -o /var/tmp/restore.dump -K - && echo 받음; unset URL
   ```

   3번의 3단계로 복원하고, 행 수가 2에서 적은 것과 모두 같은지 봅니다. 다르면 멈춥니다.
4. 이전 서버와 같은 커밋 SHA로 앱을 켜고 받은 파일을 지웁니다.

   ```bash
   bash release.sh deploy <커밋 SHA 40자>
   rm /var/tmp/restore.dump
   ```

5. `[승인]` [CloudFront와 비밀번호](../cloudfront/README.md), [자동 차단기](../breaker/README.md)를 만들고 서버에 직접 접속되지 않는지 확인합니다.
6. 화면 파일을 올리고([방법](../README.md#화면-파일-올리기)) 도메인을 새 CloudFront로 바꿉니다.
7. 새 서버의 `.env`를 `BATCH_ENABLED=true`로 고치고 `bash release.sh compose up -d --no-deps --wait app-blue`를 실행합니다. 이 문서의 2번으로 매일 백업도 켭니다. 다음 배치가 정상으로 끝났다는 알림을 확인합니다.
8. 이전 계정의 자원은 개발자가 확인한 뒤 지웁니다.

7번 전에 문제가 생기면 이전 서버의 `BATCH_ENABLED`를 `true`로 되돌리고 앱을 다시 만듭니다. 두 서버의 배치를 동시에 켜지 않습니다.

## 5. 한계

- 백업이 14일 넘게 멈추면 현재 백업이 모두 만료되고, 이전 버전도 7일 뒤 사라집니다. 21일쯤 지나면 남는 백업이 없습니다. 한 달에 한 번 연습할 때 최신 백업의 날짜도 봅니다.
- 서버가 멈춰 있으면 백업도 실패 알림도 없습니다.
- `/etc/market-leaders/backup.env`가 없거나 `SSM_PATH`가 비어 있어도 백업과 실패 알림이 모두 없습니다.
- 마지막 백업 뒤의 자료는 최대 하루치를 잃을 수 있습니다. 시세는 다시 수집할 수 있습니다.
- 서버 권한을 빼앗기면 같은 이름으로 덮어써 백업을 망가뜨릴 수 있습니다. 덮어쓰기 전 내용은 이전 버전으로 남고 서버 권한으로는 지울 수 없지만, 7일이 지나면 사라집니다. 그 안에 [이전 버전을 받습니다](#덮어쓰거나-지워진-백업-받기).
- 서버를 빼앗긴 뒤에 만들어졌거나 바뀐 백업은 복원하지 않습니다.
- AWS 밖에는 사본을 두지 않습니다(2027-01-01 개발자 결정). AWS 계정을 잃으면 백업도 잃습니다.
