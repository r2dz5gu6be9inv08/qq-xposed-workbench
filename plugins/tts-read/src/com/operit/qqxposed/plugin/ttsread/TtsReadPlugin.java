package com.operit.qqxposed.plugin.ttsread;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 文字消息转语音插件（QQ 9.3.95 / NT 内核）。
 *
 * 参考 QAuxv 的「文字消息转语音」：
 *  - 长按文本消息 → 弹出菜单里多一项「朗读」；
 *  - 点击后读该消息的文本（或走 AI TTS 合成后播放）。
 *
 * 实现要点（QQ 9.3.95 实测）：
 *  - 内容组件基类 com.tencent.mobileqq.aio.msglist.holder.component.BaseContentComponent
 *    的抽象方法 f2()Ljava/util/List; 返回该消息的菜单项列表（各组件自己实现）；
 *    对其 43 个实现类逐一 hook after，向返回的 List 追加我们构造的菜单项。
 *  - 菜单项抽象基类 com.tencent.qqnt.aio.menu.ui.e（9.3.95 混淆名），
 *    b()=图标资源、c()=viewId、g()/h()=标题、f()=副标题、k()=点击、i()/j()=布尔开关；
 *    取一个普通实现 com.tencent.qqnt.aio.menu.i（CopyMenuItem，构造(Context, AIOMsgItem)）实例化，
 *    靠 IdentityHashMap 认出「我们的」实例，再 hook 这些方法把返回值替换成我们的。
 *  - 文本提取：AIOMsgItem.getMsgRecord().getElements() → getTextElement().getContent()。
 *
 * 配置（工作台插件面板 / plugin_tts-read prefs）：
 *  tts_engine      系统 TTS / AI TTS
 *  sys_rate/sys_pitch            系统语速/音调百分比
 *  ai_url/ai_key/ai_model/ai_voice/ai_format/ai_speed/ai_instructions/ai_extra
 *  AI TTS 走 OpenAI 兼容的 POST /v1/audio/speech（JSON body，返回音频字节）。
 */
public final class TtsReadPlugin implements QqPlugin {

    public static final String ID = "tts-read";

    private static final String CLS_COMPONENT_BASE =
            "com.tencent.mobileqq.aio.msglist.holder.component.BaseContentComponent";
    private static final String CLS_MENU_ITEM_IMPL = "com.tencent.qqnt.aio.menu.i";
    private static final String CLS_MENU_ITEM_BASE = "com.tencent.qqnt.aio.menu.ui.e";
    private static final String CLS_AIOMSG = "com.tencent.mobileqq.aio.msg.AIOMsgItem";
    private static final String CLS_MSGRECORD = "com.tencent.qqnt.kernel.nativeinterface.MsgRecord";
    private static final String CLS_MSGELEMENT = "com.tencent.qqnt.kernel.nativeinterface.MsgElement";
    private static final String CLS_TEXTELEMENT = "com.tencent.qqnt.kernel.nativeinterface.TextElement";

    private static final int MENU_ITEM_ID = 0x1145A1;
    private static final int MENU_ICON = android.R.drawable.ic_btn_speak_now;
    private static final String MENU_TITLE = "朗读";

    /** QQ 9.3.95：实现了 f2()Ljava/util/List; 的全部内容组件（BaseContentComponent 43 个子类）。 */
    private static final String[] CONTENT_COMPONENTS = {
            "com.tencent.mobileqq.aio.aiogift.AIOTroopGiftComponent",
            "com.tencent.mobileqq.aio.groupai.GroupAIAssistantUnsupportedContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.LocationShare.AIOLocationShareComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.aiaction.AIAvatarActionContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.anisticker.AIOAniStickerContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ark.AIOArkContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ark.VasArkContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.chain.ChainAniStickerContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.facebubble.AIOFaceBubbleContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.fakemsg.FakeMsgContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.file.AIOFileContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.file.AIOOnlineFileContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.filtervideo.AIOLiveVideoContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.flashpic.AIOFlashPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.fold.AIOFoldContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.graptips.common.CommonGrayTipsComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.graptips.extendcard.GrayTipsExtendCardComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.graptips.revoke.RevokeGrayTipsComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ickbreak.AIOIceBreakContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.longmsg.AIOLongMsgContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.markdown.AIORichContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.marketface.AIOMarketFaceComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.mix.AIOMixContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.multifoward.AIOMultifowardContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.multipci.AIOMultiPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.pic.AIOPicContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.poke.AIOPokeContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.position.AIOPositionMsgComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.prologue.AIOPrologueContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.ptt.AIOPttContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.reply.AIOReplyComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.template.AIOTemplateMsgComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.template.PublicTemplateMsgComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.text.AIOTextContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.text.AIOUnsuportContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.tofu.AIOTofuContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.video.AIOVideoContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.videochat.AIOVideoResultContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.xiaoqicebreaking.AIOXiaoQIceBreakingCardContentComponent",
            "com.tencent.mobileqq.aio.msglist.holder.component.zplan.AIOZPlanContentComponent",
            "com.tencent.mobileqq.aio.qwallet.AIOQWalletComponent",
            "com.tencent.mobileqq.aio.shop.AIOShopArkContentComponent",
            "com.tencent.qqnt.aio.sample.BusinessSampleContentComponent",
    };

    /** QQ 9.3.95：NT 聊天输入栏委托（AIOInputSimpleUIVBDelegate，混淆名 simpleui.a）。 */
    private static final String CLS_INPUT_DELEGATE = "com.tencent.mobileqq.aio.input.simpleui.a";
    /** QQ 9.3.95：NT 聊天页（AIO ChatPie），字段 h 是 AIOParam。 */
    private static final String CLS_CHAT_PIE = "com.tencent.aio.base.chat.ChatPie";

    private PluginContext ctx;
    private ClassLoader cl;
    private TtsPlayer player;
    private TtsSender sender;
    private volatile boolean inputBarLogged;
    private volatile boolean inputBarHooked;

    // 反射缓存
    private Class<?> aiomsgCls;
    private Method mGetMsgRecord, mGetElements, mGetTextElement, mGetTextContent;
    private Method mCompGetMsg;     // BaseContentComponent.e2() / m2()
    private Field fCompMsg;         // 兜底：类型为 AIOMsgItem 的字段
    private Constructor<?> ctorMenuItem;

    /** 我们的菜单项实例 → 文本（WeakHashMap：菜单项不重写 equals，弹窗关掉后可回收）。 */
    private final Map<Object, String> ours =
            Collections.synchronizedMap(new WeakHashMap<Object, String>());

    private volatile boolean injectErrLogged;
    private volatile boolean injectedOnce;
    private volatile boolean extractErrLogged;

    @Override public String id() { return ID; }

    @Override public void onLoad(PluginContext context) {
        this.ctx = context;
        this.cl = context.hostClassLoader();
        this.player = new TtsPlayer(context);
        this.sender = new TtsSender(context, cl, player);
        context.log("tts-read loading proc=" + context.processName());

        try {
            resolveRefs();
        } catch (Throwable t) {
            context.log("resolveRefs fail: " + t);
        }
        try {
            hookMenuItem();
        } catch (Throwable t) {
            context.log("hookMenuItem fail: " + t);
        }

        int ok = 0;
        for (String cls : CONTENT_COMPONENTS) {
            try {
                hookContentComponent(cls);
                ok++;
            } catch (Throwable t) {
                // 个别类缺失/改名不影响其它组件
            }
        }
        context.log("tts-read hooked components: " + ok + "/" + CONTENT_COMPONENTS.length);

        // 「#tts 长按发送」：只在主进程有 UI，其它进程（:MSF 等）找不到类也正常
        try {
            hookChatPie();
        } catch (Throwable t) {
            context.log("hookChatPie fail: " + t);
        }
        try {
            hookInputBar();
        } catch (Throwable t) {
            context.log("hookInputBar fail: " + t);
        }
    }

    // ---------------------------------------------------------------------
    // 「#tts 长按发送」：ChatPie → AIOParam；输入栏 → 发送按钮长按
    // ---------------------------------------------------------------------

    private void hookChatPie() {
        Class<?> pieCls = null;
        try {
            pieCls = Class.forName(CLS_CHAT_PIE, false, cl);
        } catch (Throwable t) {
            return; // 非主进程没有 ChatPie
        }
        if (pieCls == null) return;
        ctx.hookAllMethods(CLS_CHAT_PIE, "t", new PluginContext.Hook() {
            @Override public void after(PluginContext.HookParam p) {
                try {
                    Object aioParam = findFieldByTypeName(p.thisObject(), "com.tencent.aio.data.AIOParam");
                    if (aioParam != null) {
                        sender.setAioParam(aioParam);
                    }
                } catch (Throwable t) {
                    ctx.log("hookChatPie after err: " + t);
                }
            }
        });
        ctx.log("tts-read: ChatPie hook installed");
    }

    private void hookInputBar() {
        Class<?> cls = null;
        try {
            cls = Class.forName(CLS_INPUT_DELEGATE, false, cl);
        } catch (Throwable t) {
            return; // 非主进程
        }
        if (cls == null) return;
        ctx.hookAllMethods(CLS_INPUT_DELEGATE, "d", new PluginContext.Hook() {
            @Override public void after(PluginContext.HookParam p) {
                try {
                    installSendLongPress(p.thisObject());
                } catch (Throwable t) {
                    if (!inputBarLogged) {
                        inputBarLogged = true;
                        ctx.log("installSendLongPress err: " + t);
                    }
                }
            }
        });
        ctx.log("tts-read: input bar hook installed");
    }

    private void installSendLongPress(Object delegate) throws Exception {
        if (delegate == null) return;
        Field buttonField = null, editField = null;
        for (Class<?> k = delegate.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                Class<?> ft = f.getType();
                if (buttonField == null && Button.class.isAssignableFrom(ft)) buttonField = f;
                if (editField == null && EditText.class.isAssignableFrom(ft)) editField = f;
            }
        }
        if (buttonField == null || editField == null) {
            if (!inputBarLogged) {
                inputBarLogged = true;
                ctx.log("tts-read: input bar fields not found");
            }
            return;
        }
        buttonField.setAccessible(true);
        editField.setAccessible(true);
        final View btn = (View) buttonField.get(delegate);
        final EditText input = (EditText) editField.get(delegate);
        if (btn == null || input == null) return;
        btn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                try {
                    return sender.onSendLongClick(input);
                } catch (Throwable t) {
                    ctx.log("send longclick err: " + t);
                    return false;
                }
            }
        });
        if (!inputBarHooked) {
            inputBarHooked = true;
            ctx.log("tts-read: send long-click installed");
        }
    }

    private static Object findFieldByTypeName(Object target, String typeName) {
        if (target == null) return null;
        Class<?> k = target.getClass();
        while (k != null && k != Object.class) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType().getName().equals(typeName)) {
                    try {
                        f.setAccessible(true);
                        return f.get(target);
                    } catch (Throwable ignored) {
                    }
                }
            }
            k = k.getSuperclass();
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // 反射解析（只在 onLoad 取引用，不触发 <clinit>：Class.forName(..., false)）
    // ---------------------------------------------------------------------

    private void resolveRefs() throws Exception {
        aiomsgCls = Class.forName(CLS_AIOMSG, false, cl);
        Class<?> rec = Class.forName(CLS_MSGRECORD, false, cl);
        Class<?> el = Class.forName(CLS_MSGELEMENT, false, cl);
        Class<?> te = Class.forName(CLS_TEXTELEMENT, false, cl);

        mGetMsgRecord = aiomsgCls.getMethod("getMsgRecord");
        mGetElements = rec.getMethod("getElements");
        mGetTextElement = el.getMethod("getTextElement");
        mGetTextContent = te.getMethod("getContent");

        Class<?> base = Class.forName(CLS_COMPONENT_BASE, false, cl);
        mCompGetMsg = findNoArgMethod(base, "e2", aiomsgCls);
        if (mCompGetMsg == null) mCompGetMsg = findNoArgMethod(base, "m2", aiomsgCls);
        for (Class<?> k = base; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType() == aiomsgCls) {
                    f.setAccessible(true);
                    fCompMsg = f;
                    break;
                }
            }
            if (fCompMsg != null) break;
        }

        Class<?> impl = Class.forName(CLS_MENU_ITEM_IMPL, false, cl);
        ctorMenuItem = impl.getDeclaredConstructor(Context.class, aiomsgCls);
        ctorMenuItem.setAccessible(true);

        ctx.log("refs ok: compMsg=" + (mCompGetMsg == null ? "null" : mCompGetMsg.getName())
                + " compField=" + (fCompMsg == null ? "null" : fCompMsg.getName())
                + " menuCtor=" + ctorMenuItem);
    }

    private static Method findNoArgMethod(Class<?> cls, String name, Class<?> ret) {
        try {
            Method m = cls.getDeclaredMethod(name);
            if (ret == null || ret.isAssignableFrom(m.getReturnType())) {
                m.setAccessible(true);
                return m;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // 菜单项：构造 + 行为改写（我们实例才改，其余 KEEP 原样）
    // ---------------------------------------------------------------------

    private void hookMenuItem() {
        // 类 com.tencent.qqnt.aio.menu.i（CopyMenuItem）实现的 4 个 getter + 点击
        hookStrReturn(CLS_MENU_ITEM_IMPL, "g", MENU_TITLE);
        hookStrReturn(CLS_MENU_ITEM_IMPL, "h", MENU_TITLE);
        hookStrReturn(CLS_MENU_ITEM_IMPL, "f", "");
        hookIntReturn(CLS_MENU_ITEM_IMPL, "b", MENU_ICON);
        hookIntReturn(CLS_MENU_ITEM_IMPL, "c", MENU_ITEM_ID);

        // 基类 e 里 i() 继承来的方法（i 类没覆写）
        hookStrReturn(CLS_MENU_ITEM_BASE, "a", MENU_TITLE);
        hookStrReturn(CLS_MENU_ITEM_BASE, "e", MENU_TITLE);
        hookBoolReturn(CLS_MENU_ITEM_BASE, "i", Boolean.FALSE);
        hookBoolReturn(CLS_MENU_ITEM_BASE, "j", Boolean.FALSE);

        // 点击：k()V —— 拦住原实现，跑我们的朗读
        ctx.hook(CLS_MENU_ITEM_IMPL, "k", new Class<?>[0],
                new PluginContext.Hook() {
                    @Override public void before(PluginContext.HookParam p) {
                        Object thisObject = p.thisObject();
                        if (!ours.containsKey(thisObject)) return;
                        try {
                            onReadClick(thisObject);
                        } catch (Throwable t) {
                            ctx.log("onReadClick err: " + t);
                        }
                        p.setResult(null);
                    }
                });
        ctx.log("menu item hooks installed");
    }

    private void hookStrReturn(String cls, String name, final String value) {
        ctx.hook(cls, name, new Class<?>[0], new PluginContext.Hook() {
            @Override public void after(PluginContext.HookParam p) {
                if (ours.containsKey(p.thisObject())) p.setResult(value);
            }
        });
    }

    private void hookIntReturn(String cls, String name, final int value) {
        ctx.hook(cls, name, new Class<?>[0], new PluginContext.Hook() {
            @Override public void after(PluginContext.HookParam p) {
                if (ours.containsKey(p.thisObject())) p.setResult(Integer.valueOf(value));
            }
        });
    }

    private void hookBoolReturn(String cls, String name, final Boolean value) {
        ctx.hook(cls, name, new Class<?>[0], new PluginContext.Hook() {
            @Override public void after(PluginContext.HookParam p) {
                if (ours.containsKey(p.thisObject())) p.setResult(value);
            }
        });
    }

    // ---------------------------------------------------------------------
    // 内容组件 f2()：返回的 List 追加「朗读」项
    // ---------------------------------------------------------------------

    private void hookContentComponent(String className) {
        ctx.hook(className, "f2", new Class<?>[0],
                new PluginContext.Hook() {
                    @Override public void after(PluginContext.HookParam p) {
                        try {
                            Object injected = injectItem(p.thisObject(), p.result());
                            if (injected != null) p.setResult(injected);
                        } catch (Throwable th) {
                            if (!injectErrLogged) {
                                injectErrLogged = true;
                                ctx.log("inject err(" + className + "): " + th);
                            }
                        }
                    }
                });
    }

    private Object injectItem(Object component, Object result) throws Exception {
        Object msg = getMsg(component);
        if (msg == null) return null;
        String text = extractText(msg);
        if (text == null) return null;
        text = text.trim();
        if (text.isEmpty()) return null;

        Object item = createMenuItem(component, msg);
        if (item == null) return null;
        ours.put(item, text);

        List<Object> out = new ArrayList<Object>();
        if (result instanceof List) {
            //noinspection unchecked
            out.addAll((List<Object>) result);
        }
        out.add(item);

        if (!injectedOnce) {
            injectedOnce = true;
            ctx.log("tts item injected: component=" + component.getClass().getSimpleName()
                    + " textLen=" + text.length());
        }
        return out;
    }

    private Object getMsg(Object component) {
        try {
            if (mCompGetMsg != null) {
                Object v = mCompGetMsg.invoke(component);
                if (v != null) return v;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (fCompMsg != null) return fCompMsg.get(component);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Object createMenuItem(Object component, Object msg) throws Exception {
        Context c = contextOf(component);
        if (c == null) c = ctx.hostApp();
        if (c == null) return null;
        return ctorMenuItem.newInstance(c, msg);
    }

    private Context contextOf(Object component) {
        for (Class<?> k = component.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                Method m = k.getDeclaredMethod("getContext");
                if (Context.class.isAssignableFrom(m.getReturnType())) {
                    m.setAccessible(true);
                    Object v = m.invoke(component);
                    if (v instanceof Context) return (Context) v;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // 文本提取 / 点击
    // ---------------------------------------------------------------------

    private String extractText(Object msg) {
        try {
            Object rec = mGetMsgRecord.invoke(msg);
            if (rec == null) return null;
            Object els = mGetElements.invoke(rec);
            if (!(els instanceof List)) return null;
            StringBuilder sb = new StringBuilder();
            for (Object e : (List) els) {
                if (e == null) continue;
                Object te = mGetTextElement.invoke(e);
                if (te == null) continue;
                Object c = mGetTextContent.invoke(te);
                if (c instanceof String) sb.append((String) c);
            }
            return sb.toString();
        } catch (Throwable t) {
            if (!extractErrLogged) {
                extractErrLogged = true;
                ctx.log("extractText err: " + t);
            }
            return null;
        }
    }

    private void onReadClick(Object item) {
        String text = ours.get(item);
        if (text == null || text.isEmpty()) return;
        String engine = cfg("tts_engine", "系统 TTS");
        ctx.log("read click: engine=" + engine + " len=" + text.length());
        if ("AI TTS".equals(engine)) {
            player.speakAi(text);
        } else {
            player.speakSystem(text);
        }
    }

    private String cfg(String key, String def) {
        try {
            String v = ctx.getConfig(key, def);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }
}