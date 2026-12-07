package ru.serv2026.dsh;

import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Скачивание файлов, которые отдаёт агент (вложения и «подарки» из чата).
 *
 * <p>Системный {@code DownloadManager} здесь не годится: файлы DSH лежат за
 * авторизованным маршрутом {@code /api/file}, а сессия живёт в cookie WebView
 * (в том числе HttpOnly) — менеджеру загрузок её не передать, запрос уходил без
 * сессии и сервер отвечал 401. Поэтому качаем сами и подкладываем cookie из
 * {@link CookieManager}: то же самое хранилище, что и у страницы, включая HttpOnly.
 *
 * <p>Порядок: сначала нативный поток (переживает большие файлы — байты идут сразу
 * на диск). Если сервер не пустил по cookie (401/403) или соединение сорвалось —
 * пробуем через страницу: {@code fetch} с {@code credentials:'include'} и base64.
 * Этот путь нужен ещё и для {@code blob:}-ссылок, которые нативно не открыть.
 */
final class Downloader {

    static final String MIME_APK = "application/vnd.android.package-archive";

    /** Больше этого через страницу не тянем: base64 в строке JS легко роняет WebView. */
    private static final long PAGE_FETCH_LIMIT = 8L * 1024 * 1024;

    /** Схема, которой DSH-оболочка на десктопе подменяет адреса файлов. */
    private static final String APP_SCHEME = "dsh-app://app";

    private Downloader() {
    }

    static void handle(MainActivity owner, WebView web, String rawUrl,
                       String contentDisposition, String mimeType) {
        handle(owner, web, rawUrl, contentDisposition, mimeType, null);
    }

    /** Ссылка из перехваченного клика: имя файла уже известно из атрибута download. */
    static void handleNamed(MainActivity owner, WebView web, String rawUrl, String nameHint) {
        handle(owner, web, rawUrl, null, null, nameHint);
    }

    static void handle(MainActivity owner, WebView web, String rawUrl,
                       String contentDisposition, String mimeType, String nameHint) {
        String url = normalize(owner, rawUrl);
        if (url == null || url.isEmpty()) {
            owner.toastText(owner.getString(R.string.download_failed));
            return;
        }
        String mime = mimeType == null ? "" : mimeType.trim();
        if (mime.isEmpty() || "application/octet-stream".equals(mime)) {
            mime = guessMime(url, contentDisposition);
        }
        final String finalMime = mime;
        final String hinted = nameHint == null ? "" : nameHint.trim();
        final String name = hinted.isEmpty()
                ? safeName(URLUtil.guessFileName(url, contentDisposition, mime), url)
                : safeName(hinted, url);

        if (url.startsWith("data:")) {
            saveDataUrl(owner, url, name, finalMime);
            return;
        }
        if (url.startsWith("blob:")) {
            owner.toastText(owner.getString(R.string.download_saving, name));
            fetchThroughPage(owner, web, url, name, finalMime);
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            owner.toastText(owner.getString(R.string.download_failed));
            return;
        }

        owner.toastText(owner.getString(R.string.download_saving, name));
        final String target = url;
        final String agent = web.getSettings().getUserAgentString();
        final String referer = web.getUrl();
        new Thread(new Runnable() {
            @Override
            public void run() {
                downloadNatively(owner, web, target, name, finalMime, agent, referer);
            }
        }, "dsh-download").start();
    }

    // ------------------------------------------------------------ нативная загрузка

    private static void downloadNatively(MainActivity owner, WebView web, String url,
                                         String name, String mime, String agent, String referer) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(60_000);
            connection.setRequestProperty("Accept", "*/*");
            if (agent != null && !agent.isEmpty()) {
                connection.setRequestProperty("User-Agent", agent);
            }
            String cookie = cookieFor(url);
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", cookie);
            }
            if (referer != null) {
                connection.setRequestProperty("Referer", referer);
            }

            int code = connection.getResponseCode();
            if (code == 401 || code == 403) {
                // куки не подошли — пусть попробует сама страница
                fetchFromUi(owner, web, url, name, mime);
                return;
            }
            if (code < 200 || code >= 300) {
                owner.toastText(owner.getString(R.string.download_failed_http, "HTTP " + code));
                return;
            }

            long length = connection.getContentLengthLong();
            if (length > 0 && length > PAGE_FETCH_LIMIT * 64) {
                owner.toastText(owner.getString(R.string.download_failed_reason,
                        "файл слишком большой (" + (length / (1024 * 1024)) + " МБ)"));
                return;
            }

            String contentType = connection.getContentType();
            boolean pageInsteadOfFile = contentType != null
                    && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")
                    && !url.toLowerCase(java.util.Locale.ROOT).contains(".html");
            if (pageInsteadOfFile) {
                // вместо файла пришла страница — почти наверняка форма входа
                fetchFromUi(owner, web, url, name, mime);
                return;
            }

            String disposition = connection.getHeaderField("Content-Disposition");
            String finalName = safeName(URLUtil.guessFileName(url, disposition, mime), url);

            InputStream in = connection.getInputStream();
            String where;
            Uri uri = null;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    uri = insertPending(owner, finalName, mime);
                    OutputStream out = owner.getContentResolver().openOutputStream(uri);
                    if (out == null) {
                        throw new IOException("нет потока записи");
                    }
                    try {
                        copy(in, out);
                    } finally {
                        out.close();
                    }
                    markReady(owner, uri);
                    where = Environment.DIRECTORY_DOWNLOADS + "/" + finalName;
                } else {
                    File dir = downloadsDir(owner);
                    File file = new File(dir, finalName);
                    FileOutputStream out = new FileOutputStream(file);
                    try {
                        copy(in, out);
                    } finally {
                        out.close();
                    }
                    where = file.getAbsolutePath();
                }
            } finally {
                in.close();
            }

            owner.toastText(owner.getString(R.string.download_saved, where));
            if (uri != null && MIME_APK.equals(mime)) {
                openInstaller(owner, uri);
            }
        } catch (final Throwable t) {
            // сеть могла отвалиться на половине — пробуем через страницу
            String reason = t.getMessage();
            if (reason != null && (reason.contains("HTTP 401") || reason.contains("HTTP 403"))) {
                fetchFromUi(owner, web, url, name, mime);
                return;
            }
            owner.toastText(owner.getString(R.string.download_failed_reason,
                    reason == null || reason.isEmpty() ? t.getClass().getSimpleName() : reason));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String cookieFor(String url) {
        try {
            CookieManager cookies = CookieManager.getInstance();
            String direct = cookies.getCookie(url);
            if (direct != null && !direct.isEmpty()) {
                return direct;
            }
            Uri uri = Uri.parse(url);
            String root = uri.getScheme() + "://" + uri.getHost()
                    + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + "/";
            return cookies.getCookie(root);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        out.flush();
    }

    private static File downloadsDir(MainActivity owner) throws IOException {
        File dir = owner.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) {
            throw new IOException("нет внешнего хранилища");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("не удалось создать папку");
        }
        return dir;
    }

    private static Uri insertPending(MainActivity owner, String name, String mime) throws IOException {
        ContentValues meta = new ContentValues();
        meta.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        meta.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        meta.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        meta.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = owner.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, meta);
        if (uri == null) {
            throw new IOException("хранилище недоступно");
        }
        return uri;
    }

    private static void markReady(MainActivity owner, Uri uri) {
        ContentValues ready = new ContentValues();
        ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
        owner.getContentResolver().update(uri, ready, null, null);
    }

    /** WebView живёт в UI-потоке, поэтому отложенный путь идёт через него. */
    private static void fetchFromUi(final MainActivity owner, final WebView web, final String url,
                                    final String name, final String mime) {
        owner.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                fetchThroughPage(owner, web, url, name, mime);
            }
        });
    }

    // ------------------------------------------------------------ загрузка через страницу

    private static void fetchThroughPage(final MainActivity owner, WebView web, final String url,
                                         final String name, final String mime) {
        String js = "(async()=>{try{"
                + "const r=await fetch(" + JSONObject.quote(url) + ","
                + "{credentials:'include',cache:'no-store'});"
                + "if(!r.ok)return 'HTTP '+r.status+(r.statusText?(' '+r.statusText):'');"
                + "const n=Number(r.headers.get('content-length')||0);"
                + "if(n>" + PAGE_FETCH_LIMIT + ")return 'BIG '+n;"
                + "const b=await r.arrayBuffer();const u=new Uint8Array(b);const C=0x8000;let s='';"
                + "for(let i=0;i<u.length;i+=C){s+=String.fromCharCode.apply(null,u.subarray(i,i+C))}"
                + "return 'OK'+btoa(s)"
                + "}catch(e){return 'ERR '+((e&&e.message)||e)}})()";
        try {
            web.evaluateJavascript(js, new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String value) {
                    String text = jsString(value);
                    if (text == null || text.isEmpty()) {
                        owner.toastText(owner.getString(R.string.download_failed));
                        return;
                    }
                    if (text.startsWith("OK")) {
                        byte[] data;
                        try {
                            data = Base64.decode(text.substring(2), Base64.DEFAULT);
                        } catch (Throwable t) {
                            owner.toastText(owner.getString(R.string.download_failed));
                            return;
                        }
                        if (data.length == 0) {
                            owner.toastText(owner.getString(R.string.download_failed));
                            return;
                        }
                        saveBytes(owner, data, name, mime);
                        return;
                    }
                    if (text.startsWith("HTTP")) {
                        owner.toastText(owner.getString(R.string.download_failed_http,
                                text.substring(4).trim()));
                        return;
                    }
                    if (text.startsWith("BIG")) {
                        owner.toastText(owner.getString(R.string.download_failed_reason,
                                "файл больше 8 МБ и сервер не отдал его напрямую"));
                        return;
                    }
                    owner.toastText(owner.getString(R.string.download_failed_reason,
                            text.startsWith("ERR") ? text.substring(3).trim() : text));
                }
            });
        } catch (Throwable t) {
            owner.toastText(owner.getString(R.string.download_failed));
        }
    }

    // ------------------------------------------------------------ вспомогательное сохранение

    private static void saveBytes(MainActivity owner, byte[] data, String name, String mime) {
        Uri uri = null;
        String where;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                uri = insertPending(owner, name, mime);
                OutputStream out = owner.getContentResolver().openOutputStream(uri);
                if (out == null) {
                    throw new IOException("нет потока записи");
                }
                try {
                    out.write(data);
                    out.flush();
                } finally {
                    out.close();
                }
                markReady(owner, uri);
                where = Environment.DIRECTORY_DOWNLOADS + "/" + name;
            } else {
                File file = new File(downloadsDir(owner), name);
                FileOutputStream out = new FileOutputStream(file);
                try {
                    out.write(data);
                    out.flush();
                } finally {
                    out.close();
                }
                where = file.getAbsolutePath();
            }
        } catch (Throwable t) {
            String reason = t.getMessage();
            owner.toastText(reason == null || reason.isEmpty()
                    ? owner.getString(R.string.download_failed)
                    : owner.getString(R.string.download_failed_reason, reason));
            return;
        }
        owner.toastText(owner.getString(R.string.download_saved, where));
        if (uri != null && MIME_APK.equals(mime)) {
            openInstaller(owner, uri);
        }
    }

    private static void saveDataUrl(MainActivity owner, String url, String name, String mime) {
        try {
            int comma = url.indexOf(',');
            if (comma < 0) {
                owner.toastText(owner.getString(R.string.download_failed));
                return;
            }
            String head = url.substring(0, comma);
            String body = url.substring(comma + 1);
            byte[] data;
            if (head.contains(";base64")) {
                data = Base64.decode(body, Base64.DEFAULT);
            } else {
                data = Uri.decode(body).getBytes("UTF-8");
            }
            if (data.length == 0) {
                owner.toastText(owner.getString(R.string.download_failed));
                return;
            }
            saveBytes(owner, data, name, mime);
        } catch (Throwable t) {
            owner.toastText(owner.getString(R.string.download_failed));
        }
    }

    /** Кнопка «Установить» для скачанного APK — чтобы файл не искать в «Загрузках». */
    static void openInstaller(final MainActivity owner, final Uri uri) {
        owner.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, MIME_APK);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
                    owner.startActivity(intent);
                } catch (Throwable ignored) {
                    // установщик недоступен — файл всё равно лежит в «Загрузках»
                }
            }
        });
    }

    // ------------------------------------------------------------ разбор ссылки

    /**
     * Приводит адрес к обычному http(s): оболочка на десктопе подменяет файловые
     * ссылки схемой {@code dsh-app://app/...}, в WebView такие адреса ничего не значат.
     */
    private static String normalize(MainActivity owner, String raw) {
        if (raw == null) {
            return null;
        }
        String url = raw.trim();
        if (url.isEmpty()) {
            return url;
        }
        String origin = owner.serverOrigin();
        if (url.startsWith(APP_SCHEME + "/")) {
            String rest = url.substring(APP_SCHEME.length());
            return origin == null ? null : origin + rest;
        }
        if (origin == null) {
            return url;
        }
        // Ссылка может быть собрана с публичным именем сервера, а приложение
        // сидит на другом адресе (LAN IP, другой порт). Тогда куки не те, и
        // запрос упирается в 401 — переносим путь на адрес приложения.
        try {
            Uri target = Uri.parse(url);
            Uri base = Uri.parse(origin);
            String host = target.getHost() == null ? "" : target.getHost().toLowerCase(java.util.Locale.ROOT);
            String own = base.getHost() == null ? "" : base.getHost().toLowerCase(java.util.Locale.ROOT);
            String path = target.getPath() == null ? "" : target.getPath();
            boolean apiFile = path.startsWith("/api/");
            boolean otherHost = !host.equals(own) || target.getPort() != base.getPort();
            if (apiFile && otherHost && !host.isEmpty()) {
                StringBuilder out = new StringBuilder(origin).append(path);
                if (target.getEncodedQuery() != null) {
                    out.append('?').append(target.getEncodedQuery());
                }
                return out.toString();
            }
        } catch (Throwable ignored) {
            // разбор не удался — отдаём адрес как есть
        }
        return url;
    }

    private static String jsString(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty() || "null".equals(text)) {
            return null;
        }
        try {
            Object parsed = new JSONTokener(text).nextValue();
            return parsed instanceof String ? (String) parsed : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String safeName(String name, String url) {
        String out = name == null ? "" : name.trim();
        if (isGeneric(out)) {
            String fromPath = queryFileName(url);
            out = fromPath != null ? fromPath : lastSegment(url);
        }
        out = out.replace('/', '_').replace('\\', '_');
        StringBuilder clean = new StringBuilder(out.length());
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            clean.append(c < 0x20 || c == 0x7f ? '_' : c);
        }
        out = clean.toString().trim();
        return out.isEmpty() ? "download.bin" : out;
    }

    /** Имена вида downloadfile.bin ничего не говорят — берём настоящее из ?path=… */
    private static boolean isGeneric(String name) {
        if (name == null || name.isEmpty()) {
            return true;
        }
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("downloadfile") || "file".equals(lower) || "download".equals(lower);
    }

    private static String queryFileName(String url) {
        try {
            String path = Uri.parse(url).getQueryParameter("path");
            if (path != null && !path.trim().isEmpty()) {
                String clear = path.trim();
                int cut = clear.lastIndexOf('/');
                String last = cut < 0 ? clear : clear.substring(cut + 1);
                if (!last.isEmpty() && last.contains(".")) {
                    return last;
                }
            }
        } catch (Throwable ignored) {
            // имя придумаем ниже
        }
        return null;
    }

    private static String lastSegment(String url) {
        try {
            String path = Uri.parse(url).getLastPathSegment();
            if (path != null && !path.trim().isEmpty()) {
                return path.trim();
            }
        } catch (Throwable ignored) {
            // остаётся имя по умолчанию
        }
        return "download.bin";
    }

    static String guessMime(String url, String contentDisposition) {
        String lower = (url + " " + (contentDisposition == null ? "" : contentDisposition))
                .toLowerCase(java.util.Locale.ROOT);
        if (lower.contains(".apk")) {
            return MIME_APK;
        }
        if (lower.contains(".pdf")) {
            return "application/pdf";
        }
        if (lower.contains(".zip")) {
            return "application/zip";
        }
        if (lower.contains(".png")) {
            return "image/png";
        }
        if (lower.contains(".jpg") || lower.contains(".jpeg")) {
            return "image/jpeg";
        }
        return "application/octet-stream";
    }
}
