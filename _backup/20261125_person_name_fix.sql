-- =====================================================================
-- 사원명 오기 정정 (1회성)
--   작성 2026-11-25 / 대상 DB: haccp_mes (PostgreSQL) / 사업장 ZZ
--
--   송재관 -> 송재광
--     person."Name"        1건  (id=27, 사번 220037)
--     tb_as020.fixpernm   17건  (fixperid='ssamji', 20251222~20251229)
--
--   근거 — 같은 계정(ssamji)의 auth_user.first_name 과 user_profile."Name" 은
--          이미 송재광이고, tb_as020 도 20251230 이후 555건은 송재광이다.
--          person 만 옛 표기로 남아 그 시기 AS일보에 복사된 것이다.
--
--   전체 문자컬럼(1820개 / 255테이블) 스캔 결과 위 두 곳 외에는 없다.
-- =====================================================================

BEGIN;

DROP TABLE IF EXISTS person_bak_20261125;
CREATE TABLE person_bak_20261125 AS
SELECT * FROM person WHERE id = 27;

DROP TABLE IF EXISTS tb_as020_bak_20261125;
CREATE TABLE tb_as020_bak_20261125 AS
SELECT * FROM tb_as020 WHERE fixpernm = '송재관';


-- 1) 사원 마스터
UPDATE person
   SET "Name"       = '송재광',
       _modifier_id = 3,
       _modified    = now()
 WHERE id = 27
   AND "Name" = '송재관';


-- 2) AS일보에 복사돼 있는 담당자명
--    fixperid 로 한 번 더 조건을 걸어 동명이인이 섞이는 것을 막는다
UPDATE tb_as020
   SET fixpernm = '송재광'
 WHERE fixpernm = '송재관'
   AND fixperid = 'ssamji';


-- 확인 1 — 송재관이 0건, 송재광 1건이어야 한다
SELECT "Name", count(*) AS cnt
  FROM person
 WHERE "Name" IN ('송재관', '송재광')
 GROUP BY "Name";

-- 확인 2 — 송재관이 사라지고 ssamji 가 572건(555+17) 전부 송재광이어야 한다
SELECT fixperid, fixpernm, count(*) AS cnt
  FROM tb_as020
 WHERE fixperid = 'ssamji'
 GROUP BY fixperid, fixpernm;

-- 확인 3 — 백업 건수. 1건 / 17건
SELECT (SELECT count(*) FROM person_bak_20261125)   AS person_bak,
       (SELECT count(*) FROM tb_as020_bak_20261125) AS as020_bak;


-- 숫자가 맞으면
COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;

-- =====================================================================
-- 되돌리기 (COMMIT 후)
--   BEGIN;
--   UPDATE person p SET "Name" = b."Name", _modified = b._modified,
--                       _modifier_id = b._modifier_id
--     FROM person_bak_20261125 b WHERE p.id = b.id;
--   UPDATE tb_as020 t SET fixpernm = b.fixpernm
--     FROM tb_as020_bak_20261125 b WHERE t.rptid = b.rptid;
--   COMMIT;
-- =====================================================================
