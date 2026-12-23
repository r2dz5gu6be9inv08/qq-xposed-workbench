package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.View;

/** 所有页面继承它：按 ThemeManager 的设置应用明暗 / 语言 / 主题色。 */
public abstract class ThemedActivity extends Activity {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(ThemeManager.wrap(base));
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        tintDecor();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        tintDecor();
    }

    protected void tintDecor() {
        if (getWindow() == null) return;
        ThemeTint.apply(getWindow().getDecorView(), ThemeManager.palette(this));
    }

    private int appliedVersion;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedVersion = ThemeManager.version();
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (appliedVersion != ThemeManager.version()) {
            appliedVersion = ThemeManager.version();
            recreate();
        }
    }
}