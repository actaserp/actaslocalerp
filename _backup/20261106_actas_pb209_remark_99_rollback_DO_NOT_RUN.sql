/* ============================================================================
   롤백 — 평소에는 실행하지 않는다
   대상 : haccp_mes (PostgreSQL) / public.tb_pb209
   날짜 : 2026-11-06
   ----------------------------------------------------------------------------
   컬럼을 지우면 그 안에 쌓인 조정 이력이 함께 사라진다. 되돌릴 수 없다.
   되돌리기 전에 아래 SELECT 로 남아 있는 이력을 먼저 떠 둔다.
   ============================================================================ */

-- 0) 지우기 전에 남아 있는 이력 확인
-- SELECT id, spjangcd, reqdate, personid, monthnum, remark
--   FROM public.tb_pb209
--  WHERE remark IS NOT NULL AND remark <> ''
--  ORDER BY reqdate, personid;

-- 1) 컬럼 삭제
-- ALTER TABLE public.tb_pb209 DROP COLUMN IF EXISTS remark;
