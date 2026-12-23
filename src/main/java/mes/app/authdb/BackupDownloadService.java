package mes.app.authdb;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * 업체 DB 백업 파일 다운로드 (/auth/backup/**)
 *
 *   흐름 : PB 요청(업체코드 + DB 계정 확인) → NAS 가 대기 요청을 가져가 백업 파일 업로드
 *          → PB 는 받은 주소를 브라우저로 열기만 함 (대기 화면이 준비되면 자동 다운로드)
 *          → 받은 뒤 2시간 / 안 받으면 24시간 뒤 파일 자동 삭제
 *
 *   - 기존 /auth/{구분}/{업체코드} (AuthConnController) 는 건드리지 않는다. 조회 메서드만 재사용.
 *   - 요청/토큰/실패횟수는 메모리에만 보관한다 (DB·Redis 추가 없음). 톰캣 재시작 시 초기화.
 *   - DB 비밀번호는 로그에 남기지 않는다.
 */
@Slf4j
@Service
public class BackupDownloadService {

	public enum St { WAIT, SENDING, READY, DONE, FAIL }

	public static class Req {
		public String id, sysType, compCd, compNm, hostIp, dbName;
		public volatile St status = St.WAIT;
		public volatile String pageToken, token, fileName, msg;
		public volatile long createdAt, sendingAt, readyAt, usedAt, size;
	}

	private static class Fail {
		int cnt;
		long firstAt, lockedUntil;
	}

	private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_.\\-]{1,200}\\.bak");
	private static final SecureRandom RND = new SecureRandom();

	private final AuthConnService authConnService;

	private final Map<String, Req> reqs = new ConcurrentHashMap<>();
	private final Map<String, String> tokens = new ConcurrentHashMap<>();   // 다운로드 token -> reqId
	private final Map<String, String> pageTokens = new ConcurrentHashMap<>(); // 대기화면 token -> reqId
	private final Map<String, Integer> daily = new ConcurrentHashMap<>();   // 구분|업체|yyyy-MM-dd -> 건수
	private final Map<String, Fail> fails = new ConcurrentHashMap<>();      // 구분|업체 -> 실패

	@Value("${backup.download.dir:C:/backup_dl}")
	private String dir;
	/** nginx internal location (예: /_backup_dl/). 비우면 톰캣이 직접 파일 전송 */
	@Value("${backup.download.accel-prefix:}")
	private String accelPrefix;
	@Value("${backup.download.daily-limit:3}")
	private int dailyLimit;
	@Value("${backup.download.max-fail:5}")
	private int maxFail;
	@Value("${backup.download.lock-minutes:30}")
	private int lockMinutes;
	@Value("${backup.download.expire-hours:24}")
	private int expireHours;
	@Value("${backup.download.disk-cap-gb:20}")
	private long diskCapGb;
	@Value("${backup.download.max-file-gb:20}")
	private long maxFileGb;
	@Value("${backup.nas-key:}")
	private String nasKey;
	@Value("${backup.slack-webhook:}")
	private String slackWebhook;
	/** PB 에 돌려줄 주소 앞부분 (예: https://mes.actascld.co.kr). 비우면 요청 주소 기준 */
	@Value("${backup.download.public-base:}")
	private String publicBase;

	public BackupDownloadService(AuthConnService authConnService) {
		this.authConnService = authConnService;
	}

	public String getAccelPrefix() { return accelPrefix == null ? "" : accelPrefix.trim(); }
	public int getDailyLimit() { return dailyLimit; }
	public String getPublicBase() { return publicBase == null ? "" : publicBase.trim().replaceAll("/+$", ""); }

	// ------------------------------------------------------------------ 업체 확인

	public static class Verify {
		public boolean ok, locked;
		public long lockedUntil;
		public Map<String, Object> row;
	}

	/** 업체코드 + DB 아이디/비밀번호가 auth.conn_info 와 같은지 확인. 반복 실패 시 업체 단위로 잠금 */
	public synchronized Verify verify(String sysType, String compCd, String dbUser, String dbPass, String ip) {
		Verify v = new Verify();
		String key = sysType + "|" + compCd;
		long now = System.currentTimeMillis();

		Fail f = fails.get(key);
		if (f != null && f.lockedUntil > now) {
			v.locked = true;
			v.lockedUntil = f.lockedUntil;
			return v;
		}

		Map<String, Object> row = null;
		if (notEmpty(sysType) && notEmpty(compCd) && notEmpty(dbUser) && notEmpty(dbPass)) {
			List<Map<String, Object>> rows = authConnService.getConnInfo(sysType, compCd);
			if (!rows.isEmpty()) row = rows.get(0);
		}
		boolean ok = row != null
				&& same(String.valueOf(row.get("login_id")), dbUser)
				&& same(String.valueOf(row.get("login_pw")), dbPass);

		if (!ok) {
			long lockMs = lockMinutes * 60_000L;
			if (f == null || now - f.firstAt > lockMs) {
				f = new Fail();
				f.firstAt = now;
				fails.put(key, f);
			}
			f.cnt++;
			log.warn("[백업요청 실패] {}/{} ip={} 실패 {}회", sysType, compCd, ip, f.cnt);
			if (f.cnt >= maxFail) {
				f.lockedUntil = now + lockMs;
				v.locked = true;
				v.lockedUntil = f.lockedUntil;
				slack("🔴 백업 다운로드 잠금: " + key + " (인증 " + f.cnt + "회 실패, ip " + ip + ", "
						+ lockMinutes + "분)");
			}
			return v;
		}

		fails.remove(key);
		v.ok = true;
		v.row = row;
		return v;
	}

	// ------------------------------------------------------------------ 요청

	public static class Created {
		public Req req;
		public boolean limit;
	}

	/** 같은 업체의 진행 중 요청이 있으면 그걸 돌려주고, 없으면 새로 만든다 (하루 건수 제한) */
	public synchronized Created create(Map<String, Object> row, String ip) {
		Created c = new Created();
		String sysType = str(row.get("sys_type"));
		String compCd = str(row.get("comp_cd"));

		for (Req r : reqs.values()) {
			if (r.sysType.equals(sysType) && r.compCd.equals(compCd) && !expired(r)
					&& (r.status == St.WAIT || r.status == St.SENDING || r.status == St.READY)) {
				c.req = r;
				return c;
			}
		}

		String dkey = sysType + "|" + compCd + "|" + LocalDate.now();
		int cnt = daily.getOrDefault(dkey, 0);
		if (cnt >= dailyLimit) {
			c.limit = true;
			return c;
		}
		daily.put(dkey, cnt + 1);

		Req r = new Req();
		r.id = UUID.randomUUID().toString().replace("-", "");
		r.sysType = sysType;
		r.compCd = compCd;
		r.compNm = str(row.get("comp_nm"));
		r.hostIp = str(row.get("host_ip"));
		r.dbName = str(row.get("db_name"));
		r.createdAt = System.currentTimeMillis();
		r.pageToken = newToken();
		pageTokens.put(r.pageToken, r.id);
		reqs.put(r.id, r);
		c.req = r;

		log.info("[백업요청] {}/{} db={} ip={} id={}", sysType, compCd, r.dbName, ip, r.id);
		// 요청 알림은 보내지 않음 (잠금/실패만 Slack)
		return c;
	}

	/** 대기 화면 토큰으로 찾기 */
	public Req byPage(String pageToken) {
		String id = pageToken == null ? null : pageTokens.get(pageToken);
		return id == null ? null : get(id);
	}

	/** 앞에 기다리는 요청 수 */
	public int queueAhead(Req me) {
		int n = 0;
		for (Req r : reqs.values()) {
			if (r != me && (r.status == St.WAIT || r.status == St.SENDING) && r.createdAt < me.createdAt) n++;
		}
		return n;
	}

	public Req get(String id) {
		Req r = id == null ? null : reqs.get(id);
		return (r == null || expired(r)) ? null : r;
	}

	// ------------------------------------------------------------------ NAS

	public boolean validNasKey(String key) {
		return notEmpty(nasKey) && key != null && same(nasKey, key);
	}

	/** NAS 가 가져갈 대기 요청 (최대 3건). 다운로드 폴더가 꽉 찼으면 비워서 돌려준다 */
	public synchronized List<Req> pending() {
		List<Req> out = new ArrayList<>();
		long now = System.currentTimeMillis();

		for (Req r : reqs.values()) {   // 30분 넘게 업로드가 안 끝난 건은 실패 처리
			if (r.status == St.SENDING && now - r.sendingAt > 30 * 60_000L) {
				fail(r, "NAS 업로드 시간 초과");
			}
		}
		if (dirUsage() >= diskCapGb * 1024L * 1024 * 1024) {
			log.warn("[백업요청] 다운로드 폴더 용량 상한 도달 → 대기");
			return out;
		}
		reqs.values().stream()
				.filter(r -> r.status == St.WAIT && !expired(r))
				.sorted(Comparator.comparingLong(r -> r.createdAt))
				.limit(3)
				.forEach(r -> {
					r.status = St.SENDING;
					r.sendingAt = now;
					out.add(r);
				});
		return out;
	}

	/** NAS 업로드 저장 → READY + 일회용 토큰 발급 */
	public Req saveUpload(String id, String name, InputStream in) throws IOException {
		Req r = get(id);
		if (r == null || (r.status != St.SENDING && r.status != St.WAIT)) {
			throw new IllegalArgumentException("업로드할 수 없는 요청입니다.");
		}
		if (name == null || !SAFE_NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("파일 이름이 올바르지 않습니다.");
		}
		Path base = baseDir();
		Path part = base.resolve(r.id + ".part");
		Path done = base.resolve(r.id + ".bak");
		long max = maxFileGb * 1024L * 1024 * 1024;
		long total = 0;
		try (OutputStream out = Files.newOutputStream(part)) {
			byte[] buf = new byte[1024 * 1024];
			int n;
			while ((n = in.read(buf)) > 0) {
				total += n;
				if (total > max) throw new IOException("파일이 너무 큽니다.");
				out.write(buf, 0, n);
			}
		} catch (IOException e) {
			Files.deleteIfExists(part);
			throw e;
		}
		Files.move(part, done, StandardCopyOption.REPLACE_EXISTING);

		r.token = newToken();
		r.fileName = name;
		r.size = total;
		r.readyAt = System.currentTimeMillis();
		tokens.put(r.token, r.id);
		r.status = St.READY;
		log.info("[백업요청] 준비됨 {}/{} {} {}bytes id={}", r.sysType, r.compCd, name, total, r.id);
		return r;
	}

	public void nasFail(String id, String msg) {
		Req r = get(id);
		if (r != null) fail(r, msg == null ? "NAS 처리 실패" : msg);
	}

	private void fail(Req r, String msg) {
		r.status = St.FAIL;
		r.msg = msg;
		log.warn("[백업요청] 실패 {}/{} id={} {}", r.sysType, r.compCd, r.id, msg);
		slack("⚠️ 백업 다운로드 실패: " + r.compNm + " (" + r.sysType + "/" + r.compCd + ") " + msg);
	}

	// ------------------------------------------------------------------ 다운로드

	/** 다운로드 토큰 확인. 처음 받은 뒤 2시간 동안은 다시 받을 수 있음 (끊겼을 때 대비) */
	public Req useToken(String token) {
		String id = token == null ? null : tokens.get(token);
		Req r = id == null ? null : get(id);
		if (r == null || r.status != St.READY) return null;
		long now = System.currentTimeMillis();
		if (r.usedAt == 0) {
			r.usedAt = now;
			log.info("[백업요청] 다운로드 {}/{} id={}", r.sysType, r.compCd, r.id);
		} else if (now - r.usedAt > 2 * 3_600_000L) {
			return null;
		}
		return r;
	}

	public Path filePath(Req r) {
		return baseDir().resolve(r.id + ".bak");
	}

	// ------------------------------------------------------------------ 정리

	/** 10분마다 : 만료되었거나 받은 지 2시간 지난 파일 삭제 */
	@Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
	public void cleanup() {
		long now = System.currentTimeMillis();
		for (Req r : new ArrayList<>(reqs.values())) {
			boolean used = r.usedAt > 0 && now - r.usedAt > 2 * 3_600_000L;
			if (expired(r) || used || r.status == St.FAIL && now - r.createdAt > 3_600_000L) {
				try {
					Files.deleteIfExists(baseDir().resolve(r.id + ".bak"));
					Files.deleteIfExists(baseDir().resolve(r.id + ".part"));
				} catch (IOException e) {
					log.warn("[백업요청] 파일 삭제 실패 id={}", r.id, e);
				}
				if (r.token != null) tokens.remove(r.token);
				if (r.pageToken != null) pageTokens.remove(r.pageToken);
				reqs.remove(r.id);
			}
		}
		// 남은 고아 파일 (톰캣 재시작 등). 공용 폴더라 다른 톰캣 파일일 수도 있으므로
		// 어떤 요청이라도 이미 만료됐을 만큼 오래된 것(보관시간+1시간)만 지운다
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(baseDir())) {
			for (Path p : ds) {
				String n = p.getFileName().toString();
				String id = n.replaceAll("\\.(bak|part)$", "");
				if (!reqs.containsKey(id)
						&& now - Files.getLastModifiedTime(p).toMillis() > (expireHours + 1) * 3_600_000L) {
					Files.deleteIfExists(p);
				}
			}
		} catch (IOException e) {
			log.warn("[백업요청] 폴더 정리 실패", e);
		}
		String today = LocalDate.now().toString();
		daily.keySet().removeIf(k -> !k.endsWith(today));
		fails.entrySet().removeIf(e -> e.getValue().lockedUntil < now
				&& now - e.getValue().firstAt > lockMinutes * 60_000L);
	}

	// ------------------------------------------------------------------ 공통

	private boolean expired(Req r) {
		return System.currentTimeMillis() - r.createdAt > expireHours * 3_600_000L;
	}

	private Path baseDir() {
		Path p = Paths.get(dir);
		try {
			Files.createDirectories(p);
		} catch (IOException e) {
			throw new IllegalStateException("다운로드 폴더를 만들 수 없습니다: " + dir, e);
		}
		return p;
	}

	private long dirUsage() {
		long sum = 0;
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(baseDir())) {
			for (Path p : ds) sum += Files.size(p);
		} catch (IOException e) {
			log.warn("[백업요청] 폴더 용량 확인 실패", e);
		}
		return sum;
	}

	public String lockedText(long lockedUntil) {
		return new SimpleDateFormat("HH:mm").format(new Date(lockedUntil));
	}

	private void slack(String text) {
		if (!notEmpty(slackWebhook)) return;
		String body = "{\"text\":\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"}";
		CompletableFuture.runAsync(() -> {
			try {
				HttpURLConnection c = (HttpURLConnection) new URL(slackWebhook).openConnection();
				c.setRequestMethod("POST");
				c.setConnectTimeout(5000);
				c.setReadTimeout(10000);
				c.setDoOutput(true);
				c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
				try (OutputStream o = c.getOutputStream()) {
					o.write(body.getBytes(StandardCharsets.UTF_8));
				}
				c.getResponseCode();
				c.disconnect();
			} catch (Exception e) {
				log.warn("[백업요청] Slack 알림 실패: {}", e.getMessage());
			}
		});
	}

	private static String newToken() {
		byte[] t = new byte[32];
		RND.nextBytes(t);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(t);
	}

	private static boolean same(String a, String b) {
		if (a == null || b == null) return false;
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
	}

	private static boolean notEmpty(String s) {
		return s != null && !s.trim().isEmpty();
	}

	private static String str(Object o) {
		return o == null ? "" : String.valueOf(o);
	}
}
