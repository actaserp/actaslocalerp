-- =====================================================================
-- 출퇴근 시도기록 테이블 (1회성 DDL)
--   작성 2026-11-25 / 대상 DB: haccp_mes (PostgreSQL)
--
--   모바일 출퇴근 버튼을 누른 기록을 단계별로 남긴다.
--   버튼 한 번 = attempt_id 하나. 같은 ID 로 여러 줄이 쌓인다.
--     source='CLIENT' : 앱 화면이 보낸 단계 (클릭, 화면에서 막힘, 요청, 응답, 통신실패)
--     source='SERVER' : 서버 처리 결과 + tb_pb201 재조회로 확인한 저장 상태
--
--   이 테이블이 없어도 출퇴근은 정상 동작한다. 기록만 안 남고 서버 로그([Commute])에는 찍힌다.
--
--   elv 와 다른 점 — elv 는 본사PG 한 곳에 여러 사업체 기록이 모여 db_key 로 구분하고
--   tb_pb201 에 idx 가 있다. actasERP 는 단일 DB·하루 1행이라
--   db_key / tenant_db / saved_idx 를 두지 않고 spjangcd 와 personid 만 쓴다.
--
--   되돌리기: 20261125_commute_log_rollback.sql
-- =====================================================================

BEGIN;

CREATE TABLE IF NOT EXISTS commute_log (
    id               bigserial     PRIMARY KEY,
    _created         timestamptz   NOT NULL DEFAULT now(),   -- 서버가 기록한 시각
    source           varchar(10)   NOT NULL,                 -- CLIENT / SERVER
    attempt_id       varchar(40),                            -- 버튼 한 번 = 하나의 ID
    spjangcd         varchar(10),
    user_id          integer,                                -- auth_user.id
    username         varchar(150),                           -- 사번 (auth_user.username)
    user_name        varchar(30),                            -- 이름 (auth_user.first_name)
    action           varchar(20)   NOT NULL,                 -- IN 출근 / OUT 퇴근 / MID 중간보고
    stage            varchar(40),                            -- CLIENT: CLICK, BLOCK_GPS, REQUEST, RESPONSE_OK … / SERVER: DONE
    status           varchar(12),                            -- SERVER: SUCCESS / FAIL / ERROR / UNVERIFIED
    message          varchar(500),                           -- 화면에 보여준 메시지
    error_detail     varchar(2000),                          -- 예외 내용 또는 통신 오류
    office           varchar(30),                            -- inOfficeIn / outOfficeIn / inOfficeOut / outOfficeOut
    workym           varchar(6),                             -- 앱이 보낸 근무년월
    workday          varchar(2),                             -- 앱이 보낸 근무일
    server_ymd       varchar(8),                             -- 서버 기준 오늘 (앱 날짜와 다르면 date_mismatch)
    date_mismatch    boolean,
    latitude         varchar(30),
    longitude        varchar(30),
    gps_info         varchar(300),                           -- 앱이 보낸 주소
    personid         integer,                                -- tb_pb201.personid
    saved_starttime  varchar(10),                            -- 저장 직후 다시 읽은 출근시간
    saved_endtime    varchar(10),                            -- 저장 직후 다시 읽은 퇴근시간
    verify           varchar(12),                            -- OK / MISSING / SKIPPED / CHECK_FAIL
    client_time      varchar(40),                            -- 폰 시각 (ISO, 시간대 포함)
    client_detail    varchar(4000),                          -- 그 순간 앱 상태 (좌표 유무·정확도·마지막 GPS 오류·온라인 여부)
    ip               varchar(60),
    user_agent       varchar(500),
    elapsed_ms       integer                                 -- SERVER: 처리 시간
);

COMMENT ON TABLE commute_log IS '모바일 출퇴근 버튼 시도기록 — 앱 단계별(CLIENT) + 서버 처리·저장검증(SERVER)';

CREATE INDEX IF NOT EXISTS ix_commute_log_created      ON commute_log (_created);
CREATE INDEX IF NOT EXISTS ix_commute_log_user_created ON commute_log (user_id, _created);
CREATE INDEX IF NOT EXISTS ix_commute_log_attempt      ON commute_log (attempt_id);


-- 확인 — created 에 commute_log 가 나와야 한다
SELECT to_regclass('public.commute_log') AS created;

-- 확인 — 컬럼 30개
SELECT count(*) AS cols
  FROM information_schema.columns
 WHERE table_schema = 'public' AND table_name = 'commute_log';


COMMIT;
-- 틀리면 COMMIT 대신
-- ROLLBACK;
