-- 유지보수 요청 첨부 다중화 + 자사담당자(정/부) 연동
-- [01] 적용 (PostgreSQL) — 한 트랜잭션
BEGIN;

-- 1) 요청 첨부 자식테이블 (여러 개 + 순서 + 원본 파일명)
CREATE TABLE IF NOT EXISTS tb_as012 (
    fileid      serial PRIMARY KEY,
    asid        integer     NOT NULL,            -- tb_as010.asid
    seq         integer     NOT NULL DEFAULT 1,  -- 표시/미리보기 순서
    stored_name varchar(255) NOT NULL,           -- 실제 저장 파일명(UUID.ext)
    orig_name   varchar(255),                    -- 업로드 원본 파일명
    inputdate   timestamptz DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_as012_asid ON tb_as012(asid, seq);

-- 2) 기존 단일 첨부(tb_as010.as_file) → tb_as012 로 이관 (seq=1)
INSERT INTO tb_as012 (asid, seq, stored_name, orig_name)
SELECT asid, 1, as_file, NULL
FROM tb_as010
WHERE as_file IS NOT NULL AND as_file <> ''
  AND NOT EXISTS (SELECT 1 FROM tb_as012 t WHERE t.asid = tb_as010.asid);

-- 3) 거래처 자사담당자(부)
ALTER TABLE company ADD COLUMN IF NOT EXISTS "OurManagerSub" varchar(50);

-- 4) 요청건에 본사담당(부) 저장 (기존 asperid/aspernm = 정)
ALTER TABLE tb_as010 ADD COLUMN IF NOT EXISTS asperid2 varchar(30);
ALTER TABLE tb_as010 ADD COLUMN IF NOT EXISTS aspernm2 varchar(30);

COMMIT;

-- 적용 확인
SELECT to_regclass('public.tb_as012') AS tb_as012;
SELECT count(*) AS 이관된_첨부 FROM tb_as012;
SELECT column_name FROM information_schema.columns
WHERE (table_name='company'  AND column_name='OurManagerSub')
   OR (table_name='tb_as010' AND column_name IN ('asperid2','aspernm2'))
ORDER BY column_name;
