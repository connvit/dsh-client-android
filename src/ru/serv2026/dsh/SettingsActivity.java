package ru.serv2026.dsh;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Настройки: сервер и способ входа, блокировка (без пароля / PIN / устройство), сброс. */
public final class SettingsActivity extends Activity {

    private static final int REQ_SETUP = 2002;

    private Prefs prefs;
    private TextView serverValue;
    private TextView authValue;
    private RadioGroup modeGroup;
    private Button changePin;
    private boolean binding;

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
        box.setPadding(pad, dp(32), pad, pad);
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(R.string.settings_title);
        title.setTextSize(24f);
        title.setTextColor(color(R.color.fg));
        box.addView(title);

        box.addView(label(R.string.settings_server));

        serverValue = new TextView(this);
        serverValue.setTextSize(16f);
        serverValue.setTextColor(color(R.color.fg));
        serverValue.setText(prefs.url() == null ? "—" : prefs.url());
        box.addView(serverValue);

        box.addView(label(R.string.settings_auth_method));

        authValue = new TextView(this);
        authValue.setTextSize(15f);
        authValue.setTextColor(color(R.color.fg));
        box.addView(authValue);

        Button change = new Button(this);
        change.setText(R.string.change_address);
        change.setTextColor(color(R.color.btn_text));
        change.setBackgroundColor(color(R.color.btn));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(12);
        change.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSetup();
            }
        });
        box.addView(change, clp);

        box.addView(label(R.string.settings_lock_mode));
        buildLockSection(box);

        changePin = new Button(this);
        changePin.setText(R.string.settings_change_pin);
        changePin.setTextColor(color(R.color.fg));
        changePin.setBackgroundColor(0);
        changePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askPin(false);
            }
        });
        box.addView(changePin);

        Button logout = new Button(this);
        logout.setText(R.string.settings_logout);
        logout.setTextColor(color(R.color.fg));
        logout.setBackgroundColor(0);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(28);
        logout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearSession();
                Toast.makeText(SettingsActivity.this, R.string.settings_logged_out,
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(logout, llp);

        Button reset = new Button(this);
        reset.setText(R.string.settings_reset);
        reset.setTextColor(color(R.color.fg));
        reset.setBackgroundColor(0);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(SettingsActivity.this)
                        .setMessage(R.string.settings_reset_confirm)
                        .setPositiveButton(R.string.settings_reset,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        clearSession();
                                        prefs.reset();
                                        startActivity(new Intent(SettingsActivity.this,
                                                SetupActivity.class));
                                        finish();
                                    }
                                })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
        });
        box.addView(reset);

        TextView hint = new TextView(this);
        hint.setText(R.string.settings_hint);
        hint.setTextSize(12f);
        hint.setTextColor(color(R.color.fg_muted));
        hint.setPadding(0, dp(30), 0, 0);
        box.addView(hint);

        TextView version = new TextView(this);
        version.setText(getString(R.string.version_line, AppInfo.VERSION_NAME));
        version.setTextSize(12f);
        version.setTextColor(color(R.color.fg_muted));
        version.setGravity(Gravity.START);
        version.setPadding(0, dp(10), 0, 0);
        box.addView(version);

        setContentView(scroll);
        render();
    }

    // ---------------------------------------------------------------- блокировка

    private void buildLockSection(LinearLayout box) {
        modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.VERTICAL);

        modeGroup.addView(lockOption(R.string.settings_lock_none, Prefs.LOCK_NONE));
        modeGroup.addView(lockOption(R.string.settings_lock_pin, Prefs.LOCK_PIN));
        modeGroup.addView(lockOption(R.string.settings_lock_device, Prefs.LOCK_DEVICE));

        modeGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (binding) {
                    return;
                }
                Object tag = group.findViewById(checkedId).getTag();
                onLockModeChosen(tag == null ? Prefs.LOCK_NONE : String.valueOf(tag));
            }
        });
        box.addView(modeGroup);

        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null || !keyguard.isKeyguardSecure()) {
            TextView lockHint = new TextView(this);
            lockHint.setText(R.string.settings_lock_hint);
            lockHint.setTextSize(12f);
            lockHint.setTextColor(color(R.color.fg_muted));
            lockHint.setPadding(0, dp(6), 0, 0);
            box.addView(lockHint);
        }
    }

    private RadioButton lockOption(int textId, String mode) {
        RadioButton option = new RadioButton(this);
        option.setText(textId);
        option.setTextColor(color(R.color.fg));
        option.setTextSize(15f);
        option.setPadding(0, dp(4), 0, dp(4));
        option.setTag(mode);
        return option;
    }

    private void onLockModeChosen(String mode) {
        if (Prefs.LOCK_NONE.equals(mode)) {
            prefs.setLockMode(Prefs.LOCK_NONE);
            render();
            return;
        }
        if (Prefs.LOCK_PIN.equals(mode)) {
            prefs.setLockMode(Prefs.LOCK_PIN);
            render();
            if (!prefs.pinSet()) {
                askPin(true);
            }
            return;
        }
        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null || !keyguard.isKeyguardSecure()) {
            Toast.makeText(this, R.string.settings_lock_unavailable, Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        prefs.setLockMode(Prefs.LOCK_DEVICE);
        render();
    }

    /** enable=true — PIN задаётся ради включения режима, false — просто смена кода. */
    private void askPin(final boolean enable) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        container.setPadding(pad, dp(8), pad, 0);

        final EditText first = pinField(R.string.settings_pin_hint);
        final EditText second = pinField(R.string.settings_pin_repeat);
        container.addView(first);
        container.addView(second);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_pin_title)
                .setView(container)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        render();
                    }
                })
                .create();
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface d) {
                render();
            }
        });
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String pin = first.getText().toString();
                                String again = second.getText().toString();
                                if (pin.length() < 4 || pin.length() > 6) {
                                    first.setError(getString(R.string.settings_pin_length));
                                    return;
                                }
                                if (!pin.equals(again)) {
                                    second.setError(getString(R.string.settings_pin_mismatch));
                                    return;
                                }
                                if (!prefs.setPin(pin)) {
                                    first.setError(getString(R.string.settings_pin_failed));
                                    return;
                                }
                                if (enable) {
                                    prefs.setLockMode(Prefs.LOCK_PIN);
                                }
                                dialog.dismiss();
                                Toast.makeText(SettingsActivity.this, R.string.settings_pin_saved,
                                        Toast.LENGTH_SHORT).show();
                                render();
                            }
                        });
            }
        });
        dialog.show();
    }

    private EditText pinField(int hintId) {
        EditText view = new EditText(this);
        view.setHint(hintId);
        view.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        view.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        view.setSingleLine(true);
        view.setTextColor(color(R.color.fg));
        view.setHintTextColor(color(R.color.fg_muted));
        return view;
    }

    // ---------------------------------------------------------------- состояние

    private void render() {
        binding = true;
        String mode = prefs.effectiveLock();
        for (int i = 0; i < modeGroup.getChildCount(); i++) {
            View child = modeGroup.getChildAt(i);
            if (!(child instanceof RadioButton)) {
                continue;
            }
            RadioButton option = (RadioButton) child;
            option.setChecked(mode.equals(String.valueOf(option.getTag())));
        }
        binding = false;

        authValue.setText(Prefs.AUTH_TOKEN.equals(prefs.authMode())
                ? R.string.settings_auth_token : R.string.settings_auth_login);
        changePin.setVisibility(prefs.pinSet() ? View.VISIBLE : View.GONE);

        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        boolean secure = keyguard != null && keyguard.isKeyguardSecure();
        for (int i = 0; i < modeGroup.getChildCount(); i++) {
            View child = modeGroup.getChildAt(i);
            if (!(child instanceof RadioButton)) {
                continue;
            }
            RadioButton option = (RadioButton) child;
            if (Prefs.LOCK_DEVICE.equals(String.valueOf(option.getTag()))) {
                option.setEnabled(secure);
                option.setAlpha(secure ? 1f : 0.5f);
            }
        }
    }

    private TextView label(int textId) {
        TextView view = new TextView(this);
        view.setText(textId);
        view.setTextSize(13f);
        view.setTextColor(color(R.color.fg_muted));
        view.setPadding(0, dp(26), 0, dp(4));
        return view;
    }

    private void openSetup() {
        Intent intent = new Intent(SettingsActivity.this, SetupActivity.class);
        intent.putExtra(SetupActivity.EXTRA_PREFILL, prefs.url());
        intent.putExtra(SetupActivity.EXTRA_IN_SETTINGS, true);
        startActivityForResult(intent, REQ_SETUP);
    }

    private void clearSession() {
        CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(null);
        cookies.flush();
        WebStorage.getInstance().deleteAllData();
        prefs.clearToken();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_SETUP) {
            serverValue.setText(prefs.url() == null ? "—" : prefs.url());
            render();
            setResult(RESULT_OK);
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private int color(int resId) {
        return getResources().getColor(resId, getTheme());
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
