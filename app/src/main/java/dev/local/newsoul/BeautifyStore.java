package dev.local.newsoul;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Local-only wallpaper storage and bitmap pipeline for the beautify page. */
final class BeautifyStore {
    static final String LIST_ENABLED = "chat_list_background_enabled";
    static final String LIST_TOPBAR = "chat_list_background_top_bar";
    static final String LIST_BLUR = "chat_list_background_blur";
    static final String LIST_NAME_COLOR = "chat_list_name_color";
    static final String LIST_PREVIEW_COLOR = "chat_list_preview_color";
    static final String LIST_TIME_COLOR = "chat_list_time_color";
    static final String CHAT_ENABLED = "private_chat_background_enabled";
    static final String CHAT_BLUR = "private_chat_background_blur";
    static final String BUBBLE_ENABLED = "chat_bubble_style_enabled";
    static final String BUBBLE_STYLE = "chat_bubble_style";
    static final String BUBBLE_SENT = "chat_bubble_sent_color";
    static final String BUBBLE_RECEIVED = "chat_bubble_received_color";
    static final String TEXT_SENT = "chat_bubble_sent_text_color";
    static final String TEXT_RECEIVED = "chat_bubble_received_text_color";
    static final String LIST_FILE = "chat_list_bg.img";
    static final String CHAT_FILE = "private_chat_bg.img";
    private static final String DIR = "newsoul_beautify";
    private static final int MAX_IMPORT = 2048;
    private static final class Cached {
        final String key;
        final Bitmap bitmap;
        Cached(String key, Bitmap bitmap) { this.key = key; this.bitmap = bitmap; }
    }
    private static Cached last;

    private BeautifyStore() {}

    static File file(Context context, String name) {
        return new File(new File(context.getFilesDir(), DIR), name);
    }

    static boolean hasImage(Context context, String name) {
        File f = file(context, name);
        return f.isFile() && f.length() > 0;
    }

    static Integer color(SharedPreferences prefs, String key) {
        if (prefs == null || !prefs.contains(key)) return null;
        int value = prefs.getInt(key, 0);
        return value == 0 ? null : Integer.valueOf(value);
    }

    static int blurPercent(SharedPreferences prefs, String key) {
        if (prefs == null) return 0;
        int value = prefs.getInt(key, 0);
        return Math.max(0, Math.min(100, value));
    }

    static void importImage(Context context, Uri uri, String name) throws Exception {
        Bitmap bitmap = decodeUri(context, uri);
        if (bitmap == null) throw new Exception("decode failed");
        File target = file(context, name);
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) bitmap.recycle();
        if (dir == null || !dir.isDirectory()) throw new Exception("storage unavailable");
        File tmp = new File(dir, name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                bitmap.recycle(); throw new Exception("compress failed");
            }
        }
        bitmap.recycle();
        if (target.exists() && !target.delete()) { tmp.delete(); throw new Exception("replace failed"); }
        if (!tmp.renameTo(target)) { tmp.delete(); throw new Exception("save failed"); }
        synchronized (BeautifyStore.class) { last = null; }
    }

    static void clearImage(Context context, String name) {
        File f = file(context, name);
        if (f.exists()) f.delete();
        synchronized (BeautifyStore.class) { last = null; }
    }

    /** Applies center-crop to the screen aspect and the requested blur (0..100). */
    static Bitmap wallpaper(Context context, String name, int blurPercent) {
        File f = file(context, name);
        if (!f.isFile() || f.length() <= 0) return null;
        int blur = Math.max(0, Math.min(100, blurPercent));
        String key = name + "|" + blur + "|" + f.length() + "|" + f.lastModified();
        synchronized (BeautifyStore.class) {
            if (last != null && key.equals(last.key)) return last.bitmap;
        }
        Bitmap raw = decodeFile(f);
        if (raw == null) return null;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int width = Math.max(1, Math.min(dm.widthPixels, 1080));
        int height = Math.max(1, Math.round(width * (float) Math.max(1, dm.heightPixels)
                / Math.max(1, dm.widthPixels)));
        Bitmap cropped = centerCrop(raw, width, height);
        if (cropped != raw) raw.recycle();
        Bitmap out = blur > 0 ? blur(cropped, blur) : cropped;
        if (blur > 0 && out != cropped) cropped.recycle();
        synchronized (BeautifyStore.class) { last = new Cached(key, out); }
        return out;
    }

    private static Bitmap decodeUri(Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample(bounds.outWidth, bounds.outHeight, MAX_IMPORT);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            return BitmapFactory.decodeStream(in, null, options);
        }
    }

    private static Bitmap decodeFile(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample(bounds.outWidth, bounds.outHeight, MAX_IMPORT);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    private static int sample(int width, int height, int max) {
        int s = 1;
        if (width <= 0 || height <= 0) return s;
        while (Math.max(width, height) / s > max) s *= 2;
        return s;
    }

    private static Bitmap centerCrop(Bitmap src, int dstW, int dstH) {
        int sw = src.getWidth(), sh = src.getHeight();
        Bitmap out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        float scale = Math.max((float) dstW / sw, (float) dstH / sh);
        float cropW = dstW / scale, cropH = dstH / scale;
        float left = (sw - cropW) / 2f, top = (sh - cropH) / 2f;
        Rect srcRect = new Rect(Math.round(left), Math.round(top),
                Math.round(left + cropW), Math.round(top + cropH));
        canvas.drawBitmap(src, srcRect, new Rect(0, 0, dstW, dstH), paint);
        return out;
    }

    private static Bitmap blur(Bitmap src, int percent) {
        int w = src.getWidth(), h = src.getHeight();
        float divisor = 1f + percent / 25f;
        int sw = Math.max(1, Math.round(w / divisor));
        int sh = Math.max(1, Math.round(h / divisor));
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        if (small == src) small = src.copy(Bitmap.Config.ARGB_8888, true);
        if (small == null) return src;
        boxBlur(small, Math.max(1, Math.round(sw * 0.02f)));
        Bitmap out = Bitmap.createScaledBitmap(small, w, h, true);
        if (out != small) small.recycle();
        return out;
    }

    private static void boxBlur(Bitmap bitmap, int radius) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        if (w <= 1 || h <= 1) return;
        int[] src = new int[w * h], tmp = new int[w * h];
        bitmap.getPixels(src, 0, w, 0, 0, w, h);
        int window = radius * 2 + 1;
        for (int y = 0; y < h; y++) {
            int base = y * w;
            long a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int p = src[base + clamp(i, 0, w - 1)];
                a += p >>> 24; r += (p >> 16) & 0xff; g += (p >> 8) & 0xff; b += p & 0xff;
            }
            for (int x = 0; x < w; x++) {
                tmp[base + x] = ((int) (a / window) << 24) | ((int) (r / window) << 16)
                        | ((int) (g / window) << 8) | (int) (b / window);
                int out = src[base + clamp(x - radius, 0, w - 1)];
                int in = src[base + clamp(x + radius + 1, 0, w - 1)];
                a += (in >>> 24) - (out >>> 24);
                r += ((in >> 16) & 0xff) - ((out >> 16) & 0xff);
                g += ((in >> 8) & 0xff) - ((out >> 8) & 0xff);
                b += (in & 0xff) - (out & 0xff);
            }
        }
        for (int x = 0; x < w; x++) {
            long a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int p = tmp[clamp(i, 0, h - 1) * w + x];
                a += p >>> 24; r += (p >> 16) & 0xff; g += (p >> 8) & 0xff; b += p & 0xff;
            }
            for (int y = 0; y < h; y++) {
                src[y * w + x] = ((int) (a / window) << 24) | ((int) (r / window) << 16)
                        | ((int) (g / window) << 8) | (int) (b / window);
                int out = tmp[clamp(y - radius, 0, h - 1) * w + x];
                int in = tmp[clamp(y + radius + 1, 0, h - 1) * w + x];
                a += (in >>> 24) - (out >>> 24);
                r += ((in >> 16) & 0xff) - ((out >> 16) & 0xff);
                g += ((in >> 8) & 0xff) - ((out >> 8) & 0xff);
                b += (in & 0xff) - (out & 0xff);
            }
        }
        bitmap.setPixels(src, 0, w, 0, 0, w, h);
    }

    private static int clamp(int value, int low, int high) {
        return value < low ? low : value > high ? high : value;
    }

    /** Draws the wallpaper center-cropped (aspect preserved) into any view bounds. */
    static final class WallpaperDrawable extends Drawable {
        private final Bitmap bitmap;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF dst = new RectF();
        WallpaperDrawable(Bitmap bitmap) { this.bitmap = bitmap; }
        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty() || bitmap == null || bitmap.isRecycled()) return;
            float scale = Math.max((float) bounds.width() / bitmap.getWidth(),
                    (float) bounds.height() / bitmap.getHeight());
            float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
            float left = bounds.left + (bounds.width() - w) / 2f;
            float top = bounds.top + (bounds.height() - h) / 2f;
            dst.set(left, top, left + w, top + h);
            canvas.drawBitmap(bitmap, null, dst, paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
