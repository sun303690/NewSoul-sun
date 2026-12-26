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
        // Existing automation sections (上线自动隐身 / 签到领币).
        AccountAutomationUi.addHide(panel);
        AccountAutomationUi.addSign(panel);
        panel.help = "匹配记录只保存在本机；蒙面/语音匹配入口由 VSoul 0.5.32 移植";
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
