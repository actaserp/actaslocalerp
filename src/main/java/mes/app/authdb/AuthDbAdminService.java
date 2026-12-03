package mes.app.authdb;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;

import mes.domain.services.SqlRunner;

/**
 * 인증DB 관리 화면 (wm_auth_db) 서비스
 *   - 접속정보 목록 / 등록 / 수정 (비밀번호는 화면에 내려주지 않음)
 *   - OTP 잠금 현황 / 사유 필수 해제 / 해제 이력
 * auth.* 는 사업장(spjangcd) 구분이 없는 공통 테이블 → skip_tenant_check
 */
@Service
public class AuthDbAdminService {

	@Autowired
	SqlRunner sqlRunner;

	@Value("${auth.enc-key:}")
	private String encKey;

	// ------------------------------------------------------------------
	// 접속정보
	// ------------------------------------------------------------------
	public List<Map<String, Object>> getConnList(String sysType, String keyword) {
		String sql = """
				select /* skip_tenant_check */
				       conn_id, sys_type, comp_cd, comp_nm, host_ip, port, db_name, login_id,
				       use_yn, remark,
				       case when otp_secret is null then 'N' else 'Y' end as otp_yn,
				       to_char(updated_at, 'YYYY-MM-DD HH24:MI') as updated_at
				  from auth.conn_info
				 where (:sys_type = '' or sys_type = upper(:sys_type))
				   and (:keyword = '' or comp_cd ilike '%' || :keyword || '%' or comp_nm ilike '%' || :keyword || '%')
				 order by sys_type, comp_cd
				""";
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("sys_type", nvl(sysType));
		p.addValue("keyword", nvl(keyword));
		return required(sqlRunner.getRows(sql, p));
	}

	public boolean existsConn(String sysType, String compCd) {
		String sql = """
				select /* skip_tenant_check */ count(*) as cnt
				  from auth.conn_info
				 where sys_type = upper(trim(:sys_type)) and comp_cd = upper(trim(:comp_cd))
				""";
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("sys_type", nvl(sysType));
		p.addValue("comp_cd", nvl(compCd));
		List<Map<String, Object>> rows = required(sqlRunner.getRows(sql, p));
		return ((Number) rows.get(0).get("cnt")).longValue() > 0;
	}

	/** 신규 등록 (비밀번호 필수) → 등록 건수 */
	public int insertConn(Map<String, Object> d) {
		requireKey();
		String sql = """
				insert /* skip_tenant_check */ into auth.conn_info
				       (sys_type, comp_cd, comp_nm, host_ip, port, db_name, login_id, login_pw, use_yn, remark)
				values (:sys_type, :comp_cd, :comp_nm, :host_ip, :port, :db_name, :login_id,
				        pgp_sym_encrypt(:login_pw, :enc_key), :use_yn, :remark)
				""";
		MapSqlParameterSource p = connParam(d);
		p.addValue("enc_key", encKey);
		return sqlRunner.execute(sql, p);
	}

	/** 수정 (구분/업체코드 변경 불가, 비밀번호는 입력했을 때만 변경) → 수정 건수 */
	public int updateConn(int connId, Map<String, Object> d) {
		requireKey();
		String pw = nvl((String) d.get("login_pw"));
		String sql = """
				update /* skip_tenant_check */ auth.conn_info
				   set comp_nm  = :comp_nm,
				       host_ip  = :host_ip,
				       port     = :port,
				       db_name  = :db_name,
				       login_id = :login_id,
				       login_pw = case when :pw_change then pgp_sym_encrypt(:login_pw, :enc_key) else login_pw end,
				       use_yn   = :use_yn,
				       remark   = :remark
				 where conn_id = :conn_id
				""";
		MapSqlParameterSource p = connParam(d);
		p.addValue("conn_id", connId);
		p.addValue("pw_change", !pw.isEmpty());
		p.addValue("enc_key", encKey);
		return sqlRunner.execute(sql, p);
	}

	private static MapSqlParameterSource connParam(Map<String, Object> d) {
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("sys_type", nvl((String) d.get("sys_type")).toUpperCase());
		p.addValue("comp_cd", nvl((String) d.get("comp_cd")).toUpperCase());
		p.addValue("comp_nm", nvl((String) d.get("comp_nm")));
		p.addValue("host_ip", nvl((String) d.get("host_ip")));
		p.addValue("port", d.get("port"));
		p.addValue("db_name", nvl((String) d.get("db_name")));
		p.addValue("login_id", nvl((String) d.get("login_id")));
		p.addValue("login_pw", nvl((String) d.get("login_pw")));
		p.addValue("use_yn", "N".equals(d.get("use_yn")) ? "N" : "Y");
		p.addValue("remark", nvl((String) d.get("remark")));
		return p;
	}

	// ------------------------------------------------------------------
	// OTP 잠금
	// ------------------------------------------------------------------
	public List<Map<String, Object>> getLockList(boolean onlyLocked) {
		String sql = """
				select /* skip_tenant_check */
				       sys_type, comp_cd, comp_nm, client_ip, fail_cnt, state,
				       to_char(locked_until, 'YYYY-MM-DD HH24:MI') as locked_until,
				       to_char(last_fail_at, 'YYYY-MM-DD HH24:MI:SS') as last_fail_at
				  from auth.v_otp_lock
				 where (:only_locked = false or state = '잠금')
				 order by last_fail_at desc
				""";
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("only_locked", onlyLocked);
		return required(sqlRunner.getRows(sql, p));
	}

	/** 사유 필수 해제 (이력 기록) → 해제 건수, 오류 시 -1 */
	public int unlock(String sysType, String compCd, String ip, String reason, String requester, String unlockedBy) {
		String sql = """
				select /* skip_tenant_check */
				       auth.fn_otp_unlock_log(:sys_type, :comp_cd, :ip, :reason, :requester, :unlocked_by) as cnt
				""";
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("sys_type", nvl(sysType));
		p.addValue("comp_cd", nvl(compCd));
		p.addValue("ip", nvl(ip));
		p.addValue("reason", nvl(reason));
		p.addValue("requester", nvl(requester));
		p.addValue("unlocked_by", nvl(unlockedBy));
		List<Map<String, Object>> rows = sqlRunner.getRows(sql, p);
		if (rows == null || rows.isEmpty()) return -1;
		return ((Number) rows.get(0).get("cnt")).intValue();
	}

	public List<Map<String, Object>> getUnlockLog(String dateFrom, String dateTo) {
		String sql = """
				select /* skip_tenant_check */
				       l.log_id,
				       to_char(l.unlocked_at, 'YYYY-MM-DD HH24:MI:SS') as unlocked_at,
				       l.sys_type, l.comp_cd, c.comp_nm, l.client_ip, l.fail_cnt,
				       to_char(l.locked_until, 'YYYY-MM-DD HH24:MI') as locked_until,
				       l.reason, l.requester, l.unlocked_by
				  from auth.otp_unlock_log l
				  left join auth.conn_info c on c.sys_type = l.sys_type and c.comp_cd = l.comp_cd
				 where l.unlocked_at >= cast(:date_from as date)
				   and l.unlocked_at <  cast(:date_to as date) + 1
				 order by l.unlocked_at desc
				 limit 1000
				""";
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("date_from", dateFrom);
		p.addValue("date_to", dateTo);
		return required(sqlRunner.getRows(sql, p));
	}

	// ------------------------------------------------------------------
	private void requireKey() {
		if (encKey == null || encKey.isEmpty()) {
			throw new IllegalStateException("auth.enc-key(AUTH_ENC_KEY) 가 설정되지 않았습니다.");
		}
	}

	private static String nvl(String s) {
		return s == null ? "" : s.trim();
	}

	/** SqlRunner.getRows 는 오류 시 예외 대신 null 을 리턴 */
	private static List<Map<String, Object>> required(List<Map<String, Object>> rows) {
		if (rows == null) throw new IllegalStateException("인증 DB 조회 실패 (서버 로그 확인)");
		return rows;
	}
}
