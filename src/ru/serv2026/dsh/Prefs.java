package ru.serv2026.dsh;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Настройки приложения: адрес сервера и способ входа (логин/пароль или токен-ссылка),
 * режим блокировки (без пароля / PIN приложения / биометрия-пароль устройства).
 */
final class Prefs {

    /** Способы входа на сервер. */
    static final String AUTH_LOGIN = "login";
    static final String AUTH_TOKEN = "token";

    /** Режимы блокировки приложения. */
    static final String LOCK_NONE = "none";
    static final String LOCK_PIN = "pin";
    static final String LOCK_DEVICE = "device";

    private static final String FILE = "dsh";
    private static final String KEY_URL = "server_url";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_AUTH = "auth_mode";
    private static final String KEY_USER = "login_user";
    private static final String KEY_LOCK_MODE = "lock_mode";
    private static final String KEY_LOCK_LEGACY = "lock_enabled";
    private static final String KEY_PIN = "pin_record";
    private static final String KEY_PIN_LEN = "pin_length";
    private static final String KEY_PIN_FAILS = "pin_fails";
    private static final String KEY_PIN_BLOCK = "pin_block_until";

    private static final int PIN_ITERATIONS = 120_000;
    private static final int PIN_SALT_BYTES = 16;
    private static final int PIN_KEY_BITS = 256;

    private final SharedPreferences sp;

    Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- сервер

    String url() {
        return sp.getString(KEY_URL, null);
    }

    void setUrl(String url) {
        sp.edit().putString(KEY_URL, url).apply();
    }

    boolean hasServer() {
        String value = url();
        return value != null && !value.isEmpty();
    }

    /** Одноразовый токен из ссылки: используется один раз при первом открытии. */
    String token() {
        return sp.getString(KEY_TOKEN, null);
    }

    void setToken(String token) {
        sp.edit().putString(KEY_TOKEN, token).apply();
    }

    void clearToken() {
        sp.edit().remove(KEY_TOKEN).apply();
    }

    String authMode() {
        String mode = sp.getString(KEY_AUTH, null);
        if (AUTH_LOGIN.equals(mode) || AUTH_TOKEN.equals(mode)) {
            return mode;
        }
        return token() == null ? AUTH_LOGIN : AUTH_TOKEN;
    }

    void setAuthMode(String mode) {
        sp.edit().putString(KEY_AUTH, mode).apply();
    }

    /** Последний логин — только для подстановки в поле, пароль не хранится никогда. */
    String loginUser() {
        return sp.getString(KEY_USER, null);
    }

    void setLoginUser(String user) {
        sp.edit().putString(KEY_USER, user == null ? "" : user).apply();
    }

    // ---------------------------------------------------------------- блокировка

    String lockMode() {
        String mode = sp.getString(KEY_LOCK_MODE, null);
        if (LOCK_NONE.equals(mode) || LOCK_PIN.equals(mode) || LOCK_DEVICE.equals(mode)) {
            return mode;
        }
        // 1.0/1.1 хранили только «да/нет» — переносим в режим устройства.
        boolean legacy = sp.getBoolean(KEY_LOCK_LEGACY, true);
        String migrated = legacy ? LOCK_DEVICE : LOCK_NONE;
        sp.edit().putString(KEY_LOCK_MODE, migrated).remove(KEY_LOCK_LEGACY).apply();
        return migrated;
    }

    void setLockMode(String mode) {
        sp.edit().putString(KEY_LOCK_MODE, mode).apply();
    }

    /** Режим с поправкой на реальность: PIN без PIN-кода не блокирует ничего. */
    String effectiveLock() {
        String mode = lockMode();
        if (LOCK_PIN.equals(mode) && !pinSet()) {
            return LOCK_NONE;
        }
        return mode;
    }

    boolean pinSet() {
        String record = sp.getString(KEY_PIN, null);
        return record != null && record.split("\\$").length == 5;
    }

    int pinLength() {
        return sp.getInt(KEY_PIN_LEN, 0);
    }

    /** Сохраняет PIN в виде соль + PBKDF2-хеш; сам код нигде не лежит. */
    boolean setPin(String pin) {
        if (pin == null || pin.length() < 4 || pin.length() > 6) {
            return false;
        }
        for (int i = 0; i < pin.length(); i++) {
            char c = pin.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        byte[] salt = new byte[PIN_SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        String algorithm;
        byte[] hash;
        try {
            hash = pbkdf2("PBKDF2WithHmacSHA256", pin, salt, PIN_ITERATIONS);
            algorithm = "sha256";
        } catch (Exception e) {
            try {
                hash = pbkdf2("PBKDF2WithHmacSHA1", pin, salt, PIN_ITERATIONS);
                algorithm = "sha1";
            } catch (Exception ignored) {
                return false;
            }
        }
        String record = "1$" + algorithm + "$" + PIN_ITERATIONS + "$"
                + encode(salt) + "$" + encode(hash);
        sp.edit()
                .putString(KEY_PIN, record)
                .putInt(KEY_PIN_LEN, pin.length())
                .putInt(KEY_PIN_FAILS, 0)
                .putLong(KEY_PIN_BLOCK, 0L)
                .apply();
        return true;
    }

    boolean checkPin(String pin) {
        if (pin == null || pin.isEmpty()) {
            return false;
        }
        String record = sp.getString(KEY_PIN, null);
        if (record == null) {
            return false;
        }
        String[] parts = record.split("\\$");
        if (parts.length != 5) {
            // Формат: 1$алгоритм$итерации$соль$хеш (5 частей) — старые записи не читаем.
            return false;
        }
        try {
            String algorithm = "PBKDF2WithHmacSHA256";
            if ("sha1".equals(parts[1])) {
                algorithm = "PBKDF2WithHmacSHA1";
            }
            int iterations = Integer.parseInt(parts[2]);
            byte[] salt = decode(parts[3]);
            byte[] expected = decode(parts[4]);
            byte[] actual = pbkdf2(algorithm, pin, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    void clearPin() {
        sp.edit()
                .remove(KEY_PIN)
                .remove(KEY_PIN_LEN)
                .remove(KEY_PIN_FAILS)
                .remove(KEY_PIN_BLOCK)
                .apply();
    }

    int pinFails() {
        return sp.getInt(KEY_PIN_FAILS, 0);
    }

    void setPinFails(int value) {
        sp.edit().putInt(KEY_PIN_FAILS, Math.max(0, value)).apply();
    }

    long pinBlockedUntil() {
        return sp.getLong(KEY_PIN_BLOCK, 0L);
    }

    void setPinBlockedUntil(long time) {
        sp.edit().putLong(KEY_PIN_BLOCK, Math.max(0L, time)).apply();
    }

    void reset() {
        sp.edit().clear().apply();
    }

    // ---------------------------------------------------------------- хеширование

    private static byte[] pbkdf2(String algorithm, String pin, byte[] salt, int iterations)
            throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, iterations, PIN_KEY_BITS);
        try {
            return SecretKeyFactory.getInstance(algorithm).generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private static String encode(byte[] value) {
        return Base64.encodeToString(value, Base64.NO_WRAP);
    }

    private static byte[] decode(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }
}
