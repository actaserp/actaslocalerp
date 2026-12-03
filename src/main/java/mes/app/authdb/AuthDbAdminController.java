package mes.app.authdb;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.extern.slf4j.Slf4j;
import mes.domain.entity.User;
import mes.domain.model.AjaxResult;

/**
 * 인증DB 관리 화면 (wm_auth_db) API  -  admin 계정 / 슈퍼유저만 사용 가능
 *
 *   GET  /api/system/auth_db/conn/read        접속정보 목록
 *   POST /api/system/auth_db/conn/save        접속정보 등록 / 수정
 *   GET  /api/system/auth_db/lock/read        OTP 잠금 현황
 *   POST /api/system/auth_db/lock/unlock      잠금 해제 (사유 필수, 이력 기록)
 *   GET  /api/system/auth_db/unlock_log/read  해제 이력
 */
@Slf4j
@RestController
@RequestMapping("/api/system/auth_db")
public class AuthDbAdminController {

	@Autowired
	private AuthDbAdminService service;

	// ------------------------------------------------------------------
	// 접속정보
	// ------------------------------------------------------------------
	@GetMapping("/conn/read")
	public AjaxResult readConn(
			@RequestParam(value = "sys_type", required = false) String sysType,
			@RequestParam(value = "keyword", required = false) String keyword,
			Authentication auth) {
		AjaxResult result = new AjaxResult();
		if (!isAdmin(auth)) return deny(result);
		try {
			result.data = service.getConnList(sysType, keyword);
		} catch (Exception e) {
			log.error("인증DB 접속정보 조회 오류", e);
			fail(result, "조회 중 오류가 발생했습니다.");
		}
		return result;
	}

	@PostMapping("/conn/save")
	public AjaxResult saveConn(
			@RequestParam(value = "conn_id", required = false) Integer connId,
			@RequestParam(value = "sys_type", required = false) String sysType,
			@RequestParam(value = "comp_cd", required = false) String compCd,
			@RequestParam(value = "comp_nm", required = false) String compNm,
			@RequestParam(value = "host_ip", required = false) String hostIp,
			@RequestParam(value = "port", required = false) Integer port,
			@RequestParam(value = "db_name", required = false) String dbName,
			@RequestParam(value = "login_id", required = false) String loginId,
			@RequestParam(value = "login_pw", required = false) String loginPw,
			@RequestParam(value = "use_yn", required = false) String useYn,
			@RequestParam(value = "remark", required = false) String remark,
			Authentication auth) {

		AjaxResult result = new AjaxResult();
		if (!isAdmin(auth)) return deny(result);

		boolean isNew = (connId == null);
		if (isNew && blank(sysType)) return fail(result, "구분을 선택하세요.");
		if (isNew && blank(compCd))  return fail(result, "업체코드를 입력하세요.");
		if (blank(hostIp))           return fail(result, "IP를 입력하세요.");
		if (port == null || port < 1 || port > 65535) return fail(result, "포트를 확인하세요. (1~65535)");
		if (blank(loginId))          return fail(result, "접속 ID를 입력하세요.");
		if (isNew && blank(loginPw)) return fail(result, "비밀번호를 입력하세요.");

		Map<String, Object> d = new HashMap<>();
		d.put("sys_type", sysType);
		d.put("comp_cd", compCd);
		d.put("comp_nm", compNm);
		d.put("host_ip", hostIp);
		d.put("port", port);
		d.put("db_name", dbName);
		d.put("login_id", loginId);
		d.put("login_pw", loginPw);
		d.put("use_yn", useYn);
		d.put("remark", remark);

		try {
			int cnt;
			if (isNew) {
				if (service.existsConn(sysType, compCd)) {
					return fail(result, "이미 등록된 구분/업체코드입니다.");
				}
				cnt = service.insertConn(d);
			} else {
				cnt = service.updateConn(connId, d);
			}
			if (cnt < 1) return fail(result, "저장되지 않았습니다. (서버 로그 확인)");

			log.info("[인증DB 관리] {} {}/{} by {}", isNew ? "등록" : "수정",
					sysType, compCd, userLabel(auth));
		} catch (Exception e) {
			log.error("인증DB 접속정보 저장 오류", e);
			return fail(result, "저장 중 오류가 발생했습니다.");
		}
		return result;
	}

	// ------------------------------------------------------------------
	// OTP 잠금
	// ------------------------------------------------------------------
	@GetMapping("/lock/read")
	public AjaxResult readLock(
			@RequestParam(value = "only_locked", required = false, defaultValue = "false") boolean onlyLocked,
			Authentication auth) {
		AjaxResult result = new AjaxResult();
		if (!isAdmin(auth)) return deny(result);
		try {
			result.data = service.getLockList(onlyLocked);
		} catch (Exception e) {
			log.error("OTP 잠금 현황 조회 오류", e);
			fail(result, "조회 중 오류가 발생했습니다.");
		}
		return result;
	}

	@PostMapping("/lock/unlock")
	public AjaxResult unlock(
			@RequestParam(value = "sys_type", required = false) String sysType,
			@RequestParam(value = "comp_cd", required = false) String compCd,
			@RequestParam(value = "client_ip", required = false) String clientIp,
			@RequestParam(value = "scope", required = false, defaultValue = "ip") String scope,
			@RequestParam(value = "reason", required = false) String reason,
			@RequestParam(value = "requester", required = false) String requester,
			Authentication auth) {

		AjaxResult result = new AjaxResult();
		if (!isAdmin(auth)) return deny(result);

		if (blank(sysType) || blank(compCd)) return fail(result, "해제할 대상을 선택하세요.");
		if (blank(reason) || reason.trim().length() < 2) return fail(result, "해제 사유를 입력하세요.");
		if (reason.trim().length() > 500) return fail(result, "해제 사유는 500자 이내로 입력하세요.");
		boolean allPc = "all".equals(scope);
		if (!allPc && blank(clientIp)) return fail(result, "해제할 PC(IP)를 선택하세요.");

		String by = userLabel(auth);
		int cnt = service.unlock(sysType, compCd, allPc ? "" : clientIp, reason, requester, by);
		if (cnt < 0) return fail(result, "해제 중 오류가 발생했습니다. (서버 로그 확인)");

		log.info("[OTP 잠금해제] {}/{} ip={} {}건 by {} 사유={}", sysType, compCd,
				allPc ? "전체" : clientIp, cnt, by, reason);
		result.data = cnt;
		result.message = cnt + "건 해제되었습니다.";
		return result;
	}

	@GetMapping("/unlock_log/read")
	public AjaxResult readUnlockLog(
			@RequestParam(value = "date_from", required = false) String dateFrom,
			@RequestParam(value = "date_to", required = false) String dateTo,
			Authentication auth) {
		AjaxResult result = new AjaxResult();
		if (!isAdmin(auth)) return deny(result);
		try {
			LocalDate to = blank(dateTo) ? LocalDate.now() : LocalDate.parse(dateTo.trim());
			LocalDate from = blank(dateFrom) ? to.minusMonths(1) : LocalDate.parse(dateFrom.trim());
			result.data = service.getUnlockLog(from.toString(), to.toString());
		} catch (Exception e) {
			log.error("해제 이력 조회 오류", e);
			fail(result, "조회 중 오류가 발생했습니다. (날짜 형식 YYYY-MM-DD)");
		}
		return result;
	}

	// ------------------------------------------------------------------
	/** admin 계정 또는 슈퍼유저만 허용 */
	private static boolean isAdmin(Authentication auth) {
		if (auth == null || !(auth.getPrincipal() instanceof User)) return false;
		User u = (User) auth.getPrincipal();
		return "admin".equals(u.getUsername()) || Boolean.TRUE.equals(u.getSuperUser());
	}

	/** 이력용 처리자 표시 : 이름(아이디) */
	private static String userLabel(Authentication auth) {
		User u = (User) auth.getPrincipal();
		String name = null;
		try {
			name = u.getUserProfile() != null ? u.getUserProfile().getName() : null;
		} catch (Exception ignore) {
			// 프로필 없는 계정
		}
		return (name == null || name.isEmpty()) ? u.getUsername() : name + "(" + u.getUsername() + ")";
	}

	private static AjaxResult deny(AjaxResult r) {
		return fail(r, "권한이 없습니다. (관리자 전용)");
	}

	private static AjaxResult fail(AjaxResult r, String msg) {
		r.success = false;
		r.message = msg;
		return r;
	}

	private static boolean blank(String s) {
		return s == null || s.trim().isEmpty();
	}
}
