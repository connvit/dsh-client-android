package ru.serv2026.dsh;

import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Мост для загрузок, которые страница делает через {@code blob:}.
 *
 * <p>Веб-интерфейс DSH сохраняет файл так: скачивает его в Blob, делает
 * {@code URL.createObjectURL} и программно щёлкает по {@code <a download>}.
 * Снаружи такой адрес не открыть — его знает только страница. Поэтому байты
 * забирает скрипт {@code res/raw/dsh_download.js} и отдаёт сюда кусками,
 * а мы сразу пишем их на диск (файл любого размера, без base64 в памяти).
 */
public final class DownloadBridge {

    private final MainActivity owner;

    private OutputStream out;
    private Uri uri;
    private File file;
    private String name = "download.bin";
    private String mime = "application/octet-stream";
    private long written;
    private boolean broken;

    DownloadBridge(MainActivity owner) {
        this.owner = owner;
    }

    @JavascriptInterface
    public boolean begin(String name, String type) {
        close(true);
        String clean = sanitize(name);
        String kind = type == null ? "" : type.trim();
        if (kind.isEmpty() || kind.contains("octet-stream")) {
            kind = Downloader.guessMime(clean, null);
        }
        this.name = clean;
        this.mime = kind;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues meta = new ContentValues();
                meta.put(MediaStore.MediaColumns.DISPLAY_NAME, clean);
                meta.put(MediaStore.MediaColumns.MIME_TYPE, kind);
                meta.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                meta.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = owner.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, meta);
                if (uri == null) {
                    throw new IOException("хранилище недоступно");
                }
                out = owner.getContentResolver().openOutputStream(uri);
            } else {
                File dir = owner.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) {
                    throw new IOException("нет внешнего хранилища");
                }
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("не удалось создать папку");
                }
                file = new File(dir, clean);
                out = new FileOutputStream(file);
            }
            if (out == null) {
                throw new IOException("нет потока записи");
            }
            written = 0;
            broken = false;
            owner.toastText(owner.getString(R.string.download_saving, clean));
            return true;
        } catch (Throwable t) {
            close(true);
            return false;
        }
    }

    @JavascriptInterface
    public void chunk(String data) {
        if (broken || data == null || data.isEmpty()) {
            return;
        }
        OutputStream stream = out;
        if (stream == null) {
            broken = true;
            return;
        }
        try {
            byte[] bytes = Base64.decode(data, Base64.DEFAULT);
            stream.write(bytes);
            written += bytes.length;
        } catch (Throwable t) {
            broken = true;
        }
    }

    @JavascriptInterface
    public void end() {
        if (written <= 0) {
            fail("файл пустой");
            return;
        }
        try {
            if (out != null) {
                out.flush();
            }
        } catch (Throwable ignored) {
            // дозапись не удалась — ниже проверим размер
        }
        long size = written;
        boolean intact = !broken;
        String location = where();
        Uri target = uri;
        close(false);
        if (!intact || size <= 0) {
            owner.toastText(owner.getString(R.string.download_failed));
            return;
        }
        owner.toastText(owner.getString(R.string.download_saved, location));
        if (target != null && Downloader.MIME_APK.equals(mime)) {
            Downloader.openInstaller(owner, target);
        }
    }

    @JavascriptInterface
    public void fail(String reason) {
        close(true);
        String text = reason == null || reason.trim().isEmpty()
                ? owner.getString(R.string.download_failed)
                : owner.getString(R.string.download_failed_reason, reason.trim());
        owner.toastText(text);
    }

    /** Обычная http(s)-ссылка: качаем нативно, с cookie сессии. */
    @JavascriptInterface
    public void saveUrl(final String url, final String hint) {
        final MainActivity activity = owner;
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Downloader.handleNamed(activity, activity.webView(), url, hint);
            }
        });
    }

    // ---------------------------------------------------------------- служебное

    private String where() {
        if (uri != null) {
            return Environment.DIRECTORY_DOWNLOADS + "/" + name;
        }
        return file == null ? name : file.getAbsolutePath();
    }

    /** Закрывает поток; при ошибке удаляет недописанный черновик из «Загрузок». */
    private void close(boolean drop) {
        if (out != null) {
            try {
                out.close();
            } catch (Throwable ignored) {
                // уже нечего спасать
            }
        }
        out = null;
        if (drop) {
            if (uri != null) {
                try {
                    owner.getContentResolver().delete(uri, null, null);
                } catch (Throwable ignored) {
                    // запись останется невидимой (IS_PENDING=1)
                }
            }
            if (file != null) {
                // noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } else if (uri != null) {
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            try {
                owner.getContentResolver().update(uri, ready, null, null);
            } catch (Throwable ignored) {
                // файл всё равно на месте
            }
        }
        uri = null;
        file = null;
        written = 0;
    }

    private static String sanitize(String name) {
        String out = name == null ? "" : name.trim();
        out = out.replace('/', '_').replace('\\', '_');
        StringBuilder clean = new StringBuilder(out.length());
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            clean.append(c < 0x20 || c == 0x7f ? '_' : c);
        }
        out = clean.toString().trim();
        return out.isEmpty() ? "download.bin" : out;
    }
}
