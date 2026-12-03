package mes.app.authdb;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * TOTP (RFC 6238) - Google Authenticator 등 OTP 앱과 호환
 *   6자리, 30초 주기, HMAC-SHA1, 앞뒤 1주기(±30초) 허용
 */
public final class OtpUtil {

	private static final int DIGITS = 6;
	private static final int PERIOD_SEC = 30;
	private static final int WINDOW = 1;

	private OtpUtil() {}

	/** OTP 번호 검증 */
	public static boolean verify(String base32Secret, String code) {
		return verify(base32Secret, code, System.currentTimeMillis());
	}

	static boolean verify(String base32Secret, String code, long nowMillis) {
		if (base32Secret == null || code == null) return false;
		String c = code.trim();
		if (c.length() != DIGITS || !c.chars().allMatch(Character::isDigit)) return false;

		byte[] key = base32Decode(base32Secret);
		if (key.length == 0) return false;

		long step = nowMillis / 1000L / PERIOD_SEC;
		byte[] input = c.getBytes(StandardCharsets.US_ASCII);
		boolean ok = false;
		for (int i = -WINDOW; i <= WINDOW; i++) {
			byte[] expect = generate(key, step + i).getBytes(StandardCharsets.US_ASCII);
			ok |= MessageDigest.isEqual(expect, input);   // 고정 시간 비교, 모든 창 확인
		}
		return ok;
	}

	static String generate(byte[] key, long step) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(key, "HmacSHA1"));
			byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
			int off = h[h.length - 1] & 0x0f;
			int bin = ((h[off] & 0x7f) << 24) | ((h[off + 1] & 0xff) << 16)
					| ((h[off + 2] & 0xff) << 8) | (h[off + 3] & 0xff);
			int otp = bin % 1_000_000;
			return String.format("%06d", otp);
		} catch (Exception e) {
			throw new IllegalStateException("OTP 생성 오류", e);
		}
	}

	static byte[] base32Decode(String s) {
		String in = s.replace(" ", "").replace("=", "").toUpperCase(Locale.ROOT);
		String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
		ByteBuffer out = ByteBuffer.allocate(in.length() * 5 / 8 + 1);
		int buf = 0, bits = 0;
		for (char ch : in.toCharArray()) {
			int v = abc.indexOf(ch);
			if (v < 0) return new byte[0];
			buf = (buf << 5) | v;
			bits += 5;
			if (bits >= 8) {
				out.put((byte) ((buf >> (bits - 8)) & 0xff));
				bits -= 8;
			}
		}
		byte[] r = new byte[out.position()];
		out.flip();
		out.get(r);
		return r;
	}
}
