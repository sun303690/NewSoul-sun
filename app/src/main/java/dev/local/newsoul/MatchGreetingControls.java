package dev.local.newsoul;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.WeakHashMap;
import org.json.JSONArray;
import org.json.JSONObject;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** 灵魂匹配开场白（AI 候选/自动发送）、自定义打招呼、猜拳自定义问题。
 *  行为参考 VSoul 0.5.32，按新模块的偏好与发送通道重写。 */
final class MatchGreetingControls {
    private static final String TAG = "SoulHook102";
    static final String GREETING_ENABLED = "match_greeting_enabled";
    static final String GREETING_MODE = "match_greeting_mode";
    static final String CUSTOM_ENABLED = "match_custom_greeting";
    static final String CUSTOM_MODE = "match_custom_greeting_mode";
    static final String CUSTOM_ITEMS = "match_custom_greeting_items";
    static final String CUSTOM_INDEX = "match_custom_greeting_index";
    static final String CUSTOM_QUESTION = "match_custom_question";
    static boolean greetingReady, customReady, questionReady;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedHashSet<String> HANDLED = new LinkedHashSet<>();
    private static final WeakHashMap<View, View> FOOTERS = new WeakHashMap<>();

    private MatchGreetingControls() {}

    static void install(XposedModule module, ClassLoader loader) {
        try {
            Class<?> activity = loader.loadClass("cn.soulapp.android.component.chat.ConversationActivity");
            Method resume = activity.getDeclaredMethod("onResume");
            module.hook(resume).setId("new-soul/match-greeting-chat-resume")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Activity) onChatResumed((Activity) self);
                        } catch (Throwable error) { Log.w(TAG, "match greeting resume", error); }
                        return result;
                    });
            greetingReady = true;
            customReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "match greeting resume unavailable", error); }
        installCustomQuestion(module, loader);
    }

    // -------------------------------------------------------- 开场白 / 自定义打招呼

    private static void onChatResumed(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = PluginPreferences.get(activity);
        List<String> items = items(prefs);
        boolean custom = prefs.getBoolean(CUSTOM_ENABLED, false) && !items.isEmpty();
        boolean greeting = prefs.getBoolean(GREETING_ENABLED, false);
        if (!custom && !greeting) return;
        try {
            ClassLoader loader = activity.getClassLoader();
            HostBindings.Chat chat = new HostBindings.Chat(loader);
            Object fragment = HostBindings.currentFragment(loader).invoke(activity);
            if (fragment == null || !chat.fragmentType.isInstance(fragment)) return;
            Object conversation = chat.current(fragment);
            Object cached = conversation.getClass().getMethod("getCacheMsgs").invoke(conversation);
            if (!(cached instanceof List) || !((List<?>) cached).isEmpty()) return;
            String peer = String.valueOf(chat.peer.get(fragment));
            String session;
            try { session = String.valueOf(conversation.getClass().getMethod("getSessionId").invoke(conversation)); }
            catch (Throwable missing) { session = String.valueOf(System.identityHashCode(conversation)); }
            String key = peer + "|" + session;
            synchronized (HANDLED) {
                if (HANDLED.contains(key)) return;
                HANDLED.add(key);
                if (HANDLED.size() > 200) {
                    java.util.Iterator<String> it = HANDLED.iterator();
                    if (it.hasNext()) { it.next(); it.remove(); }
                }
            }
            if (custom) {
                String text;
                String mode = prefs.getString(CUSTOM_MODE, "random");
                if ("ordered".equals(mode)) {
                    int index = prefs.getInt(CUSTOM_INDEX, 0);
                    text = items.get(Math.floorMod(index, items.size()));
                    prefs.edit().putInt(CUSTOM_INDEX, (index + 1) % items.size()).apply();
                } else {
                    text = items.get(new Random().nextInt(items.size()));
                }
                boolean ok = MatchControls.sendText(activity, text);
                Toast.makeText(activity, ok ? "已发送自定义打招呼" : "打招呼发送失败", Toast.LENGTH_SHORT).show();
                return;
            }
            boolean auto = "auto_send".equals(prefs.getString(GREETING_MODE, "candidates"));
            generateCandidates(activity, auto);
        } catch (Throwable error) { Log.w(TAG, "match greeting trigger", error); }
    }

    static List<String> items(SharedPreferences prefs) {
        List<String> list = new ArrayList<>();
        String raw = prefs.getString(CUSTOM_ITEMS, "");
        if (raw == null) return list;
        for (String line : raw.split("\\r?\\n")) {
            String value = line.trim();
            if (!value.isEmpty() && value.length() <= 120 && list.size() < 20) list.add(value);
        }
        return list;
    }

    private static void generateCandidates(Activity activity, boolean auto) {
        final Context app = activity.getApplicationContext();
        Thread worker = new Thread(() -> {
            List<String> lines = null;
            try {
                AiModelConfig model = AiReplyConfig.selectedModel(app);
                if (AiReplyConfig.ready(app, model)) {
                    String apiKey = AiReplyConfig.readKey(app, model);
                    String system = "你是Soul聊天开场白助手。刚刚在灵魂匹配中匹配到对方，请生成两条自然、简短、"
                            + "不油腻的中文开场白，每条不超过 30 字。只输出 JSON 对象：{\"lines\":[\"开场白1\",\"开场白2\"]}";
                    JSONObject context = new JSONObject().put("scene", "soul_match");
                    JSONObject payload = AiReplyClient.createRequest(model, system, context.toString(), null);
                    AiReplyClient.ParsedResponse response =
                            AiReplyClient.executeDetailed(model, apiKey, payload, null);
                    JSONArray array = response.value.optJSONArray("lines");
                    if (array != null) {
                        lines = new ArrayList<>();
                        for (int i = 0; i < array.length() && lines.size() < 2; i++) {
                            String value = array.optString(i, "").trim();
                            if (!value.isEmpty() && value.length() <= 120) lines.add(value);
                        }
                    }
                }
            } catch (Throwable error) { Log.w(TAG, "match greeting generate", error); }
            final List<String> result = lines == null || lines.isEmpty() ? fallback() : lines;
            MAIN.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (!PluginPreferences.get(activity).getBoolean(GREETING_ENABLED, false)) return;
                if (auto) {
                    boolean ok = MatchControls.sendText(activity, result.get(0));
                    Toast.makeText(activity, ok ? "已自动发送开场白" : "开场白发送失败", Toast.LENGTH_SHORT).show();
                } else {
                    showCandidates(activity, result);
                }
            });
        }, "newsoul-match-greeting");
        worker.setDaemon(true);
        worker.start();
    }

    private static List<String> fallback() {
        List<String> list = new ArrayList<>();
        list.add("嗨～匹配到你了，感觉挺有缘的 ✨");
        list.add("你好呀，刷到你的瞬间就想打个招呼 👋");
        return list;
    }

    private static void showCandidates(final Activity activity, final List<String> lines) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 8));
        for (final String line : lines) {
            TextView row = new TextView(activity);
            row.setText(line);
            row.setTextSize(15f);
            row.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setClickable(true);
            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                boolean ok = MatchControls.sendText(activity, line);
                Toast.makeText(activity, ok ? "开场白已发送" : "开场白发送失败", Toast.LENGTH_SHORT).show();
            });
            body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        holder[0] = new AlertDialog.Builder(activity)
                .setTitle("灵魂匹配开场白")
                .setView(body)
                .setPositiveButton("换一批", (d, w) -> generateCandidates(activity, false))
                .setNegativeButton("取消", (d, w) -> { })
                .create();
        holder[0].show();
    }

    // -------------------------------------------------------- 猜拳自定义问题

    private static void installCustomQuestion(XposedModule module, ClassLoader loader) {
        try {
            Class<?> row = loader.loadClass(
                    "cn.soulapp.android.component.chat.widget.RowMaskQuestionSelectItem");
            Class<?> holderType = loader.loadClass(
                    "cn.soulapp.android.component.chat.widget.RowMaskQuestionSelectItem$ViewHolder");
            Class<?> message = loader.loadClass("cn.soulapp.imlib.msg.ImMessage");
            Method bind = row.getDeclaredMethod("l", holderType, message, int.class, List.class);
            final Field recyclerField = holderType.getDeclaredField("a");
            recyclerField.setAccessible(true);
            module.hook(bind).setId("new-soul/custom-question-row")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try { attachQuestionFooter(chain.getArg(0), recyclerField); }
                        catch (Throwable error) { Log.w(TAG, "custom question footer", error); }
                        return result;
                    });
            module.deoptimize(bind);
            questionReady = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "custom question unavailable", error); }
    }

    private static void attachQuestionFooter(Object holder, Field recyclerField) {
        try {
            if (holder == null) return;
            Object recycler = recyclerField.get(holder);
            if (!(recycler instanceof View) || !(recycler instanceof ViewGroup)) return;
            ViewGroup container = (ViewGroup) recycler;
            Object adapter = recycler.getClass().getMethod("getAdapter").invoke(recycler);
            if (adapter == null) return;
            if (!adapter.getClass().getName().contains("MaskQuestion")) return;
            if (container.findViewWithTag("new-soul-question-footer") != null) return;
            View footer = buildQuestionFooter(container.getContext(), adapter);
            adapter.getClass().getMethod("addFooterView", View.class, int.class, int.class)
                    .invoke(adapter, footer, -1, 0);
            FOOTERS.put(footer, container);
        } catch (Throwable error) { Log.w(TAG, "custom question footer add", error); }
    }

    private static View buildQuestionFooter(final Context context, final Object adapter) {
        final Activity activity = findActivity(context);
        LinearLayout row = new LinearLayout(context);
        row.setTag("new-soul-question-footer");
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(context, 8);
        row.setPadding(pad, pad, pad, pad);
        final EditText input = new EditText(context);
        input.setHint("自定义要问Ta的问题");
        input.setTextSize(14f);
        input.setSingleLine(false);
        input.setMinLines(1);
        input.setMaxLines(3);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setPadding(pad, pad, pad, pad);
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView send = new TextView(context);
        send.setText("发送");
        send.setTextSize(14f);
        send.setTextColor(Color.WHITE);
        send.setGravity(Gravity.CENTER);
        send.setPadding(pad * 2, pad, pad * 2, pad);
        GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(context, 10));
        bg.setColor(0xff25a78b);
        send.setBackground(bg);
        send.setOnClickListener(v -> {
            Activity owner = activity != null ? activity : findActivity(context);
            if (owner == null) return;
            SharedPreferences prefs = PluginPreferences.get(owner);
            if (!prefs.getBoolean(CUSTOM_QUESTION, false)) {
                Toast.makeText(owner, "请先在匹配设置开启「猜拳自定义问题」", Toast.LENGTH_SHORT).show();
                return;
            }
            String text = input.getText().toString().trim();
            if (text.isEmpty()) { input.setError("请输入问题"); return; }
            boolean ok = MatchControls.sendText(owner, text);
            Toast.makeText(owner, ok ? "已发送自定义问题" : "发送失败", Toast.LENGTH_SHORT).show();
            if (ok) input.setText("");
        });
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendParams.leftMargin = pad;
        row.addView(send, sendParams);
        return row;
    }

    private static Activity findActivity(Context context) {
        int guard = 0;
        while (context != null && guard++ < 12) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof android.content.ContextWrapper)) return null;
            Context base = ((android.content.ContextWrapper) context).getBaseContext();
            if (base == context) return null;
            context = base;
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
