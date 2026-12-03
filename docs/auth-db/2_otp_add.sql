-- =====================================================================
-- [OTP 추가] 인증 DB 에 OTP(Google Authenticator 등) + 5회 실패 잠금 추가
--   1_auth_db_create.sql 실행 후 이 파일 실행 (PostgreSQL, MES DB)
--   DBeaver : Ctrl+A → Alt+X → 자동커밋 꺼져 있으면 Commit
--   ※ 'ENC_KEY_CHANGE_ME' → 암호키 (서버 AUTH_ENC_KEY 와 동일)
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 업체별 OTP 비밀키 컬럼 (암호화 저장)
-- ---------------------------------------------------------------------
ALTER TABLE auth.conn_info ADD COLUMN IF NOT EXISTS otp_secret BYTEA;
COMMENT ON COLUMN auth.conn_info.otp_secret IS 'OTP 비밀키 (Base32, pgp_sym_encrypt 암호화)';

-- ---------------------------------------------------------------------
-- 2. OTP 실패 / 잠금 테이블 (업체 + PC(IP) 단위)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS auth.otp_fail (
    sys_type      VARCHAR(30)  NOT NULL,
    comp_cd       VARCHAR(50)  NOT NULL,
    client_ip     VARCHAR(64)  NOT NULL,
    fail_cnt      INTEGER      NOT NULL DEFAULT 0,
    locked_until  TIMESTAMP,                          -- 이 시각까지 잠금 (NULL = 잠금 아님)
    last_fail_at  TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT pk_otp_fail PRIMARY KEY (sys_type, comp_cd, client_ip)
);
COMMENT ON TABLE auth.otp_fail IS 'OTP 실패 횟수 / 잠금 (업체 + PC IP 단위)';

-- ---------------------------------------------------------------------
-- 3. Base32 인코딩 (OTP 앱 등록용 비밀키 형식)
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_base32(p_data BYTEA) RETURNS TEXT AS $$
DECLARE
    v_abc  TEXT    := 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
    v_out  TEXT    := '';
    v_buf  INTEGER := 0;
    v_bits INTEGER := 0;
    i      INTEGER;
BEGIN
    FOR i IN 0 .. length(p_data) - 1 LOOP
        v_buf  := (v_buf << 8) | get_byte(p_data, i);
        v_bits := v_bits + 8;
        WHILE v_bits >= 5 LOOP
            v_out  := v_out || substr(v_abc, ((v_buf >> (v_bits - 5)) & 31) + 1, 1);
            v_bits := v_bits - 5;
        END LOOP;
        v_buf := v_buf & ((1 << v_bits) - 1);
    END LOOP;
    IF v_bits > 0 THEN
        v_out := v_out || substr(v_abc, ((v_buf << (5 - v_bits)) & 31) + 1, 1);
    END IF;
    RETURN v_out;
END $$ LANGUAGE plpgsql IMMUTABLE;

-- ---------------------------------------------------------------------
-- 4. OTP 비밀키 발급 (업체별) → 리턴된 secret / otpauth URI 로 OTP 앱 등록
--    다시 실행하면 새 키로 바뀜 (기존 앱 등록은 무효 → 앱에 다시 등록)
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_set_otp(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_key TEXT)
RETURNS TABLE (comp_cd VARCHAR, otp_secret TEXT, otpauth_uri TEXT) AS $$
DECLARE
    v_secret TEXT := auth.fn_base32(gen_random_bytes(20));
    v_cnt    INTEGER;
BEGIN
    UPDATE auth.conn_info c
       SET otp_secret = pgp_sym_encrypt(v_secret, p_key)
     WHERE c.sys_type = upper(trim(p_sys_type))
       AND c.comp_cd  = upper(trim(p_comp_cd));
    GET DIAGNOSTICS v_cnt = ROW_COUNT;
    IF v_cnt = 0 THEN
        RAISE EXCEPTION '등록된 업체가 없습니다: % / %', p_sys_type, p_comp_cd;
    END IF;

    comp_cd     := upper(trim(p_comp_cd));
    otp_secret  := v_secret;
    otpauth_uri := 'otpauth://totp/ACTAS:' || upper(trim(p_sys_type)) || '-' || upper(trim(p_comp_cd))
                || '?secret=' || v_secret || '&issuer=ACTAS&digits=6&period=30';
    RETURN NEXT;
END $$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------
-- 5. 조회 함수 교체 (OTP 비밀키도 복호화해서 리턴 - API 서버 안에서만 사용)
-- ---------------------------------------------------------------------
DROP FUNCTION IF EXISTS auth.fn_get_conn(VARCHAR, VARCHAR, TEXT);
CREATE FUNCTION auth.fn_get_conn(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_key TEXT)
RETURNS TABLE (sys_type VARCHAR, comp_cd VARCHAR, comp_nm VARCHAR,
               host_ip VARCHAR, port INTEGER, db_name VARCHAR,
               login_id VARCHAR, login_pw TEXT, otp_secret TEXT) AS $$
    SELECT c.sys_type, c.comp_cd, c.comp_nm, c.host_ip, c.port, c.db_name,
           c.login_id, pgp_sym_decrypt(c.login_pw, p_key),
           CASE WHEN c.otp_secret IS NULL THEN NULL
                ELSE pgp_sym_decrypt(c.otp_secret, p_key) END
      FROM auth.conn_info c
     WHERE c.sys_type = upper(trim(p_sys_type))
       AND c.comp_cd  = upper(trim(p_comp_cd))
       AND c.use_yn   = 'Y';
$$ LANGUAGE sql STABLE;

-- ---------------------------------------------------------------------
-- 6. 잠금 상태 조회 (잠금 시간이 지났으면 locked = false → 자동 해제)
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_otp_status(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_ip VARCHAR)
RETURNS TABLE (fail_cnt INTEGER, locked_until TIMESTAMP, locked BOOLEAN) AS $$
    SELECT f.fail_cnt, f.locked_until, COALESCE(f.locked_until > now(), false)
      FROM auth.otp_fail f
     WHERE f.sys_type  = upper(trim(p_sys_type))
       AND f.comp_cd   = upper(trim(p_comp_cd))
       AND f.client_ip = p_ip;
$$ LANGUAGE sql STABLE;

-- ---------------------------------------------------------------------
-- 7. 실패 기록 (p_max 회 이상이면 p_lock_min 분 잠금)
--    잠금 시간이 지난 뒤 다시 틀리면 1회부터 새로 셈
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_otp_fail(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_ip VARCHAR,
                                            p_max INTEGER DEFAULT 5, p_lock_min INTEGER DEFAULT 30)
RETURNS TABLE (fail_cnt INTEGER, locked_until TIMESTAMP) AS $$
DECLARE
    v_sys  VARCHAR := upper(trim(p_sys_type));
    v_comp VARCHAR := upper(trim(p_comp_cd));
    v_cnt  INTEGER;
    v_lock TIMESTAMP;
BEGIN
    INSERT INTO auth.otp_fail AS f (sys_type, comp_cd, client_ip, fail_cnt, last_fail_at)
    VALUES (v_sys, v_comp, p_ip, 1, now())
    ON CONFLICT (sys_type, comp_cd, client_ip) DO UPDATE
       SET fail_cnt     = CASE WHEN f.locked_until IS NOT NULL AND f.locked_until <= now()
                               THEN 1 ELSE f.fail_cnt + 1 END,
           locked_until = CASE WHEN f.locked_until IS NOT NULL AND f.locked_until <= now()
                               THEN NULL ELSE f.locked_until END,
           last_fail_at = now()
    RETURNING f.fail_cnt, f.locked_until INTO v_cnt, v_lock;

    IF v_cnt >= p_max AND v_lock IS NULL THEN
        v_lock := now() + make_interval(mins => p_lock_min);
        UPDATE auth.otp_fail f SET locked_until = v_lock
         WHERE f.sys_type = v_sys AND f.comp_cd = v_comp AND f.client_ip = p_ip;
    END IF;

    fail_cnt := v_cnt; locked_until := v_lock;
    RETURN NEXT;
END $$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------
-- 8. 성공 시 실패 기록 삭제
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_otp_success(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_ip VARCHAR)
RETURNS INTEGER AS $$
    WITH d AS (
        DELETE FROM auth.otp_fail f
         WHERE f.sys_type = upper(trim(p_sys_type))
           AND f.comp_cd  = upper(trim(p_comp_cd))
           AND f.client_ip = p_ip
        RETURNING 1)
    SELECT count(*)::int FROM d;
$$ LANGUAGE sql;

-- ---------------------------------------------------------------------
-- 9. [관리자] 잠금 해제  (p_ip 생략하면 그 업체의 모든 PC 해제)
--      SELECT auth.fn_otp_unlock('SPORTS', 'S_KLBF');                 -- 업체 전체
--      SELECT auth.fn_otp_unlock('SPORTS', 'S_KLBF', '211.234.1.10'); -- 특정 PC
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_otp_unlock(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_ip VARCHAR DEFAULT NULL)
RETURNS INTEGER AS $$
    WITH d AS (
        DELETE FROM auth.otp_fail f
         WHERE f.sys_type = upper(trim(p_sys_type))
           AND f.comp_cd  = upper(trim(p_comp_cd))
           AND (p_ip IS NULL OR f.client_ip = p_ip)
        RETURNING 1)
    SELECT count(*)::int FROM d;
$$ LANGUAGE sql;

-- ---------------------------------------------------------------------
-- 10. [관리자] 현재 실패/잠금 현황
-- ---------------------------------------------------------------------
CREATE OR REPLACE VIEW auth.v_otp_lock AS
SELECT f.sys_type, f.comp_cd, c.comp_nm, f.client_ip, f.fail_cnt, f.locked_until,
       CASE WHEN f.locked_until > now() THEN '잠금' ELSE '정상' END AS state,
       f.last_fail_at
  FROM auth.otp_fail f
  LEFT JOIN auth.conn_info c ON c.sys_type = f.sys_type AND c.comp_cd = f.comp_cd
 ORDER BY f.last_fail_at DESC;

-- =====================================================================
-- 11. 업체별 OTP 키 발급  ※ 지금은 고정 OTP(0000) 사용 중이라 실행 안 함
--     나중에 OTP 앱 방식으로 바꿀 때 주석 풀고 실행
--     (한 업체를 다시 실행하면 키가 바뀌므로 필요한 업체만 실행)
-- =====================================================================
-- SELECT k.*
--   FROM (VALUES ('S_KALF'),('S_KBOF'),('S_KCF'),('S_KHF'),('S_KJA'),('S_KJA02'),
--                ('S_KLBF'),('S_KRU'),('S_KUA_A'),('S_KVA'),('S_KYA')) AS v(comp_cd),
--        LATERAL auth.fn_set_otp('SPORTS', v.comp_cd, 'ENC_KEY_CHANGE_ME') AS k;
