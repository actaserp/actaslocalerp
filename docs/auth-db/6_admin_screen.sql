-- =====================================================================
-- [인증DB 관리 화면] 해제 이력 테이블 / 사유 필수 해제 함수 / 메뉴 등록
--   1_auth_db_create.sql, 2_otp_add.sql 실행 후 실행 (PostgreSQL, MES DB)
--   DBeaver : Ctrl+A → Alt+X → 자동커밋 꺼져 있으면 Commit
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 잠금 해제 이력
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS auth.otp_unlock_log (
    log_id        SERIAL        PRIMARY KEY,
    sys_type      VARCHAR(30)   NOT NULL,
    comp_cd       VARCHAR(50)   NOT NULL,
    client_ip     VARCHAR(64)   NOT NULL,
    fail_cnt      INTEGER,                    -- 해제 전 실패 횟수
    locked_until  TIMESTAMP,                  -- 해제 전 잠금 시각
    reason        VARCHAR(500)  NOT NULL,     -- 해제 사유
    requester     VARCHAR(100),               -- 요청자
    unlocked_by   VARCHAR(100)  NOT NULL,     -- 처리자 (MES 로그인 사용자)
    unlocked_at   TIMESTAMP     NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_otp_unlock_log_at ON auth.otp_unlock_log (unlocked_at DESC);
COMMENT ON TABLE auth.otp_unlock_log IS 'OTP 잠금 해제 이력';

-- ---------------------------------------------------------------------
-- 2. 사유 필수 잠금 해제 (이력 남기고 해제)  p_ip 가 NULL 이면 업체 전체
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_otp_unlock_log(
    p_sys_type VARCHAR, p_comp_cd VARCHAR, p_ip VARCHAR,
    p_reason VARCHAR, p_requester VARCHAR, p_unlocked_by VARCHAR
) RETURNS INTEGER AS $$
DECLARE v_cnt INTEGER;
BEGIN
    IF coalesce(trim(p_reason), '') = '' THEN
        RAISE EXCEPTION '해제 사유를 입력하세요.';
    END IF;
    IF coalesce(trim(p_unlocked_by), '') = '' THEN
        RAISE EXCEPTION '처리자 정보가 없습니다.';
    END IF;

    WITH d AS (
        DELETE FROM auth.otp_fail f
         WHERE f.sys_type = upper(trim(p_sys_type))
           AND f.comp_cd  = upper(trim(p_comp_cd))
           AND (coalesce(p_ip, '') = '' OR f.client_ip = p_ip)
        RETURNING f.sys_type, f.comp_cd, f.client_ip, f.fail_cnt, f.locked_until)
    INSERT INTO auth.otp_unlock_log (sys_type, comp_cd, client_ip, fail_cnt, locked_until,
                                     reason, requester, unlocked_by)
    SELECT d.sys_type, d.comp_cd, d.client_ip, d.fail_cnt, d.locked_until,
           trim(p_reason), nullif(trim(p_requester), ''), trim(p_unlocked_by)
      FROM d;
    GET DIAGNOSTICS v_cnt = ROW_COUNT;
    RETURN v_cnt;
END $$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------
-- 3. MES 메뉴 등록 ('시스템로그' 메뉴와 같은 폴더(17), 바로 다음 순서)
--    ※ admin 계정 / 슈퍼유저만 화면 기능 사용 가능
-- ---------------------------------------------------------------------
INSERT INTO public.menu_item
       (_status, _created, _modified, _creater_id, _modifier_id,
        "MenuCode", "MenuName", "IconCSS", "Url", _order, "MenuFolder_id", spjangcd, vercode)
SELECT NULL, now(), now(), 3, 3,
       'wm_auth_db', '인증DB 관리', NULL, '/gui/wm_auth_db/default', 61, 17, 'ZZ', NULL
 WHERE NOT EXISTS (SELECT 1 FROM public.menu_item WHERE "MenuCode" = 'wm_auth_db');

-- 확인
SELECT "MenuCode", "MenuName", "Url", _order, "MenuFolder_id", spjangcd
  FROM public.menu_item
 WHERE "MenuCode" IN ('wm_system_log', 'wm_auth_db');
