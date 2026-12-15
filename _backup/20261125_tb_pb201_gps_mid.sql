-- =====================================================================
-- 일별근태(tb_pb201) 좌표·중간보고 컬럼 추가 (1회성 DDL)
--   작성 2026-11-25 / 대상 DB: haccp_mes (PostgreSQL)
--
--   1부 — 출퇴근 좌표
--        모바일이 좌표를 보내는데 서버가 로그만 찍고 주소 문자열만 저장했다.
--        그래서 대시보드 「일일 근태 위치」 지도를 만들 수가 없었다.
--
--   2부 — 중간보고
--        근무 중에 왼쪽 버튼이 「중간보고」로 바뀌어 그 시각·위치를 남긴다.
--        비고는 출근/중간보고/퇴근 세 개로 나눈다. 한 칸이면 다음 버튼을 누를 때
--        앞 단계의 비고가 따라가 덮인다.
--
--   기존 remark(varchar 50) 의 뜻이 바뀐다 —
--        지금: 퇴근 때 서버가 setRemark(remark) 하는데 화면이 remark 를 보내지 않아
--              사실상 null 로 덮이고 있었다. 일별근태 화면에서 사람이 적은 값만 남는다.
--        앞으로: 출근 비고. 퇴근 비고는 out_remark 로 간다.
--        쌓여 있는 값은 건드리지 않는다.
--
--   되돌리기: 20261125_tb_pb201_gps_mid_rollback.sql
-- =====================================================================

BEGIN;

DROP TABLE IF EXISTS tb_pb201_bak_20261125;
CREATE TABLE tb_pb201_bak_20261125 AS SELECT * FROM tb_pb201;


-- 1부) 출퇴근 좌표 ---------------------------------------------------
--   address 가 varchar(100) 이라 out_address 도 같게 맞춘다 (실측 최대 27자)
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS latitude      varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS longitude     varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS out_address   varchar(100);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS out_latitude  varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS out_longitude varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS out_remark    varchar(50);

COMMENT ON COLUMN tb_pb201.latitude      IS '출근 위도';
COMMENT ON COLUMN tb_pb201.longitude     IS '출근 경도';
COMMENT ON COLUMN tb_pb201.address       IS '출근 주소';
COMMENT ON COLUMN tb_pb201.remark        IS '출근 비고';
COMMENT ON COLUMN tb_pb201.out_address   IS '퇴근 주소';
COMMENT ON COLUMN tb_pb201.out_latitude  IS '퇴근 위도';
COMMENT ON COLUMN tb_pb201.out_longitude IS '퇴근 경도';
COMMENT ON COLUMN tb_pb201.out_remark    IS '퇴근 비고';


-- 2부) 중간보고 -----------------------------------------------------
--   mid_time 은 starttime·endtime 과 같은 'HH:mm' 형식이라 varchar(5)
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS mid_time      varchar(5);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS mid_address   varchar(100);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS mid_latitude  varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS mid_longitude varchar(30);
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS mid_remark    varchar(50);

COMMENT ON COLUMN tb_pb201.mid_time      IS '중간보고 시각 HH:mm';
COMMENT ON COLUMN tb_pb201.mid_address   IS '중간보고 주소';
COMMENT ON COLUMN tb_pb201.mid_latitude  IS '중간보고 위도';
COMMENT ON COLUMN tb_pb201.mid_longitude IS '중간보고 경도';
COMMENT ON COLUMN tb_pb201.mid_remark    IS '중간보고 비고';


-- 확인 1 — 추가한 11개가 모두 나와야 한다
SELECT column_name, data_type, character_maximum_length
  FROM information_schema.columns
 WHERE table_schema = 'public' AND table_name = 'tb_pb201'
   AND column_name IN ('latitude', 'longitude',
                       'out_address', 'out_latitude', 'out_longitude', 'out_remark',
                       'mid_time', 'mid_address', 'mid_latitude', 'mid_longitude', 'mid_remark')
 ORDER BY column_name;

-- 확인 2 — 기존 행 수가 그대로여야 한다 (백업과 같은 수)
SELECT (SELECT count(*) FROM tb_pb201)                  AS now_rows,
       (SELECT count(*) FROM tb_pb201_bak_20261125)      AS bak_rows;


-- 숫자가 맞으면
COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;

-- =====================================================================
-- 참고 — 적용 후 자동으로 채워지는 값
--   출근(외부)  : latitude, longitude, address
--   중간보고    : mid_time, mid_latitude, mid_longitude, mid_address, mid_remark
--   퇴근(외부)  : out_latitude, out_longitude, out_address, out_remark
--   사내 출퇴근은 좌표를 저장하지 않는다 (inflag='0').
-- =====================================================================
