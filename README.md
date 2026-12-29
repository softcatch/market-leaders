# market-leaders

코스피와 코스닥의 주도주를 찾는 모니터링 서비스입니다. 개별 종목 차트, 산업군별 차트, 상대강도(RS), 52주 신고가를 한곳에서 봅니다.

> 현재 단계: 데이터 수집. 지수, 종목 목록, 일별 시세를 명령으로 받아 DB에 저장합니다. 지표, 조회 API, 화면은 아직 없습니다.

## 개발 방식

- [협업 규칙](CONTRIBUTING.md): Issue, 브랜치, 커밋, PR
- [에이전트 작업 규칙](AGENTS.md): 역할, 작업 순서, 사람이 확인하는 일

## 백엔드 실행

Java 21(Eclipse Temurin)과 Docker가 필요합니다.

저장소 루트에 `.env`가 없으면 `.env.example`을 복사해 만들고 `POSTGRES_PASSWORD`를 채웁니다. 이미 있으면 `POSTGRES_PASSWORD`만 추가합니다. `.env`는 커밋하지 않습니다.

```shell
cp -n .env.example .env
```

DB를 띄우고 백엔드를 실행합니다.

```shell
set -a; . ./.env; set +a
docker compose up -d --wait postgres
cd backend
./gradlew build
./gradlew bootRun
```

`password authentication failed`가 나오면 두 가지를 확인합니다.

- 백엔드를 실행한 터미널에서 `.env`를 불러왔는지 확인합니다.
- DB 볼륨을 만든 뒤 비밀번호를 바꿨다면 처음 비밀번호를 씁니다. 비밀번호는 볼륨을 처음 만들 때만 적용됩니다.

실행한 뒤 다른 터미널에서 상태를 확인합니다.

```shell
curl http://localhost:8080/actuator/health
```

## 데이터 수집

환경 변수 `DATA_GO_KR_KEY`(공공데이터포털의 일반 인증키, Decoding)와 `POSTGRES_PASSWORD`가 필요합니다. 둘 다 `.env`에 적습니다. DB를 띄운 뒤 저장소 루트에서 실행합니다. 시작일과 종료일을 모두 포함합니다.

```shell
set -a; . ./.env; set +a
./backend/gradlew -p backend bootRun --args='--spring.profiles.active=collect --from=2026-01-05 --to=2026-01-09'
```

- 지수, 종목 종류 이력, 거래일별 시세 순서로 받습니다.
- 종목 종류 이력은 거래일마다 종목 목록을 받아 종류나 법인명이 바뀐 날만 저장합니다. `--from`과 `--to`에 관계없이, 저장된 지수의 거래일 중 아직 받지 않은 가장 오래된 날부터 순서대로 받습니다.
- 처음 실행하면 요청 사이에 1초씩 쉬므로 이력만 30분 넘게 걸립니다. 한 번에 3,000번까지 요청하므로 빈 DB에서 전체 기간을 받으면 중간에 멈춥니다. 같은 명령을 다시 실행하면 이어서 받습니다.
- 이력의 응답이 빠진 날이 있으면 이력만 그 날짜에서 멈추고 시세는 계속 받습니다. 다음 실행에서 그 날짜부터 이력을 이어서 받습니다. 종목 목록 API 장애나 요청 상한이면 시세도 받지 않고 멈춥니다.
- 중간에 멈추면 같은 명령을 다시 실행합니다. 완료한 날짜의 이력과 시세는 건너뜁니다.
- 한 번에 하나만 실행합니다. 이미 실행 중이면 새 수집은 시작하지 않고 끝납니다.
- 받지 못한 날짜가 있으면 끝에 그 날짜를 알리고 실패로 끝납니다.
- 모두 받으면 끝에 기준가 변경을 갱신합니다. 받은 시세 사이에 빠진 거래일이 있으면 갱신하지 않고, 그 날짜를 알리며 실패로 끝납니다.
- 시작일이 마지막으로 저장된 지수보다 뒤이면 지수는 그 다음 날부터 받고, 아니면 시작일부터 받습니다. 받은 시세의 마지막 날보다 뒤에 빠진 거래일은 알리지 않고 성공으로 끝날 수 있으니, 아직 시세를 받지 않은 가장 앞 날짜를 시작일로 넣습니다.
- 저장된 것보다 앞의 기간을 받을 때는 사이를 건너뛰지 말고 이어서 받습니다. 이때 건너뛴 날짜는 휴장일과 구분할 수 없습니다. 이력을 이미 받았다면 앞 기간의 첫 거래일부터 [이력을 다시 받아야](#종목-종류-이력-다시-받기) 합니다.

### 완료한 시세 다시 받기

그 날짜의 완료 기록을 지우고, `--from`과 `--to`에 그 날짜를 똑같이 넣어 다시 실행합니다.

```shell
docker compose exec -T postgres psql -U market_leaders -d market_leaders \
  -c "DELETE FROM collection_log WHERE dataset = 'STOCK_QUOTE' AND base_date = '2026-01-05'"
./backend/gradlew -p backend bootRun --args='--spring.profiles.active=collect --from=2026-01-05 --to=2026-01-05'
```

- 같은 종목의 시세는 새 값으로 덮어씁니다. 새 응답에서 빠진 종목의 옛 시세는 지워지지 않습니다.

### 종목 종류 이력 다시 받기

다시 받을 첫날부터 끝까지의 이력과 완료 기록을 함께 지우고 수집 명령을 실행합니다. 두 날짜에는 같은 날을 넣습니다. 수집이 이력 때문에 실패했다면 알려준 날짜를 넣습니다.

```shell
docker compose exec -T postgres psql -U market_leaders -d market_leaders \
  -c "DELETE FROM stock_type_history WHERE valid_from >= '2026-01-05'; DELETE FROM collection_log WHERE dataset = 'STOCK_TYPE_HISTORY' AND base_date >= '2026-01-05'"
```

- 이력은 바로 앞 날짜와 비교해 바뀐 날만 저장합니다. 앞 날짜만 다시 받으면 뒤의 바뀐 날이 틀릴 수 있어 그날부터 모두 지웁니다.
- 지우지 않은 채 뒤 날짜의 이력이나 완료 기록이 남아 있으면 이력을 받지 않고 실패로 끝납니다. 자동으로 지우지 않습니다.
- 둘 중 하나만 지우지 않습니다. 이력만 지우면 완료한 날짜로 보고 다시 받지 않아 바뀐 날이 빠진 채 남습니다.
- `stock`의 종목 정보는 지우지 않습니다. 더 나중 목록에서 확인한 종목의 정보는 옛 목록을 다시 받아도 바뀌지 않습니다.

## 기술 스택

- Backend: Java 21, Spring Boot 4.1, `@Scheduled`, MyBatis, PostgreSQL, Flyway
- Frontend: React, TypeScript, Vite, TanStack Query, Lightweight Charts

금융위원회 공공데이터(공공데이터포털)를 이용합니다. 투자 권유가 아니며, 표시되는 지표는 자체 계산값입니다.
