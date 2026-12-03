package mes.app.authdb;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;

import mes.domain.services.SqlRunner;

/**
 * 인증 DB(auth.conn_info)에서 구분 + 업체코드로 외부 시스템 접속 정보를 조회하고,
 * OTP 실패/잠금(auth.otp_fail)을 관리한다.
 * auth.* 는 사업장(spjangcd) 구분이 없는 공통 테이블.
 */
@Service
public class AuthConnService {

	@Autowired
	SqlRunner sqlRunner;

	/** 패스워드 / OTP 키 복호화 키 (환경변수 AUTH_ENC_KEY) */
	@Value("${auth.enc-key:}")
	private String encKey;

	/** OTP 허용 실패 횟수 */
	@Value("${auth.otp.max-fail:5}")
	private int maxFail;

	/** 잠금 시간(분) */
	@Value("${auth.otp.lock-minutes:30}")
	private int lockMinutes;

	/**
	 * 고정 OTP (예: 0000). 값이 있으면 OTP 앱 대신 이 번호로 확인.
	 * 비워두면 업체별 OTP 앱(TOTP) 방식으로 확인.
	 */
	@Value("${auth.otp.fixed-code:}")
	private String fixedOtp;

	public String getFixedOtp() { return fixedOtp == null ? "" : fixedOtp.trim(); }
	public int getMaxFail() { return maxFail; }
	public int getLockMinutes() { return lockMinutes; }

	/**
	 * @return sys_type, comp_cd, comp_nm, host_ip, port, db_name, login_id, login_pw, otp_secret (0 또는 1건)
	 */
	public List<Map<String, Object>> getConnInfo(String sysType, String compCd) {
		if (encKey == null || encKey.isEmpty()) {
			throw new IllegalStateException("auth.enc-key(AUTH_ENC_KEY) 가 설정되지 않았습니다.");
		}
		MapSqlParameterSource p = param(sysType, compCd, null);
		p.addValue("enc_key", encKey);

		String sql = """
				select sys_type, comp_cd, comp_nm, host_ip, port, db_name, login_id, login_pw, otp_secret
				  from auth.fn_get_conn(:sys_type, :comp_cd, :enc_key)
				""";
		return required(this.sqlRunner.getRows(sql, p));
	}

	/** 잠금 상태 (기록 없으면 null) : fail_cnt, locked_until, locked */
	public Map<String, Object> getOtpStatus(String sysType, String compCd, String ip) {
		String sql = """
				select fail_cnt, locked_until, locked
				  from auth.fn_otp_status(:sys_type, :comp_cd, :ip)
				""";
		List<Map<String, Object>> rows = required(this.sqlRunner.getRows(sql, param(sysType, compCd, ip)));
		return rows.isEmpty() ? null : rows.get(0);
	}

	/** 실패 기록 → fail_cnt, locked_until (잠기면 locked_until 값 있음) */
	public Map<String, Object> otpFail(String sysType, String compCd, String ip) {
		MapSqlParameterSource p = param(sysType, compCd, ip);
		p.addValue("max_fail", maxFail);
		p.addValue("lock_min", lockMinutes);
		String sql = """
				select fail_cnt, locked_until
				  from auth.fn_otp_fail(:sys_type, :comp_cd, :ip, :max_fail, :lock_min)
				""";
		return required(this.sqlRunner.getRows(sql, p)).get(0);
	}

	/** 성공 → 실패 기록 삭제 */
	public void otpSuccess(String sysType, String compCd, String ip) {
		String sql = "select auth.fn_otp_success(:sys_type, :comp_cd, :ip) as cnt";
		required(this.sqlRunner.getRows(sql, param(sysType, compCd, ip)));
	}

	private static MapSqlParameterSource param(String sysType, String compCd, String ip) {
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("sys_type", sysType);
		p.addValue("comp_cd", compCd);
		p.addValue("ip", ip);
		return p;
	}

	/** SqlRunner.getRows 는 오류 시 예외 대신 null 을 리턴하므로 여기서 오류로 처리 */
	private static List<Map<String, Object>> required(List<Map<String, Object>> rows) {
		if (rows == null) {
			throw new IllegalStateException("인증 DB 조회 실패 (서버 로그 확인)");
		}
		return rows;
	}
}
