package dev.local.newsoul;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import dalvik.system.DexClassLoader;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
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
