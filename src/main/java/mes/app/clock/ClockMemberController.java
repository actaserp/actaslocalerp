package mes.app.clock;

import mes.app.clock.service.ClockMemberService;
import mes.domain.entity.Tb_pb203;
import mes.domain.entity.Tb_pb203Id;
import mes.domain.entity.User;
import mes.domain.entity.commute.TB_PB201;
import mes.domain.entity.commute.TB_PB201_PK;
import mes.domain.entity.mobile.TB_PB204;
import mes.domain.model.AjaxResult;
import mes.domain.repository.commute.TB_PB201Repository;
import mes.domain.repository.mobile.TB_PB204Repository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/clock/member")
public class ClockMemberController {

    @Autowired
    private ClockMemberService clockMemberService;

    @Autowired
    TB_PB204Repository tbPb204Repository;

    @Autowired
    TB_PB201Repository tbPb201Repository;

    @GetMapping("/read")
    public AjaxResult getMemberList(
            @RequestParam(value="start_date", required=false) String start_date,
            @RequestParam(value="end_date", required=false) String end_date,
            @RequestParam(value="person_name", required=false) String person_name,
            @RequestParam(value ="spjangcd") String spjangcd,
            HttpServletRequest request,
            Authentication auth) {

        AjaxResult result = new AjaxResult();

        if (start_date != null && start_date.contains("-")) {
            start_date = start_date.replaceAll("-", "");
        }
        if (end_date != null && end_date.contains("-")) {
            end_date = end_date.replaceAll("-", "");
        }

        List<Map<String, Object>> items = this.clockMemberService.getMemberList(start_date,end_date,person_name,spjangcd);
        result.data = items;
        return result;
    }

    @PostMapping("/save")
    @Transactional
    public AjaxResult saveMemberList(
            @RequestBody Map<String, Object> requestData,
            HttpServletRequest request,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        User user = (User)auth.getPrincipal();

        List<Map<String, Object>> dataList = (List<Map<String, Object>>) requestData.get("list");
        String spjangcd = (String) requestData.get("spjangcd");

        if (dataList == null || dataList.isEmpty()) {
            result.success=false;
            result.message="저장할 데이터가 없습니다.";
            return result;
        }

        List<TB_PB204> tbpb204List = new ArrayList<>();
        int skipped = 0;   // 일별근태에 넣지 못한 날

        for (Map<String, Object> item : dataList) {
            Integer id = ((Number) item.get("id")).intValue();

            Optional<TB_PB204> optional = tbPb204Repository.findById(id);
            if (optional.isEmpty()) continue;

            TB_PB204 tbpb204 = optional.get();

            // 이미 다른 사람이 확인한 건이면 멈춘다. 화면 상태가 오래된 것이다
            if ("1".equals(tbpb204.getFixflag())) {
                result.success = false;
                result.message = "이미 확인 처리된 휴가내역입니다. 새로고침 후 다시 시도하세요.";
                return result;
            }

            tbpb204.setFixflag("1");
            tbpb204List.add(tbpb204);

            String frdateStr = tbpb204.getFrdate(); // "yyyyMMdd"
            String todateStr = tbpb204.getTodate();
            if (frdateStr == null || todateStr == null) continue;

            /* 일별근태 반영은 서비스로 옮겼다.
               예전에는 여기서 그 날짜의 행을 JPA 로 꺼내 workcd 를 덮고 remark 에
               '연차 자동반영' 을 썼다. 출근해서 일한 행까지 휴가로 뭉개졌다.
               지금은 출근기록이 없는 행만 바꾸고, 전부 출근기록이 있으면 휴가 행을 따로 만든다. */
            Map<String, Integer> r = this.clockMemberService.applyToCommute(
                    spjangcd, tbpb204.getPersonid(), tbpb204.getWorkcd(), frdateStr, todateStr);
            skipped += r.getOrDefault("skipped", 0);
        }

        // 저장
        List<TB_PB204> savedList = tbPb204Repository.saveAll(tbpb204List);

        result.success = true;
        result.data = savedList;
        if (skipped > 0) {
            result.message = "확인되었습니다. 다만 " + skipped
                    + "일은 일별근태에 반영되지 않았습니다. 일별근태에서 확인하세요.";
        }
        return result;
    }

    @PostMapping("/Cancel")
    @Transactional
    public AjaxResult CancelMemberList(
            @RequestBody Map<String, Object> requestData,
            HttpServletRequest request,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        User user = (User) auth.getPrincipal();
        List<Map<String, Object>> dataList = (List<Map<String, Object>>) requestData.get("list");

        for (Map<String, Object> item : dataList) {
            String spjangcd = str(item.get("spjangcd"));
            Integer id = ((Number) item.get("id")).intValue();

            Optional<TB_PB204> optional = tbPb204Repository.findById(id);
            if (optional.isEmpty()) continue;

            TB_PB204 entity = optional.get();
            if (spjangcd.isEmpty()) spjangcd = entity.getSpjangcd();

            entity.setFixflag("0");
            tbPb204Repository.save(entity);

            /* 일별근태 원복. 예전에는 fixflag 만 '0' 으로 바꾸고 tb_pb201 은 그대로 둬서,
               확인취소를 해도 근태현황에 휴가가 계속 보였다. */
            if (entity.getFrdate() != null && entity.getTodate() != null) {
                this.clockMemberService.revertFromCommute(
                        spjangcd, entity.getPersonid(), entity.getWorkcd(),
                        entity.getFrdate(), entity.getTodate());
            }
        }

        result.success = true;
        return result;
    }

    // =========================================================
    // 휴가 수정 — 확인 전인 건만
    // =========================================================
    @PostMapping("/update")
    @Transactional
    public AjaxResult updateLeave(
            @RequestBody Map<String, Object> requestData,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        Integer id = num(requestData.get("id"));
        if (id == null) {
            result.success = false;
            result.message = "대상을 찾을 수 없습니다.";
            return result;
        }

        Optional<TB_PB204> optional = tbPb204Repository.findById(id);
        if (optional.isEmpty()) {
            result.success = false;
            result.message = "대상 휴가내역을 찾을 수 없습니다.";
            return result;
        }

        TB_PB204 row = optional.get();
        // 확인된 건은 일별근태에 이미 반영돼 있다. 되돌리지 않고 고치면 둘이 어긋난다
        if ("1".equals(row.getFixflag())) {
            result.success = false;
            result.message = "확인된 휴가내역입니다. 「확인취소」 후 수정할 수 있습니다.";
            return result;
        }

        String spjangcd = row.getSpjangcd();
        String workcd = str(requestData.get("workcd"));
        String frdate = digits(requestData.get("frdate"));
        String todate = digits(requestData.get("todate"));
        String sttime = str(requestData.get("sttime"));
        String edtime = str(requestData.get("edtime"));
        String remark = str(requestData.get("remark"));

        String err = validatePeriod(workcd, frdate, todate);
        if (err != null) {
            result.success = false;
            result.message = err;
            return result;
        }

        BigDecimal daynum = parseDaynum(requestData.get("daynum"));
        if (daynum == null) {
            result.success = false;
            result.message = "사용일수를 확인하세요.";
            return result;
        }

        Map<String, Object> type = findLeaveType(spjangcd, workcd);
        if (type == null) {
            result.success = false;
            result.message = "휴가항목이 올바르지 않습니다.";
            return result;
        }

        if (remark.length() > 50) remark = remark.substring(0, 50);

        // 사원은 바꾸지 않는다. 사원을 바꿔야 하면 지우고 다시 등록하는 것이 맞다
        row.setWorkcd(workcd);
        row.setFrdate(frdate);
        row.setTodate(todate);
        row.setSttime(sttime.isEmpty() ? null : sttime);
        row.setEdtime(edtime.isEmpty() ? null : edtime);
        row.setDaynum(daynum);
        row.setYearflag(str(type.get("yearflag")));
        row.setRemark(remark.isEmpty() ? null : remark);

        result.data = tbPb204Repository.save(row);
        result.message = "수정되었습니다.";
        return result;
    }

    // =========================================================
    // 휴가 삭제 (단건) — 확인 전인 건만
    // =========================================================
    @PostMapping("/delete")
    @Transactional
    public AjaxResult deleteLeave(
            @RequestBody Map<String, Object> requestData,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        Integer id = num(requestData.get("id"));

        String err = deleteOne(id);
        if (err != null) {
            result.success = false;
            result.message = err;
            return result;
        }
        result.message = "삭제되었습니다.";
        return result;
    }

    // =========================================================
    // 휴가 일괄 삭제 — 그리드에서 체크한 건
    // =========================================================
    @PostMapping("/bulk_delete")
    @Transactional
    public AjaxResult bulkDeleteLeave(
            @RequestBody Map<String, Object> requestData,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        List<Object> ids = (List<Object>) requestData.get("ids");

        if (ids == null || ids.isEmpty()) {
            result.success = false;
            result.message = "삭제할 데이터가 없습니다.";
            return result;
        }

        /* 확인된 건은 건너뛴다. elv 는 일괄삭제에 가드가 없어서 확인된 건까지 지워지는데,
           그러면 일별근태에 반영된 휴가가 근거 없이 남는다. 여기서는 건너뛰고 몇 건인지 알린다. */
        int deleted = 0, blocked = 0;
        for (Object raw : ids) {
            Integer id = num(raw);
            if (id == null) continue;
            if (deleteOne(id) == null) deleted++;
            else blocked++;
        }

        result.message = deleted + "건이 삭제되었습니다."
                + (blocked > 0 ? " 확인된 " + blocked + "건은 제외했습니다 (「확인취소」 후 삭제하세요)." : "");
        return result;
    }

    /** 휴가 1건 삭제. 성공하면 null, 실패하면 사용자에게 보일 메시지 */
    private String deleteOne(Integer id) {
        if (id == null) return "대상을 찾을 수 없습니다.";

        Optional<TB_PB204> optional = tbPb204Repository.findById(id);
        if (optional.isEmpty()) return "대상 휴가내역을 찾을 수 없습니다.";

        if ("1".equals(optional.get().getFixflag())) {
            return "확인된 휴가내역입니다. 「확인취소」 후 삭제할 수 있습니다.";
        }
        tbPb204Repository.deleteById(id);
        return null;
    }

    // =========================================================
    // 휴가 일괄 등록 — 엑셀 업로드
    // =========================================================
    @PostMapping("/bulk_insert")
    @Transactional
    public AjaxResult bulkInsertLeave(
            @RequestBody Map<String, Object> requestData,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        User user = (User) auth.getPrincipal();

        List<Map<String, Object>> list = (List<Map<String, Object>>) requestData.get("list");
        String spjangcd = str(requestData.get("spjangcd"));
        if (spjangcd.isEmpty()) spjangcd = user.getSpjangcd();

        if (list == null || list.isEmpty()) {
            result.success = false;
            result.message = "등록할 데이터가 없습니다.";
            return result;
        }

        /* 대상사원·휴가구분 목록은 행마다 다시 읽지 않는다. 수백 건이 올라오면
           그만큼 쿼리가 늘어난다. */
        List<Map<String, Object>> targets = this.clockMemberService.getRegisterTargets(spjangcd);
        List<Map<String, Object>> types = this.clockMemberService.getLeaveTypes(spjangcd);

        List<String> errors = new ArrayList<>();
        int saved = 0;

        for (int i = 0; i < list.size(); i++) {
            String err = insertOne(list.get(i), spjangcd, user, targets, types);
            if (err == null) saved++;
            else errors.add((i + 2) + "행: " + err);   // 엑셀 행번호 (1행은 머리글)
        }

        /* 한 행이라도 틀리면 전부 되돌린다. 일부만 들어가면 엑셀을 고쳐 다시 올릴 때
           어디까지 들어갔는지 사람이 맞춰야 한다. */
        if (!errors.isEmpty()) {
            result.success = false;
            result.message = errors.size() + "건이 올바르지 않아 등록하지 않았습니다.\n"
                    + String.join("\n", errors.subList(0, Math.min(10, errors.size())))
                    + (errors.size() > 10 ? "\n… 외 " + (errors.size() - 10) + "건" : "");
            throw new BulkInsertAbort(result.message);
        }

        result.message = saved + "건이 등록되었습니다. 「확인」으로 확정하세요.";
        return result;
    }

    /** 일괄등록을 되돌리기 위한 신호. 메시지는 호출부가 이미 만들어 둔 것을 쓴다 */
    private static class BulkInsertAbort extends RuntimeException {
        BulkInsertAbort(String m) { super(m); }
    }

    @ExceptionHandler(BulkInsertAbort.class)
    public AjaxResult onBulkInsertAbort(BulkInsertAbort e) {
        AjaxResult r = new AjaxResult();
        r.success = false;
        r.message = e.getMessage();
        return r;
    }

    // ------------------------------------------------------- 웹 휴가등록

    /** 등록 대상 사원 — 같은 사업장의 재직자만. 공통콤보는 퇴직자·비사원 행까지 올라온다 */
    @GetMapping("/persons")
    public AjaxResult getRegisterTargets(@RequestParam(value = "spjangcd") String spjangcd) {

        AjaxResult result = new AjaxResult();
        result.data = this.clockMemberService.getRegisterTargets(spjangcd);
        return result;
    }

    /** 휴가구분 목록 — 등록 팝업의 「휴가항목」 콤보 (연차차감 여부·고정일수 포함) */
    @GetMapping("/leave_types")
    public AjaxResult getLeaveTypes(@RequestParam(value = "spjangcd") String spjangcd) {

        AjaxResult result = new AjaxResult();
        result.data = this.clockMemberService.getLeaveTypes(spjangcd);
        return result;
    }

    /** 선택한 사원의 올해 연차 잔여 — 등록 팝업 표시 및 초과 경고용 */
    @GetMapping("/remain")
    public AjaxResult getRemain(@RequestParam(value = "personid") Integer personid,
                                @RequestParam(value = "spjangcd") String spjangcd) {

        AjaxResult result = new AjaxResult();
        result.data = this.clockMemberService.getRemain(personid, spjangcd);
        return result;
    }

    /**
     * 관리자가 사원 대신 휴가를 등록한다 (웹).
     *
     * <h3>모바일 휴가등록과 다른 점</h3>
     * <ul>
     *   <li><b>대상 사원을 지정한다.</b> 모바일({@code /api/attendance_submit/submitAttendance})은
     *       로그인한 본인({@code user.getPersonid()})으로 못 박혀 있어 대행 등록이 안 된다.</li>
     *   <li><b>결재를 상신하지 않는다.</b> 모바일은 TB_E080 결재행을 만들고 결재대기로 넘기는데,
     *       결재라인(tb_e064 papercd='301')이 등록된 사원이 일부뿐이라 라인이 없는 사원은
     *       결재할 사람이 없어 영구 대기가 된다. 또 운영 데이터를 보면 휴가 대부분이
     *       결재를 거치지 않고 이 화면의 「확인」으로 바로 확정되고 있다.
     *       그래서 여기서는 tb_pb204 에만 미확정으로 넣고, 확정은 기존 「확인」 버튼에
     *       맡긴다 — 일별근태(tb_pb201) 반영도 그때 함께 일어난다.</li>
     * </ul>
     *
     * 연차 잔여 초과는 막지 않는다. 선사용·특별휴가 같은 예외를 관리자가 판단할 수 있어야
     * 하므로 화면에서 경고만 띄우고 등록은 허용한다.
     *
     * {@code appperid}/{@code appuserid} 에는 <b>등록한 관리자</b>를 남긴다. 결재행을 만들지
     * 않으므로 결재화면에 걸리지 않고, 누가 대신 넣었는지 추적할 근거가 된다.
     */
    @PostMapping("/register")
    @Transactional
    public AjaxResult registerLeave(
            @RequestBody Map<String, Object> requestData,
            HttpServletRequest request,
            Authentication auth) {

        AjaxResult result = new AjaxResult();
        User user = (User) auth.getPrincipal();

        String spjangcd = str(requestData.get("spjangcd"));
        if (spjangcd.isEmpty()) spjangcd = user.getSpjangcd();

        String err = insertOne(requestData, spjangcd, user,
                this.clockMemberService.getRegisterTargets(spjangcd),
                this.clockMemberService.getLeaveTypes(spjangcd));

        if (err != null) {
            result.success = false;
            result.message = err;
            return result;
        }
        result.message = "휴가가 등록되었습니다. 「확인」으로 확정하세요.";
        return result;
    }

    /**
     * 휴가 1건을 tb_pb204 에 넣는다. 등록 팝업과 엑셀 일괄등록이 같이 쓴다.
     *
     * 화면에서도 막지만 API 를 직접 찔러도 깨지지 않게 서버에서 다시 본다.
     * 대상사원·휴가구분 목록은 호출부가 한 번만 읽어 넘긴다(일괄등록에서 행마다 쿼리하지 않도록).
     *
     * @return 성공하면 null, 실패하면 사용자에게 보일 메시지
     */
    private String insertOne(Map<String, Object> src, String spjangcd, User user,
                             List<Map<String, Object>> targets, List<Map<String, Object>> types) {

        Integer personid = num(src.get("personid"));
        String workcd = str(src.get("workcd"));
        String frdate = digits(src.get("frdate"));
        String todate = digits(src.get("todate"));
        String sttime = str(src.get("sttime"));
        String edtime = str(src.get("edtime"));
        String remark = str(src.get("remark"));

        /* 엑셀 양식은 사번(person."Code")으로 받는다. 사람이 personid 를 알 수가 없다. */
        if (personid == null) {
            String code = str(src.get("perid"));
            if (!code.isEmpty()) {
                for (Map<String, Object> t : targets) {
                    if (code.equals(str(t.get("code")))) { personid = num(t.get("value")); break; }
                }
                if (personid == null) return "사번 " + code + " 인 재직자를 찾을 수 없습니다.";
            }
        }
        if (personid == null) return "사원을 선택하세요.";

        String err = validatePeriod(workcd, frdate, todate);
        if (err != null) return err;

        BigDecimal daynum = parseDaynum(src.get("daynum"));
        if (daynum == null) return "사용일수를 확인하세요.";

        // 대상 사원이 이 사업장의 재직자인지 다시 본다 — 퇴직자·타사업장에 붙는 것을 막는다
        boolean found = false;
        for (Map<String, Object> t : targets) {
            if (personid.equals(num(t.get("value")))) { found = true; break; }
        }
        if (!found) return "등록할 수 없는 사원입니다. (퇴직자이거나 사업장이 다릅니다)";

        // 연차차감 여부는 화면·엑셀 값을 믿지 않고 휴가구분 마스터에서 다시 읽는다
        Map<String, Object> type = null;
        for (Map<String, Object> t : types) {
            if (workcd.equals(str(t.get("workcd")))) { type = t; break; }
        }
        if (type == null) return "휴가항목(" + workcd + ")이 올바르지 않습니다.";

        // remark 는 컬럼이 50자다. 넘치면 저장 시점에 터지므로 잘라 넣는다
        if (remark.length() > 50) remark = remark.substring(0, 50);

        String reqdate = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));

        TB_PB204 row = new TB_PB204();
        row.setSpjangcd(spjangcd);
        row.setReqdate(reqdate);                 // 신청일자 = 등록일
        row.setPersonid(personid);               // 대상 사원
        row.setFrdate(frdate);
        row.setSttime(sttime.isEmpty() ? null : sttime);
        row.setTodate(todate);
        row.setEdtime(edtime.isEmpty() ? null : edtime);
        row.setDaynum(daynum);
        row.setWorkcd(workcd);
        row.setYearflag(str(type.get("yearflag")));
        row.setRemark(remark.isEmpty() ? null : remark);
        row.setAppgubun("001");                  // 대기 — 확정은 「확인」 버튼에서
        row.setAppperid(user.getPersonid());     // 등록한 관리자
        row.setAppuserid(user.getUsername());

        TB_PB204 saved = tbPb204Repository.save(row);

        // 결재번호는 id 가 나와야 만들 수 있다 (모바일과 같은 규칙)
        saved.setAppnum(reqdate + String.format("%08d", saved.getId()) + spjangcd);
        tbPb204Repository.save(saved);
        return null;
    }

    /** 휴가항목·기간 공통 검증 */
    private String validatePeriod(String workcd, String frdate, String todate) {
        if (workcd.isEmpty()) return "휴가항목을 선택하세요.";
        if (frdate.length() != 8 || todate.length() != 8) return "기간을 입력하세요. (yyyy-MM-dd)";
        if (frdate.compareTo(todate) > 0) return "시작일이 종료일보다 늦습니다.";
        return null;
    }

    /** 사용일수. 숫자가 아니거나 0 이하면 null */
    private BigDecimal parseDaynum(Object raw) {
        try {
            BigDecimal d = new BigDecimal(str(raw));
            return d.compareTo(BigDecimal.ZERO) > 0 ? d : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 휴가구분 1건 */
    private Map<String, Object> findLeaveType(String spjangcd, String workcd) {
        for (Map<String, Object> t : this.clockMemberService.getLeaveTypes(spjangcd)) {
            if (workcd.equals(str(t.get("workcd")))) return t;
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static String digits(Object o) {
        return str(o).replaceAll("[^0-9]", "");
    }

    private static Integer num(Object o) {
        if (o instanceof Number) return ((Number) o).intValue();
        String s = digits(o);
        if (s.isEmpty()) return null;
        try { return Integer.valueOf(s); } catch (Exception e) { return null; }
    }

}
