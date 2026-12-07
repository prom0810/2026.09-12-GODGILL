# GODGILL DB 스키마 v3 (2026-11-24 갱신)

현재 `01_full_schema.sql`은 경로 가중치, SOS 위치 로그, SOS 심박 기록을 포함해 **25개 테이블**을 생성한다. 새 DB는 전체 스키마로 생성하고, 기존 DB는 적용하지 않은 변경 파일만 실행한다.

## 연령별 경로 정책

현재 시설 가중치 정책은 **HELP_FACILITY_PRIORITY_V6**다. 경찰시설·편의점·소방서를 역할 구분 없이 같은 도움 요청 시설로 묶고 가장 가까운 한 곳을 가장 큰 양의 가중치로 평가한다. 14세 미만은 시설 접근성에 더 큰 가중치를 준다. 이미지 분석 결과가 있는 위치에는 이미지 위험도를 반영한다. 도로망 Min-Max 정규화는 사용하지 않는다. 자세한 계산과 한계는 [계산 설명](route-age-weights.md), 현장 검증은 [정책 비교 계획](route-weight-evaluation.md)을 참고한다.

기존 DB의 경로 가중치 적용 순서는 `09_route_age_weights.sql` → `10_common_route_weights.sql` → `11_police_route_weights.sql` → `12_age_route_weights.sql` → `13_facility_image_policy.sql` → **`14_help_facility_priority.sql`**이다. 이미 13까지 적용했으면 14만 실행한다. 10~14는 각각 이전 값을 `route_weight_policy_history`에 백업한 뒤 최초 1회 정책을 적용하며, 재실행으로 조정값을 덮어쓰지 않는다. 백엔드와 앱을 함께 업데이트한다. 이전 버전의 0.40 예산 검사는 14세 미만의 새 예산 0.50을 거부한다.

| 시설 | 만 14세 미만 | 만 14세 이상 |
|---|---:|---:|
| 방범 목적 CCTV | 0.04 | 0.04 |
| 가로등 | 0.06 | 0.06 |
| 경찰시설·편의점·소방서 중 가장 가까운 한 곳 | 0.40 | 0.30 |
| 비상벨 (위치 데이터 미연동) | 0 | 0 |
| 실제 가능한 보너스 합계 | 0.50 | 0.40 |
| 이미지 위험 감점 계수 | 0.15 | 0.15 |
| 안전 경로 최대 우회율 | 20% | 20% |

각 시설 가중치에는 시설까지의 거리와 위험 감점에 따른 감소 계수를 곱한다. 세 도움 시설의 DB 가중치는 같지만 동시에 더하지 않는다. 유효 예산은 `CCTV + 조명 + 도움 시설 한 곳`으로 계산한다. 수치는 실험용 정책이며 검증된 연령별 안전 효과가 아니다. 비회원은 14세 이상 기본값을 사용한다.

2026-11-24 앱 변경부터 안전 경로는 **최단 거리의 120% 이내에서 `Σ(구간 거리 × (1 - 구간 환경점수))`가 가장 작은 경로**를 선택한다. 이전 거리 혼합 비용 때문에 시설이 더 가까운 대안이 탈락하던 사례를 보완한다. 같은 비용이면 짧은 길을 선택하며, 최단 경로 자체가 가장 유리하면 두 경로가 같을 수 있다. 연령 차이는 위 시설 가중치로 반영하고 이전 탐색 강도 0.85/0.55는 현재 선택식에 적용하지 않는다. 우회율은 앱의 `SafeRouteSearch.MAX_DETOUR_RATIO`에서 관리하며 14번 SQL의 추가 변경은 필요 없다.

도움 시설은 거리·위험 감쇠 전 보너스 예산에서 14세 미만 80%, 14세 이상 75%를 차지한다. 이는 전체 안전도의 확률이나 실제 대응 시간의 비율이 아니다. 출구·통로가 도로망에 없거나 잘못된 출발점에 연결되는 문제는 별도로 보완해야 한다.

2026-12-01 앱부터 천안역 출발은 1·2번 출구와 기존 도로 연결 구간을 추가해 목적지까지 각각 탐색한다. 사용자는 출구를 고르지 않으며, 최단 경로는 출구 이후 보행 거리가 짧은 후보를 선택한다. 안전 경로는 두 출구 중 최단 거리의 120% 이내에서 기존 환경 노출 비용 기준을 적용한다. 자동 선택한 출구를 지도·결과 문구·저장 지점명에 반영한다. 출구 좌표·도로 연결점과 거리 범위(역 내부 거리 제외)는 [Android 안내](../../../android/README.md#지도-데이터와-로딩)에 기록한다.

경로용 시설은 지도 화면과 별도로 전체 도로 탐색 범위에서 조회하며, 마커용 편의점 20개 제한을 적용하지 않는다. 카카오의 영역당 조회 한도(최대 45개)를 초과하면 영역을 나눠 페이지를 다시 조회하고 중복을 제거한다. 카카오 장소 분류로 경찰 교육기관·협회와 소방설비 업체를 제외한다. 파출소 방문을 강제하는 방식은 아니므로 기존 길의 도움 시설 접근성과 우회 거리에 따라 최단·안전 경로가 같을 수 있다.

CCTV·보안등은 지도 표시 버튼과 무관하게 불러오며 경로 계산은 로딩 완료를 기다린다. 필수 시설·CCTV·보안등 조회가 실패하면 누락 상태로 추천하지 않고 계산을 중단하며 재시도할 수 있다. 화면 점수는 구간 개수 대신 이동 거리로 가중 평균한다. 입력 누락 수정과 가중치 변경은 별개이므로 새 앱만 설치해도 로그인 사용자의 DB 값이 자동으로 0.30/0.40으로 바뀌지는 않는다. 기존 DB에는 14 적용이 필요하다.

2026-11-30 앱부터 도로망은 앱에 포함된 실제 OSM 자료를 먼저 사용하고, 사용할 수 없을 때 Overpass를 조회한다. 경로용 도움 시설은 지도 진입 시 미리 조회하며 성공한 전체 조회를 5분간 재사용한다. 연령·DB 가중치와 이미지 분석은 계산마다 병렬 조회한다. 도로 구간 채점은 근처 시설만 비교하고 양방향 점수를 재사용하며, 입력이 같은 최단·안전 경로 전환에는 이전 계산을 사용한다. CCTV는 공급 사이트가 CSV 대신 준비중 HTML을 반환하는 문제를 피하기 위해 공개 CSV 스냅샷(데이터 기준일 2026-05-01, 천안역 반경 1.5km, 542개 좌표·1,495대)을 앱에 포함한다. 데이터 출처와 갱신 방법은 [Android 안내](../../../android/README.md#지도-데이터와-로딩)를 참고한다. 추가 SQL 적용은 필요 없다.

앱은 기존 `GET /api/road-images`의 `imageRisk`(0~1, 높을수록 위험)를 조회해 촬영 위치에서 도로까지 50m 이내에 반영한다. 이미지가 없으면 이미지 감점은 0이며, API 실패 시 안내 후 시설·환경 데이터로 계산한다. 이미지 데이터는 별도로 DB에 적재되어 있어야 한다. 이 변경은 이미지 파일을 새로 분석하거나 데이터를 자동 적재하지 않는다.

## 경로 연령대별 가중치 (2026-11-13)

`09_route_age_weights.sql`은 `08_sos_location_log.sql`과 별개이며, 데이터 삭제 없이 `users.birth_date`, `route.safety_age_band`, `route_facility_weight`를 추가한다. 여러 번 실행해도 이미 조정한 가중치를 덮어쓰지 않는다. 현재 정책으로 전환하려면 이어서 10~14를 실행한다.

경로 가중치는 `UNDER_14`(만 14세 미만), `AGE_14_PLUS`(만 14세 이상)의 두 종류다. 서버가 한국 날짜와 생년월일로 계산하며, `ADULT/MINOR` 회원 유형 및 그 보호자 규칙은 독립적으로 유지한다. 기존 계정의 생년월일과 기존 경로의 연령대는 알 수 없으므로 NULL로 남긴다.

API·앱 흐름과 현재 계산식은 [경로 연령 가중치 설명](route-age-weights.md)을 참고한다.

## SOS 위치 로그 (2026-11-12)

기존 PostgreSQL DB에는 백엔드 배포 전에 `08_sos_location_log.sql`을 실행한다. 빈 DB를 `01_full_schema.sql`로 새로 만들면 `sos_log`가 포함되어 있으므로 `08`은 필요하지 않다. 이미 `sos_log`가 있는 DB에도 `08`은 누락된 기록 시각, 세션 ID, 정확도 컬럼과 인덱스를 추가한다.

평상시 위치 공유 이력은 Redis의 최근 60분 세션 트랙에 저장된다. SOS가 시작되면 해당 사용자의 Redis 최근 기록과 최신 위치를 `sos_log`에 복사하고, SOS 중 새 위치 기록은 PostgreSQL에 직접 저장한다. Redis에는 실시간 조회용 최신 위치만 유지한다. `sos_log`는 `emergency_id`, `session_id`, `recorded_at` 조합으로 중복 적재를 방지한다.

## 파일 안내

| 파일 | 용도 |
|---|---|
| `01_full_schema.sql` | 빈 DB에 25개 테이블 생성 (SOS 위치·심박 기록, 경로 가중치·정책 전환 이력 포함) |
| `02_migrate_supabase_v1_to_v3.sql` | v1 테이블 10개를 2026-10-15 기준 v3로 변경. 이후 변경은 별도 적용 |
| `03_seed_base.sql` | 사용자 유형(ADULT/MINOR), 시설 유형 코드, 현재 연령별 경로 가중치 입력. 기존 값은 유지 |
| `04_enable_rls.sql` | (선택) Supabase REST API로 테이블을 읽지 못하게 RLS 켜기 |
| `05_constraint_tests.sql` | 제약조건 검사. 테스트용 DB에서만 실행 (끝나면 ROLLBACK) |
| `06_backfill_primary_guardian.sql` | 기존 사용자에게 대표 보호자 지정 (2026-10-20, 1회) |
| `07_emergency_sos_20261026.sql` | SOS 기능용 컬럼·CHECK 추가 (2026-10-26, Supabase 적용 완료, 기록용) |
| `08_wearable_connection_20261111.sql` | 워치 연결 인덱스·컬럼 설명 (2026-11-11, **Supabase 적용 필요**) |
| `08_sos_location_log.sql` | SOS 위치 로그 생성 및 세션 ID·기록 시각·정확도·인덱스 추가 |
| `09_erd_20261113.sql` | ERD 변경: `bpm_log` 추가, `emergency_event.lat/lng` → `sos_log` 이동 후 삭제 (2026-11-13, **Supabase 적용 필요 · 백엔드와 함께**) |
| `12_guardian_sms_verification_20261117.sql` | 보호자 확인: `guardian.sms_verified_at` 추가 |
| `09_route_age_weights.sql` | 생년월일, 경로 연령대 스냅샷, 과거 연령별 시설 가중치 추가. 이어서 10~14 적용 |
| `10_common_route_weights.sql` | 이전 설정 백업 후 연령 공통 시설 가중치로 전환, 전환 이력 기록 |
| `10_risk_area_seed_20261116.sql` | 위험구역 목업 4개 시드 (앱 하드코딩 목업 → DB, `GET /api/risk-areas`) (2026-11-16, **Supabase 적용 필요**, 여러 번 실행 안전) |
| `11_police_route_weights.sql` | 경찰시설 0.04를 포함하도록 공통 예산 재배분, 이전 값 백업 |
| `12_age_route_weights.sql` | 연령별 시설 비중 적용, 이전 값 백업. 두 연령대 합계는 각각 0.10 유지 |
| `13_facility_image_policy.sql` | 도움 시설 동일 가중치·이미지 반영 정책 도입. 현재 값으로 전환하려면 14 적용 |
| `14_help_facility_priority.sql` | 도움 시설 가중치를 미만 0.40·이상 0.30으로 강화, 이전 값 백업 |
| `tests/route_age_weights.sql` | 생년월일·경로 연령대·시설 가중치 제약 검사. 테스트 DB에서 실행, 마지막에 ROLLBACK |
| `tests/common_route_weights.sql` | 현재 연령별 초기 가중치·공통 예산 검사. 초기값 상태의 테스트 DB에서 실행, 마지막에 ROLLBACK |
| `route-age-weights.md` | 경로 가중치 계산식, API·앱 흐름, 정책의 근거와 한계 |
| `route-weight-evaluation.md` | 공통 정책·과거 정책·향후 연령 보정 정책 비교 계획 |
| `15_users_admin_20261123.sql` | 관리자 지정: `users.is_admin` 추가 (2026-11-23, **Supabase 적용 필요 · 백엔드보다 먼저**, 여러 번 실행 안전). 관리자는 이 DB에서 `UPDATE users SET is_admin = TRUE WHERE email = '...'`로 지정 |
| `16_risk_report_reject_reason_20261130.sql` | 제보 반려 사유: `risk_report.reject_reason` 추가 (2026-11-30, **Supabase 적용 필요 · 백엔드보다 먼저**, 여러 번 실행 안전). 사유는 반려된 제보에만 (CHECK) |
| `build/` | `02`를 `01`에서 생성하는 도구. 현재 `02`는 과거 v1 전환용이므로 자동 재생성하지 않음 |

## 기존 v3 DB 적용 순서

1. Supabase 대시보드에서 백업과 기존 적용 내역을 확인한다. 이미 v3인 DB에는 `02_migrate_supabase_v1_to_v3.sql`을 실행하지 않는다.
2. 워치 연결 변경이 누락되어 있으면 `08_wearable_connection_20261111.sql`을 실행한다.
3. `08_sos_location_log.sql` → `09_erd_20261113.sql` 순서로 SOS 변경을 적용한다. 이미 적용한 파일은 생략한다.
4. `09_route_age_weights.sql` → `10_common_route_weights.sql` → `11_police_route_weights.sql` → `12_age_route_weights.sql` → `13_facility_image_policy.sql` → `14_help_facility_priority.sql` 순서로 경로 변경을 적용한다. 이미 적용한 단계는 생략한다.
5. 위험구역 목업을 DB에서 조회하려면 `10_risk_area_seed_20261116.sql`을 실행한다. 경로 가중치를 바꾸는 `10_common_route_weights.sql`과는 별개다.
6. 보호자 인증번호 확인 기능을 적용하려면 `12_guardian_sms_verification_20261117.sql`을 실행한다. 경로 가중치 파일인 `12_age_route_weights.sql`과는 별개다.
7. 필요하면 `03_seed_base.sql`로 누락된 초기값을 넣고, RLS를 사용하는 환경은 `04_enable_rls.sql`의 주의 사항을 확인한 뒤 적용한다.
8. 변경에 맞는 백엔드와 앱을 함께 배포하고, 백엔드의 `ddl-auto=validate` 통과를 확인한다.

`08`, `09`, `10`, `12`로 시작하는 파일이 각각 두 개씩 있으므로 **번호만 보지 말고 전체 파일명으로 구분**한다. SOS 변경과 경로 변경은 별개지만, `09_erd_20261113.sql`은 반드시 SOS 위치 로그 생성 이후에 실행해야 한다. `emergency_event.lat/lng`를 매핑하는 이전 백엔드는 해당 컬럼 삭제 후 시작에 실패하므로 배포 시점을 맞춘다.

## v1 DB에서 처음 이전하는 경우

`02_migrate_supabase_v1_to_v3.sql` → `09_route_age_weights.sql` → `03_seed_base.sql` → `06_backfill_primary_guardian.sql`을 실행한 뒤, 누락된 `07_emergency_sos_20261026.sql`과 위의 기존 v3 변경을 적용한다. 현재 `03`은 `route_facility_weight`에도 값을 넣으므로, 이 테이블을 만드는 `09_route_age_weights.sql`을 먼저 실행해야 한다. 경로 정책 전환은 10~14까지 완료한다.

`02`는 2026-10-15 기준의 전환 스크립트다. 삭제 후 재생성하는 `route`, `route_point`, `route_segment`, `safety_facility`, `segment_facility`에 데이터가 있거나 새로 만들 테이블이 이미 있으면 중단한다. 한 트랜잭션이므로 중간 실패 시 해당 파일의 변경은 취소된다. `07`은 재실행용 파일이 아니므로 적용 여부를 확인한다. `road_image_analysis`는 `02`에 포함되지 않으며, 필요하면 `01`의 해당 정의를 별도로 적용한다.

## 새 DB(로컬 개발 등)

`01_full_schema.sql` → `03_seed_base.sql` → `10_risk_area_seed_20261116.sql` → (선택) `04_enable_rls.sql`

전체 스키마와 초기값에 SOS·경로 가중치·보호자 확인 변경이 포함되어 있으므로 새 DB에는 해당 06~14 변경 파일을 추가로 실행할 필요가 없다. 단, 위험구역 목업 데이터는 `10_risk_area_seed_20261116.sql`로 별도 입력한다. 초기값 상태의 테스트 DB에서 `05_constraint_tests.sql`, `tests/route_age_weights.sql`, `tests/common_route_weights.sql`을 실행해 제약과 가중치를 확인할 수 있다.

## 02 생성 도구

아래 명령은 `01`에서 `02`를 생성하는 도구다. 현재 `02`는 과거 v1 DB 구조를 기준으로 유지하므로, `01`을 수정했다고 바로 실행하지 않는다. 재생성하려면 v1 전환 조건과 후속 변경 파일의 중복 적용 여부를 먼저 검토한다.

```bash
python3 build/build_migration.py .
```

## 2026-10-26 변경

- `emergency_event.resolved_by_user_id` 추가 (FK → users, 종료한 계정, 자동 종료면 NULL), `emergency_event_log.event_type` CHECK 확정 → `07`로 Supabase 적용 완료. `01`에도 반영.
- `road_image_analysis` (AI 도로 이미지 분석 결과): 팀에서 Supabase에 직접 생성. 다른 테이블과 FK 없음. 현재는 백엔드 엔티티와 조회 API가 있고 앱이 경로 점수에 분석 결과를 반영한다. `01` 8절의 NULL 허용·기본값은 실제 테이블과 다를 수 있으며, 별도 생성 정의는 `backend/sql/road_image_analysis.sql`에 있다.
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
- **주의:** lat/lng를 매핑하는 이전 백엔드는 `09_erd_20261113.sql` 적용 후 `ddl-auto=validate`에서 시작에 실패한다. 해당 매핑을 제거한 백엔드와 함께 적용한다.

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
- **Supabase 적용:** SQL Editor에서 `15_users_admin_20261123.sql` 실행 → 새 백엔드 시작 (`ddl-auto=validate`). `01`에도 반영.
- 파일 번호: main의 경로 가중치 파일(09~14)과 겹치지 않게 15를 사용 (처음 작성 때는 13이었음).


## 2026-11-30 변경 (제보 반려 사유)

- `risk_report.reject_reason` 추가 (VARCHAR(200), NULL 허용). 관리자가 반려할 때 고르거나 입력한 사유이고, 선택 사항이다.
- 반려된 제보에만 값을 둔다: `ck_risk_report_reject_reason` (`reject_reason IS NULL OR status = 'REJECTED'`).
- 작성자는 앱 "내 제보"에서 사유를 본다. 반려된 제보는 다른 사용자에게 보이지 않으므로 사유도 보이지 않는다.
- **Supabase 적용:** SQL Editor에서 `16_risk_report_reject_reason_20261130.sql` 실행 → 새 백엔드 시작 (`ddl-auto=validate`). `01`에도 반영.
