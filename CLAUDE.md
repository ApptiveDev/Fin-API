# api-collector

금융상품 수집·정규화 배치 (origin: ApptiveDev/Fin-API).

## DB 스키마 / 마이그레이션

DB 스키마와 Flyway 마이그레이션은 **Fin-BE가 전담**하고, 이 앱은 거기에 의존한다.
프로덕션/dev classpath에는 Flyway가 없고(`ddl-auto: validate`로 기존 스키마 검증만 함),
Flyway는 **test scope에만** 존재해 Testcontainers Postgres에 스키마를 만든다.

### Fin-BE submodule

마이그레이션 SQL(`V*__*.sql`)은 `fin-be` 서브모듈의
`fin-be/src/main/resources/db/migration/`에 있고, test용 Flyway가 이 경로를 참조한다
(`src/test/resources/application-test.yml`의 `spring.flyway.locations`).

- **최초 clone 후**: `git submodule update --init --recursive` (또는 `git clone --recursive`).
- **테스트가 스키마 관련으로 깨지면** 서브모듈이 체크아웃됐는지부터 확인.

#### 스키마를 바꾸는 개발 중 (Fin-BE 미머지 상태)

테스트는 `fin-be/`에 **현재 체크아웃된 내용**을 읽는다(포인터가 아니라 작업트리 기준).
그래서 아직 머지 안 된 스키마도 로컬에서 바로 검증할 수 있다:

```bash
cd fin-be && git fetch && git checkout <Fin-BE 작업브랜치> && cd ..
./gradlew test    # 그 스키마로 엔티티 검증
```

#### 스키마 변경이 확정됐을 때 (포인터 갱신)

api-collector main에 박히는 포인터는 **Fin-BE main에 머지된 커밋**을 가리켜야 한다
(미머지/ephemeral 커밋은 squash·브랜치 삭제로 사라져 포인터가 깨진다). 순서:

1. Fin-BE 스키마 변경을 main에 머지
2. `git submodule update --remote fin-be` → 포인터 bump 후 커밋

## 수집 워크플로 (`.github/workflows/collect.yml`, `calendar.yml`)

수집 배치는 서버가 아니라 GitHub Actions 러너에서 돈다(서버 e2-micro에는 Chromium을 띄울 여유가 없음).
배치 잡은 둘이다: 상품 수집 `financialProductSyncJob`(소스는 `collector.source`, 기본 `ALL`)과
B1 캘린더 `calendarSyncJob`(정책상품 회차, 온통청년 청년정책). 잡이 둘이라 실행할 잡을 `spring.batch.job.name`으로
골라야 한다(dev 프로파일 기본값은 상품 잡, 워크플로는 `SPRING_BATCH_JOB_NAME`으로 지정).
두 워크플로 모두 `_collect.yml`을 호출한다.

- `collect.yml`: 상품 잡 다음에 캘린더 잡을 돌린다. 정책상품 회차는 상품 테이블의 상품에 붙어서 상품 수집 뒤라야 새 정책상품의 회차가 채워진다(예약 실행은 몇 시간씩 밀려 `calendar.yml`과의 순서를 일정에 맡길 수 없다). LLM API 비용 때문에 약 2주 간격(매월 2·16일 04:00 KST). 그 사이에는 Actions에서 수동 실행(`workflow_dispatch`). 정책상품을 추가했으면 수동 실행해야 회차까지 바로 들어간다.
- `calendar.yml`(`calendar_only: true`): 캘린더 잡만 매일 05:17 KST. B2 알림 메일(09:00 KST) 전에 끝내야 한다. LLM·Chromium을 쓰지 않는다.
- `main` → dev DB, `release` → 운영 DB. 운영은 레포 변수 `PROD_ENABLED=true`일 때만 돈다.
- Environment `prod`는 `release` 브랜치 실행만 받는다. 예약 실행은 기본 브랜치(main)에서만 돌기 때문에, main의 예약 실행은 dev를 수집하고 `dispatch-prod` 잡이 같은 워크플로를 `release`에서 `environment=prod`로 다시 띄운다. 운영 수동 실행도 브랜치를 `release`로 골라야 한다.
- 수집 전에 같은 브랜치로 `ci.yml`(테스트)을 돌리고, 통과해야 수집한다.
- 서버 접속: GCP OIDC 인증 → IAP SSH 포트 포워딩으로 서버 Postgres(`127.0.0.1:5678`)에 붙는다. 서버 구성과 GCP 설정은 Fin-BE `docs/implementation/deployment.md`.
- GitHub Environment(`dev`, `prod`): vars `GCP_PROJECT`, `GCP_WIF_PROVIDER`, `GCP_SERVICE_ACCOUNT`, `GCE_INSTANCE`, `GCE_ZONE`, `POSTGRES_USER`(없으면 `user`, 운영은 수집 전용 계정 `fin_collector`) / secrets `POSTGRES_PASSWORD`, `FSS_API_KEY`, `GEMINI_API_KEY`, `ONTONG_YOUTH_API_KEY`.
- **순서 제약**: 엔티티가 새 컬럼을 쓰면 Fin-BE가 그 마이그레이션을 해당 환경에 먼저 배포해야 한다. 아니면 `ddl-auto: validate`에서 수집이 실패한다.

## 코드 헬스 리포트 (`.github/workflows/code-health.yml`)

Fin-BE `backend-code-health.yml`을 옮겨 온 정보 제공용 PR 봇이다(머지를 막지 않는다).
JaCoCo 커버리지·PMD(`config/pmd/ruleset.xml`)·CPD 중복·Codelens Code Health를 PR 코멘트 하나로 달고,
main push 때 `metrics.json`을 artifact로 남겨 다음 PR의 Base 열로 쓴다.

- 로컬: `./gradlew codeHealthReports` (테스트가 Testcontainers를 쓰므로 Docker 필요). 리포트 생성기는 `tools/code_health_report.py`.
- Fin-BE와 달리 단위·통합 테스트가 `test` 하나라 합산 리포트 대신 기본 `jacocoTestReport`를 쓴다.
- `tools/`와 PMD 규칙은 Fin-BE 원본 복사본이다. 한쪽을 고치면 다른 쪽도 맞춘다.
