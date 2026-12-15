-- =====================================================================
-- 연차 이월기준 PB 일치화 (1회성 데이터 정정)
--   작성 2026-11-09 / 대상 DB: haccp_mes (PostgreSQL)
--
-- 목적
--   PB 는 이월 시 전년도 사용분을 차감하지 않고 '부여총액(restnum)' 을 그대로
--   넘긴다. actasERP 는 근로기준법대로 '전년도 실잔여(발생+이월+조정-사용)' 를
--   넘긴다. 그래서 전환 시 기존 재직자의 잔여가 줄어든다.
--   코드는 건드리지 않고, 재직자 8명의 2025 사용분을 2025 조정일로 되돌려
--   이월 기준을 PB 와 같게 만든다.
--
-- 대상        person.rtflag = '0' (재직) AND spjangcd = 'ZZ'
--             → 송재관 장기영 박금성 박광열 정용후 정우철 김유리 이재욱
--             퇴직 3명(김현아 김범성 테스트계정)·비사원 행(보고 창우전자 테스트2) 제외
--
-- 조정액      = 그 사원의 2025년 확정 연차사용일수 (하드코딩 아님, 계산값)
--
-- 주의
--   · 실행 후 2025년은 절대 재생성하지 마십시오. 재생성하면 발생일수가
--     근로기준법 값으로 바뀌어(송재관·장기영 24→23, 박광열 16→15,
--     김유리·이재욱 8→11) 이 정정이 무의미해집니다.
--   · 2024년은 생성하지 않습니다.
--   · 2026년은 이 스크립트 후 재생성해도 같은 값이 나옵니다(검증 4번 참조).
--   · 2027년부터는 코드가 근로기준법대로 계산합니다.
-- =====================================================================

BEGIN;

-- ---------------------------------------------------------------------
-- 0) 백업 — 되돌릴 때 쓴다
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS tb_pb209_bak_20261109;
CREATE TABLE tb_pb209_bak_20261109 AS SELECT * FROM tb_pb209;

-- ---------------------------------------------------------------------
-- 1) 대상자와 조정액 (실행 전 눈으로 확인하는 용도)
-- ---------------------------------------------------------------------
WITH used AS (
    SELECT v.personid, v.spjangcd, SUM(COALESCE(v.daynum, 0)) AS d
      FROM tb_pb204 v
      JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                     AND w.workcd   = v.workcd
                     AND w.yearflag = '1'
     WHERE COALESCE(v.fixflag, '') = '1'
       AND v.reqdate BETWEEN '20250101' AND '20251231'
     GROUP BY v.personid, v.spjangcd
)
SELECT p."Name"                                AS 사원,
       p.rtdate                                AS 입사일,
       COALESCE(g.holinum, 0)                  AS "2025발생",
       COALESCE(u.d, 0)                        AS "2025사용",
       COALESCE(g.monthnum, 0)                 AS "조정_현재",
       COALESCE(u.d, 0)                        AS "조정_변경후",
       COALESCE(g.holinum,0) - COALESCE(u.d,0) AS "현재_이월기준",
       COALESCE(g.holinum, 0)                  AS "PB_이월기준"
  FROM tb_pb209 g
  JOIN person p ON p.id = g.personid
  LEFT JOIN used u ON u.personid = g.personid AND u.spjangcd = g.spjangcd
 WHERE g.spjangcd = 'ZZ'
   AND g.reqdate  = '20250000'
   AND COALESCE(g.hflag, '0') = '0'
   AND COALESCE(p.rtflag, '') = '0'
 ORDER BY p.rtdate;

-- ---------------------------------------------------------------------
-- 2) 2025년 조정일 = 2025년 확정 사용일수
--    (사용이 0인 사원은 건드리지 않는다)
-- ---------------------------------------------------------------------
WITH used AS (
    SELECT v.personid, v.spjangcd, SUM(COALESCE(v.daynum, 0)) AS d
      FROM tb_pb204 v
      JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                     AND w.workcd   = v.workcd
                     AND w.yearflag = '1'
     WHERE COALESCE(v.fixflag, '') = '1'
       AND v.reqdate BETWEEN '20250101' AND '20251231'
     GROUP BY v.personid, v.spjangcd
)
UPDATE tb_pb209 g
   SET monthnum = u.d,
       restnum  = COALESCE(g.ewolnum, 0) + COALESCE(g.holinum, 0) + u.d,
       remark   = LEFT(
                      COALESCE(NULLIF(TRIM(g.remark), '') || ' / ', '')
                      || '[2026-11-09 PB일치화] 조정 '
                      || TRIM(TO_CHAR(COALESCE(g.monthnum, 0), 'FM9990.0'))
                      || '→' || TRIM(TO_CHAR(u.d, 'FM9990.0'))
                      || ' (2025 사용분 이월, PB 기준)', 255)
  FROM used u, person p
 WHERE u.personid = g.personid
   AND u.spjangcd = g.spjangcd
   AND p.id       = g.personid
   AND g.spjangcd = 'ZZ'
   AND g.reqdate  = '20250000'
   AND COALESCE(g.hflag, '0') = '0'
   AND COALESCE(p.rtflag, '') = '0'
   AND u.d <> 0
   AND COALESCE(g.monthnum, 0) <> u.d;

-- ---------------------------------------------------------------------
-- 3) 2026년 이월 = 2025년 실잔여 (= 2025 부여총액 - 2025 사용)
--    restnum(부여총액) 도 같이 맞춘다. 조정일은 건드리지 않는다.
-- ---------------------------------------------------------------------
WITH prev AS (
    SELECT g.personid,
           g.spjangcd,
           COALESCE(g.ewolnum, 0) + COALESCE(g.holinum, 0) + COALESCE(g.monthnum, 0)
               - COALESCE(u.d, 0) AS rest
      FROM tb_pb209 g
      LEFT JOIN (
            SELECT v.personid, v.spjangcd, SUM(COALESCE(v.daynum, 0)) AS d
              FROM tb_pb204 v
              JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                             AND w.workcd   = v.workcd
                             AND w.yearflag = '1'
             WHERE COALESCE(v.fixflag, '') = '1'
               AND v.reqdate BETWEEN '20250101' AND '20251231'
             GROUP BY v.personid, v.spjangcd
      ) u ON u.personid = g.personid AND u.spjangcd = g.spjangcd
     WHERE g.spjangcd = 'ZZ'
       AND g.reqdate  = '20250000'
       AND COALESCE(g.hflag, '0') = '0'
)
UPDATE tb_pb209 g
   SET ewolnum = GREATEST(prev.rest, 0),
       restnum = GREATEST(prev.rest, 0) + COALESCE(g.holinum, 0) + COALESCE(g.monthnum, 0)
  FROM prev, person p
 WHERE prev.personid = g.personid
   AND prev.spjangcd = g.spjangcd
   AND p.id          = g.personid
   AND g.spjangcd = 'ZZ'
   AND g.reqdate  = '20260000'
   AND COALESCE(g.hflag, '0') = '0'
   AND COALESCE(p.rtflag, '') = '0'
   AND COALESCE(g.ewolnum, 0) <> GREATEST(prev.rest, 0);

-- ---------------------------------------------------------------------
-- 4) 검증 — 2026 화면 잔여가 PB 숫자와 같은지
--    COMMIT 하기 전에 이 결과를 보십시오. 틀리면 ROLLBACK.
-- ---------------------------------------------------------------------
WITH u26 AS (
    SELECT v.personid, v.spjangcd, SUM(COALESCE(v.daynum, 0)) AS d
      FROM tb_pb204 v
      JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                     AND w.workcd   = v.workcd
                     AND w.yearflag = '1'
     WHERE COALESCE(v.fixflag, '') = '1'
       AND v.reqdate BETWEEN '20260101' AND '20261231'
     GROUP BY v.personid, v.spjangcd
)
SELECT p."Name"                  AS 사원,
       COALESCE(g.ewolnum, 0)    AS 이월,
       COALESCE(g.holinum, 0)    AS 발생,
       COALESCE(g.monthnum, 0)   AS 조정,
       COALESCE(u.d, 0)          AS 사용,
       COALESCE(g.restnum, 0) - COALESCE(u.d, 0) AS 잔여
  FROM tb_pb209 g
  JOIN person p ON p.id = g.personid
  LEFT JOIN u26 u ON u.personid = g.personid AND u.spjangcd = g.spjangcd
 WHERE g.spjangcd = 'ZZ'
   AND g.reqdate  = '20260000'
   AND COALESCE(g.hflag, '0') = '0'
   AND COALESCE(p.rtflag, '') = '0'
 ORDER BY p.rtdate;

-- 숫자가 맞으면
COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;

-- =====================================================================
-- 되돌리기 (COMMIT 후)
--   BEGIN;
--   DELETE FROM tb_pb209;
--   INSERT INTO tb_pb209 SELECT * FROM tb_pb209_bak_20261109;
--   SELECT setval(pg_get_serial_sequence('tb_pb209','id'),
--                 (SELECT MAX(id) FROM tb_pb209));
--   COMMIT;
-- =====================================================================
