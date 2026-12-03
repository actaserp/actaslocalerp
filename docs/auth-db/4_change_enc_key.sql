-- =====================================================================
-- 암호키(AUTH_ENC_KEY) 변경 시 - DB 데이터를 새 키로 다시 암호화
--   1. 이 쿼리 실행 ('예전키' / '새키' 수정)
--   2. 서버 AUTH_ENC_KEY 를 새 키로 변경 후 재시작 (운영 : .env 수정 → docker compose up -d)
--   ※ 1 과 2 사이에는 API 가 실패하므로 이어서 진행
-- =====================================================================
UPDATE auth.conn_info
   SET login_pw   = pgp_sym_encrypt(pgp_sym_decrypt(login_pw, '예전키'), '새키'),
       otp_secret = CASE WHEN otp_secret IS NULL THEN NULL
                         ELSE pgp_sym_encrypt(pgp_sym_decrypt(otp_secret, '예전키'), '새키') END;

-- 확인 (새 키로 풀리는지)
SELECT comp_cd, login_id, login_pw FROM auth.fn_get_conn('SPORTS', 'S_KUA_A', '새키');
