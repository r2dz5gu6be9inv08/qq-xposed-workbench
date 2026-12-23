package com.operit.qqxposed.workbench;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 删除后的临时回收站：插件 APK 改名 .trash，撤销时改名还原；超时后真正删除。 */
public final class Undo {

    private Undo() {}

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final List<File[]> PENDING = new ArrayList<File[]>();
    private static Runnable commitTask;

    /** 新一次删除开始前调用：把上一批尚未撤销的彻底清掉。 */
    public static void prepare() {
        cancelTimer();
        commit();
    }

    public static void trashPlugin(Context c, String id) {
        File f = PluginStore.apkFile(c, id);
        if (!f.exists()) return;
        File t = new File(f.getParentFile(), f.getName() + ".trash");
        if (f.renameTo(t)) PENDING.add(new File[]{t, f});
    }

    public static void scheduleCommit(long delayMs) {
        cancelTimer();
        commitTask = new Runnable() {
            @Override public void run() {
                commitTask = null;
                commit();
            }
        };
        H.postDelayed(commitTask, delayMs);
    }

    private static void cancelTimer() {
        if (commitTask != null) {
            H.removeCallbacks(commitTask);
            commitTask = null;
        }
    }

    private static void commit() {
        for (File[] p : PENDING) p[0].delete();
        PENDING.clear();
    }

    /** 撤销：把 .trash 改回 .apk。 */
    public static void restore() {
        cancelTimer();
        for (File[] p : PENDING) p[0].renameTo(p[1]);
        PENDING.clear();
    }
}