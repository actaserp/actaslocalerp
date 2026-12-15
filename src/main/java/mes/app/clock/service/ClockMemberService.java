package mes.app.clock.service;

import mes.domain.services.SqlRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class ClockMemberService {

    @Autowired
    SqlRunner sqlRunner;

    public List<Map<String, Object>> getMemberList(String start_date,String end_date,String person_name,String spjangcd) {
        MapSqlParameterSource paramMap = new MapSqlParameterSource();

        paramMap.addValue("start_date", start_date);
        paramMap.addValue("end_date", end_date);
        paramMap.addValue("spjangcd", spjangcd);

        String personStr = (person_name!= null) ? person_name : "";
        paramMap.addValue("person_name", personStr);
        String sql = """
          SELECT
              t.id as id,
              t.spjangcd as spjangcd,
              t.reqdate as reqdate,
              t.personid as personid,
              t.frdate as frdate,
              t.todate as todate,
              t.sttime as sttime,
              t.edtime as edtime,
              t.daynum as daynum,
              t.workcd as workcd,
              t.remark as remark,
              t.fixflag as fixflag,
              tb210.yearflag as yearflag,
              tb210.worknm as worknm,
              p."Name" as first_name,
              s."Value" as jik_id,
              sc."Value" as appgubunnm
          from tb_pb204 t
            LEFT JOIN person p ON p.id = t.personid
            LEFT JOIN (
                 SELECT "Code", "Value"
                 FROM sys_code
                 WHERE "CodeType" = 'jik_type'
             ) s ON s."Code" = p.jik_id
             LEFT JOIN (
                 SELECT "Code", "Value"
                 FROM sys_code
                 WHERE "CodeType" = 'approval_status'
             ) sc ON sc."Code" = t.appgubun
             LEFT JOIN tb_pb210 tb210 ON tb210.workcd = t.workcd
          WHERE t.reqdate between :start_date and :end_date
          AND t.spjangcd = :spjangcd
          AND (:person_name = '' OR t.personid::text = :person_name)
          order by reqdate
        """;

        List<Map<String, Object>> items = this.sqlRunner.getRows(sql, paramMap);
        return items;
    }

    // ------------------------------------------------------- 웹 휴가등록 지원

    /**
     * 등록 대상 사원 목록 — 등록 팝업의 「사원」 콤보.
     *
     * 공통콤보({@code person})를 쓰지 않는다. 그쪽은 {@code where 1=1} 이라 사업장도
     * 재직여부도 안 가려서 퇴직자와 사원이 아닌 행(거래처명이 들어간 행, 테스트 행)까지
     * 올라온다. 검색조건에서는 과거 자료를 보려면 그게 맞지만, 등록 폼에서 고를 수 있으면
     * 퇴직자나 사원 아닌 행에 휴가가 붙는다.
     *
     * 그래서 <b>같은 사업장 + 입사일이 있는 + 퇴직하지 않은</b> 사원만 내린다.
     * 퇴직구분이 비어 있는 행은 남긴다 — 값을 안 채운 재직자를 빠뜨리지 않기 위해서다.
     */
    public List<Map<String, Object>> getRegisterTargets(String spjangcd) {

        MapSqlParameterSource p = new MapSqlParameterSource();
        p.addValue("spjangcd", spjangcd);

        String sql = """
                SELECT p.id        AS value,
                       p."Name"    AS text,
                       p."Code"    AS code,     /* 사번. 엑셀 일괄등록이 이 값으로 사원을 찾는다 */
                       p.rtdate    AS rtdate,
                       s."Value"   AS jik_id
                  FROM person p
                  LEFT JOIN (
                        SELECT "Code", "Value" FROM sys_code WHERE "CodeType" = 'jik_type'
                  ) s ON s."Code" = p.jik_id
                 WHERE p.spjangcd = :spjangcd
                   AND p.rtdate ~ '^[0-9]{8}$'
                   AND COALESCE(p.rtflag, '') <> '1'
                 ORDER BY p."Name"
                """;

        return this.sqlRunner.getRows(sql, p);
    }

    /**
     * 휴가구분 목록 — 등록·수정 팝업의 「휴가항목」 콤보.
     *
     * 모바일 휴가등록은 공통콤보({@code workcd})로 코드·이름만 받아오고, 연차차감 여부와
     * 고정일수는 {@code /api/attendance_submit/bindPeriod} 로 선택할 때마다 한 번 더
     * 물어본다. 웹은 어차피 팝업을 열 때 한 번 받아오면 되므로 네 컬럼을 같이 내려
     * 콤보 변경 시 왕복을 없앤다.
     *
     * tb_pb210 에는 휴가가 아닌 근태코드도 섞여 있다. 아래 다섯은 「휴가신청」으로
     * 들어올 수 있는 값이 아니라서 제외한다 — 01 정상 / 02 연장 / 03 특근 /
     * 07 지각 / 13 유연근무. 나머지(반차·병가·휴가·연차·훈련·출장·외근·결근)는 내려준다.
     * 화이트리스트가 아니라 블랙리스트로 둔 이유는, 뒤에 휴가구분이 추가되면
     * 코드를 고치지 않고도 콤보에 올라오게 하려는 것이다.
     */
    public static final List<String> NON_LEAVE_WORKCD = List.of("01", "02", "03", "07", "13");

    public List<Map<String, Object>> getLeaveTypes(String spjangcd) {

        MapSqlParameterSource p = new MapSqlParameterSource();
        p.addValue("spjangcd", spjangcd);
        p.addValue("exclude", NON_LEAVE_WORKCD);

        String sql = """
                SELECT w.workcd,
                       w.worknm,
                       COALESCE(w.yearflag, '0') AS yearflag,
                       COALESCE(w.usenum, 0)     AS usenum
                  FROM tb_pb210 w
                 WHERE w.spjangcd = :spjangcd
                   AND w.workcd NOT IN (:exclude)
                 ORDER BY w.workcd
                """;

        return this.sqlRunner.getRows(sql, p);
    }

    // ------------------------------------------------- 휴가 ↔ 일별근태 반영

    /** 그 사원의 휴가 1건을 날짜별로 돌린다. frdate/todate 는 yyyyMMdd. */
    private void eachDay(String frdate, String todate, java.util.function.BiConsumer<String, String> body) {
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd");
        java.time.LocalDate fr = java.time.LocalDate.parse(frdate, f);
        java.time.LocalDate to = java.time.LocalDate.parse(todate, f);
        for (java.time.LocalDate d = fr; !d.isAfter(to); d = d.plusDays(1)) {
            body.accept(d.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM")),
                        d.format(java.time.format.DateTimeFormatter.ofPattern("dd")));
        }
    }

    private MapSqlParameterSource dayKey(String spjangcd, Integer personid, String workym, String workday) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        p.addValue("spjangcd", spjangcd);
        p.addValue("personid", personid);
        p.addValue("workym", workym);
        p.addValue("workday", workday);
        return p;
    }

    /**
     * 휴가 확인(승인) → 일별근태(tb_pb201)에 휴가구분을 반영한다.
     *
     * <b>출근기록(starttime)이 있는 행은 건드리지 않는다.</b> 예전에는 그 날짜에 행이 있으면
     * 무조건 workcd 를 덮고 remark 에 '연차 자동반영' 을 썼다. 그래서 출근해서 일한 날의
     * 근태구분이 휴가로 뭉개졌다(실측 131건이 그 흔적이고 그중 상당수가 출근한 날이다).
     *
     * 그 날 행이 전부 출근기록을 갖고 있으면 덮는 대신 {@code idx = max + 1} 로
     * 휴가 행을 따로 만든다. 반차처럼 일하고 반나절 쉬는 경우가 그렇다.
     *
     * remark 는 쓰지 않는다. 사용자가 적은 비고를 지울 이유가 없다.
     *
     * @return {applied, inserted, skipped} — skipped 는 넣지 못한 날(거의 없다)
     */
    public Map<String, Integer> applyToCommute(String spjangcd, Integer personid,
                                               String workcd, String frdate, String todate) {
        final int[] cnt = new int[3];   // 0 applied, 1 inserted, 2 skipped

        eachDay(frdate, todate, (workym, workday) -> {
            MapSqlParameterSource p = dayKey(spjangcd, personid, workym, workday);
            p.addValue("workcd", workcd);

            // 1) 출근기록이 없는 행이면 구분만 바꾼다
            int updated = this.sqlRunner.execute("""
                    UPDATE tb_pb201
                       SET workcd = :workcd
                     WHERE spjangcd = :spjangcd AND workym = :workym
                       AND workday  = :workday  AND personid = :personid
                       AND COALESCE(starttime, '') = ''
                    """, p);
            if (updated > 0) { cnt[0] += updated; return; }

            /* 2) 행이 없거나, 있는 행이 전부 출근기록을 갖고 있다.
                  근무 기록을 덮지 않고 휴가 행을 따로 만든다.
                  행이 없으면 MAX 가 0 이라 idx=1 — 예전과 같은 결과다. */
            int inserted = this.sqlRunner.execute("""
                    INSERT INTO tb_pb201 (spjangcd, workym, workday, personid, idx, workcd)
                    SELECT :spjangcd, :workym, :workday, :personid,
                           COALESCE((SELECT MAX(x.idx) FROM tb_pb201 x
                                      WHERE x.spjangcd = :spjangcd AND x.workym = :workym
                                        AND x.workday  = :workday  AND x.personid = :personid), 0) + 1,
                           :workcd
                    """, p);
            if (inserted > 0) cnt[1]++; else cnt[2]++;
        });

        return Map.of("applied", cnt[0], "inserted", cnt[1], "skipped", cnt[2]);
    }

    /**
     * 휴가 확인취소 → 승인이 일별근태에 남긴 것을 되돌린다.
     *
     * 예전 확인취소는 {@code tb_pb204.fixflag} 만 '0' 으로 바꾸고 tb_pb201 은 그대로 뒀다.
     * 그래서 취소해도 근태현황에는 휴가가 계속 보였다.
     *
     * 되돌리는 대상은 <b>이 휴가의 구분값이 찍힌 행</b>뿐이다. 구분을 보지 않고 날짜·사원으로만
     * 지우거나 고치면 같은 날 출장(10)·외근(11) 으로 찍힌 행까지 '01' 로 뭉개진다.
     *
     * @return {deleted, restored} — deleted 는 승인이 만든 빈 행, restored 는 구분만 되돌린 행
     */
    public Map<String, Integer> revertFromCommute(String spjangcd, Integer personid,
                                                  String workcd, String frdate, String todate) {
        final int[] cnt = new int[2];   // 0 deleted, 1 restored

        eachDay(frdate, todate, (workym, workday) -> {
            MapSqlParameterSource p = dayKey(spjangcd, personid, workym, workday);
            p.addValue("workcd", workcd);

            /* 1) 승인이 만들어낸 행 — 키와 구분값 말고는 아무것도 없다. 지운다.
                  remark 의 '연차 자동반영' 은 옛 승인이 남긴 흔적이라 비어 있는 것으로 본다. */
            cnt[0] += this.sqlRunner.execute("""
                    DELETE FROM tb_pb201
                     WHERE spjangcd = :spjangcd AND workym = :workym
                       AND workday  = :workday  AND personid = :personid
                       AND workcd = :workcd
                       AND COALESCE(starttime, '') = ''
                       AND COALESCE(endtime,   '') = ''
                       AND COALESCE(address,   '') = ''
                       AND COALESCE(remark,    '') IN ('', '연차 자동반영')
                       AND COALESCE(worknum,   0) = 0
                       AND COALESCE(worktime,  0) = 0 AND COALESCE(nomaltime, 0) = 0
                       AND COALESCE(overtime,  0) = 0 AND COALESCE(nighttime, 0) = 0
                       AND COALESCE(holitime,  0) = 0 AND COALESCE(jitime,    0) = 0
                       AND COALESCE(jotime,    0) = 0 AND COALESCE(yuntime,   0) = 0
                       AND COALESCE(abtime,    0) = 0 AND COALESCE(bantime,   0) = 0
                    """, p);

            // 2) 출근기록은 없지만 다른 값이 남은 행 — 구분만 정상(01)으로 되돌린다
            cnt[1] += this.sqlRunner.execute("""
                    UPDATE tb_pb201
                       SET workcd = '01',
                           remark = CASE WHEN remark = '연차 자동반영' THEN NULL ELSE remark END
                     WHERE spjangcd = :spjangcd AND workym = :workym
                       AND workday  = :workday  AND personid = :personid
                       AND workcd = :workcd
                       AND COALESCE(starttime, '') = ''
                    """, p);

            /* 3) 옛 승인이 출근한 행까지 휴가로 덮은 경우.
                  그 흔적인 remark='연차 자동반영' 이 남아 있는 행만 되돌린다.
                  (elv 는 remark 를 보지 않는데, 그러면 일별근태 화면에서 사람이 직접 넣은
                   반차·출장까지 '01' 로 밀린다. 여기서는 승인이 쓴 표시가 있는 행으로 한정한다) */
            cnt[1] += this.sqlRunner.execute("""
                    UPDATE tb_pb201
                       SET workcd = '01',
                           remark = NULL
                     WHERE spjangcd = :spjangcd AND workym = :workym
                       AND workday  = :workday  AND personid = :personid
                       AND workcd = :workcd
                       AND COALESCE(starttime, '') <> ''
                       AND remark = '연차 자동반영'
                    """, p);
        });

        return Map.of("deleted", cnt[0], "restored", cnt[1]);
    }

    /**
     * 그 사원의 올해(회계연도) 연차 잔여 — 등록 팝업의 「연차잔여일수」.
     *
     * 발생은 그 해 발생행 전체의 합이다. 월차는 1개월 개근마다 1일씩 행이 따로 쌓이므로
     * (근로기준법 제60조 제2항) 한 행만 보면 입사 1~2년차 사원의 발생일수가 빠진다.
     * 이월·조정은 연 단위 행(hflag='0')에만 있다.
     *
     * 저장된 restnum 은 생성·조정 시점의 스냅샷이라 쓰지 않고, 사용분을 빼서 다시 계산한다.
     * 차감 대상은 연차를 깎는 휴가구분(tb_pb210.yearflag='1')의 <b>확정분</b>(fixflag='1')뿐이다
     * — 이 프로젝트의 기존 규약이다.
     * 다만 미확정 신청분이 쌓여 있으면 잔여가 실제보다 커 보이므로, 초과 경고를 제대로
     * 띄울 수 있게 미확정분도 따로 내려준다.
     */
    public Map<String, Object> getRemain(Integer personid, String spjangcd) {

        String year = String.valueOf(java.time.LocalDate.now().getYear());

        MapSqlParameterSource p = new MapSqlParameterSource();
        p.addValue("personid", personid);
        p.addValue("spjangcd", spjangcd);
        p.addValue("year", year);

        String sql = """
                SELECT :year                      AS year,
                       COALESCE(g.rowcnt, 0)      AS rowcnt,
                       COALESCE(g.ewolnum, 0)     AS ewolnum,
                       COALESCE(g.holinum, 0)     AS holinum,
                       COALESCE(g.monthnum, 0)    AS monthnum,
                       COALESCE(uf.daynum, 0)     AS useddays,
                       COALESCE(un.daynum, 0)     AS pendingdays,
                       CASE WHEN COALESCE(g.rowcnt, 0) = 0 THEN NULL
                            ELSE COALESCE(g.ewolnum, 0) + COALESCE(g.holinum, 0)
                               + COALESCE(g.monthnum, 0) - COALESCE(uf.daynum, 0)
                       END                        AS restnum
                  FROM person p
                  LEFT JOIN LATERAL (
                        SELECT SUM(COALESCE(x.holinum, 0)) AS holinum,
                               SUM(CASE WHEN COALESCE(x.hflag, '0') = '0'
                                        THEN COALESCE(x.ewolnum, 0) ELSE 0 END)  AS ewolnum,
                               SUM(CASE WHEN COALESCE(x.hflag, '0') = '0'
                                        THEN COALESCE(x.monthnum, 0) ELSE 0 END) AS monthnum,
                               COUNT(*) AS rowcnt
                          FROM tb_pb209 x
                         WHERE x.spjangcd = :spjangcd
                           AND x.personid = p.id
                           AND LEFT(x.reqdate, 4) = :year
                  ) g ON TRUE
                  /* 확정분 — 잔여에서 깎는다 */
                  LEFT JOIN LATERAL (
                        SELECT SUM(COALESCE(v.daynum, 0)) AS daynum
                          FROM tb_pb204 v
                          JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                                         AND w.workcd   = v.workcd
                                         AND w.yearflag = '1'
                         WHERE v.spjangcd = :spjangcd
                           AND v.personid = p.id
                           AND COALESCE(v.fixflag, '') = '1'
                           AND v.reqdate >= :year || '0101'
                           AND v.reqdate <= :year || '1231'
                  ) uf ON TRUE
                  /* 미확정 신청분 — 깎지는 않고 경고용으로만 보여준다 */
                  LEFT JOIN LATERAL (
                        SELECT SUM(COALESCE(v.daynum, 0)) AS daynum
                          FROM tb_pb204 v
                          JOIN tb_pb210 w ON w.spjangcd = v.spjangcd
                                         AND w.workcd   = v.workcd
                                         AND w.yearflag = '1'
                         WHERE v.spjangcd = :spjangcd
                           AND v.personid = p.id
                           AND COALESCE(v.fixflag, '') <> '1'
                           AND v.reqdate >= :year || '0101'
                           AND v.reqdate <= :year || '1231'
                  ) un ON TRUE
                 WHERE p.id = :personid
                """;

        return this.sqlRunner.getRow(sql, p);
    }

}
