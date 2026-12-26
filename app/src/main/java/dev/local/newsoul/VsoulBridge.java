package dev.local.newsoul;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import dalvik.system.DexClassLoader;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 把随模块打包的 VSoul 引擎（assets/vsoul.dex）以 DexClassLoader 载入，并挂到已附加的
 * libxposed 接口上启动，使 VSoul 的完整功能（原生开场白槽、收藏表情混排、原生猜拳题型、
 * 广场 AI 评论草稿等）在本模块内按原实现运行。
 */
final class VsoulBridge {
    private static final String TAG = "SoulHook102";
    private static boolean started;
    private static ClassLoader engineLoader;
    private static Object engine;

    private VsoulBridge() {}

    static synchronized void start(XposedModule module, XposedModuleInterface.PackageReadyParam param) {
        if (started) return;
        try {
            Context app = currentApplication();
            if (app == null) return;
            File cache = new File(app.getCacheDir(), "vsoul-engine");
            if (!cache.isDirectory() && !cache.mkdirs()) return;
            File dex = new File(cache, "classes.dex");
            ApplicationInfo self = module.getModuleApplicationInfo();
            if (self == null || self.sourceDir == null) return;
            try (ZipFile zip = new ZipFile(self.sourceDir)) {
                ZipEntry entry = zip.getEntry("assets/vsoul.dex");
                if (entry == null) return;
                long length = entry.getSize();
                if (!(dex.isFile() && dex.length() == length)) {
                    try (InputStream in = zip.getInputStream(entry);
                         FileOutputStream out = new FileOutputStream(dex)) {
                        byte[] buffer = new byte[65536];
                        int count;
                        while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
                    }
                }
            }
            engineLoader = new DexClassLoader(dex.getAbsolutePath(), cache.getAbsolutePath(), null,
                    VsoulBridge.class.getClassLoader());
            installModelAutoFetch(module);
            unlockPremium(module);
            Class<?> type = engineLoader.loadClass("com.vhukze.vsoul.VSoulModule");
            Object instance = type.getDeclaredConstructor().newInstance();
            ((io.github.libxposed.api.XposedInterfaceWrapper) instance)
                    .attachFramework((XposedInterface) module, () -> { });
            engine = instance;
            Method ready = type.getMethod("onPackageReady", XposedModuleInterface.PackageReadyParam.class);
            ready.setAccessible(true);
            ready.invoke(instance, param);
            started = true;
        } catch (Throwable error) {
            module.log(Log.ERROR, TAG, "vsoul engine start failed", error);
        }
    }

    /** 在 VSoul 的「添加/编辑模型」弹窗里注入「自动获取模型列表」入口。 */
    private static void installModelAutoFetch(XposedModule module) {
        try {
            Class<?> tm = engineLoader.loadClass("com.vhukze.vsoul.tm");
            Method show = tm.getDeclaredMethod("z");
            module.hook(show).setId("new-soul/vsoul-model-autofetch")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try { injectModelFetch(chain.getThisObject()); }
                        catch (Throwable error) { Log.w(TAG, "vsoul model autofetch inject", error); }
                        return result;
                    });
        } catch (Throwable error) { module.log(Log.WARN, TAG, "vsoul model autofetch hook", error); }
    }

    private static void injectModelFetch(Object tm) throws Exception {
        if (tm == null || !tm.getClass().getName().equals("com.vhukze.vsoul.tm")) return;
        Field contentField = tm.getClass().getDeclaredField("c");
        contentField.setAccessible(true);
        Object contentObj = contentField.get(tm);
        if (!(contentObj instanceof LinearLayout)) return;
        LinearLayout content = (LinearLayout) contentObj;
        if (content.findViewWithTag("new-soul-model-autofetch") != null) return;
        EditText endpoint = null, modelName = null, key = null;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (!(child instanceof EditText)) continue;
            CharSequence hint = ((EditText) child).getHint();
            String text = hint == null ? "" : hint.toString();
            if (text.contains("接口地址")) endpoint = (EditText) child;
            else if (text.contains("模型 ID")) modelName = (EditText) child;
            else if (text.contains("API Key")) key = (EditText) child;
        }
        if (endpoint == null || modelName == null || key == null) return;
        final EditText endpointField = endpoint, modelField = modelName, keyField = key;
        final Context context = content.getContext();
        TextView button = new TextView(context);
        button.setTag("new-soul-model-autofetch");
        button.setText("自动获取模型列表");
        button.setTextSize(14f);
        button.setPadding(0, dp(context, 14), 0, dp(context, 6));
        button.setClickable(true);
        button.setOnClickListener(v -> fetchModelList(context, endpointField, modelField, keyField, button));
        int index = content.indexOfChild(modelField) + 1;
        content.addView(button, index, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void fetchModelList(Context context, EditText endpointField, EditText modelField,
            EditText keyField, TextView status) {
        String endpoint = endpointField.getText().toString().trim();
        String apiKey = keyField.getText().toString().trim();
        if (endpoint.isEmpty()) { endpointField.setError("请填写接口地址"); return; }
        status.setText("正在获取模型列表…");
        status.setEnabled(false);
        new Thread(() -> {
            List<String> ids = null;
            String failure = null;
            try { ids = AiModelList.fetch(endpoint, apiKey); }
            catch (Exception error) { failure = error.getMessage(); }
            final List<String> result = ids;
            final String error = failure;
            new Handler(Looper.getMainLooper()).post(() -> {
                status.setEnabled(true);
                if (result == null || result.isEmpty()) {
                    status.setText("获取失败" + (error == null ? "" : "：" + error));
                    return;
                }
                String current = modelField.getText().toString().trim();
                if (result.size() == 1 || result.contains(current)) {
                    modelField.setText(result.get(0));
                    status.setText("已自动填入模型：" + result.get(0));
                    return;
                }
                status.setText("共获取到 " + result.size() + " 个模型");
                new android.app.AlertDialog.Builder(context).setTitle("选择模型")
                        .setItems(result.toArray(new String[0]),
                                (dialog, which) -> modelField.setText(result.get(which)))
                        .setNegativeButton("取消", null).show();
            });
        }, "newsoul-vsoul-model-list").start();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** 解锁 VSoul 的捐赠授权门禁（高级功能），其余逻辑保持原样。 */
    private static void unlockPremium(XposedModule module) {
        try {
            Class<?> hq = engineLoader.loadClass("com.vhukze.vsoul.hq");
            for (Method method : hq.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers())) continue;
                if (method.getReturnType() != boolean.class) continue;
                String name = method.getName();
                if (!("M".equals(name) || "N".equals(name) || "O".equals(name) || "P".equals(name)
                        || "Q".equals(name) || "R".equals(name) || "S".equals(name) || "T".equals(name)
                        || "U".equals(name) || "V".equals(name) || "W".equals(name) || "X".equals(name)
                        || "r".equals(name))) continue;
                if (method.getParameterTypes().length > 1) continue;
                try {
                    module.hook(method).setId("new-soul/vsoul-gate-" + name + "-"
                                    + method.getParameterTypes().length)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> Boolean.TRUE);
                } catch (Throwable error) { module.log(Log.WARN, TAG, "vsoul gate " + name, error); }
            }
        } catch (Throwable error) { module.log(Log.WARN, TAG, "vsoul premium unlock", error); }
    }

    private static Context currentApplication() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object app = activityThread.getMethod("currentApplication").invoke(null);
            return app instanceof Context ? (Context) app : null;
        } catch (Throwable error) { return null; }
    }
}
