-- =====================================================================
-- 일별근태(tb_pb201) idx 되돌리기
--   20261125_tb_pb201_idx.sql 를 되돌린다.
--
--   ★ 코드를 먼저 되돌린 뒤 실행하세요. 순서를 바꾸면 출퇴근이 깨진다.
--
--   idx >= 2 인 행(추가근무)은 기본키를 4컬럼으로 되돌릴 수 없게 만든다.
--   아래 1)에서 그 행들을 먼저 확인하고, 지울지 결정해야 한다.
-- =====================================================================

-- 1) 먼저 확인 — 추가근무 행이 있는지. 0건이면 그냥 2)로 간다
SELECT spjangcd, workym, workday, personid, idx, starttime, endtime, workcd
  FROM tb_pb201
 WHERE idx <> 1
 ORDER BY workym, workday, personid, idx;


-- 2) 되돌리기
BEGIN;

-- idx >= 2 인 행이 있으면 기본키를 4컬럼으로 되돌릴 수 없다.
-- 지워도 괜찮다고 판단했을 때만 아래 줄의 주석을 풀 것 (추가근무 기록이 사라진다)
-- DELETE FROM tb_pb201 WHERE idx <> 1;

ALTER TABLE tb_pb201 DROP CONSTRAINT tb_pb201_pkey;
ALTER TABLE tb_pb201 ADD  CONSTRAINT tb_pb201_pkey
      PRIMARY KEY (spjangcd, workym, workday, personid);

ALTER TABLE tb_pb201 DROP COLUMN IF EXISTS idx;

-- 확인 — 기본키가 4컬럼이고 idx 컬럼이 없어야 한다
SELECT pg_get_constraintdef(oid) AS pk
  FROM pg_constraint
 WHERE conrelid = 'tb_pb201'::regclass AND contype = 'p';

COMMIT;

-- 백업 테이블도 지우려면
-- DROP TABLE IF EXISTS tb_pb201_bak_idx_20261125;
