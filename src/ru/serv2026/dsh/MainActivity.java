package ru.serv2026.dsh;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Нативная оболочка вокруг веб-интерфейса DeepSeek Harness: одно окно без адресной строки,
 * адрес сервера задаётся при первом запуске, вход защищён блокировкой устройства.
 */
public final class MainActivity extends Activity {

    /** Пропустить блокировку при первом запуске сразу после настройки сервера. */
    static final String EXTRA_SKIP_LOCK = "skip_lock";

    private static final int REQ_PICK_FILE = 1001;
    private static final int REQ_PERMISSION = 1002;
    private static final int REQ_LOCK = 1003;
    private static final int REQ_SETTINGS = 1004;
    private static final int REQ_SETUP = 1005;
    private static final int REQ_PIN = 1006;

    /**
     * Сколько приложение может пробыть в фоне, прежде чем снова спросить разблокировку.
     * Отсчёт идёт от момента ухода в фон, а не от разблокировки: пока окно на экране,
     * приложение считается используемым.
     */
    private static final long RELOCK_AFTER_MS = 15 * 60_000L;
    private static final long LONG_PRESS_BACK_MS = 1200L;

    private Prefs prefs;

    private WebView web;
    private FrameLayout root;
    private LinearLayout errorPanel;
    private TextView errorDetail;

    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;

    private String loadedUrl;
    private boolean tokenPending;
    private boolean loadedOnce;

    private String downloadScript;

    private long lastBackPressAt;
    private long backDownAt;
    /** Последний момент, когда окно было на экране (или вход только что подтверждён). */
    private long unlockedAt;
    private boolean askingCredential;
    private boolean suppressNextLock;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTheme(R.style.AppTheme);

        prefs = new Prefs(this);
        if (!prefs.hasServer()) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_SKIP_LOCK, false)) {
            unlockedAt = System.currentTimeMillis();
        }

        applySystemBars();

        root = new FrameLayout(this);
        root.setBackgroundColor(color(R.color.bg));

        web = new WebView(this);
        web.setBackgroundColor(color(R.color.bg));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        configure(web);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener(new Downloads());
        web.addJavascriptInterface(new DownloadBridge(this), "DSHNative");
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorPanel = buildErrorPanel();
        root.addView(errorPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        errorPanel.setVisibility(View.GONE);

        setContentView(root);

        loadedUrl = prefs.url();
        Bundle webState = state == null ? null : state.getBundle("web");
        if (webState != null) {
            loadedOnce = state.getBoolean("loaded", false);
            web.restoreState(webState);
        } else {
            String token = prefs.token();
            tokenPending = token != null && !token.isEmpty();
            web.loadUrl(tokenPending ? withToken(loadedUrl, token) : loadedUrl);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        maybeLock();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web == null) {
            return;
        }
        if (!askingCredential && root != null && root.getVisibility() != View.VISIBLE) {
            root.setVisibility(View.VISIBLE);
        }
        String current = prefs.url();
        if (current != null && !current.equals(loadedUrl)) {
            loadedUrl = current;
            loadedOnce = false;
            web.clearHistory();
            hideError();
            web.loadUrl(loadedUrl);
        }
    }

    // ---------------------------------------------------------------- блокировка

    private void maybeLock() {
        if (web == null || askingCredential) {
            return;
        }
        if (suppressNextLock) {
            suppressNextLock = false;
            // Короткий заход в настройки не должен требовать входа заново,
            // а долгий — обычная отлучка, её проверяем ниже.
            if (System.currentTimeMillis() - unlockedAt <= RELOCK_AFTER_MS) {
                unlockedAt = System.currentTimeMillis();
                return;
            }
        }
        String mode = prefs.effectiveLock();
        if (Prefs.LOCK_NONE.equals(mode)) {
            return;
        }
        if (System.currentTimeMillis() - unlockedAt <= RELOCK_AFTER_MS) {
            return;
        }
        if (Prefs.LOCK_PIN.equals(mode)) {
            askingCredential = true;
            try {
                startActivityForResult(new Intent(this, PinActivity.class), REQ_PIN);
            } catch (ActivityNotFoundException e) {
                askingCredential = false;
                unlockedAt = System.currentTimeMillis();
            }
            return;
        }
        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null || !keyguard.isKeyguardSecure()) {
            return;
        }
        Intent confirm = keyguard.createConfirmDeviceCredentialIntent(
                getString(R.string.lock_title), getString(R.string.lock_subtitle));
        if (confirm == null) {
            unlockedAt = System.currentTimeMillis();
            return;
        }
        askingCredential = true;
        try {
            startActivityForResult(confirm, REQ_LOCK);
        } catch (ActivityNotFoundException e) {
            askingCredential = false;
            unlockedAt = System.currentTimeMillis();
        }
    }

    // ---------------------------------------------------------------- настройки

    private void applySystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(color(R.color.bar));
        window.setNavigationBarColor(color(R.color.bar));

        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (night) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        } else {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        decor.setSystemUiVisibility(flags);
    }

    private void configure(WebView view) {
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setGeolocationEnabled(false);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);
    }

    // ---------------------------------------------------------------- веб-слой

    private final class Client extends WebViewClient {

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return route(request.getUrl());
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            loadedOnce = true;
            hideError();
            injectDownloadBridge(view);
            if (tokenPending) {
                tokenPending = false;
                prefs.clearToken();
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) {
                return;
            }
            if (loadedOnce) {
                toast(R.string.error_title);
                return;
            }
            CharSequence text = error == null ? null : error.getDescription();
            showError(text == null ? "" : text.toString());
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            try {
                if (root != null) {
                    root.removeView(view);
                }
                view.destroy();
            } catch (Throwable ignored) {
                // остаётся только перезапуск
            }
            Intent restart = getIntent();
            finish();
            startActivity(restart);
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                         FileChooserParams params) {
            if (fileCallback != null) {
                fileCallback.onReceiveValue(null);
            }
            fileCallback = callback;
            try {
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType("*/*");
                if (params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                startActivityForResult(Intent.createChooser(pick, null), REQ_PICK_FILE);
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                toast(R.string.file_pick_failed);
                return false;
            }
            return true;
        }

        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            pendingPermission = request;
            List<String> needed = new ArrayList<>();
            for (String resource : request.getResources()) {
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)
                        && !granted(Manifest.permission.RECORD_AUDIO)) {
                    needed.add(Manifest.permission.RECORD_AUDIO);
                } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)
                        && !granted(Manifest.permission.CAMERA)) {
                    needed.add(Manifest.permission.CAMERA);
                }
            }
            if (needed.isEmpty()) {
                request.grant(request.getResources());
                pendingPermission = null;
            } else {
                requestPermissions(needed.toArray(new String[0]), REQ_PERMISSION);
            }
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                       GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }
    }

    private final class Downloads implements DownloadListener {
        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                    String mimeType, long contentLength) {
            // Байты забирает сама страница: у менеджера загрузок нет сессии WebView.
            Downloader.handle(MainActivity.this, web, url, contentDisposition, mimeType);
        }
    }

    // ---------------------------------------------------------------- навигация

    WebView webView() {
        return web;
    }

    /** Скрипт-перехватчик кликов по <a download>: blob:-адреса уходят в DownloadBridge. */
    private void injectDownloadBridge(WebView view) {
        try {
            if (downloadScript == null) {
                java.io.InputStream in = getResources().openRawResource(R.raw.dsh_download);
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                }
                in.close();
                downloadScript = new String(buffer.toByteArray(), "UTF-8");
            }
            view.evaluateJavascript(downloadScript, null);
        } catch (Throwable ignored) {
            // без моста останется штатный DownloadListener
        }
    }

    /** Корень сервера без пути — из него собираются адреса вида dsh-app://app/... */
    String serverOrigin() {
        String base = loadedUrl != null ? loadedUrl : (prefs == null ? null : prefs.url());
        if (base == null) {
            return null;
        }
        Uri uri = Uri.parse(base);
        if (uri.getScheme() == null || uri.getHost() == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(uri.getScheme()).append("://").append(uri.getHost());
        if (uri.getPort() > 0) {
            out.append(':').append(uri.getPort());
        }
        return out.toString();
    }

    private String withToken(String base, String token) {
        if (base == null) {
            return null;
        }
        if (token == null || token.isEmpty()) {
            return base;
        }
        return base + (base.contains("?") ? "&" : "?") + "token=" + Uri.encode(token);
    }

    private boolean route(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() == null
                ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ("http".equals(scheme) || "https".equals(scheme)) {
            String serverHost = loadedUrl == null ? "" : String.valueOf(Uri.parse(loadedUrl).getHost()).toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.equals(serverHost)) {
                return false;
            }
            openExternally(uri);
            return true;
        }
        if ("mailto".equals(scheme) || "tel".equals(scheme) || "sms".equals(scheme)
                || "market".equals(scheme) || "tg".equals(scheme)
                || "whatsapp".equals(scheme) || "geo".equals(scheme)) {
            openExternally(uri);
            return true;
        }
        return false;
    }

    private void openExternally(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast(R.string.error_hint);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.getRepeatCount() == 0) {
            backDownAt = System.currentTimeMillis();
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK
                && System.currentTimeMillis() - backDownAt > LONG_PRESS_BACK_MS) {
            openSettings();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (errorPanel != null && errorPanel.getVisibility() == View.VISIBLE) {
            hideError();
            web.loadUrl(loadedUrl);
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressAt < 2000L) {
            super.onBackPressed();
            return;
        }
        lastBackPressAt = now;
        toast(R.string.back_again);
    }

    private void openSettings() {
        suppressNextLock = true;
        startActivityForResult(new Intent(this, SettingsActivity.class), REQ_SETTINGS);
    }

    // ---------------------------------------------------------------- экран ошибки

    private LinearLayout buildErrorPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = dp(28);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(color(R.color.bg));

        TextView title = new TextView(this);
        title.setText(R.string.error_title);
        title.setTextSize(20f);
        title.setTextColor(color(R.color.fg));
        title.setGravity(Gravity.CENTER);

        TextView hint = new TextView(this);
        hint.setText(R.string.error_hint);
        hint.setTextSize(14f);
        hint.setTextColor(color(R.color.fg_muted));
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, dp(6));

        errorDetail = new TextView(this);
        errorDetail.setTextSize(12f);
        errorDetail.setTextColor(color(R.color.fg_muted));
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setPadding(0, 0, 0, dp(22));

        Button retry = new Button(this);
        retry.setText(R.string.retry);
        retry.setTextColor(color(R.color.btn_text));
        retry.setBackgroundColor(color(R.color.btn));
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideError();
                    web.loadUrl(withToken(loadedUrl, prefs.token()));
            }
        });

        Button change = new Button(this);
        change.setText(R.string.change_address);
        change.setTextColor(color(R.color.fg));
        change.setBackgroundColor(0);
        change.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(MainActivity.this, SetupActivity.class);
                intent.putExtra(SetupActivity.EXTRA_PREFILL, loadedUrl);
                intent.putExtra(SetupActivity.EXTRA_IN_SETTINGS, true);
                startActivityForResult(intent, REQ_SETUP);
            }
        });

        Button browse = new Button(this);
        browse.setText(R.string.open_in_browser);
        browse.setTextColor(color(R.color.fg));
        browse.setBackgroundColor(0);
        browse.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String current = web.getUrl();
                boolean usable = current != null
                        && (current.startsWith("http://") || current.startsWith("https://"));
                openExternally(Uri.parse(usable ? current : loadedUrl));
            }
        });

        box.addView(title);
        box.addView(hint);
        box.addView(errorDetail);
        box.addView(retry, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(change, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(browse, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private void showError(String detail) {
        errorDetail.setText(detail == null ? "" : detail.trim());
        errorPanel.setVisibility(View.VISIBLE);
        web.setVisibility(View.GONE);
    }

    private void hideError() {
        if (errorPanel != null) {
            errorPanel.setVisibility(View.GONE);
        }
        if (web != null) {
            web.setVisibility(View.VISIBLE);
        }
    }

    // ---------------------------------------------------------------- служебное

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_LOCK) {
            askingCredential = false;
            if (resultCode == RESULT_OK) {
                unlockedAt = System.currentTimeMillis();
            } else {
                finish();
            }
            return;
        }
        if (requestCode == REQ_PIN) {
            askingCredential = false;
            if (resultCode == RESULT_OK) {
                unlockedAt = System.currentTimeMillis();
            } else {
                finish();
            }
            return;
        }
        if (requestCode == REQ_SETTINGS) {
            unlockedAt = System.currentTimeMillis();
            return;
        }
        if (requestCode == REQ_SETUP) {
            hideError();
            String current = prefs.url();
            if (current != null) {
                loadedUrl = current;
                web.loadUrl(loadedUrl);
            }
            return;
        }
        if (requestCode == REQ_PICK_FILE) {
            if (fileCallback == null) {
                return;
            }
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    result = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        result[i] = clip.getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode == REQ_PERMISSION && pendingPermission != null) {
            boolean allGranted = results != null && results.length > 0;
            if (results != null) {
                for (int result : results) {
                    if (result != PackageManager.PERMISSION_GRANTED) {
                        allGranted = false;
                    }
                }
            }
            if (allGranted) {
                pendingPermission.grant(pendingPermission.getResources());
            } else {
                pendingPermission.deny();
                if (permissions != null) {
                    for (String permission : permissions) {
                        if (Manifest.permission.RECORD_AUDIO.equals(permission)) {
                            toast(R.string.mic_denied);
                        }
                    }
                }
            }
            pendingPermission = null;
        }
        super.onRequestPermissionsResult(requestCode, permissions, results);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) {
            Bundle webState = new Bundle();
            web.saveState(webState);
            outState.putBundle("web", webState);
            outState.putBoolean("loaded", loadedOnce);
        }
    }

    @Override
    protected void onStop() {
        CookieManager.getInstance().flush();
        // Пока окно было на экране, пользователь работал с приложением: отсчёт
        // «бездействия» начинается только с ухода в фон.
        if (!askingCredential) {
            unlockedAt = System.currentTimeMillis();
        }
        // В списке недавних задач не должно быть видно переписку, если вход защищён.
        if (root != null && !Prefs.LOCK_NONE.equals(prefs.effectiveLock())) {
            root.setVisibility(View.INVISIBLE);
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && web != null) {
            try {
                root.removeView(web);
                web.destroy();
            } catch (Throwable ignored) {
                // уже уничтожен
            }
            web = null;
        }
        super.onDestroy();
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private int color(int resId) {
        return getResources().getColor(resId, getTheme());
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void toast(int resId) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show();
    }

    /** Тост с готовым текстом — для сообщений о загрузке файлов (в том числе из фона). */
    void toastText(final String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(this, text, Toast.LENGTH_LONG).show();
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, text, Toast.LENGTH_LONG).show();
            }
        });
    }
}
