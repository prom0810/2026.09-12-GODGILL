# GODGILL DB 스키마 v3 (2026-10-15, 2026-10-26·2026-11-11 갱신)

## SOS 위치 로그 (2026-11-12)

기존 PostgreSQL DB에는 백엔드 배포 전에 `08_sos_location_log.sql`을 실행한다. 빈 DB를 `01_full_schema.sql`로 새로 만들면 `sos_log`가 포함되어 있으므로 `08`은 필요하지 않다. 이미 `sos_log`가 있는 DB에도 `08`은 누락된 기록 시각, 세션 ID, 정확도 컬럼과 인덱스를 추가한다.

평상시 위치 공유 이력은 Redis의 최근 60분 세션 트랙에 저장된다. SOS가 시작되면 해당 사용자의 Redis 최근 기록과 최신 위치를 `sos_log`에 복사하고, SOS 중 새 위치 기록은 PostgreSQL에 직접 저장한다. Redis에는 실시간 조회용 최신 위치만 유지한다. `sos_log`는 `emergency_id`, `session_id`, `recorded_at` 조합으로 중복 적재를 방지한다.

ERD 3차 확정본(테이블 20개)을 PostgreSQL DDL로 옮긴 파일입니다.
로컬 PostgreSQL 16에서 아래 두 경로를 모두 실행했고, 결과 스키마가 서로 같다는 것과 `05_constraint_tests.sql`의 35개 검사가 통과하는 것을 확인했습니다 (2026-11-13 갱신).

| 파일 | 용도 |
|---|---|
| `01_full_schema.sql` | 빈 DB에 22개 테이블을 처음부터 생성 (기준 스키마, 2026-10-26·2026-11-11·2026-11-13 변경 포함) |
| `02_migrate_supabase_v1_to_v3.sql` | 지금 Supabase(v1 테이블 10개)를 v3로 변경 |
| `03_seed_base.sql` | 사용자 유형(ADULT/MINOR), 시설 유형 코드 입력. 여러 번 실행해도 안전 |
| `04_enable_rls.sql` | (선택) Supabase REST API로 테이블을 읽지 못하게 RLS 켜기 |
| `05_constraint_tests.sql` | 제약조건 검사. 테스트용 DB에서만 실행 (끝나면 ROLLBACK) |
| `06_backfill_primary_guardian.sql` | 기존 사용자에게 대표 보호자 지정 (2026-10-20, 1회) |
| `07_emergency_sos_20261026.sql` | SOS 기능용 컬럼·CHECK 추가 (2026-10-26, Supabase 적용 완료, 기록용) |
| `08_wearable_connection_20261111.sql` | 워치 연결 인덱스·컬럼 설명 (2026-11-11, **Supabase 적용 필요**) |
| `09_erd_20261113.sql` | ERD 변경: `bpm_log` 추가, `emergency_event.lat/lng` → `sos_log` 이동 후 삭제 (2026-11-13, **Supabase 적용 필요 · 백엔드와 함께**) |
| `12_guardian_sms_verification_20261117.sql` | 보호자 확인: `guardian.sms_verified_at` 추가 |
| `10_risk_area_seed_20261116.sql` | 위험구역 목업 4개 시드 (앱 하드코딩 목업 → DB, `GET /api/risk-areas`) (2026-11-16, **Supabase 적용 필요**, 여러 번 실행 안전) |
| `13_users_admin_20261123.sql` | 관리자 지정: `users.is_admin` 추가 (2026-11-23, **Supabase 적용 필요 · 백엔드보다 먼저**, 여러 번 실행 안전). 관리자는 이 DB에서 `UPDATE users SET is_admin = TRUE WHERE email = '...'`로 지정 |
| `14_risk_report_reject_reason_20261130.sql` | 제보 반려 사유: `risk_report.reject_reason` 추가 (2026-11-30, **Supabase 적용 필요 · 백엔드보다 먼저**, 여러 번 실행 안전). 사유는 반려된 제보에만 (CHECK) |
| `build/` | `02`를 `01`에서 생성하는 스크립트. `01`의 CREATE 문을 고치면 다시 실행 |

## Supabase 적용 순서

1. Supabase 대시보드에서 백업이 있는지 확인합니다.
2. SQL Editor에서 `02_migrate_supabase_v1_to_v3.sql` 실행
   - `route`, `route_point`, `route_segment`, `safety_facility`, `segment_facility`에 데이터가 있으면 아무것도 바꾸지 않고 중단합니다.
   - 새로 만들 테이블이 이미 있어도 중단합니다.
   - 한 트랜잭션이라 중간에 실패하면 전부 취소됩니다.
3. `03_seed_base.sql` 실행
4. (선택) `04_enable_rls.sql` 실행 — 파일 안의 주의 사항을 먼저 읽어 주세요.
5. 백엔드 `bootRun`으로 `ddl-auto=validate` 통과 확인

## 새 DB(로컬 개발 등)

`01_full_schema.sql` → `03_seed_base.sql` → (선택) `04_enable_rls.sql`

## 02 다시 만들기

```bash
python3 build/build_migration.py .
```

## 2026-10-26 변경

- `emergency_event.resolved_by_user_id` 추가 (FK → users, 종료한 계정, 자동 종료면 NULL), `emergency_event_log.event_type` CHECK 확정 → `07`로 Supabase 적용 완료. `01`에도 반영.
- `road_image_analysis` (AI 도로 이미지 분석 결과): 팀에서 Supabase에 직접 생성. 다른 테이블과 FK 없음, 백엔드 엔티티 없음. `01` 8절에 컬럼·타입만 옮겨 둠 (NULL 허용·기본값은 실제 테이블과 다를 수 있음).
- `road_image_analysis`는 `04_enable_rls.sql`에 넣지 않았음. AI 쪽이 Supabase REST API(anon 키)로 이 테이블을 읽고 쓴다면 RLS를 켜는 순간 막히므로, 접근 방식 확인 후 결정.
- `02`는 v1 → v3 전환용이라 다시 만들지 않음. `build/`로 `02`를 재생성하면 이번 변경이 섞일 수 있으니 실행하지 않음.

## 2026-11-11 변경 (워치 ↔ 계정 연결)

- `wearable_device`에 `uq_wearable_identifier_connected (device_identifier) WHERE is_active` 추가 → 워치 1대는 한 계정에서만 연결 중.
  같은 워치를 여러 계정에 **등록**하는 것은 계속 허용 (`uq_wearable_identifier_active`는 그대로 사용자 + 식별자).
- 컬럼 의미 확정 (COMMENT): `is_active` = 현재 앱과 연결 중인 기기(사용자당 1대, 워치당 1계정),
  `last_connected_at` = 마지막 연결 상태 변경 시각, `device_identifier` = 워치 ANDROID_ID.
- **Supabase 적용:** SQL Editor에서 `08_wearable_connection_20261111.sql` 실행 → 백엔드 재시작.
  같은 워치가 여러 계정에서 연결 중으로 남아 있으면 가장 최근 것만 남기고 해제한 뒤 인덱스를 만든다. 여러 번 실행해도 안전.
- 이전 워치 앱(설치 UUID)으로 등록한 테스트 기기는 ANDROID_ID와 값이 달라 새 기기로 보인다 → 앱에서 삭제 후 다시 등록.

## 2026-11-13 변경 (SOS 심박 기록, SOS 위치 → sos_log)

- `bpm_log` 추가: 심박 이상 SOS(`emergency_event.type = ABNORMAL_HEART_RATE`)의 발생 당시(`bpm_start`)·종료 시(`bpm_end`) 심박. 사건당 1행(`uq_bpm_log_emergency`), SOS 종료 때 백엔드가 저장.
- 낙상 SOS·직접 누른 SOS는 센서 값을 저장하지 않는다. `heart_rate_record`, `motion_record`는 용도 미정으로 보류(테이블은 남겨 둠, 백엔드가 쓰지 않음).
- ERD 그림의 PK 이름 `sos_log_id`는 `sos_log` 표에서 복사된 것으로 보고 `bpm_log_id`로 만들었다. 팀이 이미 다른 이름으로 만들었다면 그대로 써도 백엔드는 PK 이름을 쓰지 않아 영향 없음.
- `emergency_event.lat/lng` 삭제: SOS 위치는 `sos_log`(main의 `08_sos_location_log.sql`, 팀원 #40)에만 둔다. 삭제 전에 sos_log에 위치가 없는 사건의 발생 위치를 `session_id = 'sos-' || emergency_id`, `recorded_at = occurred_at`으로 옮긴다. `01`의 emergency_event에서도 lat/lng·관련 CHECK를 뺐고, `05`의 lat/lng 검사를 bpm_log 검사 2개로 바꿨다.
- **Supabase 적용:** SQL Editor에서 `09_erd_20261113.sql` 실행 (한 트랜잭션, 여러 번 실행해도 안전, sos_log가 없으면 아무것도 바꾸지 않고 중단).
- 백엔드(`feature/backend/watch-sos-bpm`)는 lat/lng 매핑을 뺐다: 발생 위치는 sos_log의 `sos-{id}` 세션 첫 위치, 진행 중 위치 대체값은 sos_log 최신 위치.
- **주의:** lat/lng를 매핑하는 이전 백엔드(현재 main)는 `09` 적용 후 `ddl-auto=validate`에서 시작에 실패한다. 이 브랜치 백엔드로 실행할 것.

## 2026-11-17 변경 (보호자 확인 — 인증번호)

- `guardian.sms_verified_at` 추가: 앱에 가입하지 않은 보호자가 인증번호로 SOS 문자 수신에 동의한 시각. NULL이면 미확인.
- SOS 시작·종료 문자는 **확인된** 대표 보호자에게만 간다. 기존 보호자는 모두 미확인으로 시작하므로, 앱에서 인증번호 확인을 받아야 문자가 간다.
- 인증번호 자체는 DB에 저장하지 않는다 (서버 메모리, 3분 유효).
- 보호자가 앱에서 스스로 연결을 끊으면(`leave`) `sms_verified_at`도 NULL로 돌아간다.
- **Supabase 적용:** SQL Editor에서 `12_guardian_sms_verification_20261117.sql` 실행 → 새 백엔드 시작 (이 컬럼이 없으면 `ddl-auto=validate`에서 시작 실패). `01`에도 반영.

## 2026-11-23 변경 (관리자 지정)

- `users.is_admin` 추가 (BOOLEAN, 기본 FALSE). 관리자는 위험구역 등록·수정·해결 처리와 제보 승인(위험구역으로 등록)·반려를 할 수 있다.
- 회원가입·앱에서는 바꿀 수 없다. 관리자 지정·해제는 Supabase에서 직접:
  `UPDATE users SET is_admin = TRUE WHERE email = '관리자이메일';`
- 앱은 로그인할 때 받은 값으로 관리 버튼을 보여 주므로, 지정한 뒤에는 앱에서 다시 로그인해야 한다.
- **Supabase 적용:** SQL Editor에서 `13_users_admin_20261123.sql` 실행 → 새 백엔드 시작 (`ddl-auto=validate`). `01`에도 반영.
- 번호 13: 열려 있는 브랜치(#45: 09~11, #47: 12)와 겹치지 않게 함.


## 2026-11-30 변경 (제보 반려 사유)

- `risk_report.reject_reason` 추가 (VARCHAR(200), NULL 허용). 관리자가 반려할 때 고르거나 입력한 사유이고, 선택 사항이다.
- 반려된 제보에만 값을 둔다: `ck_risk_report_reject_reason` (`reject_reason IS NULL OR status = 'REJECTED'`).
- 작성자는 앱 "내 제보"에서 사유를 본다. 반려된 제보는 다른 사용자에게 보이지 않으므로 사유도 보이지 않는다.
- **Supabase 적용:** SQL Editor에서 `14_risk_report_reject_reason_20261130.sql` 실행 → 새 백엔드 시작 (`ddl-auto=validate`). `01`에도 반영.
