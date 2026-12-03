-- =====================================================================
-- 인증 DB 생성 + 스포츠 업체 입력 (PostgreSQL, MES DB 에서 실행)
--   DBeaver : 파일 열기 → Ctrl+A → Alt+X (전체 실행) → 자동커밋 꺼져 있으면 Commit
--   실행 전 수정 : 'ENC_KEY_CHANGE_ME' → 암호키 (서버 AUTH_ENC_KEY 와 동일)
--                 '비밀번호입력'      → 스포츠 DB 실제 비밀번호
-- =====================================================================

-- =====================================================================
-- 내부 인증 DB (PostgreSQL)
--   한 행 = 한 업체의 접속 정보
--   컬럼 : 구분 / 업체코드 / 업체명 / IP / 포트 / DB명 / 접속 ID / 패스워드
--   패스워드는 pgcrypto로 암호화 저장 (API가 복호화 후 리턴)
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE SCHEMA IF NOT EXISTS auth;

-- ---------------------------------------------------------------------
-- 1. 접속 정보 테이블
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS auth.conn_info (
    conn_id      SERIAL        PRIMARY KEY,
    sys_type     VARCHAR(30)   NOT NULL,                 -- 구분 (ERP, SPORTS, ELEVATOR ...)
    comp_cd      VARCHAR(50)   NOT NULL,                 -- 업체코드 (예: S_KUA_A)
    comp_nm      VARCHAR(100),                           -- 업체명 (예: 수중협회)
    host_ip      VARCHAR(100)  NOT NULL,                 -- IP (또는 호스트명)
    port         INTEGER       NOT NULL
                 CHECK (port BETWEEN 1 AND 65535),       -- 포트
    db_name      VARCHAR(100),                           -- DB명 (예: S_KUA_A)
    login_id     VARCHAR(100)  NOT NULL,                 -- 접속 ID
    login_pw     BYTEA         NOT NULL,                 -- 패스워드 (암호화)
    use_yn       CHAR(1)       NOT NULL DEFAULT 'Y'
                 CHECK (use_yn IN ('Y','N')),            -- 사용 여부
    remark       VARCHAR(200),                           -- 비고
    created_at   TIMESTAMP     NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP     NOT NULL DEFAULT now(),
    CONSTRAINT uq_conn_info UNIQUE (sys_type, comp_cd)   -- 구분+업체 당 1건
);

COMMENT ON TABLE  auth.conn_info           IS '내부 인증 DB - 업체별 접속 정보';
COMMENT ON COLUMN auth.conn_info.sys_type  IS '구분 (ERP, SPORTS, ELEVATOR 등)';
COMMENT ON COLUMN auth.conn_info.comp_cd   IS '업체코드';
COMMENT ON COLUMN auth.conn_info.comp_nm   IS '업체명';
COMMENT ON COLUMN auth.conn_info.host_ip   IS 'IP';
COMMENT ON COLUMN auth.conn_info.port      IS '포트';
COMMENT ON COLUMN auth.conn_info.db_name   IS 'DB명';
COMMENT ON COLUMN auth.conn_info.login_id  IS '접속 ID';
COMMENT ON COLUMN auth.conn_info.login_pw  IS '패스워드 (pgp_sym_encrypt 암호화)';
COMMENT ON COLUMN auth.conn_info.use_yn    IS '사용 여부 (Y/N)';

-- 구분/업체코드는 항상 대문자로 저장
CREATE OR REPLACE FUNCTION auth.trg_conn_info_bu() RETURNS trigger AS $$
BEGIN
    NEW.sys_type   := upper(trim(NEW.sys_type));
    NEW.comp_cd    := upper(trim(NEW.comp_cd));
    NEW.updated_at := now();
    RETURN NEW;
END $$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_conn_info_bu ON auth.conn_info;
CREATE TRIGGER trg_conn_info_bu
    BEFORE INSERT OR UPDATE ON auth.conn_info
    FOR EACH ROW EXECUTE FUNCTION auth.trg_conn_info_bu();

-- ---------------------------------------------------------------------
-- 2. 등록/수정 함수 (평문 패스워드 + 암호키를 받아 암호화 저장)
--    같은 (구분, 업체코드)가 있으면 내용 갱신
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_save_conn(
    p_sys_type VARCHAR, p_comp_cd VARCHAR, p_comp_nm VARCHAR,
    p_host_ip  VARCHAR, p_port INTEGER,    p_db_name VARCHAR,
    p_login_id VARCHAR, p_login_pw TEXT,   p_key TEXT,
    p_remark   VARCHAR DEFAULT NULL
) RETURNS INTEGER AS $$
DECLARE v_id INTEGER;
BEGIN
    INSERT INTO auth.conn_info (sys_type, comp_cd, comp_nm, host_ip, port, db_name,
                                login_id, login_pw, remark)
    VALUES (p_sys_type, p_comp_cd, p_comp_nm, p_host_ip, p_port, p_db_name,
            p_login_id, pgp_sym_encrypt(p_login_pw, p_key), p_remark)
    ON CONFLICT (sys_type, comp_cd) DO UPDATE
        SET comp_nm  = EXCLUDED.comp_nm,
            host_ip  = EXCLUDED.host_ip,
            port     = EXCLUDED.port,
            db_name  = EXCLUDED.db_name,
            login_id = EXCLUDED.login_id,
            login_pw = EXCLUDED.login_pw,
            remark   = COALESCE(EXCLUDED.remark, auth.conn_info.remark),
            use_yn   = 'Y'
    RETURNING conn_id INTO v_id;
    RETURN v_id;
END $$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------
-- 3. 조회 함수 (API에서 호출 - 구분 + 업체코드로 1건, 패스워드 복호화)
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION auth.fn_get_conn(p_sys_type VARCHAR, p_comp_cd VARCHAR, p_key TEXT)
RETURNS TABLE (sys_type VARCHAR, comp_cd VARCHAR, comp_nm VARCHAR,
               host_ip VARCHAR, port INTEGER, db_name VARCHAR,
               login_id VARCHAR, login_pw TEXT) AS $$
    SELECT c.sys_type, c.comp_cd, c.comp_nm, c.host_ip, c.port, c.db_name,
           c.login_id, pgp_sym_decrypt(c.login_pw, p_key)
      FROM auth.conn_info c
     WHERE c.sys_type = upper(trim(p_sys_type))
       AND c.comp_cd  = upper(trim(p_comp_cd))
       AND c.use_yn   = 'Y';
$$ LANGUAGE sql STABLE;


-- ---------------------------------------------------------------------
-- 스포츠 업체 (업체코드 = DBeaver 연결명 = DB명)
--   서버 121.78.116.209:33000, 계정 sports 로 가정 → 다른 업체는 해당 줄 수정
--   ※ '비밀번호입력' 을 실제 비밀번호로 바꿔서 실행
--     업체마다 비밀번호가 다르면 해당 줄을 따로 실행
-- ---------------------------------------------------------------------
SELECT v.comp_cd,
       auth.fn_save_conn('SPORTS', v.comp_cd, v.comp_nm,
                         '121.78.116.209', 33000, v.comp_cd,
                         'sports', '비밀번호입력', 'ENC_KEY_CHANGE_ME') AS conn_id
  FROM (VALUES
        ('S_KALF',  '산악연맹'),
        ('S_KBOF',  '보디빌딩'),
        ('S_KCF',   '사이클연맹'),
        ('S_KHF',   '핸드볼'),
        ('S_KJA',   '유도회'),
        ('S_KJA02', '유도회02'),      -- 업체명 확인 필요
        ('S_KLBF',  '봅슬레이'),
        ('S_KRU',   '럭비협회'),
        ('S_KUA_A', '수중협회'),
        ('S_KVA',   '배구협회'),
        ('S_KYA',   '요트협회')
       ) AS v(comp_cd, comp_nm);

-- ---------------------------------------------------------------------
-- ERP / 엘리베이터 (구분, IP, 포트, 계정 확인 후 실행)
-- ---------------------------------------------------------------------
-- SELECT auth.fn_save_conn('ERP',      'ONIT_ERP', '온잇 ERP', 'IP', 1433, 'onit_erp', 'ID', '비번', 'ENC_KEY_CHANGE_ME');
-- SELECT auth.fn_save_conn('ELEVATOR', 'SAMJUNG',  '삼정',     'IP', 1433, 'SAMJUNG',  'ID', '비번', 'ENC_KEY_CHANGE_ME');

-- 확인 (패스워드 복호화)
SELECT * FROM auth.fn_get_conn('SPORTS', 'S_KUA_A', 'ENC_KEY_CHANGE_ME');

-- 업체 목록
SELECT conn_id, sys_type, comp_cd, comp_nm, host_ip, port, db_name, login_id, use_yn
  FROM auth.conn_info ORDER BY sys_type, comp_cd;

-- 사용 중지 (삭제 대신)
-- UPDATE auth.conn_info SET use_yn = 'N' WHERE sys_type = 'SPORTS' AND comp_cd = 'S_KHF';
