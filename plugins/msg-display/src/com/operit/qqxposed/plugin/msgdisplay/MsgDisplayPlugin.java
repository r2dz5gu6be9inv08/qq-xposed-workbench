package com.operit.qqxposed.plugin.msgdisplay;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 消息显示插件（QQ 9.3.95 / NT 内核）。
 *
 * 参考 QAuxv 的「消息显示 ID 和时间」（ChatItemShowQQUin）：
 *  - hook AIOBubbleMsgItemVB#handleUIState(MviUIState)，气泡每次绑定后，
 *    在气泡根布局（ChatItemAnimLayout extends ConstraintLayout）里追加一行小字；
 *  - 文案由可编辑的 msg_format 模板渲染，占位符 ${...}；
 *  - 默认圆角灰底、默认文本 "${formatTime} ${shmsgseq}"；
 *  - 点击文字可看 MsgRecord 详情（detail_info 开关）。
 *
 * 配置（工作台插件面板 / plugin_msg-display prefs）：
 *  msg_format   消息模板（默认 ${formatTime} ${shmsgseq}）
 *  time_format  时间格式（默认 yyyy-MM-dd HH:mm:ss）
 *  gray_bg      圆角灰底（默认 true）
 *  detail_info  点击显示消息详情（默认 true）
 */
public final class MsgDisplayPlugin implements QqPlugin {

    public static final String ID = "msg-display";

    static final String DEF_MSG_FORMAT = "${formatTime} ${shmsgseq}";
    static final String DEF_TIME_FORMAT = "yyyy-MM-dd HH:mm:ss";

    private static final int ID_ADD_LAYOUT = 0x114515;
    private static final int ID_ADD_TEXTVIEW = 0x114516;

    private static final String CLS_VB = "com.tencent.mobileqq.aio.msglist.holder.AIOBubbleMsgItemVB";
    private static final String CLS_STATE = "com.tencent.mvi.base.mvi.MviUIState";
    private static final String CLS_AIOMSG = "com.tencent.mobileqq.aio.msg.AIOMsgItem";
    private static final String CLS_RECORD = "com.tencent.qqnt.kernel.nativeinterface.MsgRecord";
    private static final String CLS_MSG_ELEMENT = "com.tencent.qqnt.kernel.nativeinterface.MsgElement";
    private static final String CLS_TEXT_ELEMENT = "com.tencent.qqnt.kernel.nativeinterface.TextElement";
    private static final String CLS_CS = "androidx.constraintlayout.widget.ConstraintSet";
    private static final String CLS_CL = "androidx.constraintlayout.widget.ConstraintLayout";

    private static final long CFG_TTL_MS = 1200L;

    private PluginContext ctx;
    private ClassLoader cl;

    // 反射缓存（handleUIState 调用频率高，只在 onLoad 解析一次）
    private Field fMsgItem;
    private Method mGetHostView;
    private Method mGetMsgRecord;
    private Method mGetMsgSeq, mGetMsgTime, mGetMsgId, mGetMsgType, mGetSubMsgType, mGetChatType;
    private Method mGetSenderUin, mGetSenderUid, mGetPeerUin, mGetPeerUid;
    private Method mGetClientSeq, mGetMsgRandom, mGetSendStatus, mGetSendType;
    private Method mGetSendMemberName, mGetSendRemarkName, mGetSendNickName, mGetElements;
    private Method mGetTextElement, mGetTextContent;

    private String selfAccount;
    private volatile boolean attachLogged;
    private volatile boolean failLogged;

    // 尾注当前锚定的 view id（按根布局记）：同一 id 不重复 applyTo，避免高频重排
    private final java.util.WeakHashMap<View, Integer> mAnchorIds = new java.util.WeakHashMap<View, Integer>();
    // 已挂过 OnLayoutChangeListener 的根布局（去重，同一个 rootView 只挂一次）
    private final java.util.WeakHashMap<View, Boolean> mLayoutHooked = new java.util.WeakHashMap<View, Boolean>();

    // 配置缓存
    private volatile Cfg cfg;
    private volatile long cfgAt;

    private static final class Cfg {
        String msgFormat;
        String timeFormat;
        boolean grayBg;
        boolean detailInfo;
    }

    @Override public String id() { return ID; }

    @Override public void onLoad(PluginContext context) {
        this.ctx = context;
        this.cl = context.hostClassLoader();
        context.log("msg-display loading proc=" + context.processName());
        try {
            resolveRefs();
        } catch (Throwable t) {
            context.log("resolveRefs fail: " + t);
        }
        try {
            hookBubble();
        } catch (Throwable t) {
            context.log("hookBubble fail: " + t);
        }
    }

    // ---------------------------------------------------------------------
    // 反射解析
    // ---------------------------------------------------------------------

    private void resolveRefs() throws Exception {
        Class<?> vb = Class.forName(CLS_VB, false, cl);
        Class<?> aiomsg = Class.forName(CLS_AIOMSG, false, cl);
        Class<?> rec = Class.forName(CLS_RECORD, false, cl);

        // ViewHolder 里类型为 AIOMsgItem 的字段（机型间字段名可能混淆，按类型找）
        for (Class<?> k = vb; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType() == aiomsg) {
                    f.setAccessible(true);
                    fMsgItem = f;
                    break;
                }
            }
            if (fMsgItem != null) break;
        }

        // getHostView()：沿 ViewHolder 继承链找
        for (Class<?> k = vb; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                Method m = k.getDeclaredMethod("getHostView");
                if (m.getParameterCount() == 0 && View.class.isAssignableFrom(m.getReturnType())) {
                    m.setAccessible(true);
                    mGetHostView = m;
                    break;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }

        mGetMsgRecord = aiomsg.getMethod("getMsgRecord");

        mGetMsgSeq = rec.getMethod("getMsgSeq");
        mGetMsgTime = rec.getMethod("getMsgTime");
        mGetMsgId = rec.getMethod("getMsgId");
        mGetMsgType = rec.getMethod("getMsgType");
        mGetSubMsgType = rec.getMethod("getSubMsgType");
        mGetChatType = rec.getMethod("getChatType");
        mGetSenderUin = rec.getMethod("getSenderUin");
        mGetSenderUid = rec.getMethod("getSenderUid");
        mGetPeerUin = rec.getMethod("getPeerUin");
        mGetPeerUid = rec.getMethod("getPeerUid");
        mGetClientSeq = rec.getMethod("getClientSeq");
        mGetMsgRandom = rec.getMethod("getMsgRandom");
        mGetSendStatus = rec.getMethod("getSendStatus");
        mGetSendType = rec.getMethod("getSendType");
        mGetSendMemberName = rec.getMethod("getSendMemberName");
        mGetSendRemarkName = rec.getMethod("getSendRemarkName");
        mGetSendNickName = rec.getMethod("getSendNickName");
        mGetElements = rec.getMethod("getElements");

        try {
            Class<?> el = Class.forName(CLS_MSG_ELEMENT, false, cl);
            mGetTextElement = el.getMethod("getTextElement");
            Class<?> te = Class.forName(CLS_TEXT_ELEMENT, false, cl);
            mGetTextContent = te.getMethod("getContent");
        } catch (Throwable t) {
            ctx.log("element refs fail: " + t);
        }

        ctx.log("refs ok: field=" + (fMsgItem == null ? "null" : fMsgItem.getName())
                + " hostView=" + (mGetHostView == null ? "null" : mGetHostView.getDeclaringClass().getSimpleName()));
    }

    private void hookBubble() throws Exception {
        Class<?> stateCls = Class.forName(CLS_STATE, false, cl);
        ctx.hook(CLS_VB, "handleUIState", new Class<?>[]{ stateCls },
                new PluginContext.Hook() {
                    @Override public void after(PluginContext.HookParam p) {
                        try {
                            onBubbleBound(p.thisObject(), p.args());
                        } catch (Throwable t) {
                            if (!failLogged) {
                                failLogged = true;
                                ctx.log("bubble after err: " + t);
                            }
                        }
                    }
                });
        ctx.log("hooked " + CLS_VB + "#handleUIState");
    }

    // ---------------------------------------------------------------------
    // 气泡绑定回调
    // ---------------------------------------------------------------------

    private void onBubbleBound(Object vb, Object[] args) {
        Object msgItem = null;
        if (fMsgItem != null) {
            try { msgItem = fMsgItem.get(vb); } catch (Throwable ignored) {}
        }
        if (msgItem == null && args != null && args.length > 0 && args[0] != null) {
            msgItem = findMsgItemFromState(args[0]);
        }
        if (msgItem == null) return;

        Object rec = invoke(msgItem, mGetMsgRecord);
        if (rec == null) return;

        View host = mGetHostView == null ? null : asView(invoke(vb, mGetHostView));
        if (!(host instanceof ViewGroup)) return;
        ViewGroup rootView = (ViewGroup) host;

        int msgType = asInt(invoke(rec, mGetMsgType));
        Cfg c = currentCfg();
        String text = (msgType == 5) ? "" : formatMessage(rec, c);

        if (text == null || text.isEmpty()) {
            hideIfExists(rootView);
            return;
        }

        View existing = rootView.findViewById(ID_ADD_LAYOUT);
        LinearLayout layout = (existing instanceof LinearLayout) ? (LinearLayout) existing : null;
        if (layout == null) {
            layout = createTailLayout(rootView, c, rec);
            if (layout == null) return;
        }

        View tvView = layout.findViewById(ID_ADD_TEXTVIEW);
        if (!(tvView instanceof TextView)) return;
        TextView tv = (TextView) tvView;

        // 灰底开关可能在面板里被改过：状态变了就重刷一下
        Object bgState = layout.getTag();
        boolean wantBg = c.grayBg;
        if (!(bgState instanceof Boolean) || ((Boolean) bgState) != wantBg) {
            applyBg(layout, tv, c);
            layout.setTag(wantBg);
        }

        tv.setTag(rec);
        if (!text.contentEquals(tv.getText())) {
            tv.setText(text);
        }
        if (layout.getVisibility() != View.VISIBLE) layout.setVisibility(View.VISIBLE);
        if (tv.getVisibility() != View.VISIBLE) tv.setVisibility(View.VISIBLE);

        // 锚点跟随：表情回应等尾随组件出现/消失时，把尾注挪到它们下面，避免叠在同一行
        try {
            ensureBottomAnchorLater(rootView);
        } catch (Throwable ignored) {
        }

        if (!attachLogged) {
            attachLogged = true;
            ctx.log("tail attached: root=" + rootView.getClass().getSimpleName()
                    + " children=" + rootView.getChildCount());
        }
    }

    private Object findMsgItemFromState(Object state) {
        try {
            for (Method m : state.getClass().getMethods()) {
                if (m.getParameterCount() != 0) continue;
                if (!CLS_AIOMSG.equals(m.getReturnType().getName())) continue;
                Object v = m.invoke(state);
                if (v != null) return v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void hideIfExists(ViewGroup rootView) {
        View v = rootView.findViewById(ID_ADD_LAYOUT);
        if (v != null) v.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------------
    // 视图创建
    // ---------------------------------------------------------------------

    private LinearLayout createTailLayout(ViewGroup rootView, Cfg c, Object rec) {
        Context context = rootView.getContext();
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setId(ID_ADD_LAYOUT);

        boolean isCl = isConstraintLayout(rootView);
        if (isCl) {
            try {
                Class<?> lpCls = Class.forName(CLS_CL + "$LayoutParams", false, cl);
                ViewGroup.LayoutParams lp = (ViewGroup.LayoutParams)
                        lpCls.getConstructor(int.class, int.class)
                                .newInstance(0, ViewGroup.LayoutParams.WRAP_CONTENT);
                layout.setLayoutParams(lp);
            } catch (Throwable t) {
                layout.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        } else {
            layout.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView tv = new TextView(context);
        tv.setId(ID_ADD_TEXTVIEW);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    if (!currentCfg().detailInfo) return;
                    Object tag = v.getTag();
                    if (tag != null) showDetail(v.getContext(), tag);
                } catch (Throwable ignored) {
                }
            }
        });
        layout.addView(tv);
        applyBg(layout, tv, c);
        layout.setTag(c.grayBg ? Boolean.TRUE : Boolean.FALSE);

        rootView.addView(layout);
        if (isCl) {
            try {
                applyConstraints(rootView, rec, View.NO_ID);
            } catch (Throwable t) {
                if (!failLogged) {
                    failLogged = true;
                    ctx.log("applyConstraints err: " + t);
                }
            }
            applyConstraintsWhenMeasured(rootView);
        } else if (!attachLogged) {
            attachLogged = true;
            ctx.log("tail attached (non-constraint): root=" + rootView.getClass().getSimpleName());
        }
        return layout;
    }

    private void applyBg(LinearLayout layout, TextView tv, Cfg c) {
        Context context = layout.getContext();
        boolean night = false;
        try {
            int mode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            night = mode == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
        }
        if (c.grayBg) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(night ? 0x26FFFFFF : 0x1F000000);
            bg.setCornerRadius(dp(context, 8));
            layout.setBackground(bg);
            int ph = dp(context, 6), pv = dp(context, 4);
            layout.setPadding(ph, pv, ph, pv);
            tv.setTextColor(night ? 0xFFDDDDDD : 0xFF666666);
        } else {
            layout.setBackground(null);
            layout.setPadding(0, 0, 0, 0);
            tv.setTextColor(0xFF8A8A8A);
        }
    }

    private boolean isConstraintLayout(ViewGroup rootView) {
        for (Class<?> k = rootView.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            if (CLS_CL.equals(k.getName())) return true;
        }
        return false;
    }

    /**
     * 找“消息内容”锚点：优先取面积最大的带 id 子 View（气泡 / 表情 / 图片都是最大块），
     * 这样表情消息（非 LinearLayout 结构）也不会把尾注压到表情上。
     * 还没测量过（面积为 0）时退回 QAuxv 的 LinearLayout 约定，并在下次布局完成后再算一次。
     */
    private int pickAnchor(ViewGroup rootView) {
        int n = rootView.getChildCount();
        int best = -1;
        long bestArea = -1;
        for (int i = 0; i < n; i++) {
            View ch = rootView.getChildAt(i);
            if (ch.getId() == View.NO_ID || ch.getId() == ID_ADD_LAYOUT) continue;
            long area = (long) ch.getWidth() * (long) ch.getHeight();
            if (area > bestArea) {
                bestArea = area;
                best = i;
            }
        }
        if (best >= 0 && bestArea > 0) return best;
        for (int i = 0; i < n; i++) {
            View ch = rootView.getChildAt(i);
            if (ch.getId() == View.NO_ID || ch.getId() == ID_ADD_LAYOUT) continue;
            if (ch instanceof LinearLayout) return i;
        }
        for (int i = n - 1; i >= 0; i--) {
            View ch = rootView.getChildAt(i);
            if (ch.getId() == View.NO_ID || ch.getId() == ID_ADD_LAYOUT) continue;
            return i;
        }
        return -1;
    }

    /**
     * 参考 QAuxv：ID_ADD_LAYOUT 贴在消息内容块下方，左右跟随昵称/自己的对齐方式。
     *
     * topAnchorId：尾注 TOP 要挂在哪个兄弟的 BOTTOM 上。
     *  - View.NO_ID → 等同历史行为，直接挂气泡（pickAnchor 选出的内容块）下方；
     *  - 其它 → 挂到「底部最靠下的可见兄弟」下方（见 ensureBottomAnchor），
     *    避开表情回应（msgtail 容器）与尾注叠在同一行的问题。
     * 左右对齐始终跟随气泡（idMsg），不跟随下方兄弟，位置不变。
     */
    private void applyConstraints(ViewGroup rootView, Object rec, int topAnchorId) throws Exception {
        Class<?> csCls = Class.forName(CLS_CS, false, cl);
        Class<?> clCls = Class.forName(CLS_CL, false, cl);
        Object cs = csCls.getDeclaredConstructor().newInstance();
        csCls.getMethod("clone", clCls).invoke(cs, rootView);

        int anchor = pickAnchor(rootView);
        if (anchor < 0) return;
        int idMsg = rootView.getChildAt(anchor).getId();
        int idTop = topAnchorId == View.NO_ID ? idMsg : topAnchorId;

        int TOP = csCls.getField("TOP").getInt(null);
        int BOTTOM = csCls.getField("BOTTOM").getInt(null);
        int LEFT = csCls.getField("LEFT").getInt(null);
        int RIGHT = csCls.getField("RIGHT").getInt(null);
        int START = csCls.getField("START").getInt(null);
        int END = csCls.getField("END").getInt(null);

        Method connect = csCls.getMethod("connect", int.class, int.class, int.class, int.class, int.class);
        connect.invoke(cs, ID_ADD_LAYOUT, TOP, idTop, BOTTOM, 0);

        int chatType = asInt(invoke(rec, mGetChatType));
        int msgType = asInt(invoke(rec, mGetMsgType));
        long senderUin = asLong(invoke(rec, mGetSenderUin));
        String self = getSelfAccount();
        boolean selfMsg = self != null && self.equals(String.valueOf(senderUin));

        Context context = rootView.getContext();
        Method setMargin = csCls.getMethod("setMargin", int.class, int.class, int.class);
        if (!selfMsg) {
            connect.invoke(cs, ID_ADD_LAYOUT, LEFT, idMsg, LEFT, 0);
            if (chatType == 1) {
                setMargin.invoke(cs, ID_ADD_LAYOUT, START, dp(context, 10));
            } else if (chatType == 2 && msgType == 3) {
                setMargin.invoke(cs, ID_ADD_LAYOUT, START, dp(context, 55));
            }
        } else {
            connect.invoke(cs, ID_ADD_LAYOUT, RIGHT, idMsg, RIGHT, 0);
            if (chatType == 1) {
                setMargin.invoke(cs, ID_ADD_LAYOUT, END, dp(context, 10));
            }
        }
        csCls.getMethod("applyTo", clCls).invoke(cs, rootView);
    }

    /** 首次布局完成后重算一次锚点（此时各子 View 已有真实宽高，表情消息才能选对）。 */
    private void applyConstraintsWhenMeasured(final ViewGroup rootView) {
        try {
            final android.view.ViewTreeObserver vto = rootView.getViewTreeObserver();
            vto.addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    android.view.ViewTreeObserver cur = rootView.getViewTreeObserver();
                    if (cur.isAlive()) cur.removeOnGlobalLayoutListener(this);
                    rootView.post(new Runnable() {
                        @Override public void run() {
                            try {
                                ensureBottomAnchor(rootView);
                            } catch (Throwable t) {
                                if (!failLogged) {
                                    failLogged = true;
                                    ctx.log("relayout constraints err: " + t);
                                }
                            }
                        }
                    });
                }
            });
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // 锚点跟随（修「尾注与表情回应重叠」）
    // ---------------------------------------------------------------------

    /**
     * 已经量过尺寸的根布局 → 直接校准锚点；未量过的先不动（等 OnGlobalLayout 回调）。
     * 之后每次 layout 变化（表情回应增删/收起/展开）都会再校准一次。
     */
    private void ensureBottomAnchorLater(final ViewGroup rootView) {
        try {
            if (rootView.getWidth() > 0 && rootView.getHeight() > 0) {
                ensureBottomAnchor(rootView);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (!mLayoutHooked.containsKey(rootView)) {
                mLayoutHooked.put(rootView, Boolean.TRUE);
                rootView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                         int ol, int ot, int or, int ob) {
                        try {
                            ensureBottomAnchor(rootView);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    /** 把尾注锚到「底部最靠下的可见兄弟」的 BOTTOM 下；与当前锚点相同则不动。 */
    private void ensureBottomAnchor(ViewGroup rootView) {
        if (rootView.getWidth() <= 0 || rootView.getHeight() <= 0) return;
        View layout = rootView.findViewById(ID_ADD_LAYOUT);
        if (layout == null || layout.getVisibility() != View.VISIBLE) return;
        View tv = layout.findViewById(ID_ADD_TEXTVIEW);
        Object rec = tv == null ? null : tv.getTag();
        if (rec == null) return;

        int bestIdx = pickBottomAnchor(rootView);
        if (bestIdx < 0) return;
        View anchorView = rootView.getChildAt(bestIdx);
        if (anchorView == null) return;
        int aid = anchorView.getId();
        if (aid == View.NO_ID) {
            aid = View.generateViewId();
            anchorView.setId(aid);
        }
        Integer cur = mAnchorIds.get(rootView);
        if (cur != null && cur.intValue() == aid) return;
        try {
            ctx.log("anchor -> " + anchorView.getClass().getSimpleName()
                    + " id=" + Integer.toHexString(aid) + " bottom=" + anchorView.getBottom());
            applyConstraints(rootView, rec, aid);
            mAnchorIds.put(rootView, aid);
        } catch (Throwable t) {
            if (!failLogged) {
                failLogged = true;
                ctx.log("ensureBottomAnchor apply err: " + t);
            }
        }
    }

    /**
     * 底部最靠下的可见兄弟（排除尾注自己）。
     * 表情回应 / msgTail 容器都在气泡下方，谁在最下面就锚谁，尾注总在它们之下。
     */
    private int pickBottomAnchor(ViewGroup rootView) {
        int n = rootView.getChildCount();
        int best = -1;
        int bestBottom = -1;
        for (int i = 0; i < n; i++) {
            View ch = rootView.getChildAt(i);
            if (ch == null || ch.getId() == ID_ADD_LAYOUT) continue;
            if (ch.getVisibility() != View.VISIBLE) continue;
            if (ch.getHeight() <= 0) continue;
            int bottom = ch.getBottom();
            if (bottom > bestBottom) {
                bestBottom = bottom;
                best = i;
            }
        }
        return best;
    }

    private void showDetail(final Context context, final Object rec) {
        try {
            String title = rec.getClass().getSimpleName();
            AlertDialog d = new AlertDialog.Builder(context)
                    .setTitle(title)
                    .setMessage(String.valueOf(rec))
                    .setPositiveButton("确定", null)
                    .show();
            try {
                TextView msg = d.findViewById(android.R.id.message);
                if (msg != null) msg.setTextIsSelectable(true);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // 文案渲染
    // ---------------------------------------------------------------------

    private String formatMessage(Object rec, Cfg c) {
        String fmt = c.msgFormat;
        if (fmt == null || fmt.isEmpty()) return "";
        Map<String, String> ph = buildPlaceholders(rec, c);
        String s = fmt;
        for (Map.Entry<String, String> e : ph.entrySet()) {
            s = s.replace("${" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue());
        }
        return s;
    }

    private Map<String, String> buildPlaceholders(Object rec, Cfg c) {
        Map<String, String> m = new HashMap<String, String>();
        long msgSeq = asLong(invoke(rec, mGetMsgSeq));
        long msgTime = asLong(invoke(rec, mGetMsgTime));
        long msgId = asLong(invoke(rec, mGetMsgId));
        int msgType = asInt(invoke(rec, mGetMsgType));
        int subType = asInt(invoke(rec, mGetSubMsgType));
        int chatType = asInt(invoke(rec, mGetChatType));
        long senderUin = asLong(invoke(rec, mGetSenderUin));
        long peerUin = asLong(invoke(rec, mGetPeerUin));
        String senderUid = asString(invoke(rec, mGetSenderUid));
        String peerUid = asString(invoke(rec, mGetPeerUid));
        long clientSeq = asLong(invoke(rec, mGetClientSeq));
        long random = asLong(invoke(rec, mGetMsgRandom));
        int sendStatus = asInt(invoke(rec, mGetSendStatus));
        int sendType = asInt(invoke(rec, mGetSendType));
        String text = extractText(rec);

        String fmtTime = "";
        if (c.msgFormat.contains("${formatTime}")) {
            fmtTime = formatTime(msgTime, c.timeFormat);
        }
        String self = getSelfAccount();
        String isSend = (self != null && self.equals(String.valueOf(senderUin))) ? "1" : "0";
        String sendName = "";
        for (Method g : new Method[]{ mGetSendMemberName, mGetSendRemarkName, mGetSendNickName }) {
            Object v = invoke(rec, g);
            if (v instanceof String && !((String) v).isEmpty()) { sendName = (String) v; break; }
        }

        m.put("senderuin", String.valueOf(senderUin));
        m.put("frienduin", String.valueOf(peerUin));
        m.put("peeruin", String.valueOf(peerUin));
        m.put("senderuid", nz(senderUid));
        m.put("peeruid", nz(peerUid));
        m.put("chattype", String.valueOf(chatType));
        m.put("istroop", chatType == 2 ? "1" : "0");
        m.put("msgtype", String.valueOf(msgType));
        m.put("submsgtype", String.valueOf(subType));
        m.put("readableMsgType", readableMsgType(msgType));
        m.put("extraflag", "");
        m.put("extStr", "");
        m.put("formatTime", fmtTime);
        m.put("time", String.valueOf(msgTime));
        m.put("msg", nz(text));
        m.put("text", nz(text));
        m.put("issend", isSend);
        m.put("isread", "");
        m.put("msgUid", "");
        m.put("shmsgseq", String.valueOf(msgSeq));
        m.put("msgseq", String.valueOf(msgSeq));
        m.put("uniseq", "");
        m.put("simpleName", "MsgRecord");
        m.put("msgid", String.valueOf(msgId));
        m.put("clientseq", String.valueOf(clientSeq));
        m.put("random", String.valueOf(random));
        m.put("sendname", nz(sendName));
        m.put("sendstatus", String.valueOf(sendStatus));
        m.put("sendtype", String.valueOf(sendType));
        return m;
    }

    private String formatTime(long seconds, String pattern) {
        try {
            if (seconds <= 0) return "";
            if (pattern == null || pattern.isEmpty()) pattern = DEF_TIME_FORMAT;
            return new SimpleDateFormat(pattern, Locale.ROOT).format(new Date(seconds * 1000L));
        } catch (Throwable t) {
            return String.valueOf(seconds);
        }
    }

    private String extractText(Object rec) {
        try {
            Object els = invoke(rec, mGetElements);
            if (els instanceof List && mGetTextElement != null && mGetTextContent != null) {
                StringBuilder sb = new StringBuilder();
                for (Object e : (List) els) {
                    if (e == null) continue;
                    Object te = invoke(e, mGetTextElement);
                    if (te == null) continue;
                    Object c = invoke(te, mGetTextContent);
                    if (c instanceof String) sb.append((String) c);
                }
                return sb.toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String readableMsgType(int t) {
        switch (t) {
            case 1: return "文本";
            case 2: return "图片";
            case 3: return "文件";
            case 5: return "灰条";
            case 6: return "语音";
            case 7: return "视频";
            case 8: return "合并转发";
            case 9: return "回复";
            case 10: return "红包";
            case 11: return "卡片";
            case -1000: return "文本";
            case -1001: return "小视频";
            case -1012: return "加群消息";
            case -1034: return "好友签名卡片";
            case -1035: return "混合消息";
            case -1049: return "回复消息";
            case -2000: return "图片";
            case -2002: return "语音";
            case -2005: return "文件";
            case -2007: return "表情";
            case -2009: return "音视频通话";
            case -2011: return "卡片";
            case -5008: return "小程序";
            case -5012: return "戳一戳";
            default: return t < 0 ? "" : String.valueOf(t);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    // ---------------------------------------------------------------------
    // 配置
    // ---------------------------------------------------------------------

    private Cfg currentCfg() {
        long now = SystemClock.uptimeMillis();
        Cfg c = cfg;
        if (c != null && now - cfgAt < CFG_TTL_MS) return c;
        Cfg n = new Cfg();
        n.msgFormat = cfgStr("msg_format", DEF_MSG_FORMAT);
        n.timeFormat = cfgStr("time_format", DEF_TIME_FORMAT);
        n.grayBg = !"false".equalsIgnoreCase(cfgStr("gray_bg", "true"));
        n.detailInfo = !"false".equalsIgnoreCase(cfgStr("detail_info", "true"));
        cfg = n;
        cfgAt = now;
        return n;
    }

    private String cfgStr(String key, String def) {
        try {
            String v = ctx.getConfig(key, def);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }

    // ---------------------------------------------------------------------
    // 基础工具
    // ---------------------------------------------------------------------

    private String getSelfAccount() {
        if (selfAccount != null) return selfAccount;
        try {
            Class<?> mq = Class.forName("mqq.app.MobileQQ", false, cl);
            Field sf = mq.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return null;
            Field f = mq.getDeclaredField("mAppRuntime");
            f.setAccessible(true);
            Object app = f.get(s);
            if (app == null) return null;
            Method gm = findMethod(app.getClass(), "getAccount");
            if (gm == null) return null;
            Object v = gm.invoke(app);
            if (v instanceof String) {
                selfAccount = (String) v;
                return selfAccount;
            }
        } catch (Throwable ignored) {
        }
        return selfAccount;
    }

    private static Method findMethod(Class<?> k, String name) {
        for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
            }
            try {
                return c.getMethod(name);
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private static Object invoke(Object target, Method m) {
        if (target == null || m == null) return null;
        try {
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static View asView(Object o) {
        return (o instanceof View) ? (View) o : null;
    }

    private static int asInt(Object o) {
        return (o instanceof Number) ? ((Number) o).intValue() : -1;
    }

    private static long asLong(Object o) {
        return (o instanceof Number) ? ((Number) o).longValue() : 0L;
    }

    private static String asString(Object o) {
        return (o instanceof String) ? (String) o : "";
    }

    private static int dp(Context c, int v) {
        try {
            return (int) (v * c.getResources().getDisplayMetrics().density);
        } catch (Throwable t) {
            return v;
        }
    }
}
