-- =====================================================================
-- GODGILL DB v3 — 2026-11-30 제보 반려 사유 (Supabase에 적용 필요)
--
-- risk_report.reject_reason 추가
--   관리자가 제보를 반려할 때 고르거나 입력한 사유 (선택, 200자 이하).
--   작성자는 앱의 "내 제보"에서 사유를 본다. 다른 사용자에게는 반려된 제보 자체가 보이지 않는다.
--   기존 반려 제보는 사유 없이(NULL) 남는다.
--   사유는 반려된 제보에만 둔다 (ck_risk_report_reject_reason).
--
-- 이 컬럼을 매핑하는 백엔드는 ddl-auto=validate라 이 파일을 먼저 실행해야 시작된다.
-- 이전 백엔드는 컬럼이 늘어도 그대로 동작한다.
-- 여러 번 실행해도 안전. 빈 DB(01로 생성)에는 이미 들어 있어 실행할 필요 없음.
-- =====================================================================

BEGIN;

ALTER TABLE risk_report ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(200) NULL;

ALTER TABLE risk_report DROP CONSTRAINT IF EXISTS ck_risk_report_reject_reason;
ALTER TABLE risk_report ADD CONSTRAINT ck_risk_report_reject_reason
    CHECK (reject_reason IS NULL OR status = 'REJECTED');

COMMENT ON COLUMN risk_report.reject_reason IS
    '반려 사유 (선택, 반려된 제보만). 작성자에게만 보임 (2026-11-30)';

COMMIT;
