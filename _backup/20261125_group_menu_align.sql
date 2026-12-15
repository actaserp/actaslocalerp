-- =====================================================================
-- 메뉴권한 정리 (1회성)
--   작성 2026-11-25 / 대상 DB: haccp_mes (PostgreSQL) / 사업장 ZZ
--
--  1) 관리자 그룹(id=1) 메뉴권한을 사용자 그룹(id=2)과 동일하게 맞춘다
--       관리자 224건 -> 36건  (삭제 196 / 추가 8 / AuthCode 변경 2)
--  2) 사원별휴가확인(wm_clock_member) RW 를 관리자(1)·마스터(3) 에 추가
--       최종   관리자 37건 / 마스터 61건
--
--  주의 — 이 작업으로 관리자 그룹이 아래 3개 메뉴를 잃는다.
--       wm_user(사용자) / wm_user_group(사용자그룹) / wm_user_group_menu(메뉴권한)
--       ZZ 사업장에서 이 메뉴를 가진 그룹은 관리자가 유일하다.
--       · admin 계정은 영향 없다 — is_superuser 이고 소스에도
--         "admin".equals(username) 우회가 있어 권한행이 없어도 들어간다.
--       · dev 계정(관리자그룹, superuser 아님)은 권한화면에 못 들어간다.
--       3개를 남기려면 1-1 의 "보존" 줄 주석을 풀면 된다.
-- =====================================================================

BEGIN;

DROP TABLE IF EXISTS user_group_menu_bak_20261125;
CREATE TABLE user_group_menu_bak_20261125 AS SELECT * FROM user_group_menu;


-- 1-1) 사용자 그룹에 없는 관리자 권한 삭제
DELETE FROM user_group_menu a
 WHERE a."UserGroup_id" = 1
   AND a."MenuCode" <> 'wm_clock_member'          -- 2) 에서 넣을 것이라 건드리지 않는다
   AND NOT EXISTS (
         SELECT 1 FROM user_group_menu u
          WHERE u."UserGroup_id" = 2
            AND u."MenuCode" = a."MenuCode"
   )
   -- 보존: 권한관리 3개를 관리자에 남기려면 아래 줄의 주석을 풀 것
   -- AND a."MenuCode" NOT IN ('wm_user', 'wm_user_group', 'wm_user_group_menu')
;


-- 1-2) 양쪽에 다 있는 메뉴의 AuthCode 를 사용자 그룹 값으로 맞춘다
--      (wm_shipment_list  RW -> R  /  wm_suju_list_a  RW -> RWA)
UPDATE user_group_menu a
   SET "AuthCode"    = u."AuthCode",
       _modifier_id  = 3,
       _modified     = now()
  FROM user_group_menu u
 WHERE u."UserGroup_id" = 2
   AND a."UserGroup_id" = 1
   AND a."MenuCode"     = u."MenuCode"
   AND a."AuthCode" IS DISTINCT FROM u."AuthCode";


-- 1-3) 사용자 그룹에만 있는 메뉴를 관리자에 추가
INSERT INTO user_group_menu ("UserGroup_id", "MenuCode", "AuthCode",
                             _creater_id, _created, spjangcd)
SELECT 1, u."MenuCode", u."AuthCode", 3, now(), 'ZZ'
  FROM user_group_menu u
 WHERE u."UserGroup_id" = 2
   AND NOT EXISTS (
         SELECT 1 FROM user_group_menu x
          WHERE x."UserGroup_id" = 1
            AND x."MenuCode" = u."MenuCode"
   );


-- 2) 사원별휴가확인 RW — 관리자(1)·마스터(3)
INSERT INTO user_group_menu ("UserGroup_id", "MenuCode", "AuthCode",
                             _creater_id, _created, spjangcd)
SELECT g.gid, 'wm_clock_member', 'RW', 3, now(), 'ZZ'
  FROM (VALUES (1), (3)) AS g(gid)
 WHERE NOT EXISTS (
         SELECT 1 FROM user_group_menu x
          WHERE x."UserGroup_id" = g.gid
            AND x."MenuCode" = 'wm_clock_member'
   );


-- 확인 1 — 그룹별 건수. 관리자 37 / 사용자 36 / 마스터 61 이어야 한다
SELECT m."UserGroup_id", g."Name", COUNT(*) AS cnt
  FROM user_group_menu m JOIN user_group g ON g.id = m."UserGroup_id"
 WHERE g.spjangcd = 'ZZ'
 GROUP BY m."UserGroup_id", g."Name"
 ORDER BY m."UserGroup_id";

-- 확인 2 — 관리자와 사용자의 차이. wm_clock_member 1건만 남아야 한다
SELECT COALESCE(a."MenuCode", u."MenuCode") AS menucode,
       a."AuthCode" AS admin_auth,
       u."AuthCode" AS user_auth
  FROM (SELECT * FROM user_group_menu WHERE "UserGroup_id" = 1) a
  FULL JOIN (SELECT * FROM user_group_menu WHERE "UserGroup_id" = 2) u
         ON u."MenuCode" = a."MenuCode"
 WHERE a."MenuCode" IS NULL
    OR u."MenuCode" IS NULL
    OR a."AuthCode" IS DISTINCT FROM u."AuthCode"
 ORDER BY 1;

-- 확인 3 — 사원별휴가확인 권한
SELECT m."UserGroup_id", g."Name", m."AuthCode", m.spjangcd
  FROM user_group_menu m JOIN user_group g ON g.id = m."UserGroup_id"
 WHERE m."MenuCode" = 'wm_clock_member'
 ORDER BY m."UserGroup_id";


-- 숫자가 맞으면
COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;

-- =====================================================================
-- 되돌리기 (COMMIT 후)
--   BEGIN;
--   DELETE FROM user_group_menu;
--   INSERT INTO user_group_menu SELECT * FROM user_group_menu_bak_20261125;
--   SELECT setval(pg_get_serial_sequence('user_group_menu','id'),
--                 (SELECT MAX(id) FROM user_group_menu));
--   COMMIT;
-- =====================================================================
