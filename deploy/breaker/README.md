# 자동 차단기

1분마다 CloudFront 요청 수를 읽고, 기준을 넘으면 CloudFront를 끄고 메일을 1건 보냅니다. 자동으로 다시 켜지 않습니다.

- 개발자가 CloudShell에서 직접 실행합니다. 리전은 0번의 명령이 시드니(`ap-southeast-2`)로 정합니다.
- **`# AWS 미실행`이 붙은 블록은 시험한 뒤에 새로 쓰거나 바꾼 것이라 AWS에서 실행하지 않았습니다.**
- 계정 번호, 배포 ID, 메일 주소, 실제 기준은 저장소, 이슈, PR에 적지 않습니다. 오류 로그에는 계정 번호가 나올 수 있으니 이슈에 그대로 붙이지 않습니다.

## AWS에서 시험한 결과 (2027-01-01)

| 확인 | 결과 |
| --- | --- |
| 요청 20건이 지표에 모두 읽히기까지 | 약 2분 38초 |
| 기준을 넘긴 뒤 CloudFront가 꺼지기까지 | 57초. 지표가 일부만 들어온 때 이미 기준을 넘어 빨랐음 |
| 비밀번호에 막힌 요청(401) | 요청으로 셈 |
| 차단 메일 | 1건 |
| 끄기 전후의 설정 | `Enabled` 말고 같음 |
| 다시 켠 뒤 | 앞 요청을 빼고 새로 셈. 28분 동안 꺼지지 않음 |
| Lambda를 멈춘 뒤 메일이 오기까지 | 약 10분 |

확인하지 못한 것: 오류 알람(`traffic-breaker-error`) 메일이 오는지, `cloudfront:GetVpcOrigin` 권한을 빼도 되는지, 화면 한 번의 요청 수.

## 0. 준비

CloudShell을 새로 열 때마다 빈 값을 채워 먼저 실행합니다.

```bash
MAIL=                 # 알림 받을 메일
HOURLY_LIMIT=         # docs/09에 정한 값. 쉼표 없이 숫자만
DAILY_LIMIT=          # docs/09에 정한 값. 쉼표 없이 숫자만
```

```bash
# AWS 미실행
cd ~; export AWS_REGION=ap-southeast-2 AWS_DEFAULT_REGION=ap-southeast-2 AWS_PAGER=""
NAME=traffic-breaker
need() { local v; for v; do [[ ${!v} != None && ${!v} =~ ^[^[:space:]]+$ ]] || { echo "$v 값이 없거나 2개 이상입니다. 멈춥니다."; return 1; }; done; }
DISTRIBUTION_ID=$(aws cloudfront list-distributions --query "DistributionList.Items[?Comment=='market-leaders'].Id" --output text)
VPC_ORIGIN_ID=$(aws cloudfront list-vpc-origins --query "VpcOriginList.Items[?Name=='market-leaders-server'].Id" --output text)
ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
TOPIC_ARN="arn:aws:sns:ap-southeast-2:$ACCOUNT_ID:$NAME"
FUNCTION_ARN="arn:aws:lambda:ap-southeast-2:$ACCOUNT_ID:function:$NAME"

# 기준 바꾸기: set_limits <1시간 기준> <24시간 기준>
set_limits() {
  need DISTRIBUTION_ID && [[ $1 =~ ^[0-9]+$ && $2 =~ ^[0-9]+$ ]] || { echo "기준을 바꾸지 않았습니다."; return 1; }
  aws lambda update-function-configuration --function-name "$NAME" --query LastUpdateStatus \
    --environment "Variables={DISTRIBUTION_ID=$DISTRIBUTION_ID,TOPIC_ARN=$TOPIC_ARN,HOURLY_LIMIT=$1,DAILY_LIMIT=$2}"
}
# Enabled를 뺀 배포 설정의 해시. 설정에는 비밀 헤더가 있어 값은 출력하지 않는다
settings_hash() (
  set -o pipefail
  aws cloudfront get-distribution-config --id "$DISTRIBUTION_ID" --output json | jq -S '.DistributionConfig | del(.Enabled)' | sha256sum
)
need MAIL HOURLY_LIMIT DAILY_LIMIT DISTRIBUTION_ID VPC_ORIGIN_ID
```

아무것도 나오지 않아야 합니다. `값이 없거나 2개 이상`이 나오면 멈춥니다. VPC 오리진을 쓰지 않을 때만 `VPC_ORIGIN_ID`는 없어도 됩니다.

만들 때만 파일을 받습니다. 두 파일 모두 `OK`가 나와야 합니다. 다르면 파일을 지우니 멈춥니다. 파일이 바뀌면 `COMMIT`과 해시도 바꿉니다.

```bash
# AWS 미실행
COMMIT=bd10a4c9b9fc6af66d66ea9ca4feb7fcacad1b4c
URL="https://raw.githubusercontent.com/softcatch/market-leaders/$COMMIT/deploy/breaker"
curl -fsSO "$URL/breaker.py" && curl -fsSO "$URL/policy.json" && sha256sum -c <<'EOF' || rm -f breaker.py policy.json
c889a8cedc3cc54ae7bbe7a6fb4dc4ae1fa49ca44eb52bc4985c25aae5cee60a  breaker.py
71fbfdcff771e3ab0a3e39424d618031baefdf66d5b8b257459e728dc86fc6c5  policy.json
EOF
```

**창이 끊기면** 새 창에서 위의 파일 받기만 빼고 0번을 다시 한 뒤, 지금 상태부터 봅니다. 몇 분씩 기다리는 명령은 창이 끊길 수 있지만(다시 켜기 시험에서 실제로 끊김) 시험은 AWS에서 계속됩니다.

```bash
# AWS 미실행
aws lambda get-function-configuration --function-name "$NAME" --query "Environment.Variables.[HOURLY_LIMIT,DAILY_LIMIT]" --output text
aws lambda get-function-concurrency --function-name "$NAME" --query ReservedConcurrentExecutions --output text
aws cloudfront get-distribution --id "$DISTRIBUTION_ID" --query "Distribution.[DistributionConfig.Enabled,Status,LastModifiedTime]" --output text
aws logs tail "/aws/lambda/$NAME" --since 1h
```

1. 첫 줄은 지금 기준입니다. `docs/09`와 다르면 낮춘 채 끊긴 것입니다. 시험을 이어 하지 않으면 바로 `set_limits "$HOURLY_LIMIT" "$DAILY_LIMIT"`로 되돌립니다.
2. 둘째 줄이 `0`이면 Lambda를 멈춘 채입니다. 멈춤 메일을 확인했거나 시험을 이어 하지 않으면 [시험](#2-시험)의 `delete-function-concurrency`로 다시 돌립니다.
3. 셋째 줄은 켜짐 여부, 적용 상태, 마지막 변경 시각(UTC)입니다. 로그와 함께 보고 끊긴 단계부터 이어 합니다.

## 1. 만들기

**메일 주제.** 받은 메일에서 구독 확인을 눌러야 알림이 옵니다. 마지막 명령에 `PendingConfirmation`이 나오면 아직 누르지 않은 것입니다.

**알림 메일을 전달하지 않습니다.** 메일에 구독 해지 링크가 있어 받은 사람이 해지할 수 있습니다. 구독이 해지되면 차단 메일과 알람이 모두 오지 않습니다.

```bash
aws sns create-topic --name "$NAME"
aws sns subscribe --topic-arn "$TOPIC_ARN" --protocol email --notification-endpoint "$MAIL"
```

```bash
aws sns list-subscriptions-by-topic --topic-arn "$TOPIC_ARN" --query "Subscriptions[].SubscriptionArn"
```

**Lambda 역할과 로그.** VPC 오리진을 쓰지 않으면 `policy.json`에서 `ReadVpcOrigin` 항목을 먼저 지웁니다.

```bash
aws logs create-log-group --log-group-name "/aws/lambda/$NAME"
aws logs put-retention-policy --log-group-name "/aws/lambda/$NAME" --retention-in-days 30

aws iam create-role --role-name "$NAME" --query Role.Arn --assume-role-policy-document '{
  "Version": "2012-10-17",
  "Statement": [{"Effect": "Allow", "Principal": {"Service": "lambda.amazonaws.com"}, "Action": "sts:AssumeRole"}]
}'
aws iam put-role-policy --role-name "$NAME" --policy-name "$NAME" --policy-document "$(
  sed -e "s/ACCOUNT_ID/$ACCOUNT_ID/" -e "s/DISTRIBUTION_ID/$DISTRIBUTION_ID/" -e "s/VPC_ORIGIN_ID/$VPC_ORIGIN_ID/" policy.json)"
```

**Lambda.** 역할을 만든 직후에는 "cannot be assumed" 오류가 날 수 있습니다. 10초쯤 뒤에 다시 실행합니다.

```bash
# AWS 미실행
zip breaker.zip breaker.py &&
aws lambda create-function --function-name "$NAME" --runtime python3.14 --architectures arm64 \
  --handler breaker.handler --role "arn:aws:iam::$ACCOUNT_ID:role/$NAME" \
  --memory-size 256 --timeout 30 --zip-file fileb://breaker.zip --query State \
  --environment "Variables={DISTRIBUTION_ID=$DISTRIBUTION_ID,TOPIC_ARN=$TOPIC_ARN,HOURLY_LIMIT=$HOURLY_LIMIT,DAILY_LIMIT=$DAILY_LIMIT}"
aws lambda wait function-active-v2 --function-name "$NAME"
aws lambda put-function-event-invoke-config --function-name "$NAME" \
  --maximum-retry-attempts 0 --maximum-event-age-in-seconds 60
```

마지막 명령은 자동 재시도를 끕니다. 1분 뒤 어차피 다시 실행되고, 멈춘 동안 쌓인 실행이 한꺼번에 돌지 않게 합니다.

**1분 일정.** 여기서도 역할 오류가 나면 10초쯤 뒤에 다시 실행합니다.

```bash
aws iam create-role --role-name "$NAME-schedule" --query Role.Arn --assume-role-policy-document '{
  "Version": "2012-10-17",
  "Statement": [{"Effect": "Allow", "Principal": {"Service": "scheduler.amazonaws.com"}, "Action": "sts:AssumeRole",
    "Condition": {"StringEquals": {"aws:SourceAccount": "'"$ACCOUNT_ID"'"}}}]
}'
aws iam put-role-policy --role-name "$NAME-schedule" --policy-name "$NAME-schedule" --policy-document '{
  "Version": "2012-10-17",
  "Statement": [{"Effect": "Allow", "Action": "lambda:InvokeFunction", "Resource": "'"$FUNCTION_ARN"'"}]
}'
aws scheduler create-schedule --name "$NAME" --schedule-expression "rate(1 minute)" \
  --flexible-time-window Mode=OFF --target '{
    "Arn": "'"$FUNCTION_ARN"'",
    "RoleArn": "arn:aws:iam::'"$ACCOUNT_ID"':role/'"$NAME"'-schedule",
    "RetryPolicy": {"MaximumRetryAttempts": 0, "MaximumEventAgeInSeconds": 60}
  }'
```

2~3분 뒤 로그를 봅니다. 1분마다 `1시간 N건, 24시간 N건, 지표 N개`가 한 줄씩 나와야 합니다. 화면을 몇 번 열었는데 10분이 지나도 `지표 0개`면 지표를 읽지 못하는 것이니 멈추고 확인합니다.

```bash
aws logs tail "/aws/lambda/$NAME" --since 10m
```

**알람 2개.** 로그가 나온 뒤에 만듭니다. 먼저 만들면 실행 기록이 없어 바로 울립니다.

```bash
# 5분 동안 실행되지 않음. 데이터가 없는 것도 멈춘 것으로 본다
aws cloudwatch put-metric-alarm --alarm-name "$NAME-stopped" \
  --namespace AWS/Lambda --metric-name Invocations --dimensions Name=FunctionName,Value="$NAME" \
  --statistic Sum --period 60 --evaluation-periods 5 --threshold 1 \
  --comparison-operator LessThanThreshold --treat-missing-data breaching --alarm-actions "$TOPIC_ARN"
# 오류가 1건이라도 남
aws cloudwatch put-metric-alarm --alarm-name "$NAME-error" \
  --namespace AWS/Lambda --metric-name Errors --dimensions Name=FunctionName,Value="$NAME" \
  --statistic Sum --period 60 --evaluation-periods 1 --threshold 1 \
  --comparison-operator GreaterThanOrEqualToThreshold --treat-missing-data notBreaching --alarm-actions "$TOPIC_ARN"
```

알람은 상태가 바뀔 때만 메일을 보냅니다. 오류가 계속되는 동안에는 다시 오지 않습니다.

**`traffic-breaker-stopped` 메일이 오면 CloudFront는 켜진 채 막을 것이 없는 상태입니다.** 바로 못 고치면 [CloudFront를 직접 끕니다](../cloudfront/README.md#7-끄기).

## 2. 시험

**CloudFront가 실제로 꺼져 접속이 끊깁니다.** 화면을 공개하기 전이나 쓰는 사람이 없을 때 합니다.

**꺼지고 메일이 1건 오는지**

**로그의 1시간 건수가 30건보다 적을 때 시작합니다.** 그러면 앞 요청이 1시간 범위를 벗어나도 60건만으로 기준을 넘어, 1시간을 기다릴 필요가 없습니다. 시험하는 동안 화면을 열지 않습니다. 창이 끊기면 [0번](#0-준비)의 "창이 끊기면"대로 이어 합니다.

1. 지금 설정의 해시만 파일에 남기고, 로그의 1시간 건수보다 20 큰 값을 1시간 기준으로 넣습니다. 24시간 기준은 그대로 둡니다.

   ```bash
   # AWS 미실행
   if settings_hash > before.sha256; then cat before.sha256; set_limits 1시간기준 "$DAILY_LIMIT"
   else rm -f before.sha256; echo "해시를 남기지 못해 기준을 바꾸지 않았습니다. 멈춥니다."; fi
   ```

2. 요청을 60번 보냅니다. 비밀번호 없이 보내 모두 401이지만 요청으로 셉니다.

   ```bash
   DOMAIN=$(aws cloudfront get-distribution --id "$DISTRIBUTION_ID" --query Distribution.DomainName --output text)
   for i in $(seq 60); do curl -s -o /dev/null "https://$DOMAIN/"; done; date -u
   ```

3. 로그에 `CloudFront를 끔`이 나올 때까지 기다립니다. `Ctrl+C`로 끝냅니다.

   ```bash
   aws logs tail "/aws/lambda/$NAME" --since 5m --follow
   ```

4. 다시 켜기 전에, 끄면서 `Enabled` 말고 달라진 설정이 없는지 봅니다. `같음`이 나와야 합니다. 창이 끊겼어도 1번을 다시 하지 않고 이 명령만 실행합니다.

   ```bash
   # AWS 미실행
   if ! AFTER=$(settings_hash) || [ ! -s before.sha256 ]; then echo "확인 못 함"
   elif [ "$(cat before.sha256)" = "$AFTER" ]; then echo "같음"
   else echo "다름"; fi
   ```

5. 2번의 시각부터 로그의 시각, 메일이 온 시각까지 걸린 시간을 이슈에 적습니다. 5분 더 기다려 차단 메일이 1건뿐인지 봅니다.

**다시 켜면 새로 세는지**

1. 낮춘 기준을 그대로 둔 채 [다시 켜기](#3-다시-켜기)의 명령을 실행합니다.
2. 로그의 `UTC부터` 시각이 켠 시각의 다음 분이고, 건수에 켜기 전 요청이 없는지 봅니다. 앞에서 꺼지는 데 걸린 시간의 두 배 동안 꺼지지 않아야 합니다. 그동안 화면을 열지 않습니다.
3. **기준을 되돌립니다.** 출력된 값이 `docs/09`와 같은지 확인합니다.

   ```bash
   set_limits "$HOURLY_LIMIT" "$DAILY_LIMIT"
   aws lambda get-function-configuration --function-name "$NAME" \
     --query "Environment.Variables.[HOURLY_LIMIT,DAILY_LIMIT]"
   ```

**Lambda를 멈추면 메일이 오는지**

```bash
aws lambda put-function-concurrency --function-name "$NAME" --reserved-concurrent-executions 0
```

`traffic-breaker-stopped` 메일을 기다립니다. CloudWatch가 데이터를 넉넉히 되돌아보므로 5분보다 늦습니다(시험에서 약 10분). 메일이 오면 **반드시 다시 돌립니다.** 로그가 다시 나오고 알람이 `OK`가 되는지 봅니다.

```bash
aws lambda delete-function-concurrency --function-name "$NAME"
```

```bash
aws cloudwatch describe-alarms --alarm-name-prefix "$NAME" --query "MetricAlarms[].[AlarmName,StateValue]"
```

**화면 한 번의 요청 수**

앞의 시험과 섞이지 않게 맨 끝에, 화면 파일이 올라간 뒤에 잽니다.

1. 로그의 24시간 건수가 10분 동안 그대로인지 보고 적어 둡니다.
2. 시크릿 창으로 화면을 한 번 열고, 다 뜨면 닫습니다.
3. 건수가 늘었다가 10분 동안 그대로면, 늘어난 만큼을 이슈에 적습니다.

## 3. 다시 켜기

원인은 Nginx 로그에서 찾습니다. 거기 없으면 비밀번호에 막힌 요청이나 화면 파일 요청처럼 CloudFront에서 끝난 것이니 CloudFront 지표(4xx 비율 등)를 봅니다.

원인을 막은 뒤에 켭니다. 0번을 먼저 실행합니다.

```bash
# AWS 미실행
CURRENT=$(aws cloudfront get-distribution-config --id "$DISTRIBUTION_ID" --output json) &&
  ETAG=$(jq -er .ETag <<<"$CURRENT") && need ETAG &&
  CURRENT=$(jq -ce '.DistributionConfig | .Enabled = true' <<<"$CURRENT") &&
  printf '%s' "$CURRENT" | aws cloudfront update-distribution --id "$DISTRIBUTION_ID" --if-match "$ETAG" \
    --distribution-config file:///dev/stdin --query "Distribution.[Status,DistributionConfig.Enabled]" &&
  aws cloudfront wait distribution-deployed --id "$DISTRIBUTION_ID"
```

`CURRENT`에는 오리진 비밀 헤더가 들어 있을 수 있으니 출력하거나 파일로 남기지 않습니다. 끝나면 화면과 API를 열어 봅니다.

## 4. 코드 바꾸기와 되돌리기

0번의 파일 받기에서 `COMMIT`과 `breaker.py`의 해시를 바꾸거나 되돌릴 버전의 것으로 바꿔 받은 뒤 실행합니다. 해시는 개발자의 Mac에서 `git show <커밋>:deploy/breaker/breaker.py | shasum -a 256`으로 봅니다.

```bash
# AWS 미실행
zip breaker.zip breaker.py &&
aws lambda update-function-code --function-name "$NAME" --zip-file fileb://breaker.zip --query LastUpdateStatus
```

## 5. 지우기

**지우면 요청이 몰려도 막지 못합니다.** 꺼진 CloudFront는 다시 켜지지 않습니다. 알람을 먼저 지워야 멈춤 메일이 오지 않습니다.

```bash
aws cloudwatch delete-alarms --alarm-names "$NAME-stopped" "$NAME-error"
aws scheduler delete-schedule --name "$NAME"
aws lambda delete-function --function-name "$NAME"
aws iam delete-role-policy --role-name "$NAME-schedule" --policy-name "$NAME-schedule"
aws iam delete-role --role-name "$NAME-schedule"
aws iam delete-role-policy --role-name "$NAME" --policy-name "$NAME"
aws iam delete-role --role-name "$NAME"
aws sns delete-topic --topic-arn "$TOPIC_ARN"
aws logs delete-log-group --log-group-name "/aws/lambda/$NAME"
```

## 권한

`policy.json`은 이 배포, 이 메일 주제, 이 로그에만 권한을 줍니다.

- `cloudwatch:GetMetricStatistics`는 AWS가 자원별 제한을 지원하지 않아 `*`입니다. 숫자를 읽기만 합니다.
- `cloudfront:UpdateDistribution`은 "끄기만"으로 좁힐 수 없습니다. 이 배포의 다른 설정도 바꿀 수 있는 권한입니다.
- `cloudfront:GetVpcOrigin`은 AWS 권한 문서가 `UpdateDistribution`에 함께 적어 둔 읽기 권한입니다. 없으면 끄는 순간에 거부될 수 있습니다.
- CloudFront에 로그 같은 기능을 새로 붙이면 끄는 데 필요한 권한이 늘 수 있습니다. 붙인 뒤 [시험](#2-시험)을 다시 합니다.

## 한계

- 지표가 늦게 들어오는 만큼 늦게 꺼집니다. 그동안의 요청은 요금이 나옵니다.
- CloudFront 설정을 무엇이든 바꾸면 그때부터 요청을 새로 셉니다.
- 끈 뒤 메일 보내기에 실패하면 차단 메일은 다시 오지 않고 `traffic-breaker-error` 알람 메일이 옵니다.
