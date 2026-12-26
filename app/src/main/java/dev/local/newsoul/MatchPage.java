package dev.local.newsoul;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

import static dev.local.newsoul.SettingsUi.*;

/** Match & automation category: port of VSoul 0.5.32 match features plus existing automation. */
final class MatchPage {
    private MatchPage() {}

    static void populate(MenuPanel panel) {
        SharedPreferences prefs = PluginPreferences.get(panel.activity);
        LinearLayout body = section(panel, "匹配");
        MenuSwitch home = addSwitch(body, prefs, MatchControls.VOICE_HOME, "语音匹配查看主页",
                "匹配通话页显示「看主页」浮标，点击打开对方主页",
                panel.foreground, panel.secondary);
        bindAvailability(panel, home, () -> MatchControls.voiceHomeReady);
        MenuSwitch mask = addSwitch(body, prefs, MatchControls.MASK_HOME, "蒙面酒馆查看对方主页",
                "蒙面聊天页显示「看 Ta 主页」浮标，点击打开对方主页",
                panel.foreground, panel.secondary);
        bindAvailability(panel, mask, () -> MatchControls.maskHomeReady);
        MenuSwitch retry = addSwitch(body, prefs, MatchControls.VOICE_RETRY, "语音匹配超时自动重试",
                "识别到超时页面后自动点击免费「普通匹配」",
                panel.foreground, panel.secondary);
        bindAvailability(panel, retry, () -> MatchControls.voiceRetryReady);
        MenuSwitch bgm = addSwitch(body, prefs, ChatExperienceControls.MUSIC, "关闭匹配背景音乐",
                "", panel.foreground, panel.secondary);
        bindAvailability(panel, bgm, () -> ChatExperienceControls.musicReady);
        action(panel, body, "最近匹配记录", () -> showRecords(panel));

        body = section(panel, "灵魂匹配开场白");
        MenuSwitch greeting = addSwitch(body, prefs, MatchGreetingControls.GREETING_ENABLED, "灵魂匹配开场白",
                "打开一条还没有消息的新私聊时生成 2 条开场白候选；未配置 AI 模型时使用内置候选",
                panel.foreground, panel.secondary);
        bindAvailability(panel, greeting, () -> MatchGreetingControls.greetingReady);
        TextView[] greetingModeRow = {null};
        greetingModeRow[0] = action(panel, body, "开场白模式", () -> {
            SharedPreferences p = PluginPreferences.get(panel.activity);
            String next = "auto_send".equals(p.getString(MatchGreetingControls.GREETING_MODE, "candidates"))
                    ? "candidates" : "auto_send";
            p.edit().putString(MatchGreetingControls.GREETING_MODE, next).apply();
            refreshGreetingMode(panel, greetingModeRow[0]);
        });
        refreshGreetingMode(panel, greetingModeRow[0]);
        panel.addPreferenceRefresher(() -> refreshGreetingMode(panel, greetingModeRow[0]));

        body = section(panel, "自定义打招呼");
        MenuSwitch custom = addSwitch(body, prefs, MatchGreetingControls.CUSTOM_ENABLED, "自定义打招呼",
                "新私聊自动发送一条自定义问候；每行一条，可含表情",
                panel.foreground, panel.secondary);
        bindAvailability(panel, custom, () -> MatchGreetingControls.customReady);
        TextView[] customModeRow = {null};
        customModeRow[0] = action(panel, body, "打招呼模式", () -> {
            SharedPreferences p = PluginPreferences.get(panel.activity);
            String next = "ordered".equals(p.getString(MatchGreetingControls.CUSTOM_MODE, "random"))
                    ? "random" : "ordered";
            p.edit().putString(MatchGreetingControls.CUSTOM_MODE, next).apply();
            refreshCustomMode(panel, customModeRow[0]);
        });
        refreshCustomMode(panel, customModeRow[0]);
        panel.addPreferenceRefresher(() -> refreshCustomMode(panel, customModeRow[0]));
        action(panel, body, "编辑打招呼内容", () -> editGreetingItems(panel));

        body = section(panel, "猜拳自定义问题");
        MenuSwitch question = addSwitch(body, prefs, MatchGreetingControls.CUSTOM_QUESTION, "猜拳自定义问题",
                "在蒙面猜拳选问题卡底部显示自定义输入框，按普通文字消息发送",
                panel.foreground, panel.secondary);
        bindAvailability(panel, question, () -> MatchGreetingControls.questionReady);

        // Existing automation sections (上线自动隐身 / 签到领币).
        AccountAutomationUi.addHide(panel);
        AccountAutomationUi.addSign(panel);
        panel.help = "匹配记录只保存在本机；蒙面/语音匹配入口由 VSoul 0.5.32 移植";
    }

    private static void refreshGreetingMode(MenuPanel panel, TextView row) {
        if (row == null) return;
        String mode = PluginPreferences.get(panel.activity)
                .getString(MatchGreetingControls.GREETING_MODE, "candidates");
        row.setText("开场白模式 · " + ("auto_send".equals(mode) ? "自动发送" : "候选选择"));
    }

    private static void refreshCustomMode(MenuPanel panel, TextView row) {
        if (row == null) return;
        String mode = PluginPreferences.get(panel.activity)
                .getString(MatchGreetingControls.CUSTOM_MODE, "random");
        row.setText("打招呼模式 · " + ("ordered".equals(mode) ? "顺序" : "随机"));
    }

    private static void editGreetingItems(MenuPanel panel) {
        final SharedPreferences prefs = PluginPreferences.get(panel.activity);
        final android.widget.EditText input = new android.widget.EditText(panel.activity);
        input.setTextSize(15f);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setHint("每行一条打招呼，最多 20 条，每条不超过 120 字");
        input.setText(prefs.getString(MatchGreetingControls.CUSTOM_ITEMS, ""));
        new AlertDialog.Builder(panel.activity)
                .setTitle("编辑打招呼内容")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) ->
                        prefs.edit().putString(MatchGreetingControls.CUSTOM_ITEMS,
                                input.getText().toString()).apply())
                .setNegativeButton("取消", (dialog, which) -> { })
                .show();
    }

    private static TextView action(MenuPanel panel, LinearLayout body, String title, Runnable action) {
        TextView row = label(panel.context, title, 15, panel.accentText);
        row.setMinHeight(dp(panel.context, 52));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(panel.context, 8), 0, 0, 0);
        row.setClickable(true);
        buttonSemantics(row);
        row.setOnClickListener(v -> action.run());
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private static void showRecords(MenuPanel panel) {
        JSONArray array = new JSONArray();
        try {
            array = new JSONArray(PluginPreferences.get(panel.activity)
                    .getString(MatchControls.RECORDS, "[]"));
        } catch (Throwable ignored) {}
        if (array.length() == 0) {
            Toast.makeText(panel.activity, "暂无匹配记录", Toast.LENGTH_SHORT).show();
            return;
        }
        final AlertDialog[] holder = new AlertDialog[1];
        ScrollView scroll = new ScrollView(panel.activity);
        LinearLayout list = new LinearLayout(panel.activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(panel.activity, 16), dp(panel.activity, 8),
                dp(panel.activity, 16), dp(panel.activity, 8));
        SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String ecpt = item.optString("ecpt");
            if (ecpt == null || ecpt.isEmpty()) continue;
            String nick = item.optString("nick");
            String id = item.optString("id");
            String title = nick == null || nick.isEmpty() ? (id == null || id.isEmpty() ? "用户" : id) : nick;
            String time = format.format(new Date(item.optLong("time", 0)));
            String label = (id != null && !id.isEmpty() && nick != null && !nick.isEmpty()
                    ? title + " · " + id : title) + "\n" + time;
            TextView row = label(panel.context, label, 14, panel.foreground);
            row.setPadding(0, dp(panel.context, 10), 0, dp(panel.context, 10));
            row.setClickable(true);
            buttonSemantics(row);
            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                MatchControls.openRecord(panel.activity, ecpt);
            });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        scroll.addView(list);
        holder[0] = new AlertDialog.Builder(panel.activity)
                .setTitle("最近匹配记录")
                .setView(scroll)
                .setNegativeButton("关闭", (dialog, which) -> { })
                .create();
        holder[0].show();
    }
}
