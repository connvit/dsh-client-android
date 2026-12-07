package ru.serv2026.dsh;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Первый запуск и смена сервера: адрес DSH и выбор способа входа — логин с паролем
 * (сервер проверяет их сам и отдаёт cookie сессии) или одноразовая токен-ссылка.
 */
public final class SetupActivity extends Activity {

    public static final String EXTRA_PREFILL = "prefill";
    public static final String EXTRA_IN_SETTINGS = "in_settings";

    private Prefs prefs;

    private EditText urlInput;
    private EditText userInput;
    private EditText passInput;
    private RadioButton loginRadio;
    private RadioButton tokenRadio;
    private View loginBlock;
    private View tokenBlock;
    private TextView status;
    private Button connect;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTheme(R.style.AppTheme);
        prefs = new Prefs(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(color(R.color.bg));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24);
        box.setPadding(pad, dp(40), pad, pad);
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(R.string.setup_title);
        title.setTextSize(24f);
        title.setTextColor(color(R.color.fg));
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.setup_hint);
        hint.setTextSize(14f);
        hint.setTextColor(color(R.color.fg_muted));
        hint.setPadding(0, dp(10), 0, dp(18));
        box.addView(hint);

        box.addView(label(R.string.setup_address));
        urlInput = field(R.string.setup_example,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String prefill = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PREFILL);
        urlInput.setText(prefill != null ? prefill : (prefs.url() == null ? "" : prefs.url()));
        box.addView(urlInput);

        box.addView(label(R.string.setup_method));
        RadioGroup methods = new RadioGroup(this);
        methods.setOrientation(RadioGroup.VERTICAL);
        loginRadio = radio(R.string.setup_method_login);
        tokenRadio = radio(R.string.setup_method_token);
        methods.addView(loginRadio);
        methods.addView(tokenRadio);
        boolean tokenPreferred = Prefs.AUTH_TOKEN.equals(prefs.authMode())
                || (prefs.token() != null && !prefs.token().isEmpty());
        // Сначала выставляем выбор, потом подписываемся: applyMode() трогает ещё не
        // созданные поля и кнопку.
        (tokenPreferred ? tokenRadio : loginRadio).setChecked(true);
        methods.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                applyMode();
            }
        });
        box.addView(methods);

        LinearLayout login = new LinearLayout(this);
        login.setOrientation(LinearLayout.VERTICAL);
        login.addView(label(R.string.setup_login_user));
        userInput = field(R.string.setup_login_user_example,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        userInput.setText(prefs.loginUser() == null ? "" : prefs.loginUser());
        login.addView(userInput);
        login.addView(label(R.string.setup_login_password));
        passInput = field(R.string.setup_login_password_example,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        login.addView(passInput);
        loginBlock = login;
        box.addView(login);

        TextView tokenNote = new TextView(this);
        tokenNote.setText(R.string.setup_token_hint);
        tokenNote.setTextSize(13f);
        tokenNote.setTextColor(color(R.color.fg_muted));
        tokenNote.setPadding(0, dp(6), 0, 0);
        tokenBlock = tokenNote;
        box.addView(tokenNote);

        connect = new Button(this);
        connect.setTextColor(color(R.color.btn_text));
        connect.setBackgroundColor(color(R.color.btn));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(22);
        connect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onConnectClick();
            }
        });
        box.addView(connect, lp);

        status = new TextView(this);
        status.setTextSize(13f);
        status.setTextColor(color(R.color.fg_muted));
        status.setPadding(0, dp(16), 0, 0);
        box.addView(status);

        TextView about = new TextView(this);
        about.setText(R.string.setup_about);
        about.setTextSize(12f);
        about.setTextColor(color(R.color.fg_muted));
        about.setPadding(0, dp(32), 0, 0);
        box.addView(about);

        setContentView(scroll);
        applyMode();
    }

    // ---------------------------------------------------------------- вид

    private TextView label(int textId) {
        TextView view = new TextView(this);
        view.setText(textId);
        view.setTextSize(12f);
        view.setTextColor(color(R.color.fg_muted));
        view.setPadding(0, dp(14), 0, dp(2));
        return view;
    }

    private EditText field(int hintId, int inputType) {
        EditText view = new EditText(this);
        view.setHint(hintId);
        view.setInputType(inputType);
        view.setSingleLine(true);
        view.setTextColor(color(R.color.fg));
        view.setHintTextColor(color(R.color.fg_muted));
        return view;
    }

    private RadioButton radio(int textId) {
        RadioButton view = new RadioButton(this);
        view.setText(textId);
        view.setTextColor(color(R.color.fg));
        view.setTextSize(15f);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    private String selectedMode() {
        return tokenRadio.isChecked() ? Prefs.AUTH_TOKEN : Prefs.AUTH_LOGIN;
    }

    private void applyMode() {
        boolean login = Prefs.AUTH_LOGIN.equals(selectedMode());
        loginBlock.setVisibility(login ? View.VISIBLE : View.GONE);
        tokenBlock.setVisibility(login ? View.GONE : View.VISIBLE);
        urlInput.setHint(login ? R.string.setup_example : R.string.setup_token_example);
        connect.setText(login ? R.string.setup_signin : R.string.setup_check);
        status.setText("");
    }

    // ---------------------------------------------------------------- действия

    private void onConnectClick() {
        hideKeyboard();
        final String normalized = normalize(urlInput.getText().toString());
        if (normalized == null) {
            status.setText(R.string.setup_bad_url);
            return;
        }
        final boolean login = Prefs.AUTH_LOGIN.equals(selectedMode());
        if (login) {
            if (userInput.getText().toString().trim().isEmpty()) {
                status.setText(R.string.setup_login_user_empty);
                userInput.requestFocus();
                return;
            }
            if (passInput.getText().toString().isEmpty()) {
                status.setText(R.string.setup_login_password_empty);
                passInput.requestFocus();
                return;
            }
        }
        if (normalized.toLowerCase(Locale.ROOT).startsWith("http://")) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.setup_insecure_title)
                    .setMessage(R.string.setup_insecure_text)
                    .setPositiveButton(R.string.continue_, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            proceed(normalized, login);
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }
        proceed(normalized, login);
    }

    private void proceed(String normalized, boolean login) {
        if (login) {
            signIn(normalized);
        } else {
            probeAndSaveToken(normalized);
        }
    }

    private void signIn(final String normalized) {
        connect.setEnabled(false);
        status.setText(R.string.setup_signing_in);
        final String base = baseOf(normalized);
        final String user = userInput.getText().toString().trim();
        final String password = passInput.getText().toString();

        new Thread(new Runnable() {
            @Override
            public void run() {
                final ServerAuth.Result result = ServerAuth.login(base, user, password);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        connect.setEnabled(true);
                        onSignInResult(base, user, result);
                    }
                });
            }
        }).start();
    }

    private void onSignInResult(String base, String user, ServerAuth.Result result) {
        if (result.code == ServerAuth.OK) {
            prefs.setUrl(base);
            prefs.setAuthMode(Prefs.AUTH_LOGIN);
            prefs.setLoginUser(user);
            prefs.clearToken();
            if (result.cookie != null) {
                CookieManager cookies = CookieManager.getInstance();
                cookies.setCookie(base, result.cookie + "; Path=/");
                cookies.flush();
            }
            passInput.setText("");
            status.setText(R.string.setup_login_ok);
            finishToNext();
            return;
        }
        if (result.code == ServerAuth.BAD_CREDENTIALS) {
            passInput.setText("");
            passInput.requestFocus();
            status.setText(R.string.setup_login_bad);
            return;
        }
        if (result.code == ServerAuth.TOO_MANY) {
            status.setText(R.string.setup_login_many);
            return;
        }
        if (result.code == ServerAuth.UNSUPPORTED) {
            offerToken(base);
            return;
        }
        status.setText(getString(R.string.setup_fail,
                result.detail == null ? getString(R.string.setup_fail_unknown) : result.detail));
    }

    /** Сервер без входа по паролю: предлагаем токен или его собственную страницу входа. */
    private void offerToken(final String base) {
        status.setText(R.string.setup_no_password_auth);
        new AlertDialog.Builder(this)
                .setTitle(R.string.setup_no_password_auth)
                .setMessage(R.string.setup_no_password_auth_text)
                .setPositiveButton(R.string.setup_use_token, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        tokenRadio.setChecked(true);
                        urlInput.requestFocus();
                    }
                })
                .setNeutralButton(R.string.setup_open_login_page,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                prefs.setUrl(base);
                                prefs.setAuthMode(Prefs.AUTH_LOGIN);
                                prefs.clearToken();
                                finishToNext();
                            }
                        })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void probeAndSaveToken(final String normalized) {
        connect.setEnabled(false);
        status.setText(R.string.setup_checking);
        final String base = baseOf(normalized);
        final String token = Uri.parse(normalized).getQueryParameter("token");
        final String probeUrl = token == null ? base : base + "?token=" + Uri.encode(token);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final String error = probe(probeUrl);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        connect.setEnabled(true);
                        if (error != null) {
                            status.setText(getString(R.string.setup_fail, error));
                            return;
                        }
                        prefs.setUrl(base);
                        prefs.setAuthMode(Prefs.AUTH_TOKEN);
                        if (token == null) {
                            prefs.clearToken();
                        } else {
                            prefs.setToken(token);
                        }
                        status.setText(R.string.setup_ok);
                        finishToNext();
                    }
                });
            }
        }).start();
    }

    private void finishToNext() {
        boolean fromSettings = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_IN_SETTINGS, false);
        if (fromSettings) {
            setResult(RESULT_OK);
        } else {
            Intent next = new Intent(SetupActivity.this, MainActivity.class);
            next.putExtra(MainActivity.EXTRA_SKIP_LOCK, true);
            startActivity(next);
        }
        finish();
    }

    /** Возвращает текст ошибки или null, если сервер ответил хоть что-то осмысленное. */
    private String probe(String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "DSH-Android");
            int code = connection.getResponseCode();
            if (code >= 500) {
                return "HTTP " + code;
            }
            return null;
        } catch (Exception e) {
            return ServerAuth.describe(e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.contains("://")) {
            value = "https://" + value;
        }
        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return null;
        }
        return value;
    }

    /** Адрес без query: одноразовый ?token= храним отдельно. */
    static String baseOf(String normalized) {
        Uri uri = Uri.parse(normalized);
        String path = uri.getPath() == null ? "" : uri.getPath();
        return uri.getScheme() + "://" + uri.getAuthority() + path;
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager imm =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private int color(int resId) {
        return getResources().getColor(resId, getTheme());
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
