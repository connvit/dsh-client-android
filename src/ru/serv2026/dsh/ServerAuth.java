package ru.serv2026.dsh;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/**
 * Вход на сервер DSH по логину и паролю.
 *
 * <p>Сервер (плагин dsh-web-login) отдаёт форму на {@code GET /__auth/login} и принимает
 * {@code POST /__auth/login} с полями {@code user} и {@code password}; при успехе отвечает
 * 303 и ставит cookie {@code dsh-login}, которую дальше достаточно передать WebView.
 * Если сервер так не умеет (404/405 или нет формы), возвращаем {@link #UNSUPPORTED} и
 * приложение предлагает вход по токен-ссылке.
 */
final class ServerAuth {

    static final int OK = 0;
    static final int BAD_CREDENTIALS = 1;
    static final int TOO_MANY = 2;
    static final int UNSUPPORTED = 3;
    static final int NETWORK = 4;
    static final int FAILED = 5;

    private static final int TIMEOUT_MS = 15_000;
    private static final int MAX_BODY = 64 * 1024;

    static final class Result {
        final int code;
        /** Готовая пара «имя=значение» для CookieManager или null. */
        final String cookie;
        /** Подробность для человека: текст ошибки сети или «HTTP 500». */
        final String detail;

        Result(int code, String cookie, String detail) {
            this.code = code;
            this.cookie = cookie;
            this.detail = detail;
        }
    }

    private ServerAuth() {
    }

    static String endpoint(String base, String path) {
        String trimmed = base == null ? "" : base.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + path;
    }

    /** Вход: сначала проверяем, что сервер вообще умеет пароль, потом отправляем его. */
    static Result login(String base, String user, String password) {
        Support support = probe(base);
        if (support.code != OK) {
            return new Result(support.code, null, support.detail);
        }
        return post(base, user, password);
    }

    // ---------------------------------------------------------------- проверка формы

    private static final class Support {
        final int code;
        final String detail;

        Support(int code, String detail) {
            this.code = code;
            this.detail = detail;
        }
    }

    private static Support probe(String base) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint(base, "/__auth/login"))
                    .openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "DSH-Android");
            connection.setRequestProperty("Accept", "text/html,*/*");
            int status = connection.getResponseCode();
            String body = read(connection);
            if (status == 200 && body.contains("name=\"password\"")) {
                return new Support(OK, null);
            }
            if (status == 200) {
                // Форма без поля пароля — это не вход по паролю.
                return new Support(UNSUPPORTED, null);
            }
            if (status == 404 || status == 405 || status == 501) {
                return new Support(UNSUPPORTED, null);
            }
            return new Support(UNSUPPORTED, "HTTP " + status);
        } catch (Exception e) {
            return new Support(NETWORK, describe(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------- отправка формы

    private static Result post(String base, String user, String password) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint(base, "/__auth/login"))
                    .openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setDoOutput(true);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded; charset=utf-8");
            connection.setRequestProperty("Accept", "text/html,*/*");
            connection.setRequestProperty("User-Agent", "DSH-Android");
            String body = "user=" + URLEncoder.encode(user, "UTF-8")
                    + "&password=" + URLEncoder.encode(password, "UTF-8");
            OutputStream out = connection.getOutputStream();
            try {
                out.write(body.getBytes("UTF-8"));
            } finally {
                out.close();
            }
            int status = connection.getResponseCode();
            read(connection);
            String cookie = findCookie(connection.getHeaderFields());
            if (status == 401) {
                return new Result(BAD_CREDENTIALS, null, null);
            }
            if (status == 429) {
                return new Result(TOO_MANY, null, null);
            }
            if (status == 404 || status == 405 || status == 501) {
                return new Result(UNSUPPORTED, null, null);
            }
            if (status >= 300 && status < 400) {
                return new Result(OK, cookie, null);
            }
            if (status == 200 && cookie != null) {
                return new Result(OK, cookie, null);
            }
            if (status == 200) {
                // Ответ 200 на POST означает, что сервер не принял вход, но и не отказал явно.
                return new Result(FAILED, null, "HTTP 200 без cookie сессии");
            }
            return new Result(FAILED, null, "HTTP " + status);
        } catch (Exception e) {
            return new Result(NETWORK, null, describe(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------- мелочи

    private static String findCookie(Map<String, List<String>> headers) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.equalsIgnoreCase("set-cookie") || entry.getValue() == null) {
                continue;
            }
            for (String raw : entry.getValue()) {
                String pair = firstPair(raw);
                if (pair != null) {
                    return pair;
                }
            }
        }
        return null;
    }

    /** «dsh-login=abc; Path=/; HttpOnly» → «dsh-login=abc». */
    static String firstPair(String setCookie) {
        if (setCookie == null) {
            return null;
        }
        int semi = setCookie.indexOf(';');
        String pair = (semi < 0 ? setCookie : setCookie.substring(0, semi)).trim();
        int eq = pair.indexOf('=');
        if (eq <= 0 || eq == pair.length() - 1) {
            return null;
        }
        return pair;
    }

    private static String read(HttpURLConnection connection) {
        try {
            InputStream stream = connection.getResponseCode() >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) {
                return "";
            }
            try {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int total = 0;
                int read;
                while (total < MAX_BODY && (read = stream.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                    total += read;
                }
                return buffer.toString("UTF-8");
            } finally {
                stream.close();
            }
        } catch (Exception e) {
            return "";
        }
    }

    static String describe(Exception e) {
        String message = e.getMessage();
        String name = e.getClass().getSimpleName();
        return message == null || message.isEmpty() ? name : name + ": " + message;
    }
}
