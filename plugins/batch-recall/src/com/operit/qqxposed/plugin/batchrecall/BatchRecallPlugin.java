package com.operit.qqxposed.plugin.batchrecall;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 批量撤回插件（QQ 9.3.95 / NT）。
 *
 * 多选消息后，在底部多选操作栏末尾插入一个紫色撤回图标（#BA9DF5），
 * 点击后取当前选中的消息 msgId 列表，按每批 10 条调用
 * IKernelMsgService.recallMsg(Contact, ArrayList<Long>, IOperateCallback)，
 * 批次间隔 3.5s，然后退出多选状态。
 */
public final class BatchRecallPlugin implements QqPlugin {

    public static final String ID = "batch-recall";

    /** 图标颜色（用户指定采样值） */
    private static final int ICON_COLOR = 0xFFBA9DF5;
    private static final String TAG = "qxw-batch-recall";
    private static final int CHUNK = 10;
    private static final long CHUNK_INTERVAL_MS = 3500L;
    /** 与 QAuxv 约定的哨兵值（未使用 intent 通道，仅保留语义） */
    private static final int SENTINEL = -114514;

    private PluginContext ctx;
    private ClassLoader cl;
    private ExecutorService exec;

    // ---- 反射缓存 ----
    private Class<?> aioCtxClass;      // com.tencent.aio.api.runtime.a
    private Class<?> aioParamClass;    // com.tencent.aio.data.AIOParam
    private Class<?> aioSessionClass;  // com.tencent.aio.data.AIOSession
    private Class<?> aioContactClass;  // com.tencent.aio.data.AIOContact
    private Class<?> selectUtilClass;  // com.tencent.mobileqq.aio.msglist.holder.component.multifoward.b
    private Object selectUtil;
    private Method selectListMethod;

    private volatile boolean loggedNoRoot = false;
    private volatile boolean loggedNoBar = false;

    @Override public String id() { return ID; }

    @Override public void onLoad(PluginContext context) {
        this.ctx = context;
        this.cl = context.hostClassLoader();
        ThreadFactory tf = new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "qxw-batch-recall");
                t.setDaemon(true);
                return t;
            }
        };
        this.exec = Executors.newSingleThreadExecutor(tf);
        context.log("batch-recall loading, proc=" + context.processName());
        // 注意：onLoad 运行在 Application.attach 的 after hook 里，此时 QQ 的
        // ApplicationDelegate / ViewUtils 尚未初始化。绝不能在这里触碰任何 QQ 类
        // 的静态成员（会触发 <clinit> → NPE → 类永久初始化失败 → QQ 启动崩溃）。
        // 反射延迟到第一次点击时再做。
        try {
            hookOnCreateView();
        } catch (Throwable t) {
            context.log("batch-recall hookOnCreateView err: " + t);
        }
    }

    /** 延迟初始化反射：只在 UI 完全起来之后（点击图标时）触发 QQ 类的静态初始化。 */
    private synchronized void ensureReflection() {
        if (aioCtxClass != null && selectUtil != null && selectListMethod != null) return;
        try {
            initReflection();
        } catch (Throwable t) {
            ctx.log("batch-recall initReflection err: " + t);
        }
    }

    private void initReflection() throws Exception {
        aioCtxClass = Class.forName("com.tencent.aio.api.runtime.a", false, cl);
        aioParamClass = Class.forName("com.tencent.aio.data.AIOParam", false, cl);
        aioSessionClass = Class.forName("com.tencent.aio.data.AIOSession", false, cl);
        aioContactClass = Class.forName("com.tencent.aio.data.AIOContact", false, cl);

        selectUtilClass = Class.forName(
                "com.tencent.mobileqq.aio.msglist.holder.component.multifoward.b", false, cl);
        Field a = selectUtilClass.getDeclaredField("a");
        a.setAccessible(true);
        selectUtil = a.get(null);
        // 选 f：返回 List，内部发 MultiSelectEvent.GetSelectMsgList（选中消息）
        Method fallback = null;
        for (Method m : selectUtilClass.getDeclaredMethods()) {
            if (m.getParameterCount() != 1) continue;
            if (!List.class.isAssignableFrom(m.getReturnType())) continue;
            if ("f".equals(m.getName())) {
                selectListMethod = m;
                break;
            }
            if (fallback == null) fallback = m;
        }
        if (selectListMethod == null) selectListMethod = fallback;
        if (selectListMethod != null) selectListMethod.setAccessible(true);
        ctx.log("batch-recall reflection ok, selectMethod=" + (selectListMethod == null
                ? "null" : selectListMethod.getName()));
    }

    // ---------------------------------------------------------------------
    // 1) hook MultiSelectBarVB.onCreateView：在操作栏里插入紫色撤回图标
    // ---------------------------------------------------------------------

    private void hookOnCreateView() throws Exception {
        final Class<?> vbClass = Class.forName(
                "com.tencent.mobileqq.aio.input.multiselect.MultiSelectBarVB", false, cl);
        final Class<?> helpA = Class.forName("com.tencent.mvi.api.help.a", false, cl);
        ctx.log("hooking MultiSelectBarVB#onCreateView");
        ctx.hook(vbClass.getName(), "onCreateView", new Class<?>[]{helpA},
                new PluginContext.Hook() {
                    @Override public void after(PluginContext.HookParam p) {
                        try {
                            Object thisObject = p.thisObject();
                            ViewGroup root = findBarRoot(thisObject, p.result());
                            if (root == null) {
                                if (!loggedNoRoot) {
                                    loggedNoRoot = true;
                                    ctx.log("batch-recall: bar root not found");
                                }
                                return;
                            }
                            if (root.findViewWithTag(TAG) != null) return;
                            addIcon(root, thisObject);
                        } catch (Throwable t) {
                            ctx.log("batch-recall after onCreateView err: " + t);
                        }
                    }
                });
    }

    /** 找到多选按钮栏的 LinearLayout 根。 */
    private ViewGroup findBarRoot(Object vb, Object resultView) {
        Class<?> k = vb.getClass();
        while (k != null && k != Object.class) {
            for (Field f : k.getDeclaredFields()) {
                try {
                    if (!"kotlin.Lazy".equals(f.getType().getName())) continue;
                    f.setAccessible(true);
                    Object lazy = f.get(vb);
                    if (lazy == null) continue;
                    Object val = invokeNoArg(lazy, "getValue");
                    if (val instanceof LinearLayout && checkBar((LinearLayout) val)) {
                        return (LinearLayout) val;
                    }
                } catch (Throwable ignored) {
                }
            }
            k = k.getSuperclass();
        }
        if (resultView instanceof ViewGroup) {
            LinearLayout ll = findBarInTree((ViewGroup) resultView, 0);
            if (ll != null) return ll;
            return (ViewGroup) resultView;
        }
        if (!loggedNoRoot) {
            loggedNoRoot = true;
            ctx.log("batch-recall: no LinearLayout among Lazy fields");
        }
        return null;
    }

    private static boolean checkBar(LinearLayout root) {
        int count = root.getChildCount();
        if (count <= 2) return false;
        for (int i = 0; i < count; i++) {
            if (root.getChildAt(i) instanceof TextView) return false;
        }
        return true;
    }

    private static LinearLayout findBarInTree(ViewGroup parent, int depth) {
        if (depth > 6) return null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View ch = parent.getChildAt(i);
            if (ch instanceof LinearLayout && checkBar((LinearLayout) ch)) {
                return (LinearLayout) ch;
            }
            if (ch instanceof ViewGroup) {
                LinearLayout r = findBarInTree((ViewGroup) ch, depth + 1);
                if (r != null) return r;
            }
        }
        return null;
    }

    private void addIcon(ViewGroup root, Object vb) {
        Context context = root.getContext();
        ImageView iv = new ImageView(context);
        iv.setTag(TAG);
        iv.setContentDescription("批量撤回");
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int size = dp(context, 28);
        iv.setImageDrawable(new BitmapDrawable(context.getResources(), drawIcon(size)));
        iv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                doRecall(v, vb);
            }
        });

        int count = root.getChildCount();
        if (count >= 11) {
            View separator = new View(context);
            ViewGroup.LayoutParams lp0 = root.getChildAt(0).getLayoutParams();
            ViewGroup.LayoutParams lp1 = root.getChildAt(1).getLayoutParams();
            if (lp0 != null) separator.setLayoutParams(copyLayoutParams(lp0));
            if (lp1 != null) iv.setLayoutParams(copyLayoutParams(lp1));
            root.addView(iv, count - 2);
            root.addView(separator, count - 1);
        } else {
            root.addView(iv, count - 1);
            setMargin(root);
        }
        ctx.log("batch-recall icon added, bar children=" + count + "->" + root.getChildCount());
    }

    private static ViewGroup.LayoutParams copyLayoutParams(ViewGroup.LayoutParams lp) {
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams s = (LinearLayout.LayoutParams) lp;
            LinearLayout.LayoutParams n = new LinearLayout.LayoutParams(s.width, s.height);
            n.gravity = s.gravity;
            n.leftMargin = s.leftMargin;
            n.topMargin = s.topMargin;
            n.rightMargin = s.rightMargin;
            n.bottomMargin = s.bottomMargin;
            return n;
        }
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams s = (ViewGroup.MarginLayoutParams) lp;
            ViewGroup.MarginLayoutParams n = new ViewGroup.MarginLayoutParams(s.width, s.height);
            n.leftMargin = s.leftMargin;
            n.topMargin = s.topMargin;
            n.rightMargin = s.rightMargin;
            n.bottomMargin = s.bottomMargin;
            return n;
        }
        return new ViewGroup.LayoutParams(lp.width, lp.height);
    }

    /** 与 QAuxv 一致的等间距布局。 */
    private void setMargin(ViewGroup rootView) {
        try {
            int width = rootView.getResources().getDisplayMetrics().widthPixels;
            int count = rootView.getChildCount();
            if (count <= 1) return;
            int rootMargin = 0;
            try {
                ViewGroup.LayoutParams own = rootView.getLayoutParams();
                if (own instanceof ViewGroup.MarginLayoutParams) {
                    rootMargin = ((ViewGroup.MarginLayoutParams) own).leftMargin;
                }
            } catch (Throwable ignored) {
            }
            int w = 0;
            View first = rootView.getChildAt(0);
            if (first != null && first.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                w = first.getLayoutParams().height;
            }
            if (rootMargin == 0) {
                try {
                    if (first != null && first.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                        rootMargin = ((LinearLayout.LayoutParams) first.getLayoutParams()).leftMargin;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (w <= 0) w = dp(rootView.getContext(), 28);
            int leftMargin = (width - rootMargin * 2 - w * count) / (count - 1);
            if (leftMargin < 0) leftMargin = 0;
            for (int i = 1; i < count; i++) {
                View view = rootView.getChildAt(i);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, w);
                lp.setMarginStart(leftMargin);
                lp.gravity = Gravity.CENTER_VERTICAL;
                view.setLayoutParams(lp);
            }
        } catch (Throwable t) {
            ctx.log("batch-recall setMargin err: " + t);
        }
    }

    // ---------------------------------------------------------------------
    // 2) 点击：取选中消息并批量撤回
    // ---------------------------------------------------------------------

    private void doRecall(View view, Object vb) {
        try {
            ensureReflection();
            Object mviContext = findMviContext(vb);
            if (mviContext == null) {
                ctx.log("batch-recall: no AIO context on VB");
                toast(view.getContext(), "批量撤回：未找到会话上下文");
                return;
            }
            Object aioParam = getAioParam(mviContext);
            if (aioParam == null) {
                ctx.log("batch-recall: no AIOParam");
                toast(view.getContext(), "批量撤回：未找到会话信息");
                return;
            }
            Object session = invokeNoArg(aioParam, "p");
            if (session == null) session = findFieldValueByType(aioParam, aioSessionClass);
            Object contactObj = session == null ? null : invokeNoArg(session, "b");
            if (contactObj == null && session != null) {
                contactObj = findFieldValueByType(session, aioContactClass);
            }
            if (contactObj == null) {
                ctx.log("batch-recall: no AIOContact");
                toast(view.getContext(), "批量撤回：未找到会话联系人");
                return;
            }
            int chatType = readIntField(contactObj, "d");
            String peerUid = readStringField(contactObj, "e");
            String guildId = readStringField(contactObj, "f");
            if (peerUid == null) peerUid = "";
            if (guildId == null) guildId = "";

            final List<Long> ids = getSelectedMsgIds(mviContext);
            ctx.log("batch-recall: selected=" + ids.size() + " chatType=" + chatType
                    + " peer=" + peerUid);
            if (ids.isEmpty()) {
                toast(view.getContext(), "没有选中消息");
                return;
            }
            final Object contact = createContact(chatType, peerUid, guildId);
            if (contact == null) {
                ctx.log("batch-recall: create Contact failed");
                return;
            }
            final Object kmsg = getKernelMsgService();
            if (kmsg == null) {
                ctx.log("batch-recall: KernelMsgService null");
                return;
            }
            toast(view.getContext(), "批量撤回 " + ids.size() + " 条");
            exec.execute(new Runnable() {
                @Override public void run() {
                    recallChunks(kmsg, contact, ids);
                }
            });
            finishMultiSelect(view.getContext());
        } catch (Throwable t) {
            ctx.log("batch-recall doRecall err: " + t);
        }
    }

    private Object findMviContext(Object vb) {
        Class<?> k = vb.getClass();
        while (k != null && k != Object.class) {
            for (Field f : k.getDeclaredFields()) {
                try {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object v = f.get(vb);
                    if (v != null && aioCtxClass.isInstance(v)) return v;
                } catch (Throwable ignored) {
                }
            }
            k = k.getSuperclass();
        }
        return null;
    }

    private Object getAioParam(Object mviContext) {
        Method m = findNoArgReturning(mviContext.getClass(), aioParamClass);
        if (m == null) m = findNoArgMethod(mviContext.getClass(), "g");
        if (m == null) return null;
        try {
            m.setAccessible(true);
            return m.invoke(mviContext);
        } catch (Throwable t) {
            ctx.log("batch-recall getAioParam err: " + t);
            return null;
        }
    }

    private List<Long> getSelectedMsgIds(Object mviContext) {
        List<Long> out = new ArrayList<Long>();
        try {
            if (selectUtil == null || selectListMethod == null) {
                ensureReflection();
            }
            if (selectUtil == null || selectListMethod == null) {
                ctx.log("batch-recall: select util unavailable");
                return out;
            }
            Object raw = selectListMethod.invoke(selectUtil, mviContext);
            if (!(raw instanceof List)) {
                ctx.log("batch-recall selectList not a List: " + raw);
                return out;
            }
            for (Object item : (List<?>) raw) {
                if (item == null) continue;
                Object v = null;
                Method gm = findNoArgMethod(item.getClass(), "getMsgId");
                if (gm != null) {
                    gm.setAccessible(true);
                    v = gm.invoke(item);
                }
                if (v instanceof Number) {
                    out.add(((Number) v).longValue());
                }
            }
        } catch (Throwable t) {
            ctx.log("batch-recall getSelectedMsgIds err: " + t);
        }
        return out;
    }

    private void recallChunks(Object kmsg, Object contact, List<Long> ids) {
        try {
            Class<?> kmi = Class.forName("com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService",
                    false, cl);
            Method recall = null;
            for (Method m : kmi.getMethods()) {
                if ("recallMsg".equals(m.getName()) && m.getParameterCount() == 3) {
                    recall = m;
                    break;
                }
            }
            if (recall == null) {
                ctx.log("batch-recall: recallMsg not found");
                return;
            }
            Class<?> cbIface = recall.getParameterTypes()[2];
            int total = ids.size();
            for (int i = 0; i < total; i += CHUNK) {
                int end = Math.min(i + CHUNK, total);
                ArrayList<Long> chunk = new ArrayList<Long>(ids.subList(i, end));
                Object cb = Proxy.newProxyInstance(
                        cbIface.getClassLoader() != null ? cbIface.getClassLoader() : cl,
                        new Class<?>[]{cbIface}, new InvocationHandler() {
                            @Override public Object invoke(Object p, Method method, Object[] a) {
                                if ("onResult".equals(method.getName())) {
                                    String msg = a != null && a.length > 1 ? String.valueOf(a[1]) : "";
                                    int code = (a != null && a.length > 0 && a[0] instanceof Number)
                                            ? ((Number) a[0]).intValue() : -1;
                                    ctx.log("batch-recall recallMsg result code=" + code + " msg=" + msg);
                                    return null;
                                }
                                return defaultReturn(method.getReturnType());
                            }
                        });
                try {
                    recall.invoke(kmsg, contact, chunk, cb);
                    ctx.log("batch-recall recallMsg chunk " + (i / CHUNK + 1) + " n=" + chunk.size());
                } catch (Throwable t) {
                    ctx.log("batch-recall recallMsg chunk err: " + t);
                }
                if (end < total) {
                    try { Thread.sleep(CHUNK_INTERVAL_MS); } catch (InterruptedException ignored) { return; }
                }
            }
            ctx.log("batch-recall done total=" + total);
        } catch (Throwable t) {
            ctx.log("batch-recall recallChunks err: " + t);
        }
    }

    private Object createContact(int chatType, String peerUid, String guildId) {
        String[] names = {
                "com.tencent.qqnt.kernelpublic.nativeinterface.Contact",
                "com.tencent.qqnt.kernel.nativeinterface.Contact"
        };
        for (String name : names) {
            try {
                Class<?> k = Class.forName(name, false, cl);
                for (Constructor<?> c : k.getDeclaredConstructors()) {
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length == 3 && p[0] == int.class && p[1] == String.class
                            && p[2] == String.class) {
                        c.setAccessible(true);
                        return c.newInstance(chatType, peerUid, guildId);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private Object getKernelMsgService() {
        try {
            Object appRuntime = getAppRuntime();
            if (appRuntime == null) return null;
            Class<?> iksClass = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, cl);
            Method getRuntimeService = null;
            for (Method m : appRuntime.getClass().getMethods()) {
                if ("getRuntimeService".equals(m.getName()) && m.getParameterCount() == 2) {
                    getRuntimeService = m;
                    break;
                }
            }
            if (getRuntimeService == null) return null;
            Object kernelService = getRuntimeService.invoke(appRuntime, iksClass, "");
            if (kernelService == null) return null;
            Object msgService = null;
            try {
                msgService = kernelService.getClass().getMethod("getMsgService").invoke(kernelService);
            } catch (Throwable t) {
                Method m = findMethodReturning(kernelService.getClass(),
                        "com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService");
                if (m != null) msgService = m.invoke(kernelService);
            }
            if (msgService == null) return null;
            Object kmsg = null;
            try {
                kmsg = msgService.getClass().getMethod("getService").invoke(msgService);
            } catch (Throwable ignored) {
            }
            if (kmsg == null) {
                Method m = findMethodReturning(msgService.getClass(),
                        "com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService");
                if (m != null) kmsg = m.invoke(msgService);
            }
            return kmsg;
        } catch (Throwable t) {
            ctx.log("batch-recall getKernelMsgService err: " + t);
            return null;
        }
    }

    private Object getAppRuntime() {
        try {
            Class<?> mq = Class.forName("mqq.app.MobileQQ", false, cl);
            Field sf = mq.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return null;
            Field f = mq.getDeclaredField("mAppRuntime");
            f.setAccessible(true);
            return f.get(s);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void finishMultiSelect(Context context) {
        try {
            Context c = context;
            while (c instanceof ContextWrapper && !(c instanceof Activity)) {
                c = ((ContextWrapper) c).getBaseContext();
            }
            if (c instanceof Activity) {
                Activity act = (Activity) c;
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { act.onBackPressed(); } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // 图标绘制（沿用 QAuxv 的召回矢量路径，颜色 #BA9DF5）
    // ---------------------------------------------------------------------

    private static final String ICON_PATH =
            "M 5.1,15.5 H 3 L 6,19 8.9,15.5 H 6.8 V 5.7 H 17.8 V 20.13 h 1.8 V 5.5 "
                    + "C 19.6,5.27 19.5,4.873 19.414,4.71 19.33,4.54 19.1,4.314 19,4.2 "
                    + "18.83,4.07 18.5,4 18.33,4 L 6.362,4 C 5.9,4 5.66,4.16 5.46,4.41 "
                    + "5.25,4.73 5.17,5 5.15,5.3 V 15.5 Z";

    private static Bitmap drawIcon(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(ICON_COLOR);
        paint.setStyle(Paint.Style.FILL);
        Path path = buildPath(size);
        if (path != null) canvas.drawPath(path, paint);
        return bmp;
    }

    private static Path buildPath(int size) {
        try {
            Pattern ptn = Pattern.compile("[A-Za-z]|-?\\d+(?:\\.\\d+)?");
            Matcher mt = ptn.matcher(ICON_PATH);
            List<String> tok = new ArrayList<String>();
            while (mt.find()) tok.add(mt.group());
            Path path = new Path();
            int idx = 0;
            int n = tok.size();
            char cmd = 0;
            float cx = 0, cy = 0, sx = 0, sy = 0;
            while (idx < n) {
                String t = tok.get(idx);
                char c0 = t.charAt(0);
                if (Character.isLetter(c0)) {
                    cmd = c0;
                    idx++;
                    if (cmd == 'Z' || cmd == 'z') {
                        path.close();
                        cx = sx; cy = sy;
                        continue;
                    }
                }
                int need;
                if (cmd == 'C' || cmd == 'c') need = 6;
                else if (cmd == 'H' || cmd == 'h' || cmd == 'V' || cmd == 'v') need = 1;
                else need = 2;
                if (idx + need > n) break;
                float[] a = new float[need];
                boolean ok = true;
                for (int i = 0; i < need; i++) {
                    String s = tok.get(idx + i);
                    if (Character.isLetter(s.charAt(0))) { ok = false; break; }
                    a[i] = Float.parseFloat(s);
                }
                if (!ok) break;
                idx += need;
                switch (cmd) {
                    case 'M':
                        path.moveTo(a[0], a[1]);
                        cx = a[0]; cy = a[1]; sx = cx; sy = cy;
                        cmd = 'L';
                        break;
                    case 'm':
                        path.moveTo(cx + a[0], cy + a[1]);
                        cx += a[0]; cy += a[1]; sx = cx; sy = cy;
                        cmd = 'l';
                        break;
                    case 'L':
                        path.lineTo(a[0], a[1]); cx = a[0]; cy = a[1];
                        break;
                    case 'l':
                        path.lineTo(cx + a[0], cy + a[1]); cx += a[0]; cy += a[1];
                        break;
                    case 'H':
                        path.lineTo(a[0], cy); cx = a[0];
                        break;
                    case 'h':
                        path.lineTo(cx + a[0], cy); cx += a[0];
                        break;
                    case 'V':
                        path.lineTo(cx, a[0]); cy = a[0];
                        break;
                    case 'v':
                        path.lineTo(cx, cy + a[0]); cy += a[0];
                        break;
                    case 'C':
                        path.cubicTo(a[0], a[1], a[2], a[3], a[4], a[5]);
                        cx = a[4]; cy = a[5];
                        break;
                    case 'c':
                        path.cubicTo(cx + a[0], cy + a[1], cx + a[2], cy + a[3],
                                cx + a[4], cy + a[5]);
                        cx += a[4]; cy += a[5];
                        break;
                    default:
                        break;
                }
            }
            Matrix m = new Matrix();
            float scale = size / 24f;
            m.setScale(scale, scale);
            path.transform(m);
            return path;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int dp(Context ctx, int dp) {
        return (int) (dp * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static void toast(Context context, String msg) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // 反射小工具
    // ---------------------------------------------------------------------

    private static Object invokeNoArg(Object target, String name) {
        if (target == null) return null;
        Method m = findNoArgMethod(target.getClass(), name);
        if (m == null) return null;
        try {
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method findNoArgMethod(Class<?> k, String name) {
        Class<?> c = k;
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                return m;
            } catch (Throwable ignored) {
            }
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 0) return m;
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Method findNoArgReturning(Class<?> k, Class<?> ret) {
        Class<?> c = k;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getParameterCount() == 0 && m.getReturnType() == ret
                        && !Modifier.isAbstract(m.getModifiers())) {
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        // 接口或抽象也可能带默认实现，放宽再试
        for (Method m : k.getMethods()) {
            if (m.getParameterCount() == 0 && m.getReturnType() == ret) return m;
        }
        return null;
    }

    private static Method findMethodReturning(Class<?> k, String retClassName) {
        Class<?> c = k;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getParameterCount() == 0
                        && m.getReturnType().getName().equals(retClassName)) {
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Object findFieldValueByType(Object target, Class<?> type) {
        Class<?> c = target.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    if (type.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        return f.get(target);
                    }
                } catch (Throwable ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static int readIntField(Object target, String name) {
        try {
            Class<?> c = target.getClass();
            Field f = null;
            while (c != null && c != Object.class) {
                try { f = c.getDeclaredField(name); break; } catch (Throwable ignored) {}
                c = c.getSuperclass();
            }
            if (f != null) {
                f.setAccessible(true);
                Object v = f.get(target);
                if (v instanceof Number) return ((Number) v).intValue();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static String readStringField(Object target, String name) {
        try {
            Class<?> c = target.getClass();
            Field f = null;
            while (c != null && c != Object.class) {
                try { f = c.getDeclaredField(name); break; } catch (Throwable ignored) {}
                c = c.getSuperclass();
            }
            if (f != null) {
                f.setAccessible(true);
                Object v = f.get(target);
                if (v instanceof String) return (String) v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object defaultReturn(Class<?> rt) {
        if (rt == void.class) return null;
        if (rt == boolean.class) return Boolean.FALSE;
        if (rt == int.class) return 0;
        if (rt == long.class) return 0L;
        if (rt == short.class) return (short) 0;
        if (rt == byte.class) return (byte) 0;
        if (rt == char.class) return '\0';
        if (rt == float.class) return 0f;
        if (rt == double.class) return 0d;
        return null;
    }
}