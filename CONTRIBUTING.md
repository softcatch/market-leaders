# 협업 규칙

사람은 한 명이고, 역할을 나눈 에이전트가 함께 일합니다. 에이전트 규칙은 [AGENTS.md](AGENTS.md)에 있습니다.
`범위 승인 → Issue → 브랜치 → PR → 에이전트 검증 → 개발자 확인 → Squash and merge`

## 1. Issue

모든 작업은 Issue를 만든 뒤 시작합니다. 저장소 설정 파일을 올리는 첫 커밋만 예외입니다.

- 제목: `[Type] 한글 설명` (예: `[Feat] 코스피 일별 시세 수집`)
- Type: `Feat`, `Fix`, `Refactor`, `Docs`, `Chore`, `Test`
- 한 Issue에는 한 가지 목적만 둡니다. 2~3일 안에 끝나지 않으면 나눕니다.
- 담당(server, db, front, infra), 수정할 파일 범위, 예상 문제, 먼저 끝나야 하는 Issue를 적습니다.
- 완료 조건은 확인할 수 있게 씁니다. "잘 동작한다" 대신 "같은 날짜를 두 번 수집해도 행이 늘지 않는다"처럼 적습니다.

## 2. 브랜치

기본 브랜치는 `main` 하나입니다. `develop`은 쓰지 않습니다. 최신 `main`에서 만듭니다.

형식: `<type>/#<issue 번호>-<영문 설명>`

| Type | 용도 |
| --- | --- |
| `feature` | 기능 추가 |
| `fix` | 버그 수정 |
| `refactor` | 동작을 유지하는 구조 개선 |
| `chore` | 설정, 의존성, 빌드, 인프라 |
| `test` | 테스트만 변경 |
| `docs` | 문서만 변경 |

```shell
git switch main
git pull
git switch -c "feature/#12-daily-price-collector"
```

## 3. 커밋

형식: `<type>(<scope>): <한글 요약> (#<issue 번호>)`

- type: `feat`, `fix`, `refactor`, `chore`, `test`, `docs`
- scope: `backend`, `frontend`, `infra`. 여러 영역이면 생략합니다.

```text
feat(backend): 코스피 일별 시세 수집 추가 (#12)
fix(frontend): 하락 캔들 색상 수정 (#27)
```

한 커밋에는 하나의 논리적 변경만 담습니다.

## 4. PR

- 제목은 Issue와 같은 형식을 씁니다. 본문에 `Closes #<issue 번호>`를 적습니다.
- 프론트엔드와 백엔드는 PR을 나눕니다. API 계약을 함께 바꿀 때만 합칩니다.
- 변경은 400줄 안팎을 목표로 합니다. 자동 생성 파일은 세지 않습니다.
- `docs/`는 저장소에 올리지 않습니다. API, DB, 지표 계산식이 바뀌면 PR 본문에 적고, 로컬 문서는 병합할 때 고칩니다.
- 고른 방법과 고르지 않은 방법, 그 이유를 짧게 적습니다.

병합 조건:

1. CI가 통과했습니다. CI를 붙이기 전에는 로컬 검증 결과를 PR에 적습니다.
2. `reviewer`가 막은 문제가 남아 있지 않습니다. 해당하면 `security` 검토도 끝났습니다.
3. diff를 처음부터 끝까지 직접 읽었습니다.
4. AI가 쓴 코드라면 왜 그렇게 동작하는지 설명할 수 있습니다. 설명하지 못하면 병합하지 않습니다.

`Squash and merge`로 병합하고 브랜치를 삭제합니다.

## 5. 보안

- 인증키, 비밀번호, 토큰은 환경 변수로만 주입합니다.
- 실제 시세 데이터를 저장소, Issue, PR에 올리지 않습니다.
