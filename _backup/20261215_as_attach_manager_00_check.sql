-- 유지보수 요청 첨부 다중화 + 자사담당자(정/부) 연동
-- [00] 적용 전 현황 점검 (읽기 전용)

-- 1) 추가 대상이 이미 있는지
SELECT to_regclass('public.tb_as012') AS tb_as012_존재;

SELECT column_name
FROM information_schema.columns
WHERE table_name='company' AND column_name IN ('OurManager','OurManagerSub')
ORDER BY column_name;

SELECT column_name
FROM information_schema.columns
WHERE table_name='tb_as010' AND column_name IN ('as_file','asperid','aspernm','asperid2','aspernm2')
ORDER BY column_name;

-- 2) 마이그레이션 대상(기존 단일 첨부) 건수
SELECT count(*) AS 기존_단일첨부_건수
FROM tb_as010
WHERE as_file IS NOT NULL AND as_file <> '';

-- 3) 자사담당자(정) 채워진 거래처 수
SELECT count(*) AS our_manager_채워진_거래처
FROM company
WHERE "OurManager" IS NOT NULL AND "OurManager" <> '';
