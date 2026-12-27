package com.operit.qqxposed.workbench;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.operit.qqxposed.api.Api;

/** 全屏设置页：明暗模式 + 主题色（预设 / RGB 自定义）+ 语言 + 精简运行环境。 */
public class SettingsActivity extends ThemedActivity {

    private int curSeed;
    private int rVal, gVal, bVal;
    private View customPreview;
    private TextView customHex;
    private TextView[] modeChips;
    private TextView langValue;
    private static final int[] MODE_VALUES = {
            ThemeManager.MODE_SYSTEM, ThemeManager.MODE_LIGHT, ThemeManager.MODE_DARK
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        curSeed = ThemeManager.seed(this);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        setupMode();
        setupPresets();
        setupCustom();
        setupLanguage();
        setupRuntime();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------ 明暗模式

    private void setupMode() {
        modeChips = new TextView[]{
                findViewById(R.id.modeSystem),
                findViewById(R.id.modeLight),
                findViewById(R.id.modeDark)
        };
        for (int i = 0; i < modeChips.length; i++) {
            final int mode = MODE_VALUES[i];
            modeChips[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (ThemeManager.mode(SettingsActivity.this) == mode) return;
                    ThemeManager.setMode(SettingsActivity.this, mode);
                    recreate();
                }
            });
        }
        styleModeChips(ThemeManager.mode(this));
    }

    private void styleModeChips(int mode) {
        ThemeManager.Palette pal = ThemeManager.palette(this);
        for (int i = 0; i < modeChips.length; i++) {
            boolean selected = MODE_VALUES[i] == mode;
            modeChips[i].setBackground(ThemeTint.chip(this, pal, selected));
            modeChips[i].setTextColor(selected ? pal.onPrimary : pal.onSecondaryContainer);
        }
    }

    // ------------------------------------------------------------ 主题色

    private void setupPresets() {
        LinearLayout row = findViewById(R.id.presetRow);
        for (int i = 0; i < ThemeManager.PRESET_COLORS.length; i++) {
            final int color = ThemeManager.PRESET_COLORS[i];
            FrameLayout box = new FrameLayout(this);
            LinearLayout.LayoutParams bpl = new LinearLayout.LayoutParams(dp(56), dp(56));
            bpl.rightMargin = dp(4);
            box.setLayoutParams(bpl);
            box.setContentDescription(ThemeManager.PRESET_NAMES[i]);

            View ring = new View(this);
            ring.setBackgroundResource(R.drawable.bg_swatch_ring);
            FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                    dp(52), dp(52), Gravity.CENTER);
            box.addView(ring, rlp);
            ring.setVisibility(color == curSeed ? View.VISIBLE : View.INVISIBLE);

            View dot = new View(this);
            dot.setBackground(oval(color));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    dp(40), dp(40), Gravity.CENTER);
            box.addView(dot, dlp);

            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (ThemeManager.seed(SettingsActivity.this) == color) return;
                    ThemeManager.setSeed(SettingsActivity.this, color);
                    recreate();
                }
            });
            row.addView(box);
        }
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        return gd;
    }

    private void setupCustom() {
        customPreview = findViewById(R.id.customPreview);
        customHex = findViewById(R.id.customHex);
        final SeekBar rSeek = findViewById(R.id.rSeek);
        final SeekBar gSeek = findViewById(R.id.gSeek);
        final SeekBar bSeek = findViewById(R.id.bSeek);

        rVal = Color.red(curSeed);
        gVal = Color.green(curSeed);
        bVal = Color.blue(curSeed);
        rSeek.setProgress(rVal);
        gSeek.setProgress(gVal);
        bSeek.setProgress(bVal);
        updateCustomPreview();

        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int id = s.getId();
                if (id == R.id.rSeek) rVal = progress;
                else if (id == R.id.gSeek) gVal = progress;
                else if (id == R.id.bSeek) bVal = progress;
                updateCustomPreview();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        rSeek.setOnSeekBarChangeListener(l);
        gSeek.setOnSeekBarChangeListener(l);
        bSeek.setOnSeekBarChangeListener(l);

        findViewById(R.id.btnApplyColor).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int color = Color.rgb(rVal, gVal, bVal);
                ThemeManager.setSeed(SettingsActivity.this, color);
                recreate();
            }
        });

        if (customHex != null) {
            customHex.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showHexColorDialog(); }
            });
            customHex.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    String hex = String.format("#%06X", 0xFFFFFF & Color.rgb(rVal, gVal, bVal));
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("hex", hex));
                    }
                    android.widget.Toast.makeText(SettingsActivity.this,
                            getString(R.string.toast_copied_token, hex),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                }
            });
        }
    }

    private void showHexColorDialog() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setSingleLine(true);
        et.setHint("#0B57D0");
        et.setText(String.format("#%06X", 0xFFFFFF & Color.rgb(rVal, gVal, bVal)));
        int pad = dp(16);
        et.setPadding(pad, dp(12), pad, dp(12));
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_hex_title)
                .setView(et)
                .setPositiveButton(R.string.act_confirm, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String raw = et.getText().toString().trim();
                        if (!raw.startsWith("#")) raw = "#" + raw;
                        try {
                            int parsed = Color.parseColor(raw);
                            ThemeManager.setSeed(SettingsActivity.this, parsed);
                            recreate();
                        } catch (Throwable t) {
                            android.widget.Toast.makeText(SettingsActivity.this,
                                    getString(R.string.settings_hex_invalid),
                                    android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNeutralButton(R.string.settings_hex_default, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        ThemeManager.setSeed(SettingsActivity.this, ThemeManager.PRESET_COLORS[0]);
                        recreate();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null)
                .show();
        ThemeTint.tintDialog(dlg, this);
    }

    private void updateCustomPreview() {
        int c = Color.rgb(rVal, gVal, bVal);
        if (customPreview != null) customPreview.setBackground(oval(c));
        if (customHex != null) customHex.setText(String.format("#%06X", 0xFFFFFF & c));
    }

    // ------------------------------------------------------------ 语言

    private void setupLanguage() {
        langValue = findViewById(R.id.langValue);
        updateLanguageLabel();
        findViewById(R.id.langCard).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String[] items = new String[ThemeManager.LANGS.length];
                items[0] = getString(R.string.lang_system);
                for (int i = 1; i < items.length; i++) items[i] = ThemeManager.LANG_NAMES[i];
                String cur = ThemeManager.lang(SettingsActivity.this);
                int checked = 0;
                for (int i = 0; i < ThemeManager.LANGS.length; i++) {
                    if (ThemeManager.LANGS[i].equals(cur)) { checked = i; break; }
                }
                AlertDialog dlg = new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(R.string.language_title)
                        .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                if (ThemeManager.LANGS[which].equals(
                                        ThemeManager.lang(SettingsActivity.this))) return;
                                ThemeManager.setLang(SettingsActivity.this, ThemeManager.LANGS[which]);
                                recreate();
                            }
                        })
                        .show();
                ThemeTint.tintDialog(dlg, SettingsActivity.this);
            }
        });
    }

    private void updateLanguageLabel() {
        if (langValue == null) return;
        String cur = ThemeManager.lang(this);
        String label = getString(R.string.lang_system);
        for (int i = 1; i < ThemeManager.LANGS.length; i++) {
            if (ThemeManager.LANGS[i].equals(cur)) { label = ThemeManager.LANG_NAMES[i]; break; }
        }
        langValue.setText(label);
    }

    // ------------------------------------------------------------ 运行环境

    private void setupRuntime() {
        RuntimeInfo.Snapshot rt = RuntimeInfo.read(this);
        boolean active = rt.isActive();

        TextView status = findViewById(R.id.envStatus);
        status.setText(getString(R.string.env_status,
                getString(active ? R.string.env_active : R.string.env_inactive)));

        String label = "QQ";
        String version = "";
        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageInfo(XposedEntry.QQ_PKG, 0);
            if (pi.versionName != null) version = pi.versionName;
            ApplicationInfo ai = pm.getApplicationInfo(XposedEntry.QQ_PKG, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) label = cs.toString();
        } catch (Throwable ignored) {
        }
        TextView target = findViewById(R.id.envTarget);
        target.setText(getString(R.string.env_target, label + (version.isEmpty() ? "" : " " + version)));

        TextView fw = findViewById(R.id.envFramework);
        String framework = active
                ? (rt.framework == null || rt.framework.isEmpty()
                        ? getString(R.string.env_framework_default)
                        : FrameworkDetector.localize(this, rt.framework))
                : getString(R.string.env_framework_unknown);
        fw.setText(getString(R.string.env_framework, framework));

        TextView api = findViewById(R.id.envApi);
        api.setText(getString(R.string.env_api, Api.VERSION));
    }
}