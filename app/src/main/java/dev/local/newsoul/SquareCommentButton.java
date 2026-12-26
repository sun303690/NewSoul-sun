package dev.local.newsoul;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** 「显示广场评论按钮」：给广场/地点帖子动作栏注入「评」按钮，点击触发 Soul 原生评论入口。 */
final class SquareCommentButton {
    static final String ENABLED = "square_show_comment_button";
    private static final String TAG = "SoulHook102";
    private static final String BUTTON_TAG = "new-soul-comment-button";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static boolean ready;
    private static boolean posted;
    private static final WeakHashMap<View, Boolean> INJECTED = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> ROOTS = new WeakHashMap<>();

    private SquareCommentButton() {}

    static void install(XposedModule module, ClassLoader loader) {
        try {
            Class<?> recycler = loader.loadClass("androidx.recyclerview.widget.RecyclerView");
            Method onLayout = recycler.getDeclaredMethod("onLayout",
                    boolean.class, int.class, int.class, int.class, int.class);
            module.hook(onLayout).setId("new-soul/square-comment-layout")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof View) schedule(((View) self).getRootView());
                        } catch (Throwable ignored) {}
                        return result;
                    });
            ready = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "square comment button unavailable", error); }
    }

    static void refresh() {
        MAIN.post(() -> {
            for (View root : new ArrayList<>(ROOTS.keySet())) {
                if (root != null) try { scan(root); } catch (Throwable ignored) {}
            }
        });
    }

    private static void schedule(final View root) {
        if (root == null || posted) return;
        posted = true;
        MAIN.post(() -> {
            posted = false;
            try {
                if (root.isAttachedToWindow()) scan(root);
            } catch (Throwable error) { Log.w(TAG, "square comment scan", error); }
        });
    }

    private static void scan(View root) {
        ROOTS.put(root, Boolean.TRUE);
        SharedPreferences prefs = PluginPreferences.get(root.getContext());
        boolean enabled = prefs.getBoolean(ENABLED, false);
        if (!enabled) {
            for (View button : new ArrayList<>(INJECTED.keySet())) {
                if (button != null) removeButton(button);
            }
            INJECTED.clear();
            return;
        }
        List<View> anchors = new ArrayList<>();
        collect(root, anchors);
        for (View anchor : anchors) {
            try { inject(anchor); } catch (Throwable error) { Log.w(TAG, "square comment inject", error); }
        }
    }

    private static void collect(View view, List<View> anchors) {
        if (view == null) return;
        if (BUTTON_TAG.equals(view.getTag())) return;
        if (isCommentEntry(view)) anchors.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), anchors);
        }
    }

    private static boolean isCommentEntry(View view) {
        try {
            int id = view.getId();
            if (id != -1) {
                String name = view.getResources().getResourceEntryName(id);
                if ("message_button".equals(name)) return true;
            }
        } catch (Throwable ignored) {}
        CharSequence desc = view.getContentDescription();
        return desc != null && "小信封".contentEquals(desc);
    }

    private static void inject(final View anchor) {
        ViewParent parent = anchor.getParent();
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) parent;
        if (group.findViewWithTag(BUTTON_TAG) != null) return;
        Context context = group.getContext();
        int size = anchor.getWidth() > 0 ? anchor.getWidth() : dp(context, 50);
        final TextView button = new TextView(context);
        button.setTag(BUTTON_TAG);
        button.setText("评");
        button.setTextSize(14f);
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setContentDescription("评论");
        GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xff25a78b);
        button.setBackground(bg);
        button.setOnClickListener(v -> {
            View target = anchor;
            for (int i = 0; i < 4 && target != null && !target.isClickable(); i++) {
                ViewParent next = target.getParent();
                target = next instanceof View ? (View) next : null;
            }
            if (target != null) target.performClick();
        });
        ViewGroup.LayoutParams params;
        if (group instanceof LinearLayout) {
            params = new LinearLayout.LayoutParams(size, size);
        } else if (group instanceof FrameLayout) {
            FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(size, size);
            fl.gravity = Gravity.CENTER;
            params = fl;
        } else if (group instanceof RelativeLayout) {
            params = new RelativeLayout.LayoutParams(size, size);
        } else {
            params = new ViewGroup.LayoutParams(size, size);
        }
        int index = group.indexOfChild(anchor);
        group.addView(button, index, params);
        INJECTED.put(button, Boolean.TRUE);
    }

    private static void removeButton(View button) {
        try {
            ViewParent parent = button.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(button);
        } catch (Throwable ignored) {}
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
