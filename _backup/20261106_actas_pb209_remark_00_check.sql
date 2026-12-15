/* ============================================================================
   연차 조정일수 이력(remark) 컬럼 — 적용 전 확인용 (SELECT 전용, 변경 없음)
   대상 : haccp_mes (PostgreSQL) / public.tb_pb209
   날짜 : 2026-11-06
   ----------------------------------------------------------------------------
   01_add_column.sql 을 실행하기 전/후에 이 스크립트를 돌려 상태를 비교한다.
   ============================================================================ */

-- 1) remark 컬럼이 이미 있는지
SELECT column_name, data_type, character_maximum_length, is_nullable
  FROM information_schema.columns
 WHERE table_schema = 'public'
   AND table_name   = 'tb_pb209'
   AND column_name  = 'remark';
-- 0행 = 아직 없음(추가 필요) / 1행 = 이미 있음(01 스크립트는 멱등이라 돌려도 무해)

-- 2) tb_pb209 전체 컬럼 (추가 후 13 → 14개)
SELECT count(*) AS column_count
  FROM information_schema.columns
 WHERE table_schema = 'public' AND table_name = 'tb_pb209';

-- 3) 데이터 현황 — 추가 전후로 바뀌지 않아야 한다
SELECT left(reqdate, 4)      AS hyear,
       count(*)              AS rows,
       sum(ewolnum)          AS sum_ewolnum,
       sum(holinum)          AS sum_holinum,
       sum(coalesce(monthnum, 0)) AS sum_monthnum,
       sum(restnum)          AS sum_restnum
  FROM tb_pb209
 GROUP BY 1
 ORDER BY 1;
