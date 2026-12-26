# market-leaders

코스피와 코스닥의 주도주를 찾는 모니터링 서비스입니다. 개별 종목 차트, 산업군별 차트, 상대강도(RS), 52주 신고가를 한곳에서 봅니다.

> 현재 단계: 설계. 아직 실행할 수 있는 코드는 없습니다.

## 개발 방식

- [협업 규칙](CONTRIBUTING.md): Issue, 브랜치, 커밋, PR
- [에이전트 작업 규칙](AGENTS.md): 역할, 작업 순서, 사람이 확인하는 일

## 기술 스택

- Backend: Java 25, Spring Boot 4.1, Spring Batch, MyBatis, PostgreSQL, Flyway
- Frontend: React, TypeScript, Vite, TanStack Query, Lightweight Charts

금융위원회 공공데이터(공공데이터포털)를 이용합니다. 투자 권유가 아니며, 표시되는 지표는 자체 계산값입니다.
