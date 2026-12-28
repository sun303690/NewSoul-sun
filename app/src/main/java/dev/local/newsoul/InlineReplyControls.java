package dev.local.newsoul;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 「帮我回复」卡片：挂在当前会话最后一条对方文字消息的气泡下方。
 * 点击生成（不自动请求），候选点选只填入输入框，不发送。
 */
final class InlineReplyControls {
    static final String ENABLED = "inline_reply_enabled";
    private static final String TAG = "SoulHook102";
    private static final String SOUL = "cn.soulapp.android";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newFixedThreadPool(1);
    private static final WeakHashMap<View, RowState> STATES = new WeakHashMap<>();
    static boolean ready;

    private InlineReplyControls() {}

    static void install(XposedModule module, ClassLoader loader) {
        try {
            Class<?> im = loader.loadClass("cn.soulapp.imlib.msg.ImMessage");
            Class<?> dual = loader.loadClass("cn.soulapp.android.component.chat.widget.AbsChatDualItem");
            boolean legacy = HostBindings.legacyChat(loader);
            Class<?> holder = loader.loadClass(dual.getName() + (legacy ? "$e" : "$ViewHolder"));
            final Field itemView = holder.getField("itemView");
            final Field timeField = holder.getDeclaredField("a");
            timeField.setAccessible(true);
            Class<?> sendHolder = loader.loadClass(dual.getName() + (legacy ? "$d" : "$SendViewHolder"));
            Method bind = unique(dual, holder, im, int.class, List.class);
            module.hook(bind).setId("new-soul/inline-reply-row")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object holderObject = chain.getArg(0);
                            View row = (View) itemView.get(holderObject);
                            Object timeObject = timeField.get(holderObject);
                            if (row != null) afterBind(row, chain.getArg(1),
                                    sendHolder.isInstance(holderObject),
                                    timeObject instanceof View ? (View) timeObject : null);
                        } catch (Throwable error) { Log.w(TAG, "inline reply row", error); }
                        return result;
                    });
            module.deoptimize(bind);
            ready = true;
        } catch (Throwable error) { module.log(Log.ERROR, TAG, "inline reply unavailable", error); }
    }

    private static Method unique(Class<?> type, Class<?>... parameters) throws Exception {
        Method found = null;
        for (Method method : type.getDeclaredMethods()) {
            if (method.getReturnType() == void.class && !method.isBridge()
                    && java.util.Arrays.equals(method.getParameterTypes(), parameters)) {
                if (found != null) throw new IllegalStateException("Ambiguous inline reply binder");
                found = method;
            }
        }
        if (found == null) throw new NoSuchMethodException(type.getName());
        found.setAccessible(true);
        return found;
    }

    private static void afterBind(View row, Object message, boolean outgoing, View timeView) {
        try {
            SharedPreferences prefs = PluginPreferences.get(row.getContext());
            String id = msgId(message);
            boolean show = prefs.getBoolean(ENABLED, false) && !outgoing && id != null
                    && isText(message) && isLastIncoming(row, id);
            RowState state = STATES.get(row);
            if (!show) {
                if (state != null) detach(row, state, false);
                return;
            }
            if (state != null && id.equals(state.msgId) && state.dismissed) return;
            if (state == null || !id.equals(state.msgId)) {
                if (state != null) detach(row, state, false);
                state = new RowState(id);
                STATES.put(row, state);
            }
            state.row = new WeakReference<>(row);
            if (state.card == null || state.card.getParent() == null) attachCard(row, state);
            for (java.util.Map.Entry<View, RowState> entry : new ArrayList<>(STATES.entrySet())) {
                if (entry.getKey() != row && entry.getValue().card != null)
                    detach(entry.getKey(), entry.getValue(), false);
            }
            if (state.card != null && !state.autoStarted) {
                state.autoStarted = true;
                startGenerate(row.getContext(), state);
            }
        } catch (Throwable error) { Log.w(TAG, "inline reply bind", error); }
    }

    private static String msgId(Object message) {
        try {
            Object id = message.getClass().getMethod("getMsgId").invoke(message);
            return id instanceof String && !((String) id).isEmpty() && !"null".equals(id) ? (String) id : null;
        } catch (Throwable error) { return null; }
    }

    private static boolean isText(Object message) {
        try {
            Object chat = message.getClass().getMethod("getChatMessage").invoke(message);
            if (chat == null) return false;
            return ((Number) chat.getClass().getMethod("getMsgType").invoke(chat)).intValue() == 1;
        } catch (Throwable error) { return false; }
    }

    private static boolean isLastIncoming(View row, String id) throws Exception {
        Activity activity = findActivity(row.getContext());
        if (activity == null) return false;
        ClassLoader loader = activity.getClassLoader();
        HostBindings.Chat chat = new HostBindings.Chat(loader);
        Object fragment = HostBindings.currentFragment(loader).invoke(activity);
        if (fragment == null || !chat.fragmentType.isInstance(fragment)) return false;
        Object conversation = chat.current(fragment);
        Object cache = conversation.getClass().getMethod("getCacheMsgs").invoke(conversation);
        if (!(cache instanceof List)) return false;
        String account = String.valueOf(HostBindings.account(loader).invoke(null));
        List<?> messages = (List<?>) cache;
        for (int i = messages.size() - 1; i >= 0; i--) {
            Object item = messages.get(i);
            if (item == null) continue;
            String from = String.valueOf(item.getClass().getMethod("getFrom").invoke(item));
            if (!account.equals(from)) {
                Object value = item.getClass().getMethod("getMsgId").invoke(item);
                return id.equals(value);
            }
        }
        return false;
    }

    private static View byId(View root, String name) {
        int id = root.getResources().getIdentifier(name, "id", SOUL);
        return id == 0 ? null : root.findViewById(id);
    }

    private static void attachCard(View row, RowState state) {
        Context context = row.getContext();
        if (!(row instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) row;
        View timestamp = byId(row, "timestamp");
        View content = byId(row, "layout_content");
        View anchor = null;
        // 行根布局 ConstraintLayout(item_root) 里：timestamp 在气泡下方，
        // 因此把卡片放在行根布局、锚在 timestamp 下面；时间隐藏时锚在 layout_content 下面。
        if (timestamp != null && timestamp.getVisibility() == View.VISIBLE
                && timestamp.getParent() == root) {
            anchor = timestamp;
        } else if (content != null && content.getParent() == root) {
            anchor = content;
        }
        if (anchor == null) {
            View bubble = byId(row, "container");
            if (bubble == null || !(bubble.getParent() instanceof ViewGroup)) return;
            root = (ViewGroup) bubble.getParent();
            anchor = bubble;
        }
        if (anchor.getId() == View.NO_ID) anchor.setId(View.generateViewId());
        ViewGroup.LayoutParams anchorParams = anchor.getLayoutParams();
        Class<?> paramType = anchorParams.getClass();
        LinearLayout card = buildCard(context, state, row);
        try {
            ViewGroup.LayoutParams params = (ViewGroup.LayoutParams) paramType
                    .getConstructor(int.class, int.class).newInstance(0, -2);
            paramType.getField("topToBottom").setInt(params, anchor.getId());
            paramType.getField("bottomToBottom").setInt(params, 0);
            paramType.getField("startToStart").setInt(params, anchor.getId());
            paramType.getField("endToEnd").setInt(params, 0);
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                margins.topMargin = dp(context, 6);
                margins.bottomMargin = dp(context, 6);
            }
            root.addView(card, params);
            state.card = card;
        } catch (Throwable error) {
            Log.w(TAG, "inline reply attach failed", error);
            state.card = null;
        }
    }

    private static LinearLayout buildCard(Context context, RowState state, View row) {
        final int accent = 0xff7a5af8;
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        android.graphics.drawable.GradientDrawable background =
                new android.graphics.drawable.GradientDrawable();
        background.setCornerRadius(dp(context, 12));
        background.setColor(0xfff4f2ff);
        card.setBackground(background);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("帮我回复");
        title.setTextSize(13f);
        title.setTextColor(accent);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(context);
        close.setText("×");
        close.setTextSize(16f);
        close.setTextColor(0xff9a9aa5);
        close.setPadding(dp(context, 10), 0, 0, dp(context, 4));
        close.setOnClickListener(v -> dismiss(row, state));
        header.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView status = new TextView(context);
        status.setTextSize(13f);
        status.setTextColor(0xff444455);
        status.setPadding(0, dp(context, 6), 0, 0);
        status.setText("点一下生成帮我回复");
        status.setClickable(true);
        status.setOnClickListener(v -> startGenerate(v.getContext(), state));
        card.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        state.status = status;

        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        card.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        state.list = list;

        TextView again = new TextView(context);
        again.setTextSize(12f);
        again.setTextColor(accent);
        again.setPadding(0, dp(context, 6), 0, 0);
        again.setText("换一组");
        again.setVisibility(View.GONE);
        again.setOnClickListener(v -> startGenerate(v.getContext(), state));
        card.addView(again, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        state.again = again;
        return card;
    }

    private static void dismiss(View row, RowState state) {
        state.dismissed = true;
        state.token++;
        if (state.cancel != null) state.cancel.cancel();
        detach(row, state, false);
    }

    private static void detach(View row, RowState state, boolean drop) {
        if (state.cancel != null) state.cancel.cancel();
        state.token++;
        state.generating = false;
        View card = state.card;
        state.card = null;
        if (card != null && card.getParent() instanceof ViewGroup)
            ((ViewGroup) card.getParent()).removeView(card);
        if (drop) STATES.remove(row);
    }

    private static void startGenerate(Context context, RowState state) {
        final Activity activity = findActivity(context);
        if (activity == null || state.generating) return;
        state.generating = true;
        state.dismissed = false;
        final int token = ++state.token;
        final AiReplyClient.Cancellation cancel = new AiReplyClient.Cancellation();
        state.cancel = cancel;
        state.list.removeAllViews();
        state.again.setVisibility(View.GONE);
        state.status.setVisibility(View.VISIBLE);
        state.status.setClickable(false);
        state.status.setText("正在读取聊天…");
        AiChatContext.collect(activity, new AiChatContext.Callback() {
            @Override public void onReady(AiChatContext.Snapshot snapshot) {
                if (token != state.token || state.dismissed) { state.generating = false; return; }
                state.snapshot = snapshot;
                state.status.setText("正在想回复…");
                WORK.execute(() -> {
                    try {
                        AiModelConfig model = AiReplyConfig.selectedModel(activity);
                        String apiKey = AiReplyConfig.readKey(activity, model);
                        String profile = PluginPreferences.get(activity).getString(AiReplyConfig.PROFILE, "");
                        AiReplyRequest.Output output = AiReplyRequest.run(snapshot, profile, "", "",
                                AiWritingRules.Mode.REPLY, AiWritingRules.Style.DEFAULT,
                                Collections.emptyList(), model, apiKey, cancel);
                        MAIN.post(() -> {
                            if (token == state.token) showCandidates(activity, state, output.result.candidates);
                        });
                    } catch (Throwable error) {
                        final String message = error instanceof AiReplyClient.ClientException
                                ? error.getMessage() : "生成失败，请重试";
                        MAIN.post(() -> { if (token == state.token) fail(state, message); });
                    }
                });
            }
            @Override public void onError(String message) {
                if (token == state.token) fail(state, "读取失败：" + message);
            }
        });
    }

    private static void showCandidates(final Activity activity, final RowState state,
            List<AiReplyRules.Candidate> candidates) {
        state.generating = false;
        state.list.removeAllViews();
        if (candidates == null || candidates.isEmpty()) {
            fail(state, "这一轮没有可用的回复");
            return;
        }
        state.status.setVisibility(View.GONE);
        int shown = 0;
        for (final AiReplyRules.Candidate candidate : candidates) {
            if (shown++ >= 3) break;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 6), dp(activity, 6));
            android.graphics.drawable.GradientDrawable background =
                    new android.graphics.drawable.GradientDrawable();
            background.setCornerRadius(dp(activity, 10));
            background.setColor(Color.WHITE);
            row.setBackground(background);

            TextView view = new TextView(activity);
            view.setText(candidate.text);
            view.setTextSize(14f);
            view.setTextColor(0xff222233);
            view.setClickable(true);
            view.setOnClickListener(v -> fillComposer(activity, candidate.text));
            row.addView(view, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView send = new TextView(activity);
            send.setText("发送");
            send.setTextSize(13f);
            send.setTextColor(Color.WHITE);
            send.setGravity(Gravity.CENTER);
            send.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
            android.graphics.drawable.GradientDrawable sendBackground =
                    new android.graphics.drawable.GradientDrawable();
            sendBackground.setCornerRadius(dp(activity, 14));
            sendBackground.setColor(0xff7a5af8);
            send.setBackground(sendBackground);
            send.setClickable(true);
            send.setOnClickListener(v -> sendCandidate(activity, state, candidate.text));
            LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sendParams.leftMargin = dp(activity, 8);
            row.addView(send, sendParams);

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(activity, 6);
            state.list.addView(row, params);
        }
        state.again.setVisibility(View.VISIBLE);
    }

    private static void sendCandidate(final Activity activity, final RowState state, final String text) {
        if (state.sending) {
            Toast.makeText(activity, "正在发送，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final AiChatContext.Snapshot snapshot = state.snapshot;
        final List<String> parts;
        final AiReplySender sender;
        try {
            if (snapshot == null) throw new IllegalStateException("no_snapshot");
            if (!AiChatContext.sameVisibleConversation(activity, snapshot))
                throw new IllegalStateException("conversation_changed");
            parts = AiSendRules.parts(text);
            sender = new AiReplySender(activity, snapshot);
        } catch (Exception error) {
            Log.w(TAG, "inline reply send prepare failed: " + AiReplySender.failureCode(error));
            Toast.makeText(activity, "发送准备失败，请重新生成后再发", Toast.LENGTH_SHORT).show();
            return;
        }
        state.sending = true;
        if (state.status != null) {
            state.status.setVisibility(View.VISIBLE);
            state.status.setText("正在发送…");
        }
        new AiSendSequence(sender, new AiSendSequence.Clock() {
            @Override public long now() { return SystemClock.uptimeMillis(); }
            @Override public void later(Runnable action, long delay) { MAIN.postDelayed(action, delay); }
        }, () -> !state.dismissed && state.card != null, new AiSendSequence.Listener() {
            @Override public void progress(int index, int total) {
                if (state.status != null) state.status.setText("正在发送 " + (index + 1) + " / " + total + "…");
            }
            @Override public void completed(int total) {
                state.sending = false;
                state.list.removeAllViews();
                if (state.status != null) {
                    state.status.setVisibility(View.VISIBLE);
                    state.status.setText("已发送 " + total + " 条");
                }
                if (state.again != null) state.again.setVisibility(View.GONE);
            }
            @Override public void stopped(int confirmed, int total, String reason) {
                state.sending = false;
                Log.w(TAG, "inline reply send stopped: " + reason + "; confirmed=" + confirmed + "; total=" + total);
                if (state.status != null) {
                    state.status.setVisibility(View.VISIBLE);
                    state.status.setText("发送未确认（已确认 " + confirmed + " / " + total + "），请核对聊天记录");
                }
            }
        }, parts).start();
    }

    private static void fail(RowState state, String message) {
        state.generating = false;
        state.list.removeAllViews();
        state.status.setVisibility(View.VISIBLE);
        state.status.setText(message + "（点此重试）");
        state.status.setClickable(true);
        state.status.setOnClickListener(v -> startGenerate(v.getContext(), state));
        state.again.setVisibility(View.GONE);
    }

    private static void fillComposer(Activity activity, String text) {
        try {
            ClassLoader loader = activity.getClassLoader();
            Object fragment = HostBindings.currentFragment(loader).invoke(activity);
            if (fragment == null) throw new IllegalStateException("no fragment");
            Field keyboardField = HostBindings.keyboard(loader);
            Object menu = keyboardField.get(fragment);
            if (menu == null) throw new IllegalStateException("no input menu");
            Method setText = menu.getClass().getMethod("setText", String.class, java.util.Map.class);
            setText.invoke(menu, text, null);
            Toast.makeText(activity, "已填入输入框，可编辑后发送", Toast.LENGTH_SHORT).show();
        } catch (Throwable error) {
            Log.w(TAG, "inline reply fill", error);
            Toast.makeText(activity, "填入输入框失败", Toast.LENGTH_SHORT).show();
        }
    }

    static void refresh() {
        MAIN.post(() -> {
            for (java.util.Map.Entry<View, RowState> entry : new ArrayList<>(STATES.entrySet())) {
                View row = entry.getKey();
                RowState state = entry.getValue();
                if (row == null) continue;
                if (!PluginPreferences.get(row.getContext()).getBoolean(ENABLED, false))
                    detach(row, state, false);
            }
        });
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

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class RowState {
        final String msgId;
        WeakReference<View> row;
        LinearLayout card;
        LinearLayout list;
        TextView status, again;
        boolean dismissed, generating, autoStarted, sending;
        AiChatContext.Snapshot snapshot;
        int token;
        AiReplyClient.Cancellation cancel;

        RowState(String msgId) { this.msgId = msgId; }
    }
}
