-- =====================================================================
-- 출퇴근 시도기록 테이블 되돌리기
--   20261125_commute_log_create.sql 를 되돌린다.
--   쌓인 기록도 함께 사라진다. 지우기 전에 필요한 기간을 내려받아 두세요.
-- =====================================================================

BEGIN;

DROP INDEX IF EXISTS ix_commute_log_attempt;
DROP INDEX IF EXISTS ix_commute_log_user_created;
DROP INDEX IF EXISTS ix_commute_log_created;
DROP TABLE IF EXISTS commute_log;

-- 확인 — created 가 비어 있어야 한다
SELECT to_regclass('public.commute_log') AS created;

COMMIT;
