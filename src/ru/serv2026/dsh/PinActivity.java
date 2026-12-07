package ru.serv2026.dsh;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Экран блокировки приложения: PIN-код, который человек задал сам. */
public final class PinActivity extends Activity {

    private static final int REQ_FORGOT = 4001;

    private static final int MAX_FAILS = 5;
    private static final long BLOCK_MS = 30_000L;

    private Prefs prefs;

    private final StringBuilder entry = new StringBuilder();
    private TextView dots;
    private TextView error;
    private LinearLayout pad;
    private Button submitButton;
    private Button forgot;

    private boolean checking;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable cooldownTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) {
                return;
            }
            long left = prefs.pinBlockedUntil() - System.currentTimeMillis();
            if (left <= 0) {
                prefs.setPinBlockedUntil(0L);
                setPadEnabled(true);
                error.setText("");
                render();
                return;
            }
            setPadEnabled(false);
            error.setText(getString(R.string.lock_pin_wait, (left + 999) / 1000));
            handler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setTheme(R.style.AppTheme);
        prefs = new Prefs(this);
        if (!prefs.pinSet()) {
            finish();
            return;
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(color(R.color.bg));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad24 = dp(24);
        box.setPadding(pad24, dp(56), pad24, dp(24));
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(R.string.lock_pin_title);
        title.setTextSize(22f);
        title.setTextColor(color(R.color.fg));
        title.setGravity(Gravity.CENTER);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.lock_pin_subtitle);
        subtitle.setTextSize(13f);
        subtitle.setTextColor(color(R.color.fg_muted));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(8), 0, dp(28));

        dots = new TextView(this);
        dots.setTextSize(30f);
        dots.setTextColor(color(R.color.fg));
        dots.setLetterSpacing(0.35f);
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(0, 0, 0, dp(12));

        error = new TextView(this);
        error.setTextSize(13f);
        error.setTextColor(color(R.color.danger));
        error.setGravity(Gravity.CENTER);
        error.setMinHeight(dp(40));
        error.setPadding(0, 0, 0, dp(10));

        pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        int[][] rows = new int[][]{
                {1, 2, 3},
                {4, 5, 6},
                {7, 8, 9},
                {-1, 0, -2},
        };
        for (int[] keys : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int key : keys) {
                if (key == -1) {
                    View spacer = new View(this);
                    row.addView(spacer, cellParams(1f));
                    continue;
                }
                Button button = key == -2 ? eraseButton() : keyButton(key);
                row.addView(button, cellParams(1f));
            }
            pad.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        submitButton = new Button(this);
        submitButton.setAllCaps(false);
        submitButton.setText(R.string.lock_pin_enter);
        submitButton.setTextSize(16f);
        submitButton.setTextColor(color(R.color.btn_text));
        submitButton.setBackgroundColor(color(R.color.btn));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        slp.setMargins(dp(4), dp(10), dp(4), 0);
        submitButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (entry.length() >= 4) {
                    submit();
                }
            }
        });

        forgot = new Button(this);
        forgot.setText(R.string.lock_pin_forgot);
        forgot.setTextColor(color(R.color.fg_muted));
        forgot.setBackgroundColor(0);
        forgot.setTextSize(13f);
        forgot.setPadding(0, dp(10), 0, dp(10));
        forgot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                forgotPin();
            }
        });

        box.addView(title);
        box.addView(subtitle);
        box.addView(dots);
        box.addView(error);
        box.addView(pad);
        box.addView(submitButton, slp);
        box.addView(forgot);
        setContentView(scroll);

        render();
        if (prefs.pinBlockedUntil() > System.currentTimeMillis()) {
            handler.post(cooldownTick);
        }
    }

    // ---------------------------------------------------------------- клавиатура

    private LinearLayout.LayoutParams cellParams(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(58), weight);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        return lp;
    }

    private Button keyButton(final int digit) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(String.valueOf(digit));
        button.setTextSize(22f);
        button.setTextColor(color(R.color.btn_text));
        button.setBackgroundColor(color(R.color.btn));
        button.setPadding(0, 0, 0, 0);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                press(String.valueOf(digit));
            }
        });
        return button;
    }

    private Button eraseButton() {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText("\u232B");
        button.setTextSize(20f);
        button.setTextColor(color(R.color.fg));
        button.setBackgroundColor(color(R.color.bar));
        button.setPadding(0, 0, 0, 0);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (entry.length() > 0) {
                    entry.deleteCharAt(entry.length() - 1);
                    render();
                }
            }
        });
        return button;
    }

    private void press(String digit) {
        if (checking || prefs.pinBlockedUntil() > System.currentTimeMillis()) {
            return;
        }
        int limit = prefs.pinLength() > 0 ? prefs.pinLength() : 6;
        if (entry.length() >= limit) {
            return;
        }
        entry.append(digit);
        render();
        if (entry.length() == limit) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    submit();
                }
            }, 120L);
        }
    }

    private void render() {
        int limit = prefs.pinLength() > 0 ? prefs.pinLength() : 6;
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            line.append(i < entry.length() ? '\u25CF' : '\u25CB');
            if (i < limit - 1) {
                line.append(' ');
            }
        }
        dots.setText(line.toString());
        boolean blocked = prefs.pinBlockedUntil() > System.currentTimeMillis();
        submitButton.setEnabled(entry.length() >= 4 && !blocked);
        submitButton.setAlpha(entry.length() >= 4 && !blocked ? 1f : 0.45f);
    }

    private void setPadEnabled(boolean enabled) {
        if (pad == null) {
            return;
        }
        for (int i = 0; i < pad.getChildCount(); i++) {
            View row = pad.getChildAt(i);
            if (!(row instanceof ViewGroup)) {
                continue;
            }
            ViewGroup group = (ViewGroup) row;
            for (int j = 0; j < group.getChildCount(); j++) {
                group.getChildAt(j).setEnabled(enabled);
                group.getChildAt(j).setAlpha(enabled ? 1f : 0.4f);
            }
        }
    }

    // ---------------------------------------------------------------- проверка

    private void submit() {
        if (checking) {
            return;
        }
        long blocked = prefs.pinBlockedUntil() - System.currentTimeMillis();
        if (blocked > 0) {
            handler.post(cooldownTick);
            return;
        }
        checking = true;
        boolean ok = prefs.checkPin(entry.toString());
        checking = false;
        if (ok) {
            prefs.setPinFails(0);
            prefs.setPinBlockedUntil(0L);
            setResult(RESULT_OK);
            finish();
            return;
        }
        int fails = prefs.pinFails() + 1;
        prefs.setPinFails(fails);
        entry.setLength(0);
        render();
        if (fails >= MAX_FAILS) {
            prefs.setPinFails(0);
            prefs.setPinBlockedUntil(System.currentTimeMillis() + BLOCK_MS);
            handler.post(cooldownTick);
            return;
        }
        error.setText(getString(R.string.lock_pin_wrong, MAX_FAILS - fails));
    }

    // ---------------------------------------------------------------- забыл PIN

    private void forgotPin() {
        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard != null && keyguard.isKeyguardSecure()) {
            Intent confirm = keyguard.createConfirmDeviceCredentialIntent(
                    getString(R.string.lock_pin_recover_title),
                    getString(R.string.lock_pin_recover_subtitle));
            if (confirm != null) {
                try {
                    startActivityForResult(confirm, REQ_FORGOT);
                    return;
                } catch (Exception ignored) {
                    // нет системного подтверждения — остаётся сброс
                }
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lock_pin_forgot)
                .setMessage(R.string.lock_pin_reset_text)
                .setPositiveButton(R.string.lock_pin_reset_yes,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                resetApp();
                            }
                        })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void resetApp() {
        CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(null);
        cookies.flush();
        WebStorage.getInstance().deleteAllData();
        prefs.reset();
        startActivity(new Intent(this, SetupActivity.class));
        finish();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FORGOT) {
            if (resultCode == RESULT_OK) {
                prefs.setPinFails(0);
                prefs.setPinBlockedUntil(0L);
                setResult(RESULT_OK);
                finish();
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Не выпускаем из приложения мимо PIN: сворачиваем задачу.
        moveTaskToBack(true);
    }

    private int color(int resId) {
        return getResources().getColor(resId, getTheme());
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
