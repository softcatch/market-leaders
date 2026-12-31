import os
from datetime import datetime, timedelta, timezone

import boto3

MINUTE = timedelta(minutes=1)


def now():
    return datetime.now(timezone.utc)


def handler(event, context):
    distribution_id = os.environ["DISTRIBUTION_ID"]
    topic_arn = os.environ["TOPIC_ARN"]
    hourly_limit = int(os.environ["HOURLY_LIMIT"])
    daily_limit = int(os.environ["DAILY_LIMIT"])

    cloudfront = boto3.client("cloudfront")
    response = cloudfront.get_distribution(Id=distribution_id)
    distribution = response["Distribution"]
    config = distribution["DistributionConfig"]
    if not config["Enabled"]:
        print("이미 꺼져 있음")
        return

    # 분 단위로 맞춰야 24시간이 한 번에 받을 수 있는 1,440개를 넘지 않는다. 아직 안 끝난 1분은 다음 실행이 센다.
    end = now().replace(second=0, microsecond=0)
    # 한계: 다시 켤 때뿐 아니라 CloudFront 설정을 무엇이든 바꾸면 그때부터 새로 센다.
    modified = distribution["LastModifiedTime"]
    counted_from = modified.replace(second=0, microsecond=0)
    if counted_from < modified:
        counted_from += MINUTE
    start = max(end - timedelta(hours=24), counted_from)
    if start >= end:
        print("설정을 바꾼 직후라 셀 요청이 없음")
        return

    points = boto3.client("cloudwatch", region_name="us-east-1").get_metric_statistics(
        Namespace="AWS/CloudFront",
        MetricName="Requests",
        Dimensions=[
            {"Name": "DistributionId", "Value": distribution_id},
            {"Name": "Region", "Value": "Global"},
        ],
        StartTime=start,
        EndTime=end,
        Period=60,
        Statistics=["Sum"],
    )["Datapoints"]
    daily = int(sum(p["Sum"] for p in points))
    hourly = int(sum(p["Sum"] for p in points if p["Timestamp"] >= end - timedelta(hours=1)))
    print(f"1시간 {hourly}건, 24시간 {daily}건, 지표 {len(points)}개, {start:%m-%d %H:%M} UTC부터")

    exceeded = []
    if hourly > hourly_limit:
        exceeded.append("1시간")
    if daily > daily_limit:
        exceeded.append("24시간")
    if not exceeded:
        return

    cloudfront.update_distribution(
        Id=distribution_id,
        IfMatch=response["ETag"],
        DistributionConfig={**config, "Enabled": False},
    )
    print("CloudFront를 끔")
    boto3.client("sns").publish(
        TopicArn=topic_arn,
        Subject="[market-leaders] CloudFront OFF",
        Message=(
            "요청이 기준을 넘어 CloudFront를 껐습니다. 화면과 API에 접속할 수 없습니다.\n\n"
            f"넘은 기준: {', '.join(exceeded)}\n"
            f"최근 1시간: {hourly}건\n"
            f"최근 24시간: {daily}건\n"
            f"세기 시작한 시각: {start:%Y-%m-%d %H:%M} UTC\n\n"
            "자동으로 다시 켜지지 않습니다. Nginx 로그에서 원인을 찾습니다. 거기 없으면 "
            "CloudFront에서 끝난 요청이니 CloudFront 지표(4xx 비율 등)를 봅니다. 원인을 막은 뒤 "
            "deploy/breaker/README.md의 '다시 켜기'대로 직접 켜세요."
        ),
    )
