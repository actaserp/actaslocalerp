package mes.app.authdb;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.servlet.http.HttpServletRequest;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import lombok.extern.slf4j.Slf4j;
import mes.app.authdb.BackupDownloadService.Req;

/**
 * 업체 DB 백업 다운로드 API  (파워빌더 9/10 용, 응답은 "|" 구분 텍스트)
 *
 * [PB]  요청 한 번 → 받은 주소를 브라우저로 열기만 하면 됨
 *   POST /auth/backup/request          sysType, compCd (form)  +  헤더 X-DB-User, X-DB-Pass
 *        → OK|https://.../auth/backup/page/{대기화면토큰}   (진행 중 요청이 있으면 같은 주소)
 *
 * [브라우저]
 *   GET  /auth/backup/page/{대기화면토큰}   준비 중이면 5초마다 새로고침, 준비되면 다운로드로 이동
 *   GET  /auth/backup/file/{다운로드토큰}   첫 다운로드 후 2시간까지 유효
 *
 * [참고] 상태 API (PB 에서 직접 받고 싶을 때)
 *   GET  /auth/backup/status/{요청ID}  헤더 X-DB-User, X-DB-Pass
 *        → OK|WAIT  /  OK|SENDING  /  OK|READY|토큰|파일명|크기  /  ERR|FAIL|사유
 *
 * [NAS]  헤더 X-NAS-Key
 *   GET  /auth/backup/nas/pending              → 요청ID|DB서버IP|DB이름  (줄 단위)
 *   PUT  /auth/backup/nas/upload/{요청ID}?name=파일명   본문 = 파일
 *   POST /auth/backup/nas/fail/{요청ID}         msg
 *
 * 오류 : ERR|메시지  (401 인증, 423 잠금, 429 하루 횟수 초과, 404 없음/만료)
 * 기존 /auth/{구분}/{업체코드} 와 별개. SecurityConfiguration 의 "/auth/**" permitAll 범위 안.
 */
@Slf4j
@RestController
@RequestMapping("/auth/backup")
public class BackupDownloadController {

	private static final MediaType TEXT_UTF8 = new MediaType("text", "plain", StandardCharsets.UTF_8);

	private final BackupDownloadService service;

	public BackupDownloadController(BackupDownloadService service) {
		this.service = service;
	}

	// ------------------------------------------------------------------ PB

	@PostMapping("/request")
	public ResponseEntity<String> request(
			@RequestParam("sysType") String sysType,
			@RequestParam("compCd") String compCd,
			@RequestHeader(value = "X-DB-User", required = false) String dbUser,
			@RequestHeader(value = "X-DB-Pass", required = false) String dbPass,
			HttpServletRequest http) {
		String ip = http.getRemoteAddr();
		try {
			BackupDownloadService.Verify v = service.verify(sysType, compCd, dbUser, dbPass, ip);
			if (v.locked) {
				return text(HttpStatus.LOCKED, "ERR|인증 실패가 반복되어 " + service.lockedText(v.lockedUntil)
						+ " 까지 잠겼습니다. 관리자에게 문의하세요.");
			}
			if (!v.ok) {
				return text(HttpStatus.UNAUTHORIZED, "ERR|인증 정보가 올바르지 않습니다.");
			}
			BackupDownloadService.Created c = service.create(v.row, ip);
			if (c.limit) {
				return text(HttpStatus.TOO_MANY_REQUESTS,
						"ERR|오늘 요청 횟수(" + service.getDailyLimit() + "회)를 모두 사용했습니다.");
			}
			return text(HttpStatus.OK, "OK|" + baseUrl(http) + "/auth/backup/page/" + c.req.pageToken);
		} catch (Exception e) {
			log.error("[백업요청] 오류 {}/{} ip={}", sysType, compCd, ip, e);
			return text(HttpStatus.INTERNAL_SERVER_ERROR, "ERR|서버 오류입니다. 관리자에게 문의하세요.");
		}
	}

	@GetMapping("/status/{id}")
	public ResponseEntity<String> status(
			@PathVariable("id") String id,
			@RequestHeader(value = "X-DB-User", required = false) String dbUser,
			@RequestHeader(value = "X-DB-Pass", required = false) String dbPass,
			HttpServletRequest http) {
		try {
			Req r = service.get(id);
			if (r == null) {
				return text(HttpStatus.NOT_FOUND, "ERR|요청이 없거나 만료되었습니다.");
			}
			BackupDownloadService.Verify v = service.verify(r.sysType, r.compCd, dbUser, dbPass, http.getRemoteAddr());
			if (v.locked) {
				return text(HttpStatus.LOCKED, "ERR|잠겼습니다. 관리자에게 문의하세요.");
			}
			if (!v.ok) {
				return text(HttpStatus.UNAUTHORIZED, "ERR|인증 정보가 올바르지 않습니다.");
			}
			switch (r.status) {
				case READY:
					return text(HttpStatus.OK, "OK|READY|" + r.token + "|" + r.fileName + "|" + r.size);
				case FAIL:
					return text(HttpStatus.OK, "ERR|FAIL|" + (r.msg == null ? "" : r.msg));
				case DONE:
					return text(HttpStatus.OK, "ERR|DONE|이미 다운로드했습니다.");
				default:
					return text(HttpStatus.OK, "OK|" + r.status);
			}
		} catch (Exception e) {
			log.error("[백업요청] 상태 조회 오류 id={}", id, e);
			return text(HttpStatus.INTERNAL_SERVER_ERROR, "ERR|서버 오류입니다.");
		}
	}

	/** 브라우저 대기 화면 */
	@GetMapping("/page/{pageToken}")
	public ResponseEntity<String> page(@PathVariable("pageToken") String pageToken, HttpServletRequest http) {
		Req r = service.byPage(pageToken);
		String self = baseUrl(http) + "/auth/backup/page/" + pageToken;
		if (r == null) {
			return html("요청이 만료되었습니다", "요청한 지 24시간이 지났거나 없는 주소입니다.<br>프로그램에서 다시 [백업 받기]를 눌러 주세요.", null, 0);
		}
		String who = esc(r.compNm) + " (" + esc(r.dbName) + ")";
		switch (r.status) {
			case READY: {
				String file = baseUrl(http) + "/auth/backup/file/" + r.token;
				String size = String.format("%.1f MB", r.size / 1024.0 / 1024.0);
				String bt = baseTime(r.fileName);
				String body = who + "<br>" + esc(r.fileName) + " (" + size + ")"
						+ (bt == null ? "" : "<div style=\"margin:14px 0;padding:12px;background:#eef5ff;border:1px solid #c9ddf5;font-size:16px;\">"
								+ "백업 기준 시각: <b>" + bt + "</b></div>")
						+ READY_UI.replace("{{URL}}", file)
								.replace("{{NAME}}", esc(r.fileName))
								.replace("{{SIZE}}", String.valueOf(r.size))
								.replace("{{AUTO}}", r.usedAt == 0 ? "1" : "0");
				return html("백업 파일이 준비되었습니다", body, null, 0);
			}
			case FAIL:
				return html("백업 파일을 준비하지 못했습니다", who + "<br>" + esc(r.msg) + "<br><br>관리자에게 문의해 주세요.", null, 0);
			case DONE:
				return html("이미 다운로드한 요청입니다", who + "<br>다시 받으려면 프로그램에서 [백업 받기]를 눌러 주세요.", null, 0);
			default: {
				int ahead = service.queueAhead(r);
				String q = ahead > 0 ? "앞에 " + ahead + "건이 기다리고 있습니다.<br>" : "";
				return html("백업 파일 준비 중", who + "<br><br>" + q
						+ "매일 밤에 만든 백업본을 내려받습니다.<br>보통 1~2분 걸립니다. 이 창을 닫지 마세요.<br><small>(5초마다 자동으로 확인합니다)</small>",
						self, 5);
			}
		}
	}

	@GetMapping("/file/{token}")
	public ResponseEntity<?> file(@PathVariable("token") String token) {
		Req r = service.useToken(token);
		if (r == null) {
			return text(HttpStatus.NOT_FOUND, "ERR|만료되었거나 이미 사용된 링크입니다.");
		}
		Path p = service.filePath(r);
		if (!Files.exists(p)) {
			return text(HttpStatus.NOT_FOUND, "ERR|파일이 없습니다.");
		}
		String cd = ContentDisposition.attachment().filename(r.fileName, StandardCharsets.UTF_8).build().toString();

		String accel = service.getAccelPrefix();
		if (!accel.isEmpty()) {   // nginx 가 실제 전송 (톰캣 부담 없음, 속도 제한은 nginx 에서)
			return ResponseEntity.ok()
					.header("X-Accel-Redirect", accel + r.id + ".bak")
					.header(HttpHeaders.CONTENT_DISPOSITION, cd)
					.build();
		}
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, cd)
				.contentType(MediaType.APPLICATION_OCTET_STREAM)
				.contentLength(r.size)
				.body(new FileSystemResource(p));
	}

	// ------------------------------------------------------------------ NAS

	@GetMapping("/nas/pending")
	public ResponseEntity<String> pending(@RequestHeader(value = "X-NAS-Key", required = false) String key) {
		if (!service.validNasKey(key)) return text(HttpStatus.UNAUTHORIZED, "ERR|key");
		List<Req> list = service.pending();
		StringBuilder sb = new StringBuilder();
		for (Req r : list) {
			sb.append(r.id).append('|').append(r.hostIp).append('|').append(r.dbName).append('\n');
		}
		return text(HttpStatus.OK, sb.toString());
	}

	@PutMapping("/nas/upload/{id}")
	public ResponseEntity<String> upload(
			@PathVariable("id") String id,
			@RequestParam("name") String name,
			@RequestHeader(value = "X-NAS-Key", required = false) String key,
			HttpServletRequest http) {
		if (!service.validNasKey(key)) return text(HttpStatus.UNAUTHORIZED, "ERR|key");
		try {
			Req r = service.saveUpload(id, name, http.getInputStream());
			return text(HttpStatus.OK, "OK|" + r.size);
		} catch (IllegalArgumentException e) {
			return text(HttpStatus.BAD_REQUEST, "ERR|" + e.getMessage());
		} catch (Exception e) {
			log.error("[백업요청] 업로드 오류 id={}", id, e);
			service.nasFail(id, "업로드 저장 실패");
			return text(HttpStatus.INTERNAL_SERVER_ERROR, "ERR|업로드 저장 실패");
		}
	}

	@PostMapping("/nas/fail/{id}")
	public ResponseEntity<String> nasFail(
			@PathVariable("id") String id,
			@RequestParam(value = "msg", required = false) String msg,
			@RequestHeader(value = "X-NAS-Key", required = false) String key) {
		if (!service.validNasKey(key)) return text(HttpStatus.UNAUTHORIZED, "ERR|key");
		service.nasFail(id, msg);
		return text(HttpStatus.OK, "OK");
	}

	/** 돌려줄 주소 앞부분 : 설정값(backup.download.public-base) 우선, 없으면 요청 주소 기준 */
	private String baseUrl(HttpServletRequest http) {
		String b = service.getPublicBase();
		if (!b.isEmpty()) return b;
		return ServletUriComponentsBuilder.fromContextPath(http).build().toUriString();
	}

	private static ResponseEntity<String> html(String title, String body, String refreshUrl, int sec) {
		String meta = refreshUrl == null ? "" : "<meta http-equiv=\"refresh\" content=\"" + sec + ";url=" + refreshUrl + "\">";
		String page = "<!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"UTF-8\">" + meta
				+ "<meta name=\"referrer\" content=\"no-referrer\">"
				+ "<title>" + title + "</title></head>"
				+ "<body style=\"font-family:'Malgun Gothic',sans-serif;background:#f4f6f8;margin:0;padding:60px 20px;\">"
				+ "<div style=\"max-width:520px;margin:0 auto;background:#fff;border:1px solid #dde2e7;padding:32px;\">"
				+ "<h2 style=\"margin:0 0 16px;font-size:20px;color:#222;\">" + title + "</h2>"
				+ "<div style=\"font-size:15px;line-height:1.7;color:#444;\">" + body + "</div>"
				+ "</div></body></html>";
		return ResponseEntity.ok()
				.contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
				.header(HttpHeaders.CACHE_CONTROL, "no-store")
				.body(page);
	}

	/** 파일명 끝의 _yyyyMMdd_HHmmss.bak 에서 백업 기준 시각을 읽는다 (없으면 null) */
	private static String baseTime(String fileName) {
		java.util.regex.Matcher m = java.util.regex.Pattern
				.compile("_(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})\\d{2}\\.bak$")
				.matcher(fileName == null ? "" : fileName);
		if (!m.find()) return null;
		return Integer.parseInt(m.group(1)) + "년 " + Integer.parseInt(m.group(2)) + "월 "
				+ Integer.parseInt(m.group(3)) + "일 " + m.group(4) + ":" + m.group(5);
	}

	/**
	 * 준비 완료 화면 : 폴더 선택 저장 + 선택한 폴더 기억 (Chrome/Edge, https 에서만)
	 * 지원 안 되는 브라우저는 기본 다운로드 폴더로 바로 받는다.
	 */
	private static final String READY_UI = """
		<div style="margin-top:16px;">
		  <button id="b_same" style="display:none;padding:10px 16px;font-size:15px;background:#1f6feb;color:#fff;border:0;cursor:pointer;margin:0 6px 6px 0;"></button>
		  <button id="b_pick" style="padding:10px 16px;font-size:15px;background:#fff;border:1px solid #1f6feb;color:#1f6feb;cursor:pointer;margin:0 6px 6px 0;">폴더 선택해서 저장</button>
		  <progress id="pg" max="100" value="0" style="display:none;width:100%;height:18px;margin-top:8px;"></progress>
		  <div id="msg" style="margin-top:8px;"></div>
		</div>
		<div style="margin-top:6px;"><a href="{{URL}}" style="font-size:14px;color:#555;">다운로드 폴더에 바로 받기</a></div>
		<div style="margin-top:14px;color:#777;"><small>처음 받은 뒤 2시간이 지나면 서버에서 파일이 삭제됩니다.<br>
		다시 필요하면 프로그램에서 [백업 받기]를 다시 눌러 주세요.</small></div>
		<script>
		(function () {
		  var FILE = "{{URL}}", NAME = "{{NAME}}", SIZE = {{SIZE}}, AUTO = {{AUTO}};
		  function $(i) { return document.getElementById(i); }
		  function say(t, c) { $('msg').innerHTML = t; $('msg').style.color = c || '#444'; }
		  if (!window.showDirectoryPicker || !window.indexedDB) {
		    $('b_pick').style.display = 'none';
		    say('이 브라우저는 폴더 선택을 지원하지 않아 기본 다운로드 폴더로 받습니다.');
		    if (AUTO) setTimeout(function () { location.href = FILE; }, 800);
		    return;
		  }
		  function db() {
		    return new Promise(function (ok, ng) {
		      var q = indexedDB.open('actas_backup', 1);
		      q.onupgradeneeded = function () { q.result.createObjectStore('kv'); };
		      q.onsuccess = function () { ok(q.result); };
		      q.onerror = function () { ng(q.error); };
		    });
		  }
		  function getDir() {
		    return db().then(function (d) {
		      return new Promise(function (ok) {
		        var q = d.transaction('kv').objectStore('kv').get('dir');
		        q.onsuccess = function () { ok(q.result || null); };
		        q.onerror = function () { ok(null); };
		      });
		    }).catch(function () { return null; });
		  }
		  function setDir(h) {
		    return db().then(function (d) {
		      return new Promise(function (ok) {
		        var t = d.transaction('kv', 'readwrite');
		        t.objectStore('kv').put(h, 'dir');
		        t.oncomplete = ok; t.onerror = ok;
		      });
		    }).catch(function () {});
		  }
		  var busy = false;
		  async function save(dir) {
		    if (busy) return;
		    busy = true;
		    $('b_pick').disabled = true; $('b_same').disabled = true;
		    try {
		      if ((await dir.queryPermission({ mode: 'readwrite' })) !== 'granted'
		          && (await dir.requestPermission({ mode: 'readwrite' })) !== 'granted') {
		        throw new Error('폴더에 저장할 권한이 없습니다.');
		      }
		      say('받는 중...');
		      var res = await fetch(FILE, { cache: 'no-store' });
		      if (!res.ok) throw new Error('파일을 받을 수 없습니다 (' + res.status + '). 링크가 만료되었을 수 있습니다.');
		      var fh = await dir.getFileHandle(NAME, { create: true });
		      var w = await fh.createWritable();
		      var rd = res.body.getReader(), got = 0;
		      $('pg').style.display = 'block';
		      try {
		        for (;;) {
		          var x = await rd.read();
		          if (x.done) break;
		          await w.write(x.value);
		          got += x.value.length;
		          if (SIZE > 0) {
		            $('pg').value = Math.floor(got * 100 / SIZE);
		            say('받는 중... ' + (got / 1048576).toFixed(1) + ' / ' + (SIZE / 1048576).toFixed(1) + ' MB');
		          }
		        }
		        await w.close();
		      } catch (e) {
		        try { await w.abort(); } catch (_) {}
		        throw e;
		      }
		      $('pg').value = 100;
		      say('저장 완료 : <b>' + dir.name + '</b> 폴더에 ' + NAME, '#1a7f37');
		    } catch (e) {
		      if (e && e.name === 'AbortError') { say(''); }
		      else { say('저장하지 못했습니다: ' + (e && e.message ? e.message : e), '#c62828'); }
		      $('b_pick').disabled = false; $('b_same').disabled = false;
		    } finally {
		      busy = false;
		    }
		  }
		  getDir().then(function (h) {
		    if (!h) return;
		    $('b_same').textContent = '지난번 폴더에 저장 (' + h.name + ')';
		    $('b_same').style.display = 'inline-block';
		    $('b_same').onclick = function () { save(h); };
		    $('b_pick').textContent = '다른 폴더 선택';
		  });
		  $('b_pick').onclick = async function () {
		    var h;
		    try {
		      h = await window.showDirectoryPicker({ id: 'actasBackup', mode: 'readwrite' });
		    } catch (e) { return; }
		    await setDir(h);
		    save(h);
		  };
		})();
		</script>
		""";

	private static String esc(String s) {
		if (s == null) return "";
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}

	private static ResponseEntity<String> text(HttpStatus status, String body) {
		return ResponseEntity.status(status).contentType(TEXT_UTF8).body(body);
	}
}
