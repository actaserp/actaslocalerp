package mes.app.authdb;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.extern.slf4j.Slf4j;

/**
 * 인증 DB 접속정보 API (파워빌더 연동, OTP 필수)
 *
 *   GET /auth/{sysType}/{compCd}               -> JSON
 *   GET /auth/{sysType}/{compCd}?format=text   -> 파워빌더용 텍스트 : IP|PORT|DB명|ID|PW
 *
 *   요청 헤더 : X-API-Key  (환경변수 AUTH_API_KEY)
 *              X-OTP      (OTP 번호 - auth.otp.fixed-code 설정 시 고정 번호, 없으면 OTP 앱 6자리)
 *
 *   응답 코드
 *     200  성공
 *     400  OTP 번호 없음            (실패 횟수에 포함 안 됨)
 *     401  API 키 오류
 *     403  OTP 번호 틀림              (다시 입력 가능)
 *     404  구분/업체코드 데이터 없음
 *     428  OTP 미등록 업체 (auth.fn_set_otp 로 발급 필요)
 *     423  잠금 (OTP 5회 실패 → 30분, 관리자는 auth.fn_otp_unlock 으로 해제)
 *     500  서버 오류
 *
 *   잠금 단위 : 업체 + 요청 PC IP
 *
 * SecurityConfiguration 에 "/auth/**" permitAll 추가됨. (/api/** 가 아니라 SpjangSecurityInterceptor 대상 아님)
 */
@Slf4j
@RestController
@RequestMapping("/auth")
public class AuthConnController {

	private static final MediaType TEXT_UTF8 =
			new MediaType("text", "plain", StandardCharsets.UTF_8);

	private final AuthConnService service;

	@Value("${auth.api-key:}")
	private String apiKey;

	public AuthConnController(AuthConnService service) {
		this.service = service;
	}

	@GetMapping("/{sysType}/{compCd}")
	public ResponseEntity<?> getConn(
			@PathVariable("sysType") String sysType,
			@PathVariable("compCd") String compCd,
			@RequestParam(value = "format", defaultValue = "json") String format,
			@RequestHeader(value = "X-API-Key", required = false) String reqKey,
			@RequestHeader(value = "X-OTP", required = false) String otp,
			HttpServletRequest request) {

		// server.forward-headers-strategy=framework → 프록시 뒤에서도 실제 PC IP
		String ip = request.getRemoteAddr();
		log.info("[인증요청] {}/{} ip={}", sysType, compCd, ip);

		if (!validKey(reqKey)) {
			log.warn("[인증실패] {}/{} ip={} → API 키 오류(401)", sysType, compCd, ip);
			return error(HttpStatus.UNAUTHORIZED, "API 키가 올바르지 않습니다.", format);
		}

		try {
			// 1. 잠금 확인
			Map<String, Object> st = service.getOtpStatus(sysType, compCd, ip);
			if (st != null && Boolean.TRUE.equals(st.get("locked"))) {
				log.warn("[인증실패] {}/{} ip={} → 잠금 상태(423)", sysType, compCd, ip);
				return error(HttpStatus.LOCKED, lockedMsg(st.get("locked_until")), format);
			}

			// 2. 업체 조회
			List<Map<String, Object>> rows = service.getConnInfo(sysType, compCd);
			if (rows.isEmpty()) {
				log.warn("[인증실패] {}/{} ip={} → 등록 안 된 업체(404)", sysType, compCd, ip);
				return error(HttpStatus.NOT_FOUND, "등록되지 않은 업체입니다: " + sysType + "/" + compCd, format);
			}
			Map<String, Object> r = rows.get(0);   // (구분, 업체코드) 유니크 → 1건

			// 3. OTP 확인
			//    auth.otp.fixed-code 가 있으면 고정 번호(예: 0000), 없으면 업체별 OTP 앱(TOTP)
			String fixedOtp = service.getFixedOtp();
			boolean fixedMode = !fixedOtp.isEmpty();
			String secret = (String) r.get("otp_secret");
			if (!fixedMode && (secret == null || secret.isEmpty())) {
				return error(HttpStatus.PRECONDITION_REQUIRED, "OTP 가 등록되지 않은 업체입니다. 관리자에게 문의하세요.", format);
			}
			if (otp == null || otp.trim().isEmpty()) {
				log.warn("[인증실패] {}/{} ip={} → OTP 없음(400)", sysType, compCd, ip);
				return error(HttpStatus.BAD_REQUEST, "OTP 번호를 입력하세요.", format);
			}
			boolean otpOk = fixedMode
					? MessageDigest.isEqual(fixedOtp.getBytes(StandardCharsets.UTF_8),
							otp.trim().getBytes(StandardCharsets.UTF_8))
					: OtpUtil.verify(secret, otp);
			if (!otpOk) {
				Map<String, Object> f = service.otpFail(sysType, compCd, ip);
				log.warn("[인증실패] {}/{} ip={} → OTP 틀림 {}회(403/423)", sysType, compCd, ip, f.get("fail_cnt"));
				if (f.get("locked_until") != null) {
					return error(HttpStatus.LOCKED, lockedMsg(f.get("locked_until")), format);
				}
				int left = service.getMaxFail() - ((Number) f.get("fail_cnt")).intValue();
				return error(HttpStatus.FORBIDDEN, "OTP 번호가 틀렸습니다. (남은 횟수 " + Math.max(left, 0) + "회)", format);
			}

			// 4. 성공
			service.otpSuccess(sysType, compCd, ip);
			log.info("[인증성공] {}/{} ip={} → {}:{}/{}", sysType, compCd, ip,
					r.get("host_ip"), r.get("port"), r.get("db_name"));

			// 파워빌더 9/10 은 JSON 파서가 없어서 구분자 텍스트로 리턴 (PW 를 맨 뒤에)
			if ("text".equalsIgnoreCase(format)) {
				String body = nvl(r.get("host_ip")) + "|" + nvl(r.get("port")) + "|"
						+ nvl(r.get("db_name")) + "|" + nvl(r.get("login_id")) + "|"
						+ nvl(r.get("login_pw"));
				return ResponseEntity.ok().contentType(TEXT_UTF8).body(body);
			}

			Map<String, Object> body = new LinkedHashMap<>();
			body.put("sys_type", r.get("sys_type"));
			body.put("comp_cd", r.get("comp_cd"));
			body.put("comp_nm", r.get("comp_nm"));
			body.put("ip", r.get("host_ip"));
			body.put("port", r.get("port"));
			body.put("db_name", r.get("db_name"));
			body.put("login_id", r.get("login_id"));
			body.put("password", r.get("login_pw"));
			return ResponseEntity.ok(body);

		} catch (Exception e) {
			log.error("인증 DB 조회 오류 sysType={}, compCd={}, ip={}", sysType, compCd, ip, e);
			return error(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류입니다. 관리자에게 문의하세요.", format);
		}
	}

	private String lockedMsg(Object lockedUntil) {
		String until = "";
		if (lockedUntil instanceof Date) {
			until = new SimpleDateFormat("HH:mm").format((Date) lockedUntil) + " 이후 ";
		}
		return "OTP " + service.getMaxFail() + "회 실패로 잠겼습니다. " + until
				+ "다시 시도하거나 관리자에게 해제를 요청하세요.";
	}

	private static String nvl(Object o) {
		return o == null ? "" : String.valueOf(o);
	}

	/** 고정 시간 비교 (키 미설정 시 모두 거부) */
	private boolean validKey(String reqKey) {
		if (reqKey == null || apiKey == null || apiKey.isEmpty()) return false;
		return MessageDigest.isEqual(
				reqKey.getBytes(StandardCharsets.UTF_8),
				apiKey.getBytes(StandardCharsets.UTF_8));
	}

	private ResponseEntity<?> error(HttpStatus status, String msg, String format) {
		if ("text".equalsIgnoreCase(format)) {
			return ResponseEntity.status(status).contentType(TEXT_UTF8).body(msg);
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", msg);
		return ResponseEntity.status(status).body(body);
	}
}
