# market-leaders

코스피와 코스닥의 주도주를 찾는 모니터링 서비스입니다. 개별 종목 차트, 산업군별 차트, 상대강도(RS), 52주 신고가를 한곳에서 봅니다.

> 현재 단계: 프로젝트 생성. 백엔드는 실행되고 상태 확인만 됩니다. 시세와 지표 기능은 아직 없습니다.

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

## 기술 스택

- Backend: Java 21, Spring Boot 4.1, Spring Batch, MyBatis, PostgreSQL, Flyway
- Frontend: React, TypeScript, Vite, TanStack Query, Lightweight Charts

금융위원회 공공데이터(공공데이터포털)를 이용합니다. 투자 권유가 아니며, 표시되는 지표는 자체 계산값입니다.
