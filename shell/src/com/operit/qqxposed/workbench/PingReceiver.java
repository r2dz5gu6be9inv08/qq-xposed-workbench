package com.operit.qqxposed.workbench;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 静默广播唤醒：让壳 app 进程起来，好让 ContentProvider 发布。 */
public class PingReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // 什么都不做，进程起来就行
    }
}