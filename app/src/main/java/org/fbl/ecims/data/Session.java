package org.fbl.ecims.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import org.fbl.ecims.model.LoginResult;
import org.fbl.ecims.model.User;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 本地会话：服务器地址、加密后的 token、用户信息、token 过期时间。
 *
 * <p>服务器使用 {@code USE_TZ=False}，时间都是 Asia/Shanghai 的本地时间且不带时区后缀，
 * 所以这里按 Asia/Shanghai 解析 {@code expires_at}。
 */
public final class Session {

    public static final String DEFAULT_SERVER = "http://192.168.1.10:8000";

    private static final String PREFS_NAME = "ecims_session";
    private static final String KEY_SERVER = "server_url";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_EXPIRES_AT = "expires_at_ms";
    private static final String KEY_EXPIRES_RAW = "expires_at_raw";
    private static final String KEY_USER = "user_json";
    private static final String KEY_LAST_USERNAME = "last_username";
    private static final String SERVER_TIME_ZONE = "Asia/Shanghai";

    private final SharedPreferences prefs;
    private final Gson gson = new Gson();

    private Session(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    public static Session get(Context context) {
        return new Session(context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE));
    }

    // ------------------------------------------------------------------ 服务器

    public String serverUrl() {
        String value = prefs.getString(KEY_SERVER, null);
        return value == null || value.trim().isEmpty() ? DEFAULT_SERVER : value;
    }

    public void setServerUrl(String serverUrl) {
        prefs.edit().putString(KEY_SERVER, serverUrl).apply();
    }

    // ------------------------------------------------------------------ 令牌

    public String token() {
        String stored = prefs.getString(KEY_TOKEN, null);
        if (stored == null) {
            return null;
        }
        String plain = TokenCipher.decrypt(stored);
        if (plain == null) {
            // 密钥丢失/数据损坏：清掉脏数据，让用户重新登录
            prefs.edit().remove(KEY_TOKEN).apply();
        }
        return plain;
    }

    public boolean hasToken() {
        return token() != null;
    }

    public long expiresAtMillis() {
        return prefs.getLong(KEY_EXPIRES_AT, 0L);
    }

    public String expiresAtRaw() {
        return prefs.getString(KEY_EXPIRES_RAW, null);
    }

    public boolean isExpired() {
        long expires = expiresAtMillis();
        return expires > 0 && System.currentTimeMillis() > expires;
    }

    /** 本地是否存在可用登录态（不看网络）。 */
    public boolean isLoggedIn() {
        return hasToken() && !isExpired();
    }

    public void saveLogin(LoginResult result, String username) {
        if (result == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        String encrypted = TokenCipher.encrypt(result.token);
        if (encrypted != null) {
            editor.putString(KEY_TOKEN, encrypted);
        } else {
            editor.remove(KEY_TOKEN);
        }
        editor.putLong(KEY_EXPIRES_AT, parseServerTime(result.expiresAt));
        if (result.expiresAt == null) {
            editor.remove(KEY_EXPIRES_RAW);
        } else {
            editor.putString(KEY_EXPIRES_RAW, result.expiresAt);
        }
        if (result.user != null) {
            editor.putString(KEY_USER, gson.toJson(result.user));
        }
        if (username != null && !username.isEmpty()) {
            editor.putString(KEY_LAST_USERNAME, username);
        }
        editor.apply();
    }

    public void clearAuth() {
        prefs.edit()
                .remove(KEY_TOKEN)
                .remove(KEY_EXPIRES_AT)
                .remove(KEY_EXPIRES_RAW)
                .remove(KEY_USER)
                .apply();
    }

    // ------------------------------------------------------------------ 用户

    public User user() {
        String json = prefs.getString(KEY_USER, null);
        if (json == null) {
            return null;
        }
        try {
            return gson.fromJson(json, User.class);
        } catch (JsonSyntaxException e) {
            return null;
        }
    }

    public void saveUser(User user) {
        if (user == null) {
            return;
        }
        prefs.edit().putString(KEY_USER, gson.toJson(user)).apply();
    }

    public String lastUsername() {
        User user = user();
        if (user != null && user.username != null) {
            return user.username;
        }
        String stored = prefs.getString(KEY_LAST_USERNAME, null);
        return stored == null ? "" : stored;
    }

    // ------------------------------------------------------------------ 工具

    static long parseServerTime(String value) {
        if (value == null || value.trim().isEmpty()) {
            return 0L;
        }
        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm",
                "yyyy-MM-dd HH:mm:ss",
        };
        String text = value.trim();
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(false);
                format.setTimeZone(TimeZone.getTimeZone(SERVER_TIME_ZONE));
                Date date = format.parse(text);
                if (date != null) {
                    return date.getTime();
                }
            } catch (ParseException ignored) {
                // 尝试下一个格式
            }
        }
        return 0L;
    }
}
