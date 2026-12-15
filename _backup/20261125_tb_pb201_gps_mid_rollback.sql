-- =====================================================================
-- 일별근태(tb_pb201) 좌표·중간보고 컬럼 되돌리기
--   20261125_tb_pb201_gps_mid.sql 를 되돌린다.
--
--   컬럼을 지우면 그 안에 쌓인 좌표·중간보고도 함께 사라진다.
--   코드(TB_PB201 엔티티·MobileMainController)를 먼저 되돌린 뒤 실행하세요.
--   순서를 바꾸면 출퇴근 저장이 없는 컬럼을 찾아 실패한다.
-- =====================================================================

BEGIN;

ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS mid_remark;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS mid_longitude;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS mid_latitude;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS mid_address;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS mid_time;

ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS out_remark;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS out_longitude;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS out_latitude;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS out_address;

ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS longitude;
ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS latitude;

-- 확인 — 아무 행도 나오지 않아야 한다
SELECT column_name
  FROM information_schema.columns
 WHERE table_schema = 'public' AND table_name = 'tb_pb201'
   AND column_name IN ('latitude', 'longitude',
                       'out_address', 'out_latitude', 'out_longitude', 'out_remark',
                       'mid_time', 'mid_address', 'mid_latitude', 'mid_longitude', 'mid_remark');

COMMIT;

-- 백업 테이블도 지우려면
-- DROP TABLE IF EXISTS tb_pb201_bak_20261125;
