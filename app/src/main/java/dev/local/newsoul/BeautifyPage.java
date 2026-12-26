package dev.local.newsoul;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import static dev.local.newsoul.SettingsUi.*;

/** Beautify category: wallpapers, list text colors, message bubble styles. */
final class BeautifyPage {
    private BeautifyPage() {}

    static void populate(MenuPanel panel) {
        final SharedPreferences prefs = PluginPreferences.get(panel.activity);
        LinearLayout body = section(panel, "聊天列表背景");
        MenuSwitch listOn = addSwitch(body, prefs, BeautifyStore.LIST_ENABLED, "使用聊天列表背景",
                "从本机选择图片，自动按屏幕比例裁剪，不上传", panel.foreground, panel.secondary, true);
        bindAvailability(panel, listOn, () -> BeautifyControls.listReady);
        actionRow(panel, body, "选择/更换背景图片", null,
                () -> BeautifyControls.pick(panel.activity, true));
        actionRow(panel, body, "清除背景图片", null, () -> {
            BeautifyStore.clearImage(panel.activity, BeautifyStore.LIST_FILE);
            prefs.edit().putBoolean(BeautifyStore.LIST_ENABLED, false).apply();
            BeautifyControls.refresh();
        });
        MenuSwitch topBar = addSwitch(body, prefs, BeautifyStore.LIST_TOPBAR, "覆盖顶部菜单栏",
                "仅在聊天标签把图片延伸到顶栏", panel.foreground, panel.secondary);
        bindAvailability(panel, topBar, () -> BeautifyControls.listReady);
        blurRow(panel, body, BeautifyStore.LIST_BLUR, "模糊度");

        body = section(panel, "聊天列表文字颜色");
        colorRow(panel, body, BeautifyStore.LIST_NAME_COLOR, "昵称颜色");
        colorRow(panel, body, BeautifyStore.LIST_PREVIEW_COLOR, "消息预览颜色");
        colorRow(panel, body, BeautifyStore.LIST_TIME_COLOR, "时间颜色");

        body = section(panel, "私聊背景");
        MenuSwitch chatOn = addSwitch(body, prefs, BeautifyStore.CHAT_ENABLED, "使用私聊背景",
                "为私聊页设置本机壁纸，自动按屏幕比例裁剪，不上传", panel.foreground, panel.secondary, true);
        bindAvailability(panel, chatOn, () -> BeautifyControls.chatReady);
        actionRow(panel, body, "选择/更换背景图片", null,
                () -> BeautifyControls.pick(panel.activity, false));
        actionRow(panel, body, "清除背景图片", null, () -> {
            BeautifyStore.clearImage(panel.activity, BeautifyStore.CHAT_FILE);
            prefs.edit().putBoolean(BeautifyStore.CHAT_ENABLED, false).apply();
            BeautifyControls.refresh();
        });
        blurRow(panel, body, BeautifyStore.CHAT_BLUR, "模糊度");

        body = section(panel, "气泡样式");
        MenuSwitch bubbleOn = addSwitch(body, prefs, BeautifyStore.BUBBLE_ENABLED, "使用气泡样式",
                "开启后覆盖气泡颜色设置，关闭后恢复原配色", panel.foreground, panel.secondary, true);
        bindAvailability(panel, bubbleOn, () -> BeautifyControls.bubbleReady);
        TextView[] styleRow = {null};
        styleRow[0] = actionRow(panel, body, "气泡样式", null, () -> {
            showStyleDialog(panel, () -> refreshStyleRow(prefs, styleRow[0]));
        });
        refreshStyleRow(prefs, styleRow[0]);
        panel.addPreferenceRefresher(() -> refreshStyleRow(prefs, styleRow[0]));

        body = section(panel, "气泡颜色");
        colorRow(panel, body, BeautifyStore.BUBBLE_RECEIVED, "对方的气泡颜色");
        colorRow(panel, body, BeautifyStore.BUBBLE_SENT, "我方的气泡颜色");

        body = section(panel, "消息文字颜色");
        colorRow(panel, body, BeautifyStore.TEXT_RECEIVED, "对方的文字颜色");
        colorRow(panel, body, BeautifyStore.TEXT_SENT, "我方的文字颜色");
        panel.help = "背景图只保存在本机；气泡样式来自 VSoul 内置的 9-patch 资源";
    }

    private static void refreshStyleRow(SharedPreferences prefs, TextView row) {
        if (row == null) return;
        String id = prefs.getString(BeautifyStore.BUBBLE_STYLE, "01");
        BeautifyControls.Style style = BeautifyControls.Style.byId(id);
        row.setText("气泡样式 · " + style.label());
    }

    private static TextView actionRow(MenuPanel panel, LinearLayout body, String title,
            String summary, Runnable action) {
        TextView row = label(panel.context,
                summary == null || summary.isEmpty() ? title : title + " · " + summary,
                15, panel.accentText);
        row.setMinHeight(dp(panel.context, 52));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(panel.context, 8), 0, 0, 0);
        row.setClickable(true);
        buttonSemantics(row);
        row.setOnClickListener(v -> action.run());
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private static void blurRow(MenuPanel panel, LinearLayout body, String key, String title) {
        final SharedPreferences prefs = PluginPreferences.get(panel.activity);
        int current = prefs.getInt(key, 0);
        TextView value = label(panel.context, title + " · " + current + "%", 15, panel.foreground);
        value.setPadding(dp(panel.context, 8), dp(panel.context, 8), 0, 0);
        body.addView(value, new LinearLayout.LayoutParams(-1, -2));
        SeekBar bar = new SeekBar(panel.context);
        bar.setMax(100);
        bar.setProgress(Math.max(0, Math.min(100, current)));
        bar.setContentDescription(title + "百分比");
        bar.setPadding(dp(panel.context, 16), dp(panel.context, 8), dp(panel.context, 16), dp(panel.context, 12));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(title + " · " + progress + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                prefs.edit().putInt(key, seekBar.getProgress()).apply();
                BeautifyControls.refresh();
            }
        });
        body.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void colorRow(MenuPanel panel, LinearLayout body, String key, String title) {
        final SharedPreferences prefs = PluginPreferences.get(panel.activity);
        LinearLayout row = new LinearLayout(panel.context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(panel.context, 52));
        ColorDotView dot = new ColorDotView(panel);
        TextView name = label(panel.context, title, 16, panel.foreground);
        row.addView(dot, new LinearLayout.LayoutParams(dp(panel.context, 48), dp(panel.context, 48)));
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        row.setClickable(true);
        buttonSemantics(row);
        Runnable refresh = () -> dot.setColor(BeautifyStore.color(prefs, key));
        row.setOnClickListener(v -> {
            Integer c = BeautifyStore.color(prefs, key);
            int initial = c != null ? c : (panel.dark ? 0xffe6e6ef : 0xff333333);
            FeedColorPopup.show(panel, dot, initial, (value, commit) -> {
                if (commit) {
                    if ("default".equals(value)) prefs.edit().remove(key).apply();
                    else prefs.edit().putInt(key, Color.parseColor(value) | 0xff000000).apply();
                }
                refresh.run();
                if (commit) BeautifyControls.refresh();
            });
        });
        refresh.run();
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void showStyleDialog(MenuPanel panel, Runnable onPicked) {
        final SharedPreferences prefs = PluginPreferences.get(panel.activity);
        final String current = prefs.getString(BeautifyStore.BUBBLE_STYLE, "01");
        final AlertDialog[] holder = new AlertDialog[1];
        ScrollView scroll = new ScrollView(panel.activity);
        LinearLayout list = new LinearLayout(panel.activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(panel.activity, 12), dp(panel.activity, 8),
                dp(panel.activity, 12), dp(panel.activity, 8));
        for (BeautifyControls.Style style : BeautifyControls.STYLES) {
            TextView item = label(panel.activity, style.label(), 15, panel.foreground);
            item.setMinHeight(dp(panel.activity, 48));
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(panel.activity, 12), 0, dp(panel.activity, 12), 0);
            if (style.id.equals(current)) {
                item.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                item.setTextColor(panel.accentText);
            }
            item.setOnClickListener(v -> {
                prefs.edit().putString(BeautifyStore.BUBBLE_STYLE, style.id).apply();
                if (holder[0] != null) holder[0].dismiss();
                onPicked.run();
                BeautifyControls.refresh();
            });
            list.addView(item, new LinearLayout.LayoutParams(-1, -2));
        }
        scroll.addView(list);
        holder[0] = new AlertDialog.Builder(panel.activity)
                .setTitle("选择气泡样式")
                .setView(scroll)
                .setNegativeButton("取消", (dialog, which) -> { })
                .create();
        holder[0].show();
    }

    private static final class ColorDotView extends View {
        private final MenuPanel panel;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color;
        private boolean has;

        ColorDotView(MenuPanel panel) {
            super(panel.context);
            this.panel = panel;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setColor(Integer value) {
            has = value != null;
            color = value == null ? 0 : value.intValue();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = dp(getContext(), 11);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (has) {
                paint.setColor(color);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, radius, paint);
            }
            paint.setColor(panel.secondary);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 1));
            canvas.drawCircle(cx, cy, radius, paint);
        }
    }
}
