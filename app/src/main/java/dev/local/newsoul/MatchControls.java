package dev.local.newsoul;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Match/automation helpers ported from VSoul 0.5.32 (voice match home button, recent match
 *  records, voice-match timeout auto retry and masked chat home button). */
final class MatchControls {
    private static final String TAG = "SoulHook102";
    static final String VOICE_RETRY = "voice_match_auto_retry";
    static final String VOICE_HOME = "voice_match_home_button";
    static final String MASK_HOME = "mask_home_button";
    static final String RECORDS = "new_soul_match_records_v1";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern VOICE_LEFT = Pattern.compile("今日剩余\\s*[1-9][0-9]*\\s*次");
    private static ClassLoader hostLoader;
    static boolean voiceRetryReady, voiceHomeReady, maskHomeReady;

    private static volatile VoiceRetry voiceRetry;
    private static volatile TextView videoButton;
    private static volatile Activity videoActivity;
    private static volatile TextView maskButton;
    private static volatile Activity maskActivity;
    private static volatile String maskEcpt;
    private static volatile String phoneEcpt, phonePlain, phoneNick, phoneChannel;
    private static volatile long phoneTime;
    private static volatile boolean phonePending;

    private MatchControls() {}

    static void install(XposedModule module, ClassLoader loader) {
        hostLoader = loader;
        installVoiceRetry(module);
        installVideoMatchResult(module, loader);
        installVideoMatchPage(module, loader);
        installMaskHome(module, loader);
    }

    static void refresh() {
        MAIN.post(() -> {
            Activity video = videoActivity;
            if (video != null) showVideoHomeButton(video);
            else removeVideoButton();
            Activity mask = maskActivity;
            if (mask != null) updateMaskHome(mask);
            else removeMaskButton();
        });
    }

    static void openRecord(Activity activity, String ecpt) {
        openHome(activity, ecpt);
    }

    // ------------------------------------------------------ voice retry (m60)

    private static void installVoiceRetry(XposedModule module) {
        try {
            Method resume = Activity.class.getDeclaredMethod("onResume");
            module.hook(resume).setId("new-soul/voice-match-retry-resume")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Activity) {
                                Activity activity = (Activity) self;
                                if (isVoiceMatchPage(activity)) {
                                    VoiceRetry current = voiceRetry;
                                    if (current == null || current.activity.get() != activity) {
                                        if (current != null) current.stop();
                                        current = new VoiceRetry(activity);
                                        voiceRetry = current;
                                    }
                                    current.start();
                                }
                            }
                        } catch (Throwable error) { Log.w(TAG, "voice retry resume", error); }
                        return result;
                    });
            Method pause = Activity.class.getDeclaredMethod("onPause");
            module.hook(pause).setId("new-soul/voice-match-retry-pause")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        try {
                            VoiceRetry current = voiceRetry;
                            if (current != null && current.activity.get() == chain.getThisObject()) current.stop();
                        } catch (Throwable ignored) {}
                        return chain.proceed();
                    });
            voiceRetryReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "voice match retry unavailable", error); }
    }

    private static boolean isVoiceMatchPage(Activity activity) {
        return "cn.soul.android.soul_rn_sdk.multiengine.presentation.ui.SingleTopRnContainerActivity"
                .equals(activity.getClass().getName())
                && activity.getIntent() != null
                && "soul_rn_voice_match".equals(activity.getIntent().getStringExtra("pageId"));
    }

    private static final class VoiceRetry implements Runnable {
        final WeakReference<Activity> activity;
        volatile boolean running;
        private boolean cooling;
        private long coolStart;
        private int hits;

        VoiceRetry(Activity activity) { this.activity = new WeakReference<>(activity); }

        void start() {
            running = true;
            MAIN.removeCallbacks(this);
            MAIN.postDelayed(this, 500L);
        }

        void stop() {
            running = false;
            MAIN.removeCallbacks(this);
            coolStart = 0L;
            hits = 0;
        }

        @Override public void run() {
            Activity owner = activity.get();
            if (!running || owner == null || owner.isFinishing() || owner.isDestroyed()) return;
            try { check(owner); }
            catch (RuntimeException error) { Log.w(TAG, "voice retry poll", error); }
            if (running) MAIN.postDelayed(this, 500L);
        }

        private void check(Activity owner) {
            if (!isVoiceMatchPage(owner) || !owner.hasWindowFocus()) { hits = 0; coolStart = 0L; return; }
            View decor = owner.getWindow().peekDecorView();
            if (decor == null || !decor.isAttachedToWindow()) return;
            Scan scan = new Scan();
            scan.visit(decor, new Rect());
            long now = SystemClock.uptimeMillis();
            if (cooling) {
                if (scan.timeout || scan.normal) { coolStart = 0L; return; }
                if (coolStart == 0L) { coolStart = now; return; }
                if (now - coolStart >= 2000L) { cooling = false; coolStart = 0L; }
                return;
            }
            if (!scan.timeout || scan.buttons != 1) { hits = 0; return; }
            if (++hits < 2) return;
            hits = 0;
            Context context = owner;
            if (!PluginPreferences.get(context).getBoolean(VOICE_RETRY, false)) return;
            Rect rect = new Rect();
            View button = scan.button;
            if (button == null || !button.getLocalVisibleRect(rect)) return;
            int[] location = new int[2];
            button.getLocationInWindow(location);
            cooling = true;
            tap(owner, location[0] + rect.exactCenterX(), location[1] + rect.exactCenterY());
        }
    }

    private static void tap(Activity activity, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, x, y, 0);
        try {
            activity.dispatchTouchEvent(down);
            activity.dispatchTouchEvent(up);
        } finally { down.recycle(); up.recycle(); }
    }

    private static final class Scan {
        boolean timeout, normal;
        View button;
        int buttons;

        void visit(View view, Rect rect) {
            if (!(view.isShown() && view.getAlpha() > 0f && view.getLocalVisibleRect(rect))) return;
            if (view instanceof TextView) {
                String text = text(((TextView) view).getText());
                if ("当前人数过多，魂淡君忙不过来了呢".equals(text)
                        || "当前匹配超时，为您补偿加速卡折扣".equals(text)) timeout = true;
                if ("普通匹配".equals(text)) normal = true;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                if (view.isClickable() && view.isEnabled() && retryPair(group)) {
                    normal = true;
                    button = view;
                    buttons++;
                }
                for (int i = 0; i < group.getChildCount(); i++) visit(group.getChildAt(i), rect);
            }
        }
    }

    private static boolean retryPair(ViewGroup group) {
        if (group.getChildCount() != 2) return false;
        View first = group.getChildAt(0), second = group.getChildAt(1);
        if (!(first instanceof TextView) || !(second instanceof TextView)) return false;
        Rect rect = new Rect();
        TextView left = (TextView) first, right = (TextView) second;
        return left.isShown() && left.getAlpha() > 0f && left.getLocalVisibleRect(rect)
                && "普通匹配".equals(text(left.getText()))
                && right.isShown() && right.getAlpha() > 0f && right.getLocalVisibleRect(rect)
                && VOICE_LEFT.matcher(text(right.getText())).matches();
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }

    // ------------------------------------------- video match result + records

    private static void installVideoMatchResult(XposedModule module, ClassLoader loader) {
        try {
            Class<?> controller = loader.loadClass(
                    "cn.soulapp.android.component.planet.videomatch.VideoMatchController");
            Class<?> resultType = loader.loadClass(
                    "cn.soulapp.android.component.planet.videomatch.api.bean.VideoMatchResult");
            boolean hooked = false;
            for (Method method : controller.getDeclaredMethods()) {
                if (method.getReturnType() != void.class || Modifier.isStatic(method.getModifiers())) continue;
                if (!Modifier.isPublic(method.getModifiers())) continue;
                if (method.getParameterTypes().length != 1 || method.getParameterTypes()[0] != resultType) continue;
                module.hook(method).setId("new-soul/video-match-result-" + method.getName())
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try { captureResult(chain.getArg(0)); }
                            catch (Throwable error) { Log.w(TAG, "video match capture", error); }
                            return chain.proceed();
                        });
                hooked = true;
            }
            if (hooked) voiceHomeReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "video match result unavailable", error); }
    }

    private static void installVideoMatchPage(XposedModule module, ClassLoader loader) {
        try {
            Class<?> page = loader.loadClass(
                    "cn.soulapp.android.component.planet.videomatch.VideoMatchActivity");
            for (String name : new String[]{"onCreate", "onResume"}) {
                try {
                    Method method = name.equals("onCreate")
                            ? page.getDeclaredMethod(name, android.os.Bundle.class)
                            : page.getDeclaredMethod(name);
                    module.hook(method).setId("new-soul/video-match-home-" + name)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object result = chain.proceed();
                                try {
                                    Object self = chain.getThisObject();
                                    if (self instanceof Activity) showVideoHomeButton((Activity) self);
                                } catch (Throwable error) { Log.w(TAG, "video match button", error); }
                                return result;
                            });
                } catch (Throwable error) { Log.w(TAG, "video match hook " + name, error); }
            }
            for (String name : new String[]{"onDestroy", "onStop"}) {
                try {
                    Method method = page.getDeclaredMethod(name);
                    module.hook(method).setId("new-soul/video-match-home-" + name)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                try {
                                    if (chain.getThisObject() == videoActivity) removeVideoButton();
                                } catch (Throwable ignored) {}
                                return chain.proceed();
                            });
                } catch (Throwable error) { Log.w(TAG, "video match hook " + name, error); }
            }
            voiceHomeReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "video match page unavailable", error); }
    }

    private static void captureResult(Object result) {
        if (result == null) return;
        String plain = stringField(result, "targetUserId");
        String ecpt = stringField(result, "targetUserIdEcpt");
        String channel = stringField(result, "channelId");
        Object info = objectField(result, "targetUserInfo");
        String nick = null;
        if (info != null) {
            if (isEmpty(ecpt)) ecpt = stringField(info, "userIdEcpt");
            nick = stringField(info, "avatarName");
        }
        if (isEmpty(ecpt) && !isEmpty(plain)) ecpt = encryptId(plain);
        if (isEmpty(ecpt)) return;
        phoneEcpt = ecpt;
        phonePlain = plain;
        phoneNick = nick;
        phoneChannel = channel;
        phoneTime = System.currentTimeMillis();
        phonePending = true;
    }

    private static void showVideoHomeButton(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        boolean enabled = PluginPreferences.get(activity).getBoolean(VOICE_HOME, false);
        if (!enabled) { removeVideoButton(); return; }
        if (videoActivity != activity) removeVideoButton();
        videoActivity = activity;
        rememberRecord(activity);
        if (videoButton != null && videoButton.getParent() != null) {
            videoButton.setVisibility(View.VISIBLE);
            return;
        }
        TextView button = new TextView(activity);
        button.setText("看主页");
        button.setTextSize(13f);
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(activity, 14), dp(activity, 9), dp(activity, 14), dp(activity, 9));
        GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(activity, 20));
        bg.setStroke(dp(activity, 1), Color.WHITE);
        bg.setColor(0xff4d6f8f);
        button.setBackground(bg);
        button.setOnClickListener(view -> openHome(activity, phoneEcpt));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                2, 264, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(activity, 12);
        params.y = dp(activity, 100);
        try {
            params.token = activity.getWindow().getDecorView().getWindowToken();
            activity.getWindowManager().addView(button, params);
            videoButton = button;
        } catch (Throwable error) {
            Log.w(TAG, "video match overlay fallback", error);
            addOverlay(activity, button);
            videoButton = button;
        }
    }

    private static void removeVideoButton() {
        TextView button = videoButton;
        Activity activity = videoActivity;
        videoButton = null;
        videoActivity = null;
        removeOverlay(activity, button);
    }

    private static void rememberRecord(Context context) {
        if (!phonePending || isEmpty(phoneEcpt)) return;
        phonePending = false;
        try {
            SharedPreferences prefs = PluginPreferences.get(context.getApplicationContext());
            JSONArray array = new JSONArray(prefs.getString(RECORDS, "[]"));
            JSONArray next = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("ecpt", phoneEcpt);
            entry.put("id", phonePlain == null ? "" : phonePlain);
            entry.put("nick", phoneNick == null ? "" : phoneNick);
            entry.put("channel", phoneChannel == null ? "" : phoneChannel);
            entry.put("time", phoneTime);
            next.put(entry);
            for (int i = 0; i < array.length() && next.length() < 30; i++) {
                JSONObject old = array.optJSONObject(i);
                if (old == null || phoneEcpt.equals(old.optString("ecpt"))) continue;
                next.put(old);
            }
            prefs.edit().putString(RECORDS, next.toString()).apply();
        } catch (Throwable error) { Log.w(TAG, "match record save", error); }
    }

    // ------------------------------------------------------ mask home (vi)

    private static void installMaskHome(XposedModule module, ClassLoader loader) {
        try {
            Class<?> state = loader.loadClass(
                    "cn.soulapp.android.component.chat.base.state.mask.MaskChatViewStateB");
            Class<?> viewState = loader.loadClass(
                    "cn.soulapp.android.component.chat.base.state.IChatViewState");
            final Method fragmentOf = viewState.getDeclaredMethod("b");
            fragmentOf.setAccessible(true);
            final Method getContext = loader.loadClass("androidx.fragment.app.Fragment")
                    .getMethod("getContext");
            boolean any = false;
            for (String name : new String[]{"h", "i"}) {
                try {
                    Method method = state.getDeclaredMethod(name);
                    module.hook(method).setId("new-soul/mask-home-" + name)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object result = chain.proceed();
                                try {
                                    Object fragment = fragmentOf.invoke(chain.getThisObject());
                                    Object context = fragment == null ? null : getContext.invoke(fragment);
                                    final Activity activity = findActivity(
                                            context instanceof Context ? (Context) context : null);
                                    MAIN.post(() -> updateMaskHome(activity));
                                } catch (Throwable error) { Log.w(TAG, "mask home state", error); }
                                return result;
                            });
                    module.deoptimize(method);
                    any = true;
                } catch (Throwable error) { Log.w(TAG, "mask home hook " + name, error); }
            }
            maskHomeReady = any;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "mask home unavailable", error); }
    }

    private static void updateMaskHome(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!PluginPreferences.get(activity).getBoolean(MASK_HOME, false)) { removeMaskButton(); return; }
        String id = maskPeerId(activity);
        String ecpt = isEmpty(id) ? null : encryptId(id);
        if (isEmpty(ecpt)) { removeMaskButton(); return; }
        if (maskActivity != activity) removeMaskButton();
        maskActivity = activity;
        maskEcpt = ecpt;
        if (maskButton != null && maskButton.getParent() != null) {
            maskButton.setVisibility(View.VISIBLE);
            return;
        }
        TextView button = new TextView(activity);
        button.setText("看 Ta 主页");
        button.setTextSize(13f);
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(activity, 14), dp(activity, 9), dp(activity, 14), dp(activity, 9));
        GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(activity, 20));
        bg.setColor(0xff2f5f8a);
        button.setBackground(bg);
        button.setOnClickListener(view -> openHome(activity, maskEcpt));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                1000, 264, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(activity, 12);
        params.y = dp(activity, 100);
        try {
            params.token = activity.getWindow().getDecorView().getWindowToken();
            if (params.token == null) return;
            activity.getWindowManager().addView(button, params);
            maskButton = button;
        } catch (Throwable error) {
            Log.w(TAG, "mask home overlay fallback", error);
            addOverlay(activity, button);
            maskButton = button;
        }
    }

    private static void removeMaskButton() {
        TextView button = maskButton;
        Activity activity = maskActivity;
        maskButton = null;
        maskActivity = null;
        maskEcpt = null;
        removeOverlay(activity, button);
    }

    private static String maskPeerId(Activity activity) {
        if (!"cn.soulapp.android.component.chat.ConversationActivity".equals(activity.getClass().getName()))
            return null;
        for (String name : new String[]{"L", "M"}) {
            try {
                Method method = activity.getClass().getDeclaredMethod(name);
                if (method.getParameterTypes().length != 0 || method.getReturnType() != String.class) continue;
                method.setAccessible(true);
                Object value = method.invoke(activity);
                if (value instanceof String && !((String) value).trim().isEmpty()) return (String) value;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    // -------------------------------------------------------------- helpers

    /** Sends a plain text message through Soul's ordinary send path for the current chat. */
    static boolean sendText(Activity activity, String text) {
        if (activity == null || isEmpty(text)) return false;
        try {
            ClassLoader loader = activity.getClassLoader();
            HostBindings.Chat chat = new HostBindings.Chat(loader);
            Object fragment = HostBindings.currentFragment(loader).invoke(activity);
            if (fragment == null || !chat.fragmentType.isInstance(fragment)) return false;
            Object sender = chat.sender.get(fragment);
            Object keyboard = HostBindings.keyboard(loader).get(fragment);
            Object user = chat.user.get(fragment);
            HostBindings.textSend(loader).invoke(sender, text, keyboard, user);
            return true;
        } catch (Throwable error) { Log.w(TAG, "send text failed", error); return false; }
    }

    private static void openHome(Context context, String ecpt) {
        if (isEmpty(ecpt) || hostLoader == null) return;
        try {
            Class<?> owner = hostLoader.loadClass("cn.soulapp.android.component.home.user.UserHomeActivity");
            owner.getMethod("y", String.class, String.class).invoke(null, ecpt, "PLANET");
        } catch (Throwable error) { Log.w(TAG, "open home failed", error); }
    }

    private static String encryptId(String plain) {
        if (isEmpty(plain) || hostLoader == null) return null;
        try {
            Class<?> owner = hostLoader.loadClass(
                    "cn.soulapp.android.client.component.middle.platform.utils.user.a");
            Object value = owner.getMethod("b", String.class).invoke(null, plain);
            return value instanceof String && !((String) value).isEmpty() ? (String) value : null;
        } catch (Throwable error) { return null; }
    }

    private static Activity findActivity(Context context) {
        int guard = 0;
        while (context != null && guard++ < 12) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) return null;
            context = base;
        }
        return null;
    }

    private static void addOverlay(Activity activity, View view) {
        if (activity == null) return;
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.topMargin = dp(activity, 100);
        params.rightMargin = dp(activity, 12);
        ((ViewGroup) content).addView(view, params);
    }

    private static void removeOverlay(Activity activity, TextView button) {
        if (button == null) return;
        try {
            Object parent = button.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(button);
        } catch (Throwable ignored) {}
        try {
            if (activity != null) activity.getWindowManager().removeViewImmediate(button);
        } catch (Throwable ignored) {}
    }

    private static String stringField(Object target, String name) {
        Object value = objectField(target, name);
        return value instanceof String ? (String) value : value != null ? String.valueOf(value) : null;
    }

    private static Object objectField(Object target, String name) {
        if (target == null) return null;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException missing) { }
            catch (Throwable error) { return null; }
        }
        return null;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
