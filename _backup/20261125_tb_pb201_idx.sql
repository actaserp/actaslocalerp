-- =====================================================================
-- 일별근태(tb_pb201) idx 추가 + 기본키 변경 (1회성 DDL)
--   작성 2026-11-25 / 대상 DB: haccp_mes (PostgreSQL)
--
--   지금은 기본키가 (spjangcd, workym, workday, personid) 라 하루 한 행뿐이다.
--   그래서 퇴근 후 다시 출근(추가근무)하면 기존 행을 덮어쓸 수밖에 없다.
--   idx 를 키에 넣어 같은 날 여러 근무행을 둔다.
--     idx = 1      일반 근무 (지금 쌓여 있는 모든 행)
--     idx >= 2     퇴근 후 추가근무
--
--   ★ 적용 전에 반드시 읽을 것 ★
--   이 DDL 과 코드는 짝이다. 한쪽만 적용하면 출퇴근이 깨진다.
--     · DDL 만 적용  → 기존 코드가 idx 를 안 넣는다. DEFAULT 1 이라 동작은 하지만
--                      추가근무를 쓸 수 없고, 일별근태 삭제가 그 날짜 전부를 지운다.
--     · 코드만 배포  → 없는 컬럼을 찾아 출퇴근이 전부 실패한다.
--   DDL 을 먼저 적용하고 곧바로 재배포하세요.
--
--   되돌리기: 20261125_tb_pb201_idx_rollback.sql
-- =====================================================================

BEGIN;

DROP TABLE IF EXISTS tb_pb201_bak_idx_20261125;
CREATE TABLE tb_pb201_bak_idx_20261125 AS SELECT * FROM tb_pb201;


-- 1) 컬럼. 기존 행은 전부 1 이 된다
ALTER TABLE tb_pb201 ADD COLUMN IF NOT EXISTS idx integer NOT NULL DEFAULT 1;

COMMENT ON COLUMN tb_pb201.idx IS '같은 날 여러 근무행 구분. 1=일반, 2 이상=퇴근 후 추가근무';


-- 2) 기본키 교체
--    외부에서 tb_pb201 을 참조하는 FK 는 없다(확인함). 인덱스도 tb_pb201_pkey 하나뿐이다.
ALTER TABLE tb_pb201 DROP CONSTRAINT tb_pb201_pkey;
ALTER TABLE tb_pb201 ADD  CONSTRAINT tb_pb201_pkey
      PRIMARY KEY (spjangcd, workym, workday, personid, idx);


-- 확인 1 — 기본키가 5컬럼이어야 한다
SELECT pg_get_constraintdef(oid) AS pk
  FROM pg_constraint
 WHERE conrelid = 'tb_pb201'::regclass AND contype = 'p';

-- 확인 2 — 기존 행은 전부 idx=1
SELECT idx, count(*) AS cnt
  FROM tb_pb201
 GROUP BY idx
 ORDER BY idx;

-- 확인 3 — 백업과 행 수가 같아야 한다
SELECT (SELECT count(*) FROM tb_pb201)                   AS now_rows,
       (SELECT count(*) FROM tb_pb201_bak_idx_20261125)   AS bak_rows;


-- 숫자가 맞으면
COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;

-- =====================================================================
-- 같이 바뀌는 것
--   · 월 집계(insertWorkSummary) 의 근무일수가 COUNT(*) → COUNT(DISTINCT workday) 로 바뀐다.
--     추가근무 행까지 세면 근무일수가 늘어난다.
--   · 일별근태 화면의 저장·삭제가 idx 를 함께 보낸다.
--     예전에는 안 보내서 삭제가 그 날짜·사원의 행을 통째로 지웠다.
--   · 휴가 확인(ClockMemberService.applyToCommute) 은 그 날 모든 행에 출근기록이 있으면
--     덮지 않고 idx = max+1 로 휴가 행을 따로 만든다.
-- =====================================================================
