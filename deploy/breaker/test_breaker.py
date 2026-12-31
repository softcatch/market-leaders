# 현재 시각은 breaker.now()를 patch해 고정한다. now()는 시간대가 있는 UTC datetime을 돌려준다.
# 실행: python3 -m unittest discover -s deploy/breaker
import copy
import os
import sys
import unittest
from datetime import datetime, timedelta, timezone
from unittest import mock

# 로컬에 boto3가 없어도 돌고, 있어도 실제 AWS를 부르지 않는다.
boto3 = mock.Mock()
sys.modules["boto3"] = boto3

import breaker

NOW = datetime(2026, 1, 7, 12, 0, 30, tzinfo=timezone.utc)
ENV = {
    "DISTRIBUTION_ID": "TEST-DISTRIBUTION",
    "TOPIC_ARN": "test-topic",
    "HOURLY_LIMIT": "100",
    "DAILY_LIMIT": "500",
}
CONFIG = {
    "CallerReference": "test",
    "Aliases": {"Quantity": 1, "Items": ["example.com"]},
    "Logging": {"Enabled": True, "Bucket": "test-logs"},
    "Enabled": True,
}


class FakeAws:
    """requests는 {몇 분 전: 요청 수}. 요청한 범위의 값만 돌려준다."""

    def __init__(self, requests, enabled=True, modified=NOW - timedelta(days=30)):
        minute = NOW.replace(second=0)
        self.requests = {minute - timedelta(minutes=ago): n for ago, n in requests.items()}
        self.config = {**copy.deepcopy(CONFIG), "Enabled": enabled}
        self.modified = modified
        self.updates = []
        self.mails = []
        self.update_error = None
        self.publish_error = None

    def client(self, service, region_name=None):
        # 지표는 us-east-1에만 있고, SNS 주제는 Lambda와 같은 기본 리전에 있다.
        expected = {"cloudwatch": ["us-east-1"], "sns": [None], "cloudfront": [None, "us-east-1"]}
        if region_name not in expected[service]:
            raise AssertionError(f"{service} 리전이 틀림: {region_name}")
        return self

    def get_distribution(self, Id):
        return {
            "ETag": "test-etag",
            "Distribution": {
                "Id": Id,
                "Status": "Deployed",
                "LastModifiedTime": self.modified,
                "DistributionConfig": copy.deepcopy(self.config),
            },
        }

    def get_metric_statistics(
        self, Namespace, MetricName, Dimensions, StartTime, EndTime, Period, Statistics
    ):
        dimensions = {d["Name"]: d["Value"] for d in Dimensions}
        if (Namespace, MetricName, dimensions, Period, Statistics) != (
            "AWS/CloudFront",
            "Requests",
            {"DistributionId": ENV["DISTRIBUTION_ID"], "Region": "Global"},
            60,
            ["Sum"],
        ):
            raise AssertionError("다른 지표를 요청함")
        # 실제 API도 아래 두 경우를 거절한다.
        if StartTime >= EndTime:
            raise ValueError("StartTime이 EndTime보다 빨라야 함")
        if EndTime - StartTime > timedelta(minutes=1440):
            raise ValueError("한 번에 1,440개까지만 받을 수 있음")
        return {
            "Datapoints": [
                {"Timestamp": at, "Sum": float(n), "Unit": "None"}
                for at, n in self.requests.items()
                if StartTime <= at < EndTime
            ]
        }

    def update_distribution(self, **kwargs):
        if self.update_error:
            raise self.update_error
        self.updates.append(kwargs)

    def publish(self, **kwargs):
        if self.publish_error:
            raise self.publish_error
        if not self.updates:
            raise AssertionError("끄기 전에 메일을 보냄")
        self.mails.append(kwargs)


class BreakerTest(unittest.TestCase):
    def run_breaker(self, aws, env=ENV):
        boto3.client = aws.client
        with mock.patch.dict(os.environ, env, clear=True), mock.patch.object(
            breaker, "now", return_value=NOW
        ):
            breaker.handler({}, None)

    def assert_untouched(self, aws):
        self.assertEqual(([], []), (aws.updates, aws.mails))

    def assert_tripped(self, aws, exceeded, hourly, daily):
        self.assertEqual(
            [
                {
                    "Id": ENV["DISTRIBUTION_ID"],
                    "IfMatch": "test-etag",
                    "DistributionConfig": {**CONFIG, "Enabled": False},
                }
            ],
            aws.updates,
        )
        self.assertEqual([ENV["TOPIC_ARN"]], [mail["TopicArn"] for mail in aws.mails])
        body = aws.mails[0]["Message"]
        self.assertIn(f"넘은 기준: {exceeded}", body)
        self.assertRegex(body, rf"(?<!\d){hourly}(?![\d.])")
        self.assertRegex(body, rf"(?<!\d){daily}(?![\d.])")
        self.assertIn("원인", body)

    def test_기준보다_적거나_같으면_끄지_않는다(self):
        for name, requests in {
            "적음": {59: 99, 62: 400},
            # 62분 전은 1시간 합계에, 24시간 2분 전은 24시간 합계에 들어가지 않는다.
            "같음": {59: 100, 62: 400, 24 * 60 + 2: 1000},
        }.items():
            with self.subTest(name):
                aws = FakeAws(requests)
                self.run_breaker(aws)
                self.assert_untouched(aws)

    def test_기준을_넘으면_Enabled만_바꿔_끄고_메일을_1건_보낸다(self):
        for exceeded, requests, hourly, daily in [
            ("1시간", {30: 1, 59: 100, 62: 50}, 101, 151),
            ("24시간", {59: 100, 24 * 60 - 2: 401}, 100, 501),
        ]:
            with self.subTest(exceeded):
                aws = FakeAws(requests)
                self.run_breaker(aws)
                self.assert_tripped(aws, exceeded, hourly, daily)

    def test_이미_꺼져_있으면_아무것도_하지_않는다(self):
        aws = FakeAws({30: 101}, enabled=False)
        self.run_breaker(aws)
        self.assert_untouched(aws)

    def test_다시_켜기_전의_요청은_세지_않는다(self):
        for name, modified, requests in [
            # 켠 시각이 든 1분에는 켜기 전 요청이 섞여 있어 그 1분도 뺀다.
            ("10분 전에 켬", NOW - timedelta(minutes=10), {10: 1000, 5: 100}),
            ("방금 켬", NOW - timedelta(seconds=10), {0: 1000, 5: 1000}),
        ]:
            with self.subTest(name):
                aws = FakeAws(requests, modified=modified)
                self.run_breaker(aws)
                self.assert_untouched(aws)

    def test_다시_켠_뒤의_요청이_기준을_넘으면_다시_끈다(self):
        aws = FakeAws({20: 1000, 5: 101}, modified=NOW - timedelta(minutes=10))
        self.run_breaker(aws)
        self.assert_tripped(aws, "1시간", 101, 101)

    def test_끄기에_실패하면_예외를_내고_메일을_보내지_않는다(self):
        aws = FakeAws({30: 101})
        aws.update_error = RuntimeError("끄기 실패")
        with self.assertRaisesRegex(RuntimeError, "끄기 실패"):
            self.run_breaker(aws)
        self.assert_untouched(aws)

    def test_메일에_실패하면_예외를_낸다(self):
        aws = FakeAws({30: 101})
        aws.publish_error = RuntimeError("메일 실패")
        with self.assertRaisesRegex(RuntimeError, "메일 실패"):
            self.run_breaker(aws)
        self.assertEqual(1, len(aws.updates))

    def test_환경_변수가_없거나_기준이_숫자가_아니면_끄지_않고_실패한다(self):
        cases = {f"{key} 없음": {k: v for k, v in ENV.items() if k != key} for key in ENV}
        cases["HOURLY_LIMIT 문자"] = {**ENV, "HOURLY_LIMIT": "abc"}
        cases["DAILY_LIMIT 문자"] = {**ENV, "DAILY_LIMIT": "abc"}
        for name, env in cases.items():
            with self.subTest(name):
                aws = FakeAws({30: 101})
                with self.assertRaises((KeyError, ValueError)):
                    self.run_breaker(aws, env)
                self.assert_untouched(aws)


if __name__ == "__main__":
    unittest.main()
