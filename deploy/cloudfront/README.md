# CloudFront 연결

화면(비공개 S3)과 `/api`(서버의 Nginx)를 CloudFront로 묶습니다. 비밀번호 없이 누구나 접속합니다. 개발자가 실행합니다.

지금 비밀번호가 걸려 있으면 [비밀번호 없애기](#비밀번호-없애기)만, 다시 막아야 하면 [다시 비밀번호 걸기](#다시-비밀번호-걸기)만 합니다.

**AWS에서 비밀번호를 건 상태로 배포를 만들어 5단계 시험을 통과했습니다.** 결과가 적힌 것과 다르면 다음 단계로 가지 않습니다.

- 화면은 200, `/api`는 400(`DATE-002`)이었습니다. `/api`는 캐시되지 않았습니다.
- VPC 오리진은 퍼블릭 서브넷의 서버에서도 됐고, 서버 공인 IP의 포트 6개는 모두 막혀 있었습니다.
- **`# AWS 미실행`이 붙은 블록은 그 뒤에 새로 쓰거나 바꾼 것이라 AWS에서 실행하지 않았습니다.** 결과를 더 꼼꼼히 봅니다.

지킬 것:

- `[승인]`이 붙은 단계는 실행 직전에 개발자의 승인을 다시 받습니다. 자원을 만들거나 요금이 생깁니다.
- 비밀번호, 해시, 비밀 헤더 값, 계정 번호, 버킷 이름, 배포 ID, 서버 주소를 저장소, 이슈, PR에 적지 않습니다.
- `--query`를 빼면 비밀 헤더 값이 나오는 명령이 있으니 적힌 대로 실행합니다.
- 실제 화면 파일은 여기서 올리지 않습니다. [화면 파일 올리기](../README.md#화면-파일-올리기)에 있습니다.

## 비용

서버 요금과 세금을 빼고 1센트 미만으로 예상합니다(2027-01-01 공식 가격 기준).

- [CloudFront](https://aws.amazon.com/cloudfront/pricing/pay-as-you-go/): 매달 1TB, 1,000만 요청, 함수 200만 번까지 무료. VPC 오리진은 무료입니다.
- [S3](https://aws.amazon.com/s3/pricing/)(시드니): 1GB에 월 0.025달러.

종량제로 쓰고 정액 요금제에 가입하지 않습니다.

## 0. 준비

- 서버에 앱과 Nginx가 떠 있고, 서버의 보안 그룹에 밖에서 들어오는 규칙이 없어야 합니다.
- CloudShell을 VPC 환경이 아닌 기본 창으로 엽니다. 간편 가입 계정은 콘솔에 리전 메뉴가 없으니 시드니(`ap-southeast-2`) 리전은 아래 명령으로 정합니다.
- 기본 셸인 bash를 그대로 씁니다. 비밀 헤더 값을 파일로 남기지 않습니다.

```bash
# AWS 미실행
cd ~; export AWS_PAGER="" AWS_REGION=ap-southeast-2
need() { local v; for v; do [[ ${!v} != None && ${!v} =~ ^[^[:space:]]+$ ]] || { echo "$v 값이 없거나 2개 이상이라 실행하지 않았습니다. 멈춥니다."; return 1; }; done; }
find_bucket() { aws s3api list-buckets --query "Buckets[?starts_with(Name, 'market-leaders-web-')].Name" --output text; }
BUCKET=$(find_bucket); need BUCKET
INSTANCE_ID=$(aws ec2 describe-instances --filters Name=tag:Name,Values=market-leaders Name=instance-state-name,Values=running \
  --query 'Reservations[].Instances[].InstanceId' --output text)
need INSTANCE_ID && read -r PRIVATE_IP PRIVATE_DNS PUBLIC_IP VPC_ID SERVER_SG ACCOUNT <<< "$(aws ec2 describe-instances --instance-ids "$INSTANCE_ID" --output text \
  --query 'Reservations[0].[Instances[0].PrivateIpAddress,Instances[0].PrivateDnsName,Instances[0].PublicIpAddress,Instances[0].VpcId,Instances[0].SecurityGroups[0].GroupId,OwnerId]')"
echo "공인 IP: $PUBLIC_IP"
```

`need`는 뒤에 적은 값이 정확히 1개가 아니면 명령을 실행하지 않게 합니다. 처음 만들 때는 `BUCKET 값이 없거나`가 나와도 정상이고 2단계에서 만듭니다. 공인 IP가 EC2 콘솔에 나온 서버의 값과 같아야 합니다. 비었거나 `None`이거나 다르면 멈춥니다.

비밀 헤더 값은 서버가 쓰는 SSM의 값을 변수로만 받습니다. `<SSM 경로>`는 서버 `.env`의 `SSM_PATH`입니다. `ORIGIN_SECRET`을 출력하지 않습니다.

```bash
# AWS 미실행
SSM_PATH='<SSM 경로>'
ORIGIN_SECRET=$(aws ssm get-parameter --name "$SSM_PATH/ORIGIN_SECRET" --with-decryption --query Parameter.Value --output text)
```

```bash
echo "비밀 헤더 ${#ORIGIN_SECRET}자"
```

64자여야 합니다. 다르면 멈춥니다.

**창이 끊기면** 변수와 함수가 사라집니다. 20~30분 입력이 없으면 명령이 실행 중이어도 [끊깁니다](https://docs.aws.amazon.com/cloudshell/latest/userguide/limits.html). 0단계를 다시 하고 아래를 실행합니다.

```bash
OAC_ID=$(aws cloudfront list-origin-access-controls --query "OriginAccessControlList.Items[?Name=='market-leaders-web'].Id" --output text)
VPC_ORIGIN_ID=$(aws cloudfront list-vpc-origins --query "VpcOriginList.Items[?Name=='market-leaders-server'].Id" --output text)
read -r DIST_ID DOMAIN <<< "$(aws cloudfront list-distributions --query "DistributionList.Items[?Comment=='market-leaders'].[Id,DomainName]" --output text)"
FN_ARN=$(aws cloudfront describe-function --name market-leaders-auth --stage LIVE --query FunctionSummary.FunctionMetadata.FunctionARN --output text)
CF_SG=$(aws ec2 describe-security-groups --filters "Name=vpc-id,Values=$VPC_ID" "Name=group-name,Values=CloudFront-VPCOrigins-Service-SG*" --query 'SecurityGroups[].GroupId' --output text)
echo "$OAC_ID / $VPC_ORIGIN_ID / $DIST_ID $DOMAIN / $CF_SG"; need FN_ARN
```

비었거나 `None`이면 안 만든 것입니다. 끊긴 단계의 첫 블록부터 하되, 이미 된 `create-`와 `authorize-` 명령은 건너뜁니다. 1단계는 다시 해도 됩니다. 이미 올린 파일과 넣은 규칙 때문에 2단계의 `0`은 `1`로, 3단계의 `[]`는 `CF_SG`에서 오는 80번 규칙 1개로 나와도 정상입니다.

## 1. 화면 주소 함수 `[승인]`

화면 주소로 바로 들어와도 `index.html`이 나오게 하고, 브라우저가 기억한 예전 비밀번호를 지우는 함수입니다. 함수가 없으면 만들고, 있으면 바꿉니다. 이름(`market-leaders-auth`)은 비밀번호를 쓰던 때의 것이며, 바꾸면 배포 설정도 바꿔야 해서 그대로 둡니다.

`COMMIT`에는 이 파일이 `main`에 병합된 커밋을 넣습니다. 병합한 뒤 개발자의 Mac에서 아래로 찾습니다.

```shell
git fetch origin && git log -1 --format=%H origin/main -- deploy/cloudfront/viewer-request.js
```

CloudShell에 통째로 붙여 넣습니다. 0단계를 하지 않은 새 창에서도 됩니다. 화면 주소, 종목 상세 주소, `/api`가 모두 통과할 때만 게시합니다. 실패하면 게시하지 않으며, 고친 뒤 다시 실행해도 됩니다. 함수 파일이 바뀌면 해시도 바꿉니다.

```bash
# AWS 미실행
(
set -euo pipefail
COMMIT='<main에 병합된 커밋 SHA 40자>'
HASH=4462fea892ed8107bc137ba9357bcad1063771ebf050bdeb935542dd071be333
export AWS_PAGER="" AWS_REGION=ap-southeast-2
NAME=market-leaders-auth CONFIG=Comment=auth,Runtime=cloudfront-js-2.0
tmp=$(mktemp -d); cd "$tmp"
trap 'r=$?; rm -rf "$tmp"; [ $r = 0 ] && echo "완료" || echo "실패: 게시하지 않았다. 위 오류를 확인한다"' EXIT

curl -fsSO "https://raw.githubusercontent.com/softcatch/market-leaders/$COMMIT/deploy/cloudfront/viewer-request.js"
echo "$HASH  viewer-request.js" | sha256sum -c

found=$(aws cloudfront list-functions --query "FunctionList.Items[?Name=='$NAME'].Name" --output text)
if [[ $found == *"$NAME"* ]]; then
  ETAG=$(aws cloudfront describe-function --name "$NAME" --query ETag --output text)
  ETAG=$(aws cloudfront update-function --name "$NAME" --if-match "$ETAG" --function-config "$CONFIG" \
    --function-code fileb://viewer-request.js --query ETag --output text)
else
  ETAG=$(aws cloudfront create-function --name "$NAME" --function-config "$CONFIG" \
    --function-code fileb://viewer-request.js --query ETag --output text)
fi

# check <들어온 주소> <원본으로 갈 주소>. 가짜 비밀번호를 보내 지워지는지도 본다
check() {
  printf '{"version":"1.0","context":{"eventType":"viewer-request"},"viewer":{"ip":"192.0.2.1"},"request":{"method":"GET","uri":"%s","querystring":{},"headers":{"authorization":{"value":"Basic ZmFrZTpmYWtl"}},"cookies":{}}}' "$1" > event.json
  aws cloudfront test-function --name "$NAME" --if-match "$ETAG" --event-object fileb://event.json --output json > result.json
  jq -e --arg uri "$2" '.TestResult | (.FunctionErrorMessage // "") == "" and
    (.FunctionOutput | fromjson | .request.uri == $uri and .request.headers.authorization == null)' result.json > /dev/null ||
    { echo "$1 이 통과하지 못했다"; exit 1; }
  echo "$1 통과"
}
check / /index.html
check /stocks/T00001 /index.html
check /api/stocks/T00001 /api/stocks/T00001

aws cloudfront publish-function --name "$NAME" --if-match "$ETAG" --query FunctionSummary.FunctionMetadata.Stage --output text
)
```

`통과` 3줄, `LIVE`, `완료`가 나와야 합니다. 처음 만들 때는 이어서 4단계에 쓸 값을 받습니다.

```bash
FN_ARN=$(aws cloudfront describe-function --name market-leaders-auth --stage LIVE --query FunctionSummary.FunctionMetadata.FunctionARN --output text); need FN_ARN
```

## 2. 비공개 S3와 가짜 화면 파일 `[승인]`

버킷이 없을 때만 시드니에 만듭니다. 이미 있으면 아무것도 만들지 않습니다.

```bash
# AWS 미실행
if BUCKET=$(find_bucket) && [[ -z $BUCKET || $BUCKET == None ]]; then
  BUCKET="market-leaders-web-$(date +%s)"
  aws s3api create-bucket --bucket "$BUCKET" --create-bucket-configuration LocationConstraint=ap-southeast-2 --query Location --output text || BUCKET=
fi
need BUCKET
```

비공개이고 비어 있는지 봅니다.

```bash
aws s3api get-bucket-location --bucket "$BUCKET" --output text
aws s3api list-objects-v2 --bucket "$BUCKET" --max-keys 1 --query KeyCount
aws s3api get-bucket-policy --bucket "$BUCKET"
aws s3api get-public-access-block --bucket "$BUCKET"
```

차례로 `ap-southeast-2`, `0`, `NoSuchBucketPolicy` 오류, `true` 4개여야 합니다. 앞의 셋이 다르면 멈춥니다(4단계가 정책을 덮어씁니다). `true`가 4개가 아닐 때만 켭니다.

```bash
need BUCKET && aws s3api put-public-access-block --bucket "$BUCKET" \
  --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
```

```bash
need BUCKET && echo '<p>fake index</p>' | aws s3 cp - "s3://$BUCKET/index.html" --content-type text/html --cache-control no-cache
need BUCKET && echo '// fake' | aws s3 cp - "s3://$BUCKET/assets/fake.js" --content-type text/javascript
OAC_ID=$(aws cloudfront create-origin-access-control --query OriginAccessControl.Id --output text --origin-access-control-config \
  Name=market-leaders-web,SigningProtocol=sigv4,SigningBehavior=always,OriginAccessControlOriginType=s3)
```

## 3. 서버를 VPC 오리진으로 연결 `[승인]`

공식 문서는 서버를 [프라이빗 서브넷](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-vpc-origins.html)에 두라고 합니다. 우리 서버는 퍼블릭 서브넷에 있지만 됐습니다.

```bash
echo "$PRIVATE_IP"
aws ec2 describe-instances --instance-ids "$INSTANCE_ID" --query 'Reservations[0].Instances[0].SecurityGroups[].GroupId' --output text
aws ec2 describe-security-groups --group-ids "$SERVER_SG" --query 'SecurityGroups[0].IpPermissions'
aws ec2 describe-internet-gateways --filters "Name=attachment.vpc-id,Values=$VPC_ID" --query 'length(InternetGateways)'
```

보안 그룹은 1개, 들어오는 규칙은 `[]`, 인터넷 게이트웨이는 `1`이어야 합니다.

**서버에서** SSM으로 접속해 `.env`의 `HTTP_BIND`를 `<위에 나온 프라이빗 IP>:80`으로 바꾸고 Nginx만 다시 만듭니다.

비밀값이 SSM에 있어 `docker compose`를 직접 쓰면 실패합니다.

```bash
# AWS 미실행
cd <저장소의 deploy 폴더>
bash release.sh compose up -d --no-deps nginx
ss -ltn | grep ':80 '
```

`<프라이빗 IP>:80`만 보여야 합니다. 공인 IP로 온 요청도 여기로 전달되므로 **밖을 막는 것은 보안 그룹입니다.** 그래서 IP 범위(`0.0.0.0/0`)가 아니라 CloudFront가 만든 보안 그룹만 허용합니다.

**다시 CloudShell에서** VPC 오리진을 만듭니다.

```bash
need ACCOUNT INSTANCE_ID && VPC_ORIGIN_ID=$(aws cloudfront create-vpc-origin --query VpcOrigin.Id --output text --vpc-origin-endpoint-config \
  "Name=market-leaders-server,Arn=arn:aws:ec2:ap-southeast-2:$ACCOUNT:instance/$INSTANCE_ID,HTTPPort=80,HTTPSPort=443,OriginProtocolPolicy=http-only")
aws cloudfront get-vpc-origin --id "$VPC_ORIGIN_ID" --query VpcOrigin.Status --output text
```

`Deployed`가 나올 때까지 마지막 명령을 반복합니다(최대 15분). 그다음 CloudFront의 보안 그룹만 80 포트로 허용합니다.

```bash
CF_SG=$(aws ec2 describe-security-groups --filters "Name=vpc-id,Values=$VPC_ID" "Name=group-name,Values=CloudFront-VPCOrigins-Service-SG*" --query 'SecurityGroups[].GroupId' --output text)
need SERVER_SG CF_SG && aws ec2 authorize-security-group-ingress --group-id "$SERVER_SG" --protocol tcp --port 80 --source-group "$CF_SG" --query Return
```

**안 되면 멈춥니다.** VPC 오리진이 만들어지지 않거나, 5단계에서 `/api`가 502나 504면 [지우기](#지우기)로 정리하고 서버용 도메인과 인증서를 먼저 준비합니다. 인증서 없이 공인 IP로 연결하지 않습니다.

## 4. CloudFront 배포 `[승인]`

두 경로에 같은 함수를 붙인 채로 만듭니다. IPv6와 WAF는 쓰지 않습니다. 사용자 지정 오류 페이지는 `/api`의 404까지 바꾸므로 넣지 않습니다.

- `/api/*`: 캐시하지 않고 쿼리와 헤더를 모두 넘깁니다. 조건 검색이 POST라 모든 메서드를 허용합니다.
- 나머지: S3에서 읽고 캐시합니다.

```bash
need BUCKET OAC_ID PRIVATE_DNS VPC_ORIGIN_ID ORIGIN_SECRET FN_ARN && read -r DIST_ID DOMAIN <<< "$(aws cloudfront create-distribution --query 'Distribution.[Id,DomainName]' --output text --distribution-config file:///dev/stdin <<JSON
{
  "CallerReference": "market-leaders-$(date +%s)",
  "Comment": "market-leaders",
  "Enabled": true,
  "IsIPV6Enabled": false,
  "Origins": {"Quantity": 2, "Items": [
    {"Id": "web", "DomainName": "$BUCKET.s3.ap-southeast-2.amazonaws.com",
     "S3OriginConfig": {"OriginAccessIdentity": ""}, "OriginAccessControlId": "$OAC_ID"},
    {"Id": "server", "DomainName": "$PRIVATE_DNS",
     "VpcOriginConfig": {"VpcOriginId": "$VPC_ORIGIN_ID", "OriginReadTimeout": 30, "OriginKeepaliveTimeout": 5},
     "CustomHeaders": {"Quantity": 1, "Items": [{"HeaderName": "OriginVerify", "HeaderValue": "$ORIGIN_SECRET"}]}}
  ]},
  "DefaultCacheBehavior": {
    "TargetOriginId": "web", "ViewerProtocolPolicy": "redirect-to-https", "Compress": true,
    "CachePolicyId": "658327ea-f89d-4fab-a63d-7e88639e58f6",
    "FunctionAssociations": {"Quantity": 1, "Items": [{"EventType": "viewer-request", "FunctionARN": "$FN_ARN"}]}
  },
  "CacheBehaviors": {"Quantity": 1, "Items": [{
    "PathPattern": "/api/*",
    "TargetOriginId": "server", "ViewerProtocolPolicy": "redirect-to-https", "Compress": false,
    "AllowedMethods": {"Quantity": 7, "Items": ["GET", "HEAD", "OPTIONS", "PUT", "PATCH", "POST", "DELETE"],
      "CachedMethods": {"Quantity": 2, "Items": ["GET", "HEAD"]}},
    "CachePolicyId": "4135ea2d-6df8-44a3-9df3-4b5a84be39ad",
    "OriginRequestPolicyId": "216adef6-5c7f-47e4-b989-5492eafa07d3",
    "FunctionAssociations": {"Quantity": 1, "Items": [{"EventType": "viewer-request", "FunctionARN": "$FN_ARN"}]}
  }]}
}
JSON
)"
echo "$DIST_ID $DOMAIN"
```

서버 `.env`의 `ORIGIN_SECRET_HEADER`를 바꿨다면 `OriginVerify`도 같게 바꿉니다. 이 배포만 S3를 읽게 합니다.

```bash
need BUCKET ACCOUNT DIST_ID && aws s3api put-bucket-policy --bucket "$BUCKET" --policy file:///dev/stdin <<JSON
{"Version": "2012-10-17", "Statement": [{
  "Effect": "Allow", "Principal": {"Service": "cloudfront.amazonaws.com"},
  "Action": "s3:GetObject", "Resource": "arn:aws:s3:::$BUCKET/*",
  "Condition": {"StringEquals": {"AWS:SourceArn": "arn:aws:cloudfront::$ACCOUNT:distribution/$DIST_ID"}}
}]}
JSON
aws cloudfront wait distribution-deployed --id "$DIST_ID"
```

**배포를 만들거나 바꿀 때마다** 확인합니다. 두 경로에 `viewer-request`와 함수 이름이 나오고, IPv6는 `false`, WAF는 빈 값, 오류 페이지는 `0`이어야 합니다.

```bash
aws cloudfront get-distribution-config --id "$DIST_ID" --query 'DistributionConfig.{
  web: DefaultCacheBehavior.FunctionAssociations.Items[].[EventType,FunctionARN],
  others: CacheBehaviors.Items[].[PathPattern,FunctionAssociations.Items[].[EventType,FunctionARN]],
  ipv6: IsIPV6Enabled, waf: WebACLId, errorPages: CustomErrorResponses.Quantity}'
```

## 5. 시험

자료를 옮기기 전에는 공개된 날짜가 없어 앱이 400(`DATE-002`)으로 답합니다. `/assets/fake.js`는 실제 화면을 올렸으면 실제 파일 이름으로 바꿉니다.

```bash
# AWS 미실행(비밀번호만 뺌)
http_code() { curl -s -o /dev/null -w '%{http_code}\n' "$@"; }
need DOMAIN && for path in / /stocks/T00001 /assets/fake.js /api/trading-dates /api/stocks/T00001; do
  echo "$path $(http_code "https://$DOMAIN$path")"
done
```

화면 경로 3개는 `200`, `/api` 2개는 자료를 옮기기 전이면 `400`, 옮긴 뒤에는 차례로 `200`, `404`여야 합니다. 401이면 비밀번호가 아직 걸린 것입니다. `/api`가 403이면 서버까지 갔지만 비밀 헤더가 다른 것이고, 502나 504면 서버에 닿지 못한 것입니다. Nginx나 CloudFront도 400과 404를 낼 수 있어 아래에서 본문을 봅니다. `DATE-002`나 `STOCK-001`이 든 JSON은 앱만 만듭니다.

```bash
# AWS 미실행(비밀번호만 뺌)
need DOMAIN BUCKET PUBLIC_IP INSTANCE_ID CF_SG && {
curl -s "https://$DOMAIN/stocks/T00001"
curl -s "https://$DOMAIN/api/stocks/T00001"; echo
curl -s -w '\n%{http_code}\n' -H 'Content-Type: application/json' -d '{}' "https://$DOMAIN/api/screener"
for path in trading-dates trading-dates stocks/T00001 stocks/T00001; do curl -s -o /dev/null -D - -H 'Accept-Encoding: gzip' "https://$DOMAIN/api/$path" | grep -iE '^(HTTP|content-|x-cache|age)'; done
http_code "http://$DOMAIN/"
http_code "http://$DOMAIN/api/trading-dates"
http_code "https://$BUCKET.s3.ap-southeast-2.amazonaws.com/index.html"
for port in 22 80 443 5432 8080 18080; do curl -s -o /dev/null --connect-timeout 5 -m 10 -w "$port 연결 %{num_connects}\n" "http://$PUBLIC_IP:$port/"; done
echo "CF_SG: $CF_SG"
aws ec2 describe-security-groups --output json --group-ids $(aws ec2 describe-instances --instance-ids "$INSTANCE_ID" --query 'Reservations[0].Instances[0].SecurityGroups[].GroupId' --output text) \
  --query 'SecurityGroups[].IpPermissions[].[IpProtocol,FromPort,ToPort,UserIdGroupPairs[].GroupId,IpRanges,Ipv6Ranges,PrefixListIds]' | jq -c '.[]'
}
```

| 확인 | 자료를 옮기기 전 | 옮긴 뒤 |
| --- | --- | --- |
| 종목 상세 주소로 바로 접속 | 가짜 `index.html` 내용 | 실제 화면 |
| `/api/trading-dates` | 400 | 200 |
| 없는 종목 | 400, `DATE-002` | 404, `STOCK-001` |
| 조건 검색 POST | 400, `DATE-002` | 200 |
| `/api/trading-dates` 압축(두 번) | 확인 못 함(Nginx는 400을 압축 안 함) | 두 번 다 `content-encoding: gzip` |
| `/api/trading-dates` 캐시(두 번) | 두 번 다 `age` 없음 | 두 번 다 `age` 없음, `x-cache: Miss from cloudfront` |
| 없는 종목 캐시(두 번) | 두 번 다 `age` 없음 | 404 두 번 다 `age` 없음 |
| 서버 공인 IP의 포트 6개 | 모두 `연결 0` | 같음 |
| 서버로 들어오는 규칙 | `["tcp",80,80,["<CF_SG 값>"],[],[],[]]` 한 줄뿐 | 같음 |

http 접속 두 번은 301, S3 주소는 403이며 자료를 옮긴 뒤에도 같습니다. `연결 1`이면 HTTP로 답하지 않아도 포트가 열린 것이니 멈춥니다. `/api`에 쓴 캐시 정책(`CachingDisabled`)은 오류 응답도 [캐시하지 않습니다](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/HTTPStatusCodes.html). 새 창에서는 "창이 끊기면"대로 변수를 채우고 실행합니다.

## 6. 도메인과 인증서 `[승인]`

`www.<도메인>`으로 접속하게 합니다. 실제로 이 순서로 연결해 `www` 주소에서 `DATE-002`까지 확인했습니다. **그때 쓴 명령은 남아 있지 않아 아래 명령은 새로 썼고, AWS에서 실행하지 않았습니다.**

CloudFront용 인증서는 버지니아(`us-east-1`)에 있어야 합니다. 인증서가 없을 때만 요청합니다. 창이 끊겼으면 "창이 끊기면"대로 한 뒤 이 블록부터 다시 합니다.

```bash
# AWS 미실행
APEX='<도메인>'   # www를 뺀 이름
if CERT_ARN=$(aws acm list-certificates --region us-east-1 --query "CertificateSummaryList[?DomainName=='$APEX'].CertificateArn" --output text) &&
  [[ -z $CERT_ARN || $CERT_ARN == None ]]
then CERT_ARN=$(aws acm request-certificate --region us-east-1 --domain-name "$APEX" --subject-alternative-names "www.$APEX" \
  --validation-method DNS --query CertificateArn --output text); fi
need CERT_ARN
```

```bash
# AWS 미실행
need CERT_ARN && aws acm describe-certificate --region us-east-1 --certificate-arn "$CERT_ARN" --output text \
  --query 'Certificate.[Status,DomainValidationOptions[].ResourceRecord.[Name,Value]]'
```

상태와 검증용 CNAME 2개(이름, 값)가 나옵니다. CNAME이 안 나오면 잠시 뒤 다시 실행합니다. 도메인 등록 업체의 DNS에 2개를 넣습니다. 업체가 이름 뒤에 도메인을 자동으로 붙이면 이름에서 도메인을 뺍니다. 상태가 `ISSUED`가 될 때까지 같은 명령을 반복합니다. **검증용 CNAME은 인증서 자동 갱신에 필요하니 지우지 않습니다.**

`ISSUED`가 되면 배포에 두 이름과 인증서를 등록합니다. 배포 설정에는 비밀 헤더가 들어 있으니 `--query`를 빼지 않습니다.

```bash
# AWS 미실행
need DIST_ID CERT_ARN APEX && ETAG=$(aws cloudfront get-distribution-config --id "$DIST_ID" --query ETag --output text) &&
  aws cloudfront get-distribution-config --id "$DIST_ID" --query DistributionConfig --output json |
  jq --arg apex "$APEX" --arg cert "$CERT_ARN" '.Aliases = {Quantity: 2, Items: [$apex, "www." + $apex]} |
    .ViewerCertificate = {ACMCertificateArn: $cert, SSLSupportMethod: "sni-only", MinimumProtocolVersion: "TLSv1.2_2021"}' |
  aws cloudfront update-distribution --id "$DIST_ID" --if-match "$ETAG" --distribution-config file:///dev/stdin \
    --query 'Distribution.DistributionConfig.Aliases.Items' --output text
aws cloudfront wait distribution-deployed --id "$DIST_ID"; echo "$DOMAIN"
```

두 이름이 나와야 합니다. 다른 배포가 이 이름을 쓰고 있으면 실패하니, 계정을 옮길 때는 옛 배포에서 먼저 뺍니다. 설정이 바뀌었으니 4단계의 마지막 블록으로 다시 확인합니다. [차단기](../breaker/README.md)는 이때부터 요청을 새로 셉니다.

도메인 등록 업체의 DNS에서 `www`의 CNAME을 마지막 줄에 나온 CloudFront 주소로 연결합니다. 루트 주소(`<도메인>`)는 DNS에 연결하지 않아 열리지 않습니다. DNS가 퍼진 뒤 5단계 첫 블록의 함수를 써서 확인합니다. 새 창이면 5단계 첫 블록을 먼저 실행합니다.

```bash
# AWS 미실행
need APEX && { http_code "https://www.$APEX/"; curl -s "https://www.$APEX/api/stocks/T00001"; echo; }
```

`200`과 `DATE-002`가 든 JSON이 나와야 합니다. 자료를 옮긴 뒤에는 `STOCK-001`입니다.

## 7. 끄기

문제가 생기면 끕니다. [자동 차단기](../breaker/README.md)가 돌고 있으면 시험이 끝나도 켜 둡니다. 계정을 옮겨 차단기가 아직 없으면 만들 때까지 끕니다.

```bash
set_enabled() {
  local etag; etag=$(aws cloudfront get-distribution-config --id "$DIST_ID" --query ETag --output text)
  aws cloudfront get-distribution-config --id "$DIST_ID" --query DistributionConfig --output json | jq ".Enabled = $1" |
    aws cloudfront update-distribution --id "$DIST_ID" --if-match "$etag" --distribution-config file:///dev/stdin \
      --query 'Distribution.DistributionConfig.Enabled' --output text
}
set_enabled false
aws cloudfront wait distribution-deployed --id "$DIST_ID"
aws cloudfront get-distribution --id "$DIST_ID" --query 'Distribution.[DistributionConfig.Enabled,Status]' --output text
```

마지막 줄이 `False Deployed`여야 꺼진 것입니다. 다시 켤 때는 `set_enabled true`입니다. 끝나면 `unset ORIGIN_SECRET`을 실행하고 창을 닫습니다. 새 창에서 끌 때는 "창이 끊기면"의 `DIST_ID` 줄과 위 블록만 실행합니다. 콘솔에서는 CloudFront > Distributions에서 Disable을 누릅니다.

## 비밀번호 없애기

**먼저 서버의 Nginx에 새 설정을 [반영합니다](../README.md#nginx-설정-반영).** 여러 사람이 함께 쓰는 데 맞춘 제한이 들어 있습니다. 그다음 [1단계](#1-화면-주소-함수-승인)의 큰 블록만 CloudShell에서 실행합니다. 배포 설정은 바꾸지 않습니다.

몇 분 뒤 개발자의 Mac에서 확인합니다. 차례로 `200`, `200`, `404`여야 합니다.

```shell
for path in / /stocks/T00001 /api/stocks/T00001; do curl -s -o /dev/null -w '%{http_code}\n' "https://www.<도메인>$path"; done
```

## 다시 비밀번호 걸기

문제가 생겨 아는 사람만 들어오게 할 때 씁니다. 비밀번호를 바꿀 때도 새 값으로 다시 실행합니다. 비밀번호를 확인하던 마지막 함수 파일을 받아 씁니다. 바로 다 막아야 하면 [끄기](#7-끄기)를 먼저 합니다.

비밀번호는 암호 앱이 만든 20자 이상의 무작위 값을 씁니다. 사용자 이름에는 `:`과 공백을 쓰지 않습니다. 블록을 통째로 붙여 넣으면 둘을 물어봅니다. 비밀번호는 화면에 나오지 않고 파일로도 남지 않습니다.

```bash
# AWS 미실행
(
set -euo pipefail
COMMIT=32fe88c5746846520e60cd316bc484dab054fa0c
HASH=7cc6d029e1b417ad67571b53e40994b4873506857b80687e4d6ad500ccfa3579
export AWS_PAGER="" AWS_REGION=ap-southeast-2
NAME=market-leaders-auth
tmp=$(mktemp -d); cd "$tmp"
trap 'r=$?; rm -rf "$tmp"; [ $r = 0 ] && echo "완료" || echo "실패: 게시하지 않았다. 위 오류를 확인한다"' EXIT

read -r -p '사용자 이름: ' CF_USER; read -rs -p '비밀번호: ' CF_PASS; echo
[[ $CF_USER =~ ^[^:[:space:]]+$ ]] || { echo "사용자 이름이 비었거나 :이나 공백이 있다"; exit 1; }
(( ${#CF_PASS} >= 20 )) || { echo "비밀번호가 20자보다 짧다"; exit 1; }

curl -fsSO "https://raw.githubusercontent.com/softcatch/market-leaders/$COMMIT/deploy/cloudfront/viewer-request.js"
echo "$HASH  viewer-request.js" | sha256sum -c
auth_hash=$(printf 'Basic %s' "$(printf '%s:%s' "$CF_USER" "$CF_PASS" | base64 -w0)" | sha256sum | cut -c1-64)
code=$(<viewer-request.js); code=${code/__AUTH_SHA256__/$auth_hash}

ETAG=$(aws cloudfront describe-function --name "$NAME" --query ETag --output text)
ETAG=$(printf '%s\n' "$code" | aws cloudfront update-function --name "$NAME" --if-match "$ETAG" \
  --function-config Comment=auth,Runtime=cloudfront-js-2.0 --function-code fileb:///dev/stdin --query ETag --output text)

# 비밀번호가 없거나 틀리면 401인지 본다. 시험 요청은 AWS에 기록될 수 있어 실제 비밀번호는 보내지 않는다
for headers in '' '"authorization":{"value":"Basic ZmFrZTpmYWtl"}'; do
  printf '{"version":"1.0","context":{"eventType":"viewer-request"},"viewer":{"ip":"192.0.2.1"},"request":{"method":"GET","uri":"/","querystring":{},"headers":{%s},"cookies":{}}}' "$headers" > event.json
  aws cloudfront test-function --name "$NAME" --if-match "$ETAG" --event-object fileb://event.json --output json > result.json
  jq -e '.TestResult.FunctionOutput | fromjson | .response.statusCode == 401' result.json > /dev/null || { echo "401이 아니다"; exit 1; }
done
echo "401 확인"

aws cloudfront publish-function --name "$NAME" --if-match "$ETAG" --query FunctionSummary.FunctionMetadata.Stage --output text
)
```

`401 확인`, `LIVE`, `완료`가 나와야 합니다. 몇 분 뒤 개발자의 Mac에서 확인합니다. 첫 줄은 `401`, 비밀번호를 물어본 뒤에는 `200`이어야 합니다.

```shell
curl -s -o /dev/null -w '%{http_code}\n' 'https://www.<도메인>/'
curl -s -o /dev/null -w '%{http_code}\n' -u '<사용자 이름>' 'https://www.<도메인>/'
```

다시 열 때는 [비밀번호 없애기](#비밀번호-없애기)를 합니다.

## 지우기

되돌릴 수 없으니 실행 직전에 개발자의 승인을 다시 받습니다. 먼저 도메인 등록 업체에서 `www`의 CNAME을 지우고 [끄기](#7-끄기)를 한 뒤 순서대로 지우되, 만들지 못한 것은 건너뜁니다. 버킷은 남깁니다. **실제 화면을 올린 뒤에는 `index.html`을 지우지 않습니다.**

```bash
need DIST_ID && aws cloudfront delete-distribution --id "$DIST_ID" --if-match "$(aws cloudfront get-distribution-config --id "$DIST_ID" --query ETag --output text)"
need SERVER_SG CF_SG && aws ec2 revoke-security-group-ingress --group-id "$SERVER_SG" --protocol tcp --port 80 --source-group "$CF_SG" --query Return
need VPC_ORIGIN_ID && aws cloudfront delete-vpc-origin --id "$VPC_ORIGIN_ID" --if-match "$(aws cloudfront get-vpc-origin --id "$VPC_ORIGIN_ID" --query ETag --output text)" --query VpcOrigin.Status --output text
need OAC_ID && aws cloudfront delete-origin-access-control --id "$OAC_ID" --if-match "$(aws cloudfront get-origin-access-control --id "$OAC_ID" --query ETag --output text)"
aws cloudfront delete-function --name market-leaders-auth --if-match "$(aws cloudfront describe-function --name market-leaders-auth --query ETag --output text)"
need BUCKET && aws s3 rm "s3://$BUCKET/index.html"
need BUCKET && aws s3 rm "s3://$BUCKET/assets/fake.js"
need BUCKET && aws s3api delete-bucket-policy --bucket "$BUCKET"
```

인증서는 6단계의 첫 블록 대신 아래로 찾아 지우고, 검증용 CNAME도 지웁니다.

```bash
# AWS 미실행
APEX='<도메인>'
CERT_ARN=$(aws acm list-certificates --region us-east-1 --query "CertificateSummaryList[?DomainName=='$APEX'].CertificateArn" --output text)
need CERT_ARN && aws acm delete-certificate --region us-east-1 --certificate-arn "$CERT_ARN"
```

마지막으로 서버 `.env`의 `HTTP_BIND`를 `127.0.0.1:18080`으로 되돌리고 `deploy` 폴더에서 `bash release.sh compose up -d --no-deps nginx`를 실행합니다(AWS 미실행).
