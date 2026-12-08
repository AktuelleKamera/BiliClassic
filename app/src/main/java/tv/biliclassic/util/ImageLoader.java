package tv.biliclassic.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 统一的图片加载器（封面/头像共用）。
 *
 * 修复“滚动时正在看的图像闪一下/被当成重新加载”的根因：
 * 原各适配器在 getView 每次绑定都把 ImageView 重置为占位图，且 applyCover 在滚动中
 * 把真实图延迟到滑动停止才贴上去，于是滑动过程中当前图先变占位图、停下才恢复。
 *
 * 本类改为：命中缓存的图【立即】应用（不受滚动延迟影响）；只有【未命中缓存】时才显示
 * 占位图并异步加载（滚动中新图按原逻辑延迟应用，避免整屏重绘）。位图复用
 * GlobalImageCache，不在网络层重复下载。
 *
 * 滚动标志、线程池、加载去重、延迟队列均为进程级共享（同一时刻通常只有一个列表在滚动）。
 */
public class ImageLoader {

    private static ExecutorService executor;
    private static final Map<String, java.util.WeakHashMap<ImageView, Boolean>> loadingMap =
            new HashMap<String, java.util.WeakHashMap<ImageView, Boolean>>();
    private static volatile boolean sScrolling = false;
    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static final ArrayList<Runnable> sPending = new ArrayList<Runnable>();
    private static final Object sLock = new Object();

    // 进程级软引用本地缓存（进一步提升跨页面复用率；与 GlobalImageCache 互补）
    private static final Map<String, SoftReference<Bitmap>> sImageCache = new HashMap<String, SoftReference<Bitmap>>();

    private static void ensureExecutor() {
        if (executor == null || executor.isShutdown()) {
            int threadCount = SdkHelper.getImageLoadThreads();
            if (threadCount <= 1) {
                executor = Executors.newSingleThreadExecutor();
            } else {
                executor = new ThreadPoolExecutor(threadCount, threadCount, 60L, TimeUnit.SECONDS,
                        new LinkedBlockingQueue<Runnable>());
            }
        }
    }

    /** 滚动状态变化时由 ListView 的 OnScrollListener 调用（全应用共享一个滚动标志） */
    public static void setScrolling(boolean scrolling) {
        sScrolling = scrolling;
        if (!scrolling) {
            flushPending();
        }
    }

    private static void flushPending() {
        synchronized (sLock) {
            if (sPending.isEmpty()) return;
            final ArrayList<Runnable> pending = new ArrayList<Runnable>(sPending);
            sPending.clear();
            final int[] idx = {0};
            final Runnable drain = new Runnable() {
                @Override
                public void run() {
                    int applied = 0;
                    while (idx[0] < pending.size() && applied < 2) {
                        try {
                            pending.get(idx[0]).run();
                        } catch (Throwable t) {
                        }
                        idx[0]++;
                        applied++;
                    }
                    if (idx[0] < pending.size()) {
                        sMain.postDelayed(this, 16);
                    }
                }
            };
            drain.run();
        }
    }

    // 命中缓存：立即应用，不受滚动延迟影响
    private static void applyImmediate(ImageView view, String url, Bitmap bitmap) {
        Object tag = view.getTag();
        if (tag == null || !tag.equals(url)) return;
        Drawable cur = view.getDrawable();
        if (cur instanceof BitmapDrawable && ((BitmapDrawable) cur).getBitmap() == bitmap) return;
        view.setImageBitmap(bitmap);
    }

    // 异步加载完成：滚动中延迟，停下统一补（带 tag 校验，避免复用错位）
    private static void applyDeferred(final ImageView view, final String url, final Bitmap bitmap) {
        if (!url.equals(view.getTag())) return;
        if (sScrolling) {
            synchronized (sLock) {
                sPending.add(new Runnable() {
                    @Override
                    public void run() {
                        applyDeferred(view, url, bitmap);
                    }
                });
            }
            return;
        }
        applyImmediate(view, url, bitmap);
    }

    /**
     * 占位图 ConstantState 缓存。
     * 老 ROM（如 1.6）的 Resources 占位图缓存是弱引用，内存紧张时会被回收，
     * 导致每次 setImageResource 都重新解码位图（曾出现 OOM: bitmap size exceeds VM budget）。
     * 这里用强引用缓存 ConstantState，newDrawable() 复用同一份位图，不再重复解码。
     */
    private static final android.util.SparseArray<android.graphics.drawable.Drawable.ConstantState> sPlaceholderStates =
            new android.util.SparseArray<android.graphics.drawable.Drawable.ConstantState>();

    private static void setPlaceholder(ImageView view, int resId) {
        if (view == null || resId == 0) return;
        try {
            android.graphics.drawable.Drawable.ConstantState cs = sPlaceholderStates.get(resId);
            if (cs == null) {
                android.graphics.drawable.Drawable d = view.getResources().getDrawable(resId);
                if (d == null) return;
                cs = d.getConstantState();
                if (cs == null) {
                    view.setImageDrawable(d);
                    return;
                }
                sPlaceholderStates.put(resId, cs);
                view.setImageDrawable(d);
                return;
            }
            view.setImageDrawable(cs.newDrawable());
        } catch (Throwable t) {
            try {
                view.setImageResource(resId);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 绑定图片到 ImageView。
     *
     * @param view            目标 ImageView
     * @param url             图片地址（http/https 均可）
     * @param placeholderResId 占位图资源 id（0 表示不设置占位）
     * @param dpW/dpH         目标解码尺寸（dp），按显示尺寸解码以省内存
     */
    public static void bind(ImageView view, String url, int placeholderResId, int dpW, int dpH) {
        bind(view, url, placeholderResId, dpW, dpH, false);
    }

    /** Like bind(), but with a target size already measured in pixels. */
    public static void bindPixels(ImageView view, String url, int placeholderResId, int width, int height) {
        bind(view, url, placeholderResId, width, height, true);
    }

    private static void bind(ImageView view, String url, int placeholderResId,
                             final int width, final int height, final boolean pixels) {
        if (view == null) return;
        final Context ctx = view.getContext();
        if (url == null || url.length() == 0) {
            view.setTag(null);
            setPlaceholder(view, placeholderResId);
            return;
        }
        String coverUrl = url;
        if (coverUrl.startsWith("https://")) {
            coverUrl = "http://" + coverUrl.substring(8);
        }
        final String finalUrl = coverUrl;
        // 旧 tag：若本 view 现在显示的就是同一张图（全列表重绑/notifyDataSetChanged 时会这样），
        // 即使缓存没命中也不要清成占位图，保留当前画面后台补载即可
        Object oldTag = view.getTag();
        boolean sameItem = oldTag != null && oldTag.equals(finalUrl);
        view.setTag(finalUrl);

        // 1) 全局缓存（跨页面共享）
        Bitmap gCached = GlobalImageCache.getInstance().get(finalUrl);
        if (gCached != null && !gCached.isRecycled()) {
            applyImmediate(view, finalUrl, gCached);
            return;
        }
        // 2) 本地软引用缓存
        SoftReference<Bitmap> soft = softCacheGet(finalUrl);
        if (soft != null) {
            Bitmap b = soft.get();
            if (b != null && !b.isRecycled()) {
                applyImmediate(view, finalUrl, b);
                return;
            } else {
                softCacheRemove(finalUrl);
            }
        }
        // 3) 未命中：异步加载。仅当不是同一张图时才显示占位图，避免滑动中整屏图片被清掉
        if (!sameItem) {
            setPlaceholder(view, placeholderResId);
        }
        final java.util.WeakHashMap<ImageView, Boolean> targets = beginLoading(finalUrl, view);
        if (targets != null) {
            ensureExecutor();
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap decoded = null;
                    final ArrayList<ImageView> views;
                    try {
                        int targetW = width;
                        int targetH = height;
                        if (!pixels) {
                            float density = ctx.getResources().getDisplayMetrics().density;
                            targetW = (int) (width * density + 0.5f);
                            targetH = (int) (height * density + 0.5f);
                        }
                        decoded = downloadImagePixels(ctx, finalUrl, targetW, targetH);
                        if (decoded != null && !decoded.isRecycled()) {
                            GlobalImageCache.getInstance().put(finalUrl, decoded);
                            softCachePut(finalUrl, new SoftReference<Bitmap>(decoded));
                        }
                    } finally {
                        views = finishLoading(finalUrl, targets);
                    }
                    final Bitmap bitmap = decoded;
                    if (bitmap != null && !bitmap.isRecycled() && views != null && !views.isEmpty()) {
                        sMain.post(new Runnable() {
                            @Override
                            public void run() {
                                for (ImageView target : views) applyDeferred(target, finalUrl, bitmap);
                            }
                        });
                    }
                }
            });
        }
    }

    private static synchronized SoftReference<Bitmap> softCacheGet(String k) {
        return sImageCache.get(k);
    }

    private static synchronized void softCachePut(String k, SoftReference<Bitmap> v) {
        sImageCache.put(k, v);
    }

    private static synchronized void softCacheRemove(String k) {
        sImageCache.remove(k);
    }

    private static synchronized java.util.WeakHashMap<ImageView, Boolean> beginLoading(String url, ImageView view) {
        java.util.WeakHashMap<ImageView, Boolean> targets = loadingMap.get(url);
        if (targets != null) {
            targets.put(view, Boolean.TRUE);
            return null;
        }
        targets = new java.util.WeakHashMap<ImageView, Boolean>();
        targets.put(view, Boolean.TRUE);
        loadingMap.put(url, targets);
        return targets;
    }

    private static synchronized ArrayList<ImageView> finishLoading(String url,
            java.util.WeakHashMap<ImageView, Boolean> targets) {
        if (loadingMap.get(url) != targets) return null;
        loadingMap.remove(url);
        return new ArrayList<ImageView>(targets.keySet());
    }

    /**
     * 鍚屾鍥炬煍鍥剧墖浣嶅浘锛氬懡涓叏灞€缂撳瓨鐩存帴杩斿洖锛屽惁鍒欎笅杞斤紙鏃犲浘妯″紡杩斿洖 null锛夊苟鍐欏叆缂撳瓨銆
     * 蹇呴』鍦ㄥ悗鍙扮嚎绋嬭皟鐢ㄣ€俉/H 鍗曚綅涓?dp銆倅
     */
    public static Bitmap fetchBitmap(android.content.Context context, String url, int dpW, int dpH) {
        if (url == null || url.length() == 0) return null;
        Bitmap cached = GlobalImageCache.getInstance().get(url);
        if (cached != null && !cached.isRecycled()) return cached;
        float density = context.getResources().getDisplayMetrics().density;
        Bitmap bitmap = downloadImagePixels(context, url,
                (int) (dpW * density + 0.5f), (int) (dpH * density + 0.5f));
        if (bitmap != null && !bitmap.isRecycled()) {
            GlobalImageCache.getInstance().put(url, bitmap);
        }
        return bitmap;
    }

    /**
     * 给 B 站图床 URL 追加大图尺寸后缀（@<w>w_<h>h_1c.jpg），让服务端直接返回缩略图，
     * 避免下载整张原图（现代手机上这是加载慢的主因）。非 hdslb 图床 / gif / 已有后缀的不动。
     */
    private static String resizedUrl(String urlStr, int decodeW, int decodeH) {
        try {
            if (urlStr == null || decodeW <= 0 || decodeH <= 0) return urlStr;
            if (urlStr.indexOf('@') >= 0) return urlStr;
            int q = urlStr.indexOf('?');
            String base = q >= 0 ? urlStr.substring(0, q) : urlStr;
            String query = q >= 0 ? urlStr.substring(q) : "";
            String lower = base.toLowerCase();
            if (!lower.contains("hdslb.com")) return urlStr;
            if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png"))) {
                return urlStr;
            }
            int w = (decodeW + 9) / 10 * 10;
            int h = (decodeH + 9) / 10 * 10;
            if (w < 80) w = 80;
            if (h < 80) h = 80;
            return base + "@" + w + "w_" + h + "h_1c.jpg" + query;
        } catch (Throwable t) {
            return urlStr;
        }
    }

    private static Bitmap downloadImagePixels(Context context, String urlStr, int decodeW, int decodeH) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NO_IMAGE_MODE, false)) return null;
        if (urlStr.startsWith("content://")) return decodeContent(context, urlStr, decodeW, decodeH);
        if (urlStr.startsWith("file://")) {
            String path = urlStr.substring(7);
            java.io.File localFile = new java.io.File(path);
            if (!localFile.exists()) return null;
            return GlobalImageCache.decodeFileSafely(localFile, Math.max(1, decodeW), Math.max(1, decodeH), 1);
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            Bitmap bitmap = downloadImageHttp(context, urlStr, decodeW, decodeH);
            if (bitmap != null && !bitmap.isRecycled()) return bitmap;
        }
        return null;
    }

    private static Bitmap downloadImageHttp(Context context, String urlStr, int decodeW, int decodeH) {
        File tempFile = downloadVerifiedFile(resizedUrl(urlStr, decodeW, decodeH), context.getCacheDir(), 12000,
                ImageFileTransfer.MAX_IMAGE_BYTES);
        if (tempFile == null) return null;
        try {
            return GlobalImageCache.decodeVerifiedFile(tempFile, Math.max(1, decodeW), Math.max(1, decodeH), 1);
        } catch (Exception e) {
            return null;
        } finally {
            tempFile.delete();
        }
    }

    public static boolean isWebpPreferred() {
        return SdkHelper.getSdkInt() >= 18
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PREFER_WEBP_IMAGES, true);
    }

    /** Key for caches that store the encoded image, rather than only decoded pixels. */
    public static String imageVariantKey(String address, boolean preferWebp) {
        String fallback = ImageRequestFormat.originalOrJpeg(address);
        return preferWebp ? ImageRequestFormat.webp(fallback) : fallback;
    }

    /** Background only. Caller must delete or publish the returned temporary file. */
    public static File downloadVerifiedFile(String address, File directory, int timeout, int maxBytes) {
        return downloadVerifiedFile(address, directory, timeout, maxBytes, isWebpPreferred());
    }

    public static File downloadVerifiedFile(String address, File directory, int timeout, int maxBytes,
                                            boolean preferWebp) {
        if (address == null || address.length() == 0) return null;
        String fallback = ImageRequestFormat.originalOrJpeg(address);
        if (preferWebp && SdkHelper.getSdkInt() >= 18) {
            String preferred = ImageRequestFormat.webp(fallback);
            if (!preferred.equals(fallback)) {
                File file = downloadImageFile(preferred, directory, timeout, maxBytes);
                if (file != null) {
                    boolean supported = false;
                    try {
                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
                        supported = bounds.outWidth > 0 && bounds.outHeight > 0;
                        if (supported) return file;
                    } catch (RuntimeException ignored) {
                    } finally {
                        if (!supported) file.delete();
                    }
                }
            }
        }
        File file = downloadImageFile(fallback, directory, timeout, maxBytes);
        if (file == null && !fallback.equals(address) && SdkHelper.getSdkInt() >= 18) {
            file = downloadImageFile(address, directory, timeout, maxBytes);
        }
        return file;
    }

    private static File downloadImageFile(String address, File directory, int timeout, int maxBytes) {
        try {
            URL url = new URL(address);
            for (int redirects = 0; redirects <= 5; redirects++) {
                if (!("http".equals(url.getProtocol()) || "https".equals(url.getProtocol()))) return null;
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                try {
                    NetWorkUtil.applySSLCompat(conn, url.toString());
                    conn.setConnectTimeout(timeout);
                    conn.setReadTimeout(timeout);
                    conn.setUseCaches(false);
                    conn.setInstanceFollowRedirects(false);
                    conn.setRequestProperty("Connection", "close");
                    conn.setRequestProperty("User-Agent", NetWorkUtil.USER_AGENT_WEB);
                    conn.setRequestProperty("Referer", "https://www.bilibili.com/");
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    int status = conn.getResponseCode();
                    if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                        return ImageFileTransfer.receive(conn, directory, maxBytes);
                    }
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.length() == 0) return null;
                    url = new URL(url, location);
                } finally {
                    conn.disconnect();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Background only. Snapshot a content URI once so bounds and pixels use identical bytes. */
    public static File copyVerifiedContent(Context context, Uri uri) {
        try {
            File directory = context.getCacheDir();
            return ImageFileTransfer.copy(context.getContentResolver().openInputStream(uri), directory,
                    -1, ImageFileTransfer.MAX_IMAGE_BYTES);
        } catch (Exception e) {
            return null;
        }
    }

    /** Atomically replace an encoded bitmap file after compression and validation. */
    public static boolean saveJpeg(Bitmap bitmap, File target, int quality) {
        File file = null;
        try {
            file = File.createTempFile("image_", ".tmp", target.getParentFile());
            FileOutputStream out = new FileOutputStream(file);
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return false;
            } finally {
                out.close();
            }
            return CompleteImageFile.check(file) && file.renameTo(target);
        } catch (Exception e) {
            return false;
        } finally {
            if (file != null) file.delete();
        }
    }

    public static synchronized void reloadExecutor() {
        if (executor != null && !executor.isShutdown()) {
            executor.shutdownNow();
        }
        loadingMap.clear();
        executor = null;
        ensureExecutor();
    }

    /** 释放全部本地缓存引用（不 recycle，避免正在绘制的位图崩溃）；可选在页面销毁时调用 */
    public static synchronized void clearCache() {
        synchronized (sLock) {
            for (Map.Entry<String, SoftReference<Bitmap>> e : sImageCache.entrySet()) {
                Bitmap bmp = e.getValue().get();
                if (bmp != null) {
                    Bitmap inCache = GlobalImageCache.getInstance().get(e.getKey());
                    if (inCache == bmp) GlobalImageCache.getInstance().remove(e.getKey());
                }
            }
            sImageCache.clear();
        }
        loadingMap.clear();
    }

    /**
     * 加载 content:// / file:// Uri 指向的本地文件。
     * Android 7+ 推荐用 FileProviderCompat 生成的 content://（替代受限的 file://）。
     */
    public static void bind(ImageView view, android.net.Uri uri, int placeholderResId, int dpW, int dpH) {
        bind(view, uri != null ? uri.toString() : null, placeholderResId, dpW, dpH);
    }

    /** 直接加载本地文件（应用内读取自身文件，Android 7+ 仍可用，无需 FileProvider） */
    public static void bind(ImageView view, java.io.File file, int placeholderResId, int dpW, int dpH) {
        bind(view, file != null ? "file://" + file.getAbsolutePath() : null, placeholderResId, dpW, dpH);
    }

    /** 通过 ContentResolver 解码 content:// Uri（Android 7+ 下替代 file:// 的合规方式） */
    private static Bitmap decodeContent(Context context, String urlStr, int targetW, int targetH) {
        File file = copyVerifiedContent(context, Uri.parse(urlStr));
        if (file == null) return null;
        try {
            return GlobalImageCache.decodeVerifiedFile(file, Math.max(1, targetW), Math.max(1, targetH), 1);
        } finally {
            file.delete();
        }
    }
}
