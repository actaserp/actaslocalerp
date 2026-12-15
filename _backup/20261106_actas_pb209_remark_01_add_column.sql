/* ============================================================================
   연차 조정일수 이력(remark) 컬럼 추가
   대상 : haccp_mes (PostgreSQL) / public.tb_pb209
   날짜 : 2026-11-06
   ----------------------------------------------------------------------------
   연차관리 화면의 「조정일」을 저장할 때, 누가 언제 무엇을 몇 일에서 몇 일로
   바꿨는지를 이 컬럼에 "[2026-11-06 홍길동] 조정 0→-2" 형태로 이어 붙인다.
   255자를 넘으면 오래된 이력부터 버린다.

   - 멱등이다. 이미 있으면 아무 것도 하지 않는다.
   - NULL 허용이라 기존 13건(2025 15건 / 2026 12건)은 손대지 않는다.
   - 애플리케이션은 이 컬럼이 없어도 동작한다(조정 저장 시 이력만 생략).
     즉 이 스크립트를 먼저 돌리는 것이 안전하고, 배포 순서에 묶이지 않는다.
   ============================================================================ */

ALTER TABLE public.tb_pb209
  ADD COLUMN IF NOT EXISTS remark varchar(255) NULL;

COMMENT ON COLUMN public.tb_pb209.remark IS '연차 조정일수(monthnum) 변경 이력';

-- 확인
SELECT column_name, data_type, character_maximum_length, is_nullable
  FROM information_schema.columns
 WHERE table_schema = 'public'
   AND table_name   = 'tb_pb209'
   AND column_name  = 'remark';
