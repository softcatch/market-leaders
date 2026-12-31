# 자동 차단기

1분마다 CloudFront 요청 수를 읽고, 기준을 넘으면 CloudFront를 끄고 메일을 1건 보냅니다. 자동으로 다시 켜지 않습니다.

- **아직 AWS에서 실행해 보지 않은 절차입니다.** 시험한 뒤 결과를 이슈에 적습니다.
- 개발자가 시드니(`ap-southeast-2`) CloudShell에서 직접 실행합니다.
- 계정 번호, 배포 ID, 메일 주소, 실제 기준은 저장소, 이슈, PR에 적지 않습니다. 오류 로그에는 계정 번호가 나올 수 있으니 이슈에 그대로 붙이지 않습니다.

## 0. 준비

CloudShell을 새로 열 때마다 빈 값을 채워 먼저 실행합니다.

```bash
DISTRIBUTION_ID=      # CloudFront 배포 ID
VPC_ORIGIN_ID=        # VPC 오리진 ID. 쓰지 않으면 비워 둔다
MAIL=                 # 알림 받을 메일
HOURLY_LIMIT=         # docs/09에 정한 값. 쉼표 없이 숫자만
DAILY_LIMIT=          # docs/09에 정한 값. 쉼표 없이 숫자만
```

```bash
export AWS_DEFAULT_REGION=ap-southeast-2 AWS_PAGER=""
NAME=traffic-breaker
ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
TOPIC_ARN="arn:aws:sns:ap-southeast-2:$ACCOUNT_ID:$NAME"
FUNCTION_ARN="arn:aws:lambda:ap-southeast-2:$ACCOUNT_ID:function:$NAME"

# 기준 바꾸기: set_limits <1시간 기준> <24시간 기준>
set_limits() {
  aws lambda update-function-configuration --function-name "$NAME" --query LastUpdateStatus \
    --environment "Variables={DISTRIBUTION_ID=$DISTRIBUTION_ID,TOPIC_ARN=$TOPIC_ARN,HOURLY_LIMIT=$1,DAILY_LIMIT=$2}"
}
```

`breaker.py`와 `policy.json`을 CloudShell의 작업(Actions) > 파일 업로드로 올립니다.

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
zip breaker.zip breaker.py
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

## 2. 시험

**CloudFront가 실제로 꺼져 접속이 끊깁니다.** 화면을 공개하기 전이나 쓰는 사람이 없을 때 합니다.

**꺼지고 메일이 1건 오는지**

**최근 1시간 동안 화면을 열지 않았고 로그의 1시간 건수가 20건보다 적을 때 시작합니다.** 아니면 차단기가 정상이어도 꺼지지 않거나 요청을 보내기 전에 꺼질 수 있습니다.

1. 지금 설정을 변수에 담고, 로그의 1시간 건수보다 20 큰 값을 1시간 기준으로 넣습니다. 24시간 기준은 그대로 둡니다.

   ```bash
   settings() { aws cloudfront get-distribution-config --id "$DISTRIBUTION_ID" | jq -S '.DistributionConfig | del(.Enabled)'; }
   BEFORE=$(settings)
   set_limits 1시간기준 "$DAILY_LIMIT"
   ```

2. 요청을 40번 보냅니다. 비밀번호에 막힌 응답도 요청으로 세는지 여기서 함께 확인됩니다.

   ```bash
   DOMAIN=$(aws cloudfront get-distribution --id "$DISTRIBUTION_ID" --query Distribution.DomainName --output text)
   for i in $(seq 40); do curl -s -o /dev/null "https://$DOMAIN/"; done; date -u
   ```

3. 로그에 `CloudFront를 끔`이 나올 때까지 기다립니다. `Ctrl+C`로 끝냅니다.

   ```bash
   aws logs tail "/aws/lambda/$NAME" --since 5m --follow
   ```

4. 다시 켜기 전에, 끄면서 `Enabled` 말고 달라진 설정이 없는지 봅니다. `같음`이 나와야 합니다. `BEFORE`와 `AFTER`에는 오리진 비밀 헤더가 들어 있을 수 있으니 출력하거나 파일로 남기지 않습니다.

   ```bash
   AFTER=$(settings)
   if [ -z "$BEFORE" ] || [ -z "$AFTER" ]; then echo "확인 못 함"
   elif [ "$BEFORE" = "$AFTER" ]; then echo "같음"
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

`traffic-breaker-stopped` 메일을 기다립니다. CloudWatch가 데이터를 넉넉히 되돌아보므로 5분보다 늦을 수 있습니다. 메일이 오면 **반드시 다시 돌립니다.** 로그가 다시 나오고 알람이 `OK`가 되는지 봅니다.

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
CURRENT=$(aws cloudfront get-distribution-config --id "$DISTRIBUTION_ID")
aws cloudfront update-distribution --id "$DISTRIBUTION_ID" --if-match "$(jq -r .ETag <<<"$CURRENT")" \
  --distribution-config "$(jq -c '.DistributionConfig | .Enabled = true' <<<"$CURRENT")" \
  --query "Distribution.[Status,DistributionConfig.Enabled]"
aws cloudfront wait distribution-deployed --id "$DISTRIBUTION_ID"
```

`CURRENT`에는 오리진 비밀 헤더가 들어 있을 수 있으니 출력하거나 파일로 남기지 않습니다. 끝나면 화면과 API를 열어 봅니다.

## 4. 코드 바꾸기와 되돌리기

바꾸거나 되돌릴 버전의 `breaker.py`를 올리고 실행합니다.

```bash
zip breaker.zip breaker.py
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
