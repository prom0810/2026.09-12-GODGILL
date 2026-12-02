-- =====================================================================
-- GODGILL DB v3 — 2026-11-23 관리자 지정 (Supabase에 적용 필요)
--
-- users.is_admin 추가
--   관리자는 위험구역 등록·수정(해결 처리)과 제보 승인·반려를 할 수 있다.
--   회원가입·앱에서는 바꿀 수 없고, 이 DB에서 직접 켠다 (관리자 가입 절차는 나중에).
--   기존 사용자는 모두 FALSE(일반 사용자)로 시작한다.
--
-- 이 컬럼을 매핑하는 백엔드(feature/backend/risk-area-admin)는 ddl-auto=validate라
-- 이 파일을 먼저 실행해야 시작된다. 이전 백엔드는 컬럼이 늘어도 그대로 동작한다.
-- 여러 번 실행해도 안전. 빈 DB(01로 생성)에는 이미 들어 있어 실행할 필요 없음.
--
-- 파일 번호: main의 경로 가중치 파일(09~14)과 겹치지 않게 15를 사용 (처음 작성 때는 13이었음).
-- =====================================================================

BEGIN;

ALTER TABLE users ADD COLUMN IF NOT EXISTS is_admin BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN users.is_admin IS
    '관리자 여부. 위험구역 등록·수정, 제보 승인·반려 가능. DB에서 직접 지정 (2026-11-23)';

COMMIT;

-- 관리자 지정 예시 (이메일을 바꿔서 실행):
--   UPDATE users SET is_admin = TRUE WHERE email = 'admin@example.com';
-- 해제:
--   UPDATE users SET is_admin = FALSE WHERE email = 'admin@example.com';
-- 관리자는 앱에서 다시 로그인해야 관리 버튼이 보인다 (로그인 응답의 admin 값을 앱이 저장하므로).
