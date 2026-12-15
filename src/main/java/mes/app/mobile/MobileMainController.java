package mes.app.mobile;

import lombok.extern.slf4j.Slf4j;
import mes.app.mobile.Service.CommuteLogService;
import mes.app.mobile.Service.MobileMainService;
import mes.app.transaction.service.MonthlyPurchaseListService;
import mes.domain.entity.User;
import mes.domain.entity.commute.TB_PB201;
import mes.domain.entity.commute.TB_PB201_PK;
import mes.domain.entity.mobile.TB_PB204;
import mes.domain.model.AjaxResult;
import mes.domain.repository.commute.TB_PB201Repository;
import mes.domain.repository.mobile.TB_PB204Repository;
import mes.domain.services.SqlRunner;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import javax.servlet.http.HttpServletRequest;
import javax.transaction.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping("/api/mobile_main")
public class MobileMainController {

    @Autowired
    MobileMainService mobileMainService;

    @Autowired
    CommuteLogService commuteLogService;

    @Autowired
    private TB_PB201Repository tbPb201Repository;

    @Autowired
    private TB_PB204Repository tbPb204Repository;

    private static final DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("HH:mm");

    // 사용자 정보 조회(부서 이름 출근여부)
    @GetMapping("/read_userInfo")
    public AjaxResult getUserInfo(
            HttpServletRequest request,
            Authentication auth) {
        AjaxResult result = new AjaxResult();
        User user = (User)auth.getPrincipal();
        String username = user.getUsername();

        Map<String, Object> userInfo = mobileMainService.getUserInfo(username);
        Map<String, Object> timeInfo = mobileMainService.getInOfficeTime(username);
        Map<String, Object> resultData = new HashMap<>();
        resultData.put("first_name", (String)userInfo.get("first_name"));
        resultData.put("Name", (String)userInfo.get("Name"));
        resultData.put("jik_id", (String)userInfo.get("jik_id"));
        if(timeInfo != null) {
            resultData.put("inOfficeTime", (String) timeInfo.get("starttime"));
            resultData.put("workcd", (String) timeInfo.get("workcd"));
            // 중간보고 버튼 표시에 필요하다 — 퇴근했으면 중간보고를 올릴 수 없다
            resultData.put("outOfficeTime", (String) timeInfo.get("endtime"));
            resultData.put("midTime", (String) timeInfo.get("mid_time"));
        }

        result.data = resultData;

        return result;
    }

    /**
     * 중간보고 — 근무 중에 그 시각·위치를 남긴다.
     *
     * 하루 1건이다. 다시 누르면 덮어쓴다(이전 시각·위치는 남지 않는다).
     * 출근행이 없거나 이미 퇴근했으면 거부한다 — 근무 중이 아닌 보고는 뜻이 없다.
     */
    @PostMapping("/submitMidReport")
    public AjaxResult submitMidReport(
            @RequestParam(value="workym", required=false) String workym,
            @RequestParam(value="workday", required=false) String workday,
            @RequestParam(value="remark", required=false) String remark,
            @RequestParam(value="gpsInfo", required=false) String gpsInfo,
            @RequestParam(value="latitude", required=false) String latitude,
            @RequestParam(value="longitude", required=false) String longitude,
            @RequestParam(value="attemptId", required=false) String attemptId,
            HttpServletRequest request,
            Authentication auth) {

        return commuteLogService.record("MID", attemptId, request, auth,
                "outOfficeMid", workym, workday, latitude, longitude, gpsInfo,
                () -> doSubmitMidReport(workym, workday, remark, gpsInfo, latitude, longitude, request, auth));
    }

    private AjaxResult doSubmitMidReport(
            String workym, String workday, String remark, String gpsInfo,
            String latitude, String longitude,
            HttpServletRequest request, Authentication auth) {

        AjaxResult result = new AjaxResult();
        User user = (User) auth.getPrincipal();
        String spjangcd = user.getSpjangcd();

        Map<String, Object> personInfo = mobileMainService.getPersonId(user.getUsername());
        String perId = personInfo.get("personid").toString();
        request.setAttribute(CommuteLogService.ATTR_SPJANGCD, spjangcd);
        request.setAttribute(CommuteLogService.ATTR_PERSONID, perId);

        /* 중간보고도 그 날의 가장 늦은 근무행에 붙인다 — 지금 진행 중인 근무가 대상이다 */
        Optional<TB_PB201> found = tbPb201Repository
                .findTopByIdSpjangcdAndIdWorkymAndIdWorkdayAndIdPersonidOrderByIdIdxDesc(
                        spjangcd, workym, workday, Integer.valueOf(perId));
        if (found.isEmpty() || found.get().getStarttime() == null || found.get().getStarttime().isEmpty()) {
            result.success = false;
            result.message = "출근기록이 없습니다.";
            return result;
        }

        TB_PB201 entity = found.get();
        if (entity.getEndtime() != null && !entity.getEndtime().isEmpty()) {
            result.success = false;
            result.message = "이미 퇴근처리 되었습니다.";
            return result;
        }

        entity.setMidTime(LocalDateTime.now().toLocalTime().format(timeFormatter));
        entity.setMidAddress(addr(gpsInfo));
        entity.setMidLatitude(gpsCoord(latitude));
        entity.setMidLongitude(gpsCoord(longitude));
        entity.setMidRemark(cut50(remark));

        tbPb201Repository.save(entity);

        result.message = "중간보고가 등록되었습니다.";
        result.data = entity.getMidTime();
        return result;
    }

    // 출근 메서드
    @Transactional
    /* 출근 등록. 처리는 doSubmitCommute 가 하고, 이 메서드는 시도기록으로 감싸기만 한다.
       기록을 처리 안쪽에 섞지 않은 이유 — 처리 중에 터진 예외까지 남겨야 하고(예전에는 500 이
       나가고 아무 기록도 없었다), 성공 응답 뒤에 tb_pb201 을 다시 읽어 저장을 확인해야 한다. */
    @PostMapping("/submitCommute")
    public AjaxResult submitCommute(
            @RequestParam(value="weekNum") Integer weekNum,
            @RequestParam(value="office") String office,
            @RequestParam(value="workym", required=false) String workym,
            @RequestParam(value="workday", required=false) String workday,
            @RequestParam(value="isHoly", required=false) String isHoly,
            @RequestParam(value="workcd", required=false) String workcd,
            @RequestParam(value="latitude", required=false) String latitude,
            @RequestParam(value="longitude", required=false) String longitude,
            @RequestParam(value="gpsInfo", required=false) String gpsInfo,
            @RequestParam(value="remark", required=false) String remark,
            @RequestParam(value="attemptId", required=false) String attemptId,
            HttpServletRequest request,
            Authentication auth) {

        return commuteLogService.record("IN", attemptId, request, auth,
                office, workym, workday, latitude, longitude, gpsInfo,
                () -> doSubmitCommute(weekNum, office, workym, workday, isHoly, workcd,
                        latitude, longitude, gpsInfo, remark, request, auth));
    }

    private AjaxResult doSubmitCommute(
            Integer weekNum, String office, String workym, String workday,
            String isHoly, String workcd, String latitude, String longitude, String gpsInfo,
            String remark,
            HttpServletRequest request, Authentication auth) {
        AjaxResult result = new AjaxResult();
        // 일근태 테이블 초기화
        TB_PB201 tbPb201 = new TB_PB201();
        TB_PB201_PK tbPb201Pk = new TB_PB201_PK();

        System.out.println("GPS latitude(위도): " + latitude + ", logitude(경도): " + longitude);

        User user = (User)auth.getPrincipal();
        String username = user.getUsername();
        String spjangcd = user.getSpjangcd();
        // 직원코드 조회 및 근무구분 조회
        Map<String, Object> personInfo = mobileMainService.getPersonId(username);
        String perId = personInfo.get("personid").toString();
        /* 시도기록이 저장을 확인할 때 쓸 키. 처리가 끝난 뒤 이 키로 tb_pb201 을 다시 읽는다 */
        request.setAttribute(CommuteLogService.ATTR_SPJANGCD, spjangcd);
        request.setAttribute(CommuteLogService.ATTR_PERSONID, perId);
        String workType = String.format("%02d", Integer.parseInt(personInfo.get("PersonGroup_id").toString()));
        // 지각여부 확인 (근태설정 비교(jitime(지각)값 설정)) sttime 00:00
        LocalDateTime inOfficeTime = LocalDateTime.now();
        String sttime = (String) mobileMainService.getWorkTime(workType).get("sttime");
        // inOfficeTime에서 시간만 추출 지각 비교
        LocalTime sttimeParsed = LocalTime.parse(sttime, timeFormatter);
        LocalTime currentTime = inOfficeTime.toLocalTime();

        /* 그 날의 가장 늦은 행을 본다. 추가근무를 하면 같은 날 행이 여러 개다. */
        Optional<TB_PB201> searchtb201 = tbPb201Repository
                .findTopByIdSpjangcdAndIdWorkymAndIdWorkdayAndIdPersonidOrderByIdIdxDesc(
                        spjangcd, workym, workday, Integer.valueOf(perId));

        /* 넣을 행의 idx 를 정한다.
             · 행이 없다 → 1 (지금까지와 같다)
             · 있는데 출근시간이 비어 있다 → 그 행을 쓴다 (연차 승인이 만들어 둔 빈 행 등)
             · 있고 퇴근까지 마쳤다 → 추가근무다. idx 를 하나 올려 새 행을 만든다
           마지막 경우가 아니면 예전과 결과가 같다. */
        int idx = 1;
        boolean overtimeIn = false;
        if (searchtb201.isPresent()) {
            TB_PB201 last = searchtb201.get();
            boolean hasIn  = last.getStarttime() != null && !last.getStarttime().isEmpty();
            boolean hasOut = last.getEndtime()   != null && !last.getEndtime().isEmpty();
            int lastIdx = last.getId().getIdx() == null ? 1 : last.getId().getIdx();

            if (hasIn && hasOut) {
                idx = lastIdx + 1;
                overtimeIn = true;
                searchtb201 = Optional.empty();   // 기존 행을 덮지 않고 새로 만든다
            } else {
                idx = lastIdx;
            }
        }

        tbPb201Pk.setPersonid(Integer.valueOf(perId));
        tbPb201Pk.setSpjangcd(spjangcd);
        tbPb201Pk.setWorkday(workday);
        tbPb201Pk.setWorkym(workym);
        tbPb201Pk.setIdx(idx);

        String formattedCurrentTime = currentTime.format(timeFormatter); // "HH:mm" 형식으로 포맷
        String inFlag = "";

        if(searchtb201.isPresent()){
            // 기존 출근데이터가 존재(연차 or 반차로 인한 데이터) - workcd(반차 등) 그대로 유지
            TB_PB201 origin = searchtb201.get();
            // 기존 데이터를 복사
            tbPb201 = origin;
            // 사내 / 외부 출근 확인
            if (office.equals("inOfficeIn")) {
                inFlag = "0";
            } else {
                inFlag = "1";
                tbPb201.setAddress(addr(gpsInfo));
                // 좌표도 같이 남긴다. 주소만으로는 지도에 찍을 수 없다
                tbPb201.setLatitude(gpsCoord(latitude));
                tbPb201.setLongitude(gpsCoord(longitude));
            }
            tbPb201.setJitime(0);
        }else {
            // 기존 출근데이터가 존재x(일반 출근 판단)
            // 기준시간에 +1분 더해서 지각판정
            LocalTime lateTime = sttimeParsed.plusMinutes(1);
            String jitFlag = currentTime.isBefore(lateTime) ? "0" : "1";
            // 사내 / 외부 출근 확인
            if (office.equals("inOfficeIn")) {
                inFlag = "0";
            } else {
                inFlag = "1";
                tbPb201.setWorkcd(workcd);
                tbPb201.setAddress(addr(gpsInfo));
                tbPb201.setLatitude(gpsCoord(latitude));
                tbPb201.setLongitude(gpsCoord(longitude));
            }
            /* 추가근무는 지각 판정을 하지 않는다. 기준 출근시간은 그 날 첫 출근에만 뜻이 있다 */
            tbPb201.setJitime(overtimeIn ? 0 : Integer.parseInt(jitFlag));
        }
        tbPb201.setWorknum(weekNum);
        tbPb201.setId(tbPb201Pk);
        tbPb201.setHoliyn(isHoly);
        tbPb201.setStarttime(formattedCurrentTime);
        tbPb201.setInflag(inFlag);
        /* 출근 비고. 비워 보내면 기존 값을 지우지 않는다 — 연차 승인이 넣어 둔 값이나
           일별근태 화면에서 사람이 적은 값이 출근 한 번에 날아가면 안 된다. */
        String inRemark = cut50(remark);
        if (inRemark != null) tbPb201.setRemark(inRemark);

        result.message = overtimeIn ? "추가근무 출근이 등록되었습니다." : "출근등록이 완료되었습니다.";
        try {
            result.data = tbPb201Repository.save(tbPb201);
        }catch (Exception e){
            e.printStackTrace();
            result.message = "오류가 발생하였습니다.";
        }
        return result;
    }
    // 퇴근메서드
    /* 퇴근 등록. 출근과 같은 이유로 시도기록이 감싼다 */
    @PostMapping("/modifyCommute")
    public AjaxResult modifyCommute(
            @RequestParam(value="office") String office,
            @RequestParam(value="workym", required=false) String workym,
            @RequestParam(value="workday", required=false) String workday,
            @RequestParam(value="remark", required=false) String remark,
            @RequestParam(value="workcd", required=false) String workcd,
            @RequestParam(value="gpsInfo", required=false) String gpsInfo,
            @RequestParam(value="latitude", required=false) String latitude,
            @RequestParam(value="longitude", required=false) String longitude,
            @RequestParam(value="attemptId", required=false) String attemptId,
            HttpServletRequest request,
            Authentication auth) {

        return commuteLogService.record("OUT", attemptId, request, auth,
                office, workym, workday, latitude, longitude, gpsInfo,
                () -> doModifyCommute(office, workym, workday, remark, workcd, gpsInfo,
                        latitude, longitude, request, auth));
    }

    private AjaxResult doModifyCommute(
            String office, String workym, String workday, String remark, String workcd, String gpsInfo,
            String latitude, String longitude,
            HttpServletRequest request, Authentication auth) {
        AjaxResult result = new AjaxResult();
        User user = (User)auth.getPrincipal();
        String username = user.getUsername();
        String spjangcd = user.getSpjangcd();
        // 직원코드 조회 및 근무구분 조회
        Map<String, Object> personInfo = mobileMainService.getPersonId(username);
        String perId = personInfo.get("personid").toString();
        /* 시도기록이 저장을 확인할 때 쓸 키 */
        request.setAttribute(CommuteLogService.ATTR_SPJANGCD, spjangcd);
        request.setAttribute(CommuteLogService.ATTR_PERSONID, perId);
        String workType = String.format("%02d", Integer.parseInt(personInfo.get("PersonGroup_id").toString()));

        // 퇴근시간 조회(조퇴 확인) / 근무구분에 따른 정상퇴근시간 조회
        LocalDateTime outOfficeTime = LocalDateTime.now();
        Map<String, Object> WorkTimeInfo = mobileMainService.getWorkTime(workType);
        String endtime = (String) WorkTimeInfo.get("endtime");
        // outOfficeTime 시간만 추출 정상퇴근 비교
        LocalTime endtimeParsed = LocalTime.parse(endtime, timeFormatter);
        LocalTime currentTime = outOfficeTime.toLocalTime();
        String formattedCurrentTime = currentTime.format(timeFormatter); // "HH:mm" 형식으로 포맷

        /* 퇴근은 그 날의 가장 늦은 근무행에 붙인다. 추가근무 중이면 그 행이다.
           예전에는 키 네 컬럼으로 바로 찾았고 .get() 을 그대로 불러, 출근기록이 없으면
           NoSuchElementException 으로 500 이 났다. */
        Optional<TB_PB201> savedTbPb201 = tbPb201Repository
                .findTopByIdSpjangcdAndIdWorkymAndIdWorkdayAndIdPersonidOrderByIdIdxDesc(
                        spjangcd, workym, workday, Integer.valueOf(perId));
        if (savedTbPb201.isEmpty()) {
            result.success = false;
            result.message = "출근기록이 없습니다.";
            return result;
        }

        TB_PB201 entity = savedTbPb201.get();
        TB_PB201_PK tbPb201Pk = entity.getId();
        if(entity.getEndtime() != null && !entity.getEndtime().isEmpty()){
            result.success = false;
            result.message = "이미 퇴근처리 되었습니다.";
            return result;
        }

        // --- 사내/외부 퇴근 및 workcd 처리 ---
        String inFlag = "";
        if ("inOfficeOut".equals(office)) { // 내부 퇴근
            inFlag = "0";
            if (entity.getWorkcd() == null || entity.getWorkcd().isEmpty()) {
                entity.setWorkcd("01");
            }
        } else { // 외부 퇴근
            inFlag = "1";
            if (entity.getWorkcd() == null || entity.getWorkcd().isEmpty()) {
                entity.setWorkcd(workcd); // 프론트에서 받은 workcd(외부코드 등)
            }
            // 이미 workcd 있으면 변경하지 않음

            /* 퇴근 위치는 out_* 에 넣는다. 예전에는 workcd 가 비어 있을 때만 address 를
               덮었다 — 출근 때 찍힌 주소를 밀어버리거나(workcd 가 비었을 때),
               퇴근 위치를 아예 안 남기거나(workcd 가 있을 때) 둘 중 하나였다. */
            entity.setOutAddress(addr(gpsInfo));
            entity.setOutLatitude(gpsCoord(latitude));
            entity.setOutLongitude(gpsCoord(longitude));
        }
        String today = workym + workday;
        // --- 유연근무 신청 여부 확인 ---
        TB_PB204 flexibleWork = tbPb204Repository.findFlexibleWorkByPersonAndDate(
                Integer.valueOf(perId),
                today,
                "13"
        );
        boolean isFlexibleWork = (flexibleWork != null);
        // jotime(조퇴) 판단: 반차("04")/연차("08")면 무조건 0, 그 외엔 정상퇴근시간 이전=1(조퇴), 이후=0(정상)
        boolean isBanchaOrYeoncha = "04".equals(entity.getWorkcd()) || "08".equals(entity.getWorkcd());
        int jotFlag = 0;
        if (isBanchaOrYeoncha) {
            jotFlag = 0;
        } else {
            jotFlag = currentTime.isAfter(endtimeParsed) ? 0 : 1;
        }
        entity.setJotime(jotFlag);

        // workyn(정상근무여부): jittime(지각), jotime(조퇴) 중 하나라도 1이면 "0", 아니면 "1"
        String workyn = (entity.getJitime() == 1 || jotFlag == 1) ? "0" : "1";
        entity.setWorkyn(workyn);
        log.info("saved 201 data : {}", entity);

        // 출근시간 ~ 퇴근시간 비교하여 정상, 연장, 야간 근무시간 계산 후 바인드
        String sttime = (String) WorkTimeInfo.get("sttime"); // 출근시간
        //휴식(점심)시간 설정값으로 할지 몰라 하드코딩
        String startRestTime = "12:00";
        String endRestTime = "13:00";
        String ovsttime = (String) WorkTimeInfo.get("ovsttime"); // 연장근무 시작시간
        String ovedtime = (String) WorkTimeInfo.get("ovedtime"); // 연장근무 종료시간
        String ngsttime = (String) WorkTimeInfo.get("ngsttime"); // 야간근무 시작시간
        String ngedtime = (String) WorkTimeInfo.get("ngedtime"); // 야간근무 종료시간

        // 시간 파싱
        LocalTime startTime = LocalTime.parse(entity.getStarttime(), timeFormatter); // 사용자 출근시간
        LocalTime endTime = currentTime; // 사용자 퇴근시간
        LocalTime normalStart = LocalTime.parse(sttime, timeFormatter);
        LocalTime normalEnd = LocalTime.parse(endtime, timeFormatter); // 정상근무 퇴근시간
        LocalTime overStart = LocalTime.parse(ovsttime, timeFormatter);
        LocalTime overEnd = LocalTime.parse(ovedtime, timeFormatter);
        LocalTime nightStart = LocalTime.parse(ngsttime, timeFormatter);
        LocalTime nightEnd = LocalTime.parse(ngedtime, timeFormatter);
        // 휴식(점심)시간
        LocalTime restStart = LocalTime.parse(startRestTime, timeFormatter);
        LocalTime restEnd = LocalTime.parse(endRestTime, timeFormatter);

        //정상근무 계산
        BigDecimal normalTime = calculateTimeOverlap(startTime, endTime, normalStart, normalEnd, restStart, restEnd);

        // 연장 근무 시간 계산
        BigDecimal overTime = calculateTimeOverlap(startTime, endTime, overStart, overEnd, restStart, restEnd);

        // 야간 근무 시간 계산 (00:00을 기준으로 넘어갈 경우 처리)
        BigDecimal nightTime;
        if (nightEnd.isBefore(nightStart)) {
            // 다음날로 넘어갈 때
            BigDecimal nightPart1 = calculateTimeOverlap(startTime, endTime, nightStart, LocalTime.MAX, restStart, restEnd);
            BigDecimal nightPart2 = calculateTimeOverlap(startTime, endTime, LocalTime.MIN, nightEnd, restStart, restEnd);
            nightTime = nightPart1.add(nightPart2);
        } else {
            nightTime = calculateTimeOverlap(startTime, endTime, nightStart, nightEnd, restStart, restEnd);
        }
        // 총 근무 시간
        BigDecimal totalTime = normalTime.add(overTime).add(nightTime);

        entity.setId(tbPb201Pk);
        entity.setWorkyn(workyn);
        entity.setEndtime(formattedCurrentTime);
        /* 퇴근 비고는 out_remark 로. 예전에는 remark 를 덮었는데 화면이 remark 를 보내지
           않아 사실상 null 로 지워졌다 — 출근 비고나 일별근태에서 적은 값이 사라졌다. */
        entity.setOutRemark(cut50(remark));
        entity.setInflag(inFlag);
        if (entity.getHoliyn().equals("0")) {
            if (isFlexibleWork) {
                // 🔥 유연근무자 전용 계산 (출퇴근 기준)
                BigDecimal flexibleTime = calculateFlexibleWorkTime(
                        startTime, endTime, restStart, restEnd
                );

                entity.setWorktime(flexibleTime);
                entity.setNomaltime(flexibleTime);
                entity.setOvertime(BigDecimal.ZERO);
                entity.setNighttime(BigDecimal.ZERO);

                log.info("유연근무자 근무시간 계산(출퇴근 기준): {}", flexibleTime);
            } else {
                // 일반 근무자 로직
                entity.setWorktime(totalTime);
                entity.setNomaltime(normalTime);
                entity.setOvertime(overTime);
                entity.setNighttime(nightTime);
            }
        } else {
            // 휴일 근무자 로직
            entity.setWorktime(totalTime);
            entity.setHolitime(totalTime);
        }
        entity.setJotime(jotFlag);
        result.message = "퇴근처리가 마무리되었습니다.";
        try {
            result.data = tbPb201Repository.save(entity);
        } catch (Exception e) {
            throw new RuntimeException(e);

        }
        return result;
    }
    // 유연근무자 근무시간 계산
    private BigDecimal calculateFlexibleWorkTime(
            LocalTime start,
            LocalTime end,
            LocalTime restStart,
            LocalTime restEnd) {

        long totalMinutes;

        // 자정 넘어가는 경우
        if (end.isBefore(start)) {
            totalMinutes =
                    Duration.between(start, LocalTime.MAX).toMinutes()
                            + Duration.between(LocalTime.MIN, end).toMinutes()
                            + 1;
        } else {
            totalMinutes = Duration.between(start, end).toMinutes();
        }

        long restMinutes = calculateRestOverlapMinutes(start, end, restStart, restEnd);

        long workMinutes = Math.max(totalMinutes - restMinutes, 0);

        return BigDecimal.valueOf(workMinutes)
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN);
    }

    // 휴식시간 계산
    private long calculateRestOverlapMinutes(
            LocalTime start,
            LocalTime end,
            LocalTime restStart,
            LocalTime restEnd) {

        LocalTime overlapStart = start.isAfter(restStart) ? start : restStart;
        LocalTime overlapEnd   = end.isBefore(restEnd) ? end : restEnd;

        if (overlapEnd.isAfter(overlapStart)) {
            return Duration.between(overlapStart, overlapEnd).toMinutes();
        }
        return 0;
    }

    // 좌표 -> 주소 변환 메서드
    @PostMapping("/switchAddress")
    public AjaxResult switchAddress(@RequestParam("lat") String lat,
                                    @RequestParam("lon") String lon) {
        AjaxResult result = new AjaxResult();

        try {
            String apiKey = "782DA4E1-4DC4-3B19-8519-2E2AE8EB2926"; // 공백 주의
            String apiUrl = "https://api.vworld.kr/req/address?service=address&request=getAddress" +
                    "&key=" + apiKey +
                    "&format=json&type=both&crs=epsg:4326&point=" + lon + "," + lat;


            RestTemplate restTemplate = new RestTemplate();
            String response = restTemplate.getForObject(apiUrl, String.class);
            //System.out.println("VWorld response: " + response);

            ObjectMapper mapper = new ObjectMapper();
            JsonNode root = mapper.readTree(response);

            JsonNode responseObj = root.path("response");
            JsonNode resultArray = responseObj.path("result");

            if (resultArray.isArray() && !resultArray.isEmpty()) {
                String address = resultArray.get(0).path("text").asText();
                result.success = true;
                result.message = "주소 변환 성공";
                result.data = address;
            } else {
                result.success = false;
                result.message = "주소를 찾을 수 없습니다.";
            }

        } catch (Exception e) {
            result.success=false;
            result.message="API 호출 오류: " + e.getMessage();
        }

        return result;
    }


    // 시간대별 근무시간 계산 메서드 (휴식 시간 제외)
    /**
     * 좌표를 컬럼(varchar 30)에 넣을 수 있게 다듬는다.
     *
     * 화면이 못 잡은 좌표를 문자열 "null" 로 보내는 경우가 있다 (JS 의 null 이 그대로 폼에 실린다).
     * 그게 저장되면 지도에서 좌표가 있는 것으로 오인된다. 빈 값은 null 로 둔다.
     */
    private static String gpsCoord(String v) {
        if (v == null) return null;
        String s = v.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s) || "undefined".equalsIgnoreCase(s)) return null;
        return s.length() > 30 ? s.substring(0, 30) : s;
    }

    /** 주소 컬럼이 100자다. 빈 값은 null 로 둔다 (지도에서 주소가 있는 것으로 오인되지 않게) */
    private static String addr(String v) {
        if (v == null) return null;
        String s = v.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        return s.length() > 100 ? s.substring(0, 100) : s;
    }

    /** 비고 컬럼이 50자다. 넘치면 저장 시점에 터지므로 잘라 넣는다 */
    private static String cut50(String v) {
        if (v == null) return null;
        String s = v.trim();
        if (s.isEmpty()) return null;
        return s.length() > 50 ? s.substring(0, 50) : s;
    }

    public static BigDecimal calculateTimeOverlap(LocalTime start, LocalTime end, LocalTime rangeStart, LocalTime rangeEnd, LocalTime restStart, LocalTime restEnd) {
        // 시간대 겹침 계산
        LocalTime actualStart = start.isBefore(rangeStart) ? rangeStart : start;
        LocalTime actualEnd = end.isAfter(rangeEnd) ? rangeEnd : end;

        // 정상 근무 시간이 있을 경우에만 처리
        if (actualStart.isBefore(actualEnd)) {
            // 휴식 시간 체크
            Duration workDuration = Duration.between(actualStart, actualEnd);

            // 근무 시간이 휴식 시간과 겹치는 경우
            if (!(restEnd.isBefore(actualStart) || restStart.isAfter(actualEnd))) {
                // 겹치는 시간 계산
                LocalTime restOverlapStart = actualStart.isBefore(restStart) ? restStart : actualStart;
                LocalTime restOverlapEnd = actualEnd.isAfter(restEnd) ? restEnd : actualEnd;

                if (restOverlapStart.isBefore(restOverlapEnd)) {
                    Duration restDuration = Duration.between(restOverlapStart, restOverlapEnd);
                    workDuration = workDuration.minus(restDuration);
                }
            }

            // 소수점 2자리까지 반올림
            double hours = workDuration.toMinutes() / 60.0;
            double intPart = Math.floor(hours);
            double fractional = hours - intPart;

            double adjusted;
            if (fractional == 0.0 || fractional == 0.5) {
                adjusted = intPart + fractional;
            } else if (fractional < 0.5) {
                adjusted = intPart;
            } else {
                adjusted = intPart + 0.5;
            }

            return BigDecimal.valueOf(adjusted).setScale(1, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO;
    }
}
