package dev.local.newsoul;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.AnimationDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Local chat beautify: list/chat wallpaper, list text colors and message bubble styles.
 *  Ported behaviour from VSoul 0.5.32 (beautify section), re-implemented for New Soul. */
final class BeautifyControls {
    private static final String TAG = "SoulHook102";
    private static final String SOUL = "cn.soulapp.android";
    private static final int PICK_REQUEST = 0x4bee;
    static final int DEFAULT_TEXT = -14671580;
    static boolean listReady, chatReady, bubbleReady;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String pendingTarget;
    private static Resources moduleResources;
    private static String modulePackage;

    private static final WeakHashMap<View, Boolean> LIST_PAGES = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> CHAT_PAGES = new WeakHashMap<>();
    private static final WeakHashMap<View, Map<View, Drawable>> PAGE_ORIGINALS = new WeakHashMap<>();
    private static final WeakHashMap<View, RowState> ROW_STATES = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> ROW_OUTGOING = new WeakHashMap<>();
    private static final WeakHashMap<View, BubbleState> BUBBLE_STATES = new WeakHashMap<>();

    private BeautifyControls() {}

    static void install(XposedModule module, ClassLoader loader) {
        try { modulePackage = module.getModuleApplicationInfo().packageName; }
        catch (Throwable ignored) { modulePackage = VariantFeatures.PACKAGE_ID; }
        installPicker(module);
        installList(module, loader);
        installChat(module, loader);
        installBubbles(module, loader);
    }

    // ---------------------------------------------------------------- picker

    private static void installPicker(XposedModule module) {
        try {
            Method method = Activity.class.getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            module.hook(method).setId("new-soul/beautify-picker")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            if ((Integer) chain.getArg(0) == PICK_REQUEST) {
                                Object activity = chain.getThisObject();
                                Object data = chain.getArg(2);
                                if (activity instanceof Activity)
                                    finishPick((Activity) activity, (Integer) chain.getArg(1),
                                            data instanceof Intent ? (Intent) data : null);
                            }
                        } catch (Throwable ignored) {}
                        return result;
                    });
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "beautify picker unavailable", error); }
    }

    static void pick(Activity activity, boolean list) {
        if (activity == null) return;
        pendingTarget = list ? "list" : "chat";
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivityForResult(intent, PICK_REQUEST);
        } catch (Throwable error) {
            pendingTarget = null;
            Toast.makeText(activity, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private static void finishPick(Activity activity, int result, Intent data) {
        String target = pendingTarget;
        pendingTarget = null;
        if (target == null || result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Context app = activity.getApplicationContext();
        boolean list = "list".equals(target);
        try {
            BeautifyStore.importImage(app, data.getData(),
                    list ? BeautifyStore.LIST_FILE : BeautifyStore.CHAT_FILE);
            SharedPreferences prefs = PluginPreferences.get(app);
            prefs.edit().putBoolean(list ? BeautifyStore.LIST_ENABLED : BeautifyStore.CHAT_ENABLED, true).apply();
            Toast.makeText(app, list ? "已设置聊天列表背景" : "已设置私聊背景", Toast.LENGTH_SHORT).show();
            refresh();
        } catch (Throwable error) {
            Log.w(TAG, "beautify import failed", error);
            Toast.makeText(app, "图片导入失败", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------ list page

    private static void installList(XposedModule module, ClassLoader loader) {
        try {
            Class<?> fragment = loader.loadClass("cn.soulapp.android.component.chat.fragment.MsgFragment");
            Method viewCreated = fragment.getDeclaredMethod("onViewCreated", View.class, Bundle.class);
            module.hook(viewCreated).setId("new-soul/beautify-list-page")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object arg = chain.getArg(0);
                            if (arg instanceof View) {
                                View page = (View) arg;
                                LIST_PAGES.put(page, Boolean.TRUE);
                                applyListPage(page);
                            }
                        } catch (Throwable error) { Log.w(TAG, "beautify list page", error); }
                        return result;
                    });
            module.deoptimize(viewCreated);
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "beautify list page unavailable", error); }
        try {
            Class<?> adapter = loader.loadClass(
                    "cn.soulapp.android.component.chat.adapter.MsgConversationAdapter");
            Class<?> holder = loader.loadClass("com.chad.library.adapter.base.viewholder.BaseViewHolder");
            Method bind = adapter.getDeclaredMethod("onBindViewHolder", holder, int.class);
            Field itemView = loader.loadClass("androidx.recyclerview.widget.RecyclerView$ViewHolder")
                    .getField("itemView");
            module.hook(bind).setId("new-soul/beautify-list-row")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object row = itemView.get(chain.getArg(0));
                            if (row instanceof View) styleRow((View) row, true);
                        } catch (Throwable error) { Log.w(TAG, "beautify list row", error); }
                        return result;
                    });
            module.deoptimize(bind);
            listReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "beautify list row unavailable", error); }
    }

    private static void applyListPage(View page) {
        Context context = page.getContext();
        SharedPreferences prefs = PluginPreferences.get(context);
        boolean enabled = prefs.getBoolean(BeautifyStore.LIST_ENABLED, false)
                && BeautifyStore.hasImage(context, BeautifyStore.LIST_FILE);
        restorePage(page);
        if (!enabled) return;
        Bitmap bitmap = BeautifyStore.wallpaper(context, BeautifyStore.LIST_FILE,
                BeautifyStore.blurPercent(prefs, BeautifyStore.LIST_BLUR));
        if (bitmap == null) return;
        Drawable wallpaper = new BeautifyStore.WallpaperDrawable(bitmap);
        View list = findRecycler(page);
        if (prefs.getBoolean(BeautifyStore.LIST_TOPBAR, false)) {
            remember(page, page);
            page.setBackground(wallpaper);
            if (list != null) { remember(page, list); list.setBackground(wallpaper); }
            for (String id : new String[]{"title_bar_bg", "dress_skin", "blurView", "statusBarView", "fl_container"}) {
                View v = byId(page, id);
                if (v != null && v != page && isDescendant(v, page)) {
                    remember(page, v);
                    v.setBackground(null);
                }
            }
        } else if (list != null) {
            remember(page, list);
            list.setBackground(wallpaper);
        } else {
            remember(page, page);
            page.setBackground(wallpaper);
        }
    }

    private static void styleRow(View row, boolean fresh) {
        Context context = row.getContext();
        SharedPreferences prefs = PluginPreferences.get(context);
        RowState state = ROW_STATES.get(row);
        if (state == null || fresh) {
            if (state != null) state.restore();
            state = RowState.capture(row);
            ROW_STATES.put(row, state);
        } else {
            state.restore();
        }
        boolean enabled = prefs.getBoolean(BeautifyStore.LIST_ENABLED, false)
                && BeautifyStore.hasImage(context, BeautifyStore.LIST_FILE);
        if (enabled) state.bgView.setBackground(null);
        state.tint(BeautifyStore.color(prefs, BeautifyStore.LIST_NAME_COLOR),
                BeautifyStore.color(prefs, BeautifyStore.LIST_PREVIEW_COLOR),
                BeautifyStore.color(prefs, BeautifyStore.LIST_TIME_COLOR));
    }

    private static final class RowState {
        View bgView;
        Drawable bg;
        TextView name, preview, time;
        ColorStateList nameColors, previewColors, timeColors;

        static RowState capture(View row) {
            RowState s = new RowState();
            View bg = byId(row, "list_itease_layout");
            s.bgView = bg != null ? bg : row;
            s.bg = s.bgView.getBackground();
            s.name = text(row, "name");
            s.preview = text(row, "message");
            s.time = text(row, "time");
            if (s.name != null) s.nameColors = s.name.getTextColors();
            if (s.preview != null) s.previewColors = s.preview.getTextColors();
            if (s.time != null) s.timeColors = s.time.getTextColors();
            return s;
        }

        void restore() {
            bgView.setBackground(bg);
            if (name != null && nameColors != null) name.setTextColor(nameColors);
            if (preview != null && previewColors != null) preview.setTextColor(previewColors);
            if (time != null && timeColors != null) time.setTextColor(timeColors);
        }

        void tint(Integer n, Integer p, Integer t) {
            if (name != null && n != null) name.setTextColor(n.intValue());
            if (preview != null && p != null) preview.setTextColor(p.intValue());
            if (time != null && t != null) time.setTextColor(t.intValue());
        }
    }

    // ------------------------------------------------------------ chat page

    private static void installChat(XposedModule module, ClassLoader loader) {
        String[] classes = {"cn.soulapp.android.component.chat.fragment.ChatFragment",
                "cn.soulapp.android.component.chat.fragment.newui.ChatFragmentV2"};
        boolean any = false;
        for (String name : classes) {
            try {
                Class<?> type = loader.loadClass(name);
                Method init = type.getDeclaredMethod("lazyInitViewsAndEvents", View.class);
                module.hook(init).setId("new-soul/beautify-chat-page-" + name)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            try {
                                Object arg = chain.getArg(0);
                                if (arg instanceof View) {
                                    View page = (View) arg;
                                    CHAT_PAGES.put(page, Boolean.TRUE);
                                    applyChatPage(page);
                                }
                            } catch (Throwable error) { Log.w(TAG, "beautify chat page", error); }
                            return result;
                        });
                module.deoptimize(init);
                any = true;
            } catch (Throwable error) { Log.w(TAG, "beautify chat page unavailable: " + name, error); }
        }
        chatReady = any;
    }

    private static void applyChatPage(View page) {
        Context context = page.getContext();
        SharedPreferences prefs = PluginPreferences.get(context);
        boolean enabled = prefs.getBoolean(BeautifyStore.CHAT_ENABLED, false)
                && BeautifyStore.hasImage(context, BeautifyStore.CHAT_FILE);
        restorePage(page);
        if (!enabled) return;
        Bitmap bitmap = BeautifyStore.wallpaper(context, BeautifyStore.CHAT_FILE,
                BeautifyStore.blurPercent(prefs, BeautifyStore.CHAT_BLUR));
        if (bitmap == null) return;
        Drawable wallpaper = new BeautifyStore.WallpaperDrawable(bitmap);
        remember(page, page);
        page.setBackground(wallpaper);
        View list = findRecycler(page);
        if (list != null && list != page && isDescendant(list, page)) {
            remember(page, list);
            list.setBackground(wallpaper);
        }
    }

    // -------------------------------------------------------------- bubbles

    private static void installBubbles(XposedModule module, ClassLoader loader) {
        try {
            Class<?> im = loader.loadClass("cn.soulapp.imlib.msg.ImMessage");
            Class<?> dual = loader.loadClass("cn.soulapp.android.component.chat.widget.AbsChatDualItem");
            boolean legacy = HostBindings.legacyChat(loader);
            Class<?> holder = loader.loadClass(dual.getName() + (legacy ? "$e" : "$ViewHolder"));
            Field itemView = holder.getField("itemView");
            Class<?> sendHolder = loader.loadClass(dual.getName() + (legacy ? "$d" : "$SendViewHolder"));
            Method bind = unique(dual, holder, im, int.class, List.class);
            module.hook(bind).setId("new-soul/beautify-chat-row")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object h = chain.getArg(0);
                            Object row = itemView.get(h);
                            if (row instanceof View) {
                                View view = (View) row;
                                boolean outgoing = sendHolder.isInstance(h);
                                ROW_OUTGOING.put(view, outgoing);
                                styleBubble(view, outgoing, true);
                            }
                        } catch (Throwable error) { Log.w(TAG, "beautify bubble", error); }
                        return result;
                    });
            module.deoptimize(bind);
            bubbleReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "beautify bubbles unavailable", error); }
    }

    private static Method unique(Class<?> type, Class<?>... parameters) throws Exception {
        Method found = null;
        for (Method method : type.getDeclaredMethods()) {
            if (method.getReturnType() == void.class && !method.isBridge()
                    && java.util.Arrays.equals(method.getParameterTypes(), parameters)) {
                if (found != null) throw new IllegalStateException("Ambiguous bubble binder");
                found = method;
            }
        }
        if (found == null) throw new NoSuchMethodException(type.getName());
        found.setAccessible(true);
        return found;
    }

    private static void styleBubble(View root, boolean outgoing, boolean fresh) {
        View bubble = findBubble(root);
        if (bubble == null) return;
        Context context = bubble.getContext();
        SharedPreferences prefs = PluginPreferences.get(context);
        boolean styleOn = prefs.getBoolean(BeautifyStore.BUBBLE_ENABLED, false);
        String styleId = prefs.getString(BeautifyStore.BUBBLE_STYLE, "01");
        Integer bubbleColor = BeautifyStore.color(prefs,
                outgoing ? BeautifyStore.BUBBLE_SENT : BeautifyStore.BUBBLE_RECEIVED);
        Integer textColor = BeautifyStore.color(prefs,
                outgoing ? BeautifyStore.TEXT_SENT : BeautifyStore.TEXT_RECEIVED);
        boolean paint = styleOn || bubbleColor != null || textColor != null;
        BubbleState state = BUBBLE_STATES.get(bubble);
        if (fresh) {
            if (state != null) state.restore(bubble);
            if (!paint) { BUBBLE_STATES.remove(bubble); return; }
            state = BubbleState.capture(bubble);
            BUBBLE_STATES.put(bubble, state);
        } else if (state != null) {
            state.restore(bubble);
            if (!paint) { BUBBLE_STATES.remove(bubble); return; }
        } else {
            if (!paint) return;
            state = BubbleState.capture(bubble);
            BUBBLE_STATES.put(bubble, state);
        }
        boolean dark = isDark(context);
        Style style = styleOn ? Style.byId(styleId) : null;
        boolean styled = false;
        if (style != null) {
            Drawable drawable = styleDrawable(context, style, outgoing, dark);
            if (drawable != null) {
                bubble.setBackgroundTintList(null);
                bubble.setBackground(drawable);
                Rect padding = new Rect();
                if (drawable.getPadding(padding)
                        && (padding.left | padding.top | padding.right | padding.bottom) != 0) {
                    bubble.setPadding(padding.left, padding.top, padding.right, padding.bottom);
                }
                state.colorText(textColor != null ? textColor.intValue() : style.textColor(dark));
                styled = true;
            }
        }
        if (!styled) {
            if (bubbleColor != null) bubble.setBackgroundTintList(ColorStateList.valueOf(bubbleColor.intValue()));
            if (textColor != null) state.colorText(textColor.intValue());
            if (bubbleColor == null && textColor == null) {
                state.restore(bubble);
                BUBBLE_STATES.remove(bubble);
            }
        }
    }

    private static View findBubble(View root) {
        View view = byId(root, "content_text_container");
        if (view != null) return view;
        view = byId(root, "voice_bubble_container");
        if (view != null) return view;
        return byId(root, "voice_bubble");
    }

    private static void collectText(View view, List<TextView> out) {
        if (view instanceof TextView) out.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), out);
        }
    }

    private static final class BubbleState {
        Drawable bg;
        ColorStateList tint;
        int pl, pt, pr, pb;
        final List<TextView> texts = new ArrayList<>();
        final List<ColorStateList> colors = new ArrayList<>();

        static BubbleState capture(View bubble) {
            BubbleState s = new BubbleState();
            s.bg = bubble.getBackground();
            s.tint = bubble.getBackgroundTintList();
            s.pl = bubble.getPaddingLeft(); s.pt = bubble.getPaddingTop();
            s.pr = bubble.getPaddingRight(); s.pb = bubble.getPaddingBottom();
            collectText(bubble, s.texts);
            for (TextView t : s.texts) s.colors.add(t.getTextColors());
            return s;
        }

        void restore(View bubble) {
            bubble.setBackground(bg);
            bubble.setBackgroundTintList(tint);
            bubble.setPadding(pl, pt, pr, pb);
            for (int i = 0; i < texts.size(); i++) texts.get(i).setTextColor(colors.get(i));
        }

        void colorText(int color) {
            for (TextView t : texts) t.setTextColor(color);
        }
    }

    // -------------------------------------------------------- style catalog

    static final class Style {
        final String id, name;
        final int frames, duration, dayText, nightText;
        Style(String id, String name, int frames, int duration, int dayText, int nightText) {
            this.id = id; this.name = name; this.frames = frames;
            this.duration = duration; this.dayText = dayText; this.nightText = nightText;
        }
        int textColor(boolean dark) { return dark ? nightText : dayText; }
        String label() { return name == null || name.isEmpty() ? id : name; }
        static Style byId(String id) {
            if (id == null) return STYLES[0];
            for (Style style : STYLES) if (style.id.equals(id)) return style;
            return STYLES[0];
        }
    }

    static final Style[] STYLES = buildStyles();

    private static Style[] buildStyles() {
        List<Style> list = new ArrayList<>();
        for (int i = 1; i <= 24; i++)
            list.add(new Style(String.format(java.util.Locale.US, "%02d", i), "", 1, 0,
                    DEFAULT_TEXT, DEFAULT_TEXT));
        Object[][] extra = {
                {"25", "好运护体", 1, 0, 0}, {"26", "桃花朵朵开", 1, 0, 0},
                {"27", "佛系修狗", 1, 0, 0}, {"28", "可爱修狗", 1, 0, 0},
                {"29", "可爱修狗", 1, 0, 0}, {"30", "圣诞快乐", 1, 0, 0},
                {"31", "彩虹萌兔", 1, 0, 0}, {"32", "专业团队", 1, 0, 0},
                {"33", "星月童话", 1, 0, 0}, {"34", "气质拿捏", 1, 0, 0},
                {"35", "春日微风", 8, 100, 0}, {"36", "摇手招财猫", 8, 100, 0},
                {"37", "天命人", 1, 0, 0}, {"38", "连理枝", 8, 125, 0},
                {"39", "比翼鸟", 8, 125, 0}, {"40", "小恶魔", 1, 0, 3},
                {"41", "小星球", 1, 0, 2}, {"42", "英雄联盟", 1, 0, 0},
                {"43", "蛋蛋", 1, 0, 0}, {"44", "猫爪爪", 1, 0, 2},
                {"45", "点点爱心", 1, 0, 0}, {"46", "魂淡君", 1, 0, 2},
                {"47", "我爱学习", 1, 0, 0}, {"48", "萌萌柯基", 1, 0, 0},
                {"49", "可爱熊猫", 1, 0, 0}, {"50", "独角兽", 1, 0, 2}
        };
        for (Object[] row : extra) {
            int mode = (Integer) row[4];
            int day = mode == 1 || mode == 3 ? -1 : DEFAULT_TEXT;
            int night = mode == 2 || mode == 3 ? -1 : DEFAULT_TEXT;
            list.add(new Style((String) row[0], (String) row[1], (Integer) row[2],
                    (Integer) row[3], day, night));
        }
        return list.toArray(new Style[0]);
    }

    private static Drawable styleDrawable(Context context, Style style, boolean outgoing, boolean dark) {
        try {
            Resources resources = moduleResources(context);
            String side = outgoing ? "right" : "left";
            if (style.frames <= 1) {
                String name = style.id.compareTo("24") > 0
                        ? "vs_bubble_" + style.id + "_" + side + "_" + (dark ? "night" : "day")
                        : "vs_bubble_" + style.id + "_" + side;
                int rid = resources.getIdentifier(name, "drawable", modulePackage);
                if (rid == 0 && dark)
                    rid = resources.getIdentifier("vs_bubble_" + style.id + "_" + side + "_day",
                            "drawable", modulePackage);
                if (rid == 0) return null;
                return resources.getDrawable(rid, context.getTheme()).mutate();
            }
            AnimationDrawable animation = new AnimationDrawable();
            String mode = dark ? "night" : "day";
            for (int frame = 0; frame < style.frames; frame++) {
                int rid = resources.getIdentifier(
                        "vs_bubble_" + style.id + "_" + side + "_" + mode + "_" + frame,
                        "drawable", modulePackage);
                if (rid == 0) return null;
                animation.addFrame(resources.getDrawable(rid, context.getTheme()).mutate(),
                        Math.max(1, style.duration));
            }
            animation.setOneShot(false);
            animation.start();
            return animation;
        } catch (Throwable error) { return null; }
    }

    private static Resources moduleResources(Context context) throws Exception {
        if (moduleResources == null) {
            Context module = context.createPackageContext(modulePackage, Context.CONTEXT_IGNORE_SECURITY);
            moduleResources = module.getResources();
        }
        return moduleResources;
    }

    static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    // -------------------------------------------------------------- helpers

    static void refresh() {
        Runnable task = () -> {
            for (View page : new ArrayList<>(LIST_PAGES.keySet()))
                if (page != null) try { applyListPage(page); } catch (Throwable ignored) {}
            for (View page : new ArrayList<>(CHAT_PAGES.keySet()))
                if (page != null) try { applyChatPage(page); } catch (Throwable ignored) {}
            for (Map.Entry<View, Boolean> entry : new ArrayList<>(ROW_OUTGOING.entrySet())) {
                View row = entry.getKey();
                if (row != null) try { styleBubble(row, Boolean.TRUE.equals(entry.getValue()), false); }
                catch (Throwable ignored) {}
            }
            for (View row : new ArrayList<>(ROW_STATES.keySet()))
                if (row != null) try { styleRow(row, false); } catch (Throwable ignored) {}
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    private static void remember(View page, View target) {
        Map<View, Drawable> originals = PAGE_ORIGINALS.get(page);
        if (originals == null) {
            originals = new IdentityHashMap<>();
            PAGE_ORIGINALS.put(page, originals);
        }
        if (!originals.containsKey(target)) originals.put(target, target.getBackground());
    }

    private static void restorePage(View page) {
        Map<View, Drawable> originals = PAGE_ORIGINALS.remove(page);
        if (originals == null) return;
        for (Map.Entry<View, Drawable> entry : originals.entrySet())
            entry.getKey().setBackground(entry.getValue());
    }

    private static View findRecycler(View root) {
        if (root == null) return null;
        if ("androidx.recyclerview.widget.RecyclerView".equals(root.getClass().getName())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findRecycler(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View byId(View root, String id) {
        if (root == null) return null;
        try {
            int identifier = root.getResources().getIdentifier(id, "id", SOUL);
            return identifier == 0 ? null : root.findViewById(identifier);
        } catch (Throwable error) { return null; }
    }

    private static TextView text(View root, String id) {
        View view = byId(root, id);
        return view instanceof TextView ? (TextView) view : null;
    }

    private static boolean isDescendant(View view, View ancestor) {
        View current = view;
        while (current != null) {
            if (current == ancestor) return true;
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }
}
