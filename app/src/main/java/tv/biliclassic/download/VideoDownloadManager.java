package tv.biliclassic.download;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedList;
import java.util.Queue;
import java.util.List;
import java.util.ArrayList;
import tv.biliclassic.player.PlayerNetworkHeaders;
import tv.biliclassic.util.ImageFileTransfer;
import tv.biliclassic.util.ImageLoader;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.WolfTls;
import tv.biliclassic.util.WolfTlsConnection;

/**
 * 视频下载管理器
 * 职责：管理下载任务队列，在单线程中顺序执行下载
 * 参考原版哔哩哔哩的 VideoDownloadManager（简化版）
 */
public class VideoDownloadManager {

    public interface QueueListener {
        void onQueueEmpty();
    }

    private static final int MSG_SUBMIT_TASK = 1;
    private static final int MSG_CANCEL_TASK = 2;
    private static final int MSG_START_NEXT = 3;

    private final VideoDownloadNotificationHelper mNotifHelper;
    private final File mDownloadDir;
    private final Queue<VideoDownloadTask> mPendingTasks;
    private final List<VideoDownloadTask> mPausedTasks;
    private final java.util.Set<Long> mAllTaskKeys = new java.util.HashSet<Long>();
    private VideoDownloadTask mCurrentTask;
    private Handler mWorkHandler;
    private Handler mMainHandler;
    private boolean mStarted;
    private QueueListener mQueueListener;

    public VideoDownloadManager(VideoDownloadNotificationHelper notifHelper, File downloadDir) {
        mNotifHelper = notifHelper;
        mDownloadDir = downloadDir;
        mPendingTasks = new LinkedList<VideoDownloadTask>();
        mPausedTasks = new ArrayList<VideoDownloadTask>();
        mMainHandler = new Handler(Looper.getMainLooper());
    }

    public void setQueueListener(QueueListener listener) {
        mQueueListener = listener;
    }

    public void start() {
        if (mStarted) return;
        mStarted = true;
        HandlerThread thread = new HandlerThread("VideoDownload");
        thread.start();
        mWorkHandler = new Handler(thread.getLooper()) {
            @Override
            public void handleMessage(Message msg) {
                onHandleMessage(msg);
            }
        };
    }

    public void stop() {
        mStarted = false;
        cancelAll();
        if (mWorkHandler != null) {
            mWorkHandler.getLooper().quit();
            mWorkHandler = null;
        }
    }

    private void onHandleMessage(Message msg) {
        switch (msg.what) {
            case MSG_SUBMIT_TASK:
                processSubmitTask((VideoDownloadTask) msg.obj);
                break;
            case MSG_CANCEL_TASK:
                processCancelTaskByKey((Long) msg.obj);
                break;
            case MSG_START_NEXT:
                startNextTask();
                break;
        }
    }

    public void submit(VideoDownloadEntry entry, String videoUrl) {
        if (!mStarted || mWorkHandler == null) return;
        // 全局去重：同一 avid+page 只能有一个任务
        long key = entry.getKey();
        if (mAllTaskKeys.contains(key)) {
            android.util.Log.w("VideoDownloadManager", "拒绝重复任务: " + key);
            return;
        }
        mAllTaskKeys.add(key);
        VideoDownloadTask task = new VideoDownloadTask(entry);
        task.videoUrl = videoUrl;
        Message msg = mWorkHandler.obtainMessage(MSG_SUBMIT_TASK, task);
        mWorkHandler.sendMessage(msg);
    }

    public void cancel(long avid, int page) {
        if (mWorkHandler == null) return;
        long key = ((long) avid << 32) | (page & 0xFFFFFFFFL);
        Message msg = Message.obtain(mWorkHandler, MSG_CANCEL_TASK, Long.valueOf(key));
        mWorkHandler.sendMessage(msg);
    }

    public void cancelByKey(long key) {
        if (mWorkHandler == null) return;
        Message msg = Message.obtain(mWorkHandler, MSG_CANCEL_TASK, Long.valueOf(key));
        mWorkHandler.sendMessage(msg);
    }

    public void cancelAll() {
        mPendingTasks.clear();
        mAllTaskKeys.clear();
        for (int i = 0; i < mPausedTasks.size(); i++) {
            VideoDownloadTask t = mPausedTasks.get(i);
            mAllTaskKeys.remove(t.entry.getKey());
            t.cancel();
        }
        mPausedTasks.clear();
        if (mCurrentTask != null) {
            mAllTaskKeys.remove(mCurrentTask.entry.getKey());
            mCurrentTask.cancel();
            mCurrentTask = null;
        }
    }

    public void pauseByKey(long key) {
        // 如果是当前任务
        if (mCurrentTask != null && mCurrentTask.entry.getKey() == key) {
            pauseCurrent();
            return;
        }
        // 在暂停列表中
        for (VideoDownloadTask t : mPausedTasks) {
            if (t.entry.getKey() == key) return; // 已暂停，忽略
        }
    }

    public void pauseCurrent() {
        if (mCurrentTask != null && !mCurrentTask.isCancelled()) {
            mCurrentTask.pause();
            mCurrentTask.entry.state = VideoDownloadEntry.STATE_STOPPED;
            mCurrentTask.entry.isPaused = true;
            saveEntry(mCurrentTask.entry);
            mPausedTasks.add(mCurrentTask);
            mCurrentTask = null;
            if (mWorkHandler != null) {
                mWorkHandler.sendEmptyMessage(MSG_START_NEXT);
            }
        }
        // 如果队列和当前任务都空了，取消通知
        if (mCurrentTask == null && mPendingTasks.size() == 0) {
            cancelProgressNotification();
        }
    }

    public boolean hasTask(long key) {
        if (mCurrentTask != null && mCurrentTask.entry.getKey() == key) return true;
        for (VideoDownloadTask t : mPendingTasks) {
            if (t.entry.getKey() == key) return true;
        }
        for (VideoDownloadTask t : mPausedTasks) {
            if (t.entry.getKey() == key) return true;
        }
        return false;
    }

    public boolean resumePaused(long key) {
        VideoDownloadTask found = null;
        for (int i = 0; i < mPausedTasks.size(); i++) {
            VideoDownloadTask t = mPausedTasks.get(i);
            if (t.entry.getKey() == key) {
                found = t;
                break;
            }
        }
        if (found != null) {
            mPausedTasks.remove(found);
            found.resume();
            found.entry.state = VideoDownloadEntry.STATE_DOWNLOADING;
            found.entry.isPaused = false;
            mCurrentTask = found;
            saveEntry(found.entry);
            showProgressNotification(found.entry);
            return true;
        }
        return false;
    }

    public void resumeCurrent() {
        resumeAllPaused();
    }

    private void resumeAllPaused() {
        while (mPausedTasks.size() > 0) {
            VideoDownloadTask t = mPausedTasks.remove(0);
            t.resume();
            t.entry.state = VideoDownloadEntry.STATE_DOWNLOADING;
            t.entry.isPaused = false;
            saveEntry(t.entry);
        }
        if (mCurrentTask == null && mPendingTasks.size() > 0) {
            mWorkHandler.sendEmptyMessage(MSG_START_NEXT);
        }
    }

    private void processSubmitTask(VideoDownloadTask task) {
        long key = task.entry.getKey();
        if (mCurrentTask != null && mCurrentTask.entry.getKey() == key) return;
        for (VideoDownloadTask t : mPendingTasks) {
            if (t.entry.getKey() == key) return;
        }
        for (VideoDownloadTask t : mPausedTasks) {
            if (t.entry.getKey() == key) return;
        }
        mPendingTasks.add(task);
        if (mCurrentTask == null) {
            startNextTask();
        }
    }

    private void processCancelTaskByKey(long key) {
        // 取消队列中的
        VideoDownloadTask toRemove = null;
        for (VideoDownloadTask t : mPendingTasks) {
            if (t.entry.getKey() == key) {
                toRemove = t;
                break;
            }
        }
        if (toRemove != null) {
            mPendingTasks.remove(toRemove);
            mAllTaskKeys.remove(key);
        }
        // 取消暂停中的
        VideoDownloadTask paused = null;
        for (VideoDownloadTask t : mPausedTasks) {
            if (t.entry.getKey() == key) {
                paused = t;
                break;
            }
        }
        if (paused != null) {
            mPausedTasks.remove(paused);
            mAllTaskKeys.remove(key);
            paused.cancel();
        }
        if (mCurrentTask != null && mCurrentTask.entry.getKey() == key) {
            mAllTaskKeys.remove(key);
            mCurrentTask.cancel();
            mCurrentTask = null;
            startNextTask();
        }
        if (mCurrentTask == null && mPendingTasks.size() == 0) {
            cancelProgressNotification();
        }
    }

    private void startNextTask() {
        if (mCurrentTask != null) return;
        mCurrentTask = mPendingTasks.poll();
        if (mCurrentTask == null) {
            if (mQueueListener != null) {
                mMainHandler.post(new Runnable() {
                    public void run() {
                        mQueueListener.onQueueEmpty();
                    }
                });
            }
            return;
        }
        mCurrentTask.entry.state = VideoDownloadEntry.STATE_DOWNLOADING;
        showProgressNotification(mCurrentTask.entry);
        executeDownload(mCurrentTask);
    }

    private void executeDownload(final VideoDownloadTask task) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    doDownload(task);
                    doDownloadCover(task);
                    doDownloadDanmaku(task);
                    onDownloadSuccess(task);
                } catch (Exception e) {
                    e.printStackTrace();
                    onDownloadFailed(task, e.getMessage());
                }
            }
        }).start();
    }

    private void doDownload(VideoDownloadTask task) throws Exception {
        VideoDownloadEntry entry = task.entry;
        VideoDownloadEnvironment env = new VideoDownloadEnvironment(
                mDownloadDir, entry.avid, entry.page);
        entry.downloadEnv = env;

        entry.isCompleted = false;
        entry.videoUrl = task.videoUrl;
        env.saveEntry(entry);

        if (task.videoUrl == null || task.videoUrl.length() == 0) {
            throw new Exception("视频地址未设置");
        }

        File videoFile = env.getVideoFile();
        File tmpFile = new File(videoFile.getAbsolutePath() + ".tmp");

        HttpURLConnection conn = null;
        WolfTlsConnection wolf = null;
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            if (task.videoUrl.startsWith("https://") && WolfTls.isAvailable()) {
                wolf = new WolfTlsConnection(task.videoUrl, null);
                for (java.util.Map.Entry<String, String> header
                        : PlayerNetworkHeaders.build().entrySet()) {
                    wolf.setRequestProperty(header.getKey(), header.getValue());
                }
                wolf.setConnectTimeout(15000);
                wolf.setReadTimeout(15000);
                wolf.connect();
                // 必须 2xx 才落盘：清晰度选错时 playurl 会返回错误 JSON，
                // 不校验状态码就会把 142B 的报错 body 存成 video.mp4
                long responseCode = wolf.getResponseCode();
                if (responseCode < 200 || responseCode >= 300) {
                    throw new Exception("服务器返回 HTTP " + responseCode + "（清晰度可能不可用）");
                }
                entry.totalBytes = wolf.getContentLength();
                is = wolf.getInputStream();
            } else {
                conn = (HttpURLConnection) new URL(task.videoUrl).openConnection();
                conn.setRequestProperty("Referer", "https://www.bilibili.com/");
                conn.setRequestProperty("User-Agent", NetWorkUtil.USER_AGENT_WEB);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.connect();
                long responseCode = conn.getResponseCode();
                if (responseCode < 200 || responseCode >= 300) {
                    throw new Exception("服务器返回 HTTP " + responseCode + "（清晰度可能不可用）");
                }
                entry.totalBytes = conn.getContentLength();
                is = conn.getInputStream();
            }
            fos = new FileOutputStream(tmpFile);
            byte[] buffer = new byte[8192];
            int len;
            long total = 0L;
            long lastSave = 0L;
            long lastNotify = System.currentTimeMillis();

            while ((len = is.read(buffer)) != -1) {
                if (task.isCancelled()) throw new Exception("下载已取消");
                task.waitIfPaused();
                if (task.isCancelled()) throw new Exception("下载已取消");
                if (total == 0 && len > 0 && buffer[0] == '{') {
                    // 双保险：错误 JSON（如 {"code":-404,...}）不是视频数据
                    byte[] head = new byte[Math.min(len, 256)];
                    System.arraycopy(buffer, 0, head, 0, head.length);
                    if (new String(head, "UTF-8").contains("\"code\"")) {
                        throw new Exception("服务器返回错误而非视频数据（清晰度可能不可用）");
                    }
                }
                fos.write(buffer, 0, len);
                total += len;
                entry.downloadedBytes = total;

                if (total - lastSave >= 2 * 1024 * 1024) {
                    env.saveEntry(entry);
                    lastSave = total;
                }
                // 每2秒通知一次进度，防止UI线程被刷爆
                long now = System.currentTimeMillis();
                if (now - lastNotify >= 2000) {
                    notifyProgress(entry);
                    lastNotify = now;
                }
            }
            fos.flush();
            // 长度核对：响应带 Content-Length 时，截断/空 body 都算失败
            if (entry.totalBytes > 0 && total != entry.totalBytes) {
                throw new Exception("下载数据不完整（" + total + "/" + entry.totalBytes + " 字节）");
            }
            if (total < 1024) {
                throw new Exception("下载内容过小，不是有效视频（" + total + " 字节）");
            }
        } finally {
            if (fos != null) { try { fos.close(); } catch (Exception e) {} }
            if (is != null) { try { is.close(); } catch (Exception e) {} }
            if (wolf != null) { try { wolf.disconnect(); } catch (Exception e) {} }
            if (conn != null) { conn.disconnect(); }
            // 失败/取消时清理半成品，避免残留 .tmp 被误认为可播
            if (tmpFile.exists()) {
                boolean ok = tmpFile.delete();
                if (!ok) tmpFile.deleteOnExit();
            }
        }

        if (!tmpFile.renameTo(videoFile)) {
            throw new Exception("文件保存失败（无法重命名临时文件）");
        }
        entry.downloadedBytes = entry.totalBytes > 0 ? entry.totalBytes : videoFile.length();
        entry.isCompleted = true;
        env.saveEntry(entry);
    }

    /**
     * 下载封面图到本地
     */
    private void doDownloadCover(VideoDownloadTask task) {
        VideoDownloadEntry entry = task.entry;
        if (entry.coverUrl == null || entry.coverUrl.length() == 0) return;

        File verified = null;
        try {
            VideoDownloadEnvironment env = new VideoDownloadEnvironment(
                    mDownloadDir, entry.avid, entry.page);
            File coverFile = env.getCoverFile(true);

            String coverUrl = entry.coverUrl;
            if (coverUrl.startsWith("https://")) {
                coverUrl = "http://" + coverUrl.substring(8);
            }

            verified = ImageLoader.downloadVerifiedFile(coverUrl, coverFile.getParentFile(), 12000,
                    ImageFileTransfer.MAX_IMAGE_BYTES);
            if (verified == null) return;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bitmap = BitmapFactory.decodeFile(verified.getAbsolutePath(), options);
            if (bitmap != null && !bitmap.isRecycled()) {
                try { ImageLoader.saveJpeg(bitmap, coverFile, 80); }
                finally { bitmap.recycle(); }
            }
        } catch (Exception e) {
            e.printStackTrace();
        } catch (OutOfMemoryError ignored) {
        } finally {
            if (verified != null) verified.delete();
        }
    }

    private void doDownloadDanmaku(VideoDownloadTask task) {
        VideoDownloadEntry entry = task.entry;
        if (entry.cid <= 0) return;

        HttpURLConnection conn = null;
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            VideoDownloadEnvironment env = new VideoDownloadEnvironment(
                    mDownloadDir, entry.avid, entry.page);
            File danmakuFile = env.getDanmakuFile(true);

            String danmakuUrl = "https://comment.bilibili.com/" + entry.cid + ".xml";
            conn = (HttpURLConnection) new URL(danmakuUrl).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            PlayerNetworkHeaders.apply(conn);
            conn.connect();

            is = conn.getInputStream();
            // 检测是否需要解压deflate（响应头可能包含 Content-Encoding: deflate）
            byte[] rawData = readStreamFully(is);
            if (rawData != null && rawData.length > 0) {
                // 尝试deflate解压
                byte[] xmlData = decompressDeflate(rawData);
                fos = new FileOutputStream(danmakuFile);
                fos.write(xmlData);
                fos.flush();
            }
        } catch (Exception e) {
            e.printStackTrace();
            // 弹幕下载失败不影响视频下载
        } finally {
            if (fos != null) { try { fos.close(); } catch (Exception e) {} }
            if (is != null) { try { is.close(); } catch (Exception e) {} }
            if (conn != null) { conn.disconnect(); }
        }
    }

    private byte[] readStreamFully(InputStream is) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int len;
        while ((len = is.read(buf)) != -1) {
            bos.write(buf, 0, len);
        }
        bos.close();
        return bos.toByteArray();
    }

    private byte[] decompressDeflate(byte[] data) throws Exception {
        // 如果以 '<' 开头就是未压缩的 XML，直接返回
        if (data.length > 0 && data[0] == '<') return data;
        java.util.zip.Inflater decompresser = new java.util.zip.Inflater(true);
        decompresser.reset();
        decompresser.setInput(data);
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(data.length);
        try {
            byte[] buf = new byte[2048];
            while (!decompresser.finished()) {
                int count = decompresser.inflate(buf);
                o.write(buf, 0, count);
            }
            byte[] result = o.toByteArray();
            o.close();
            decompresser.end();
            return result;
        } catch (Exception e) {
            // 解压失败，返回原始数据
            try { o.close(); } catch (Exception e2) {}
            decompresser.end();
            return data;
        }
    }

    private void notifyProgress(final VideoDownloadEntry entry) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mNotifHelper.notifyDownloadProgress(entry);
            }
        });
    }

    private void showProgressNotification(final VideoDownloadEntry entry) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mNotifHelper.notifyDownloadProgress(entry);
            }
        });
    }

    private void cancelProgressNotification() {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mNotifHelper.cancelNotification();
            }
        });
    }

    private void saveEntry(VideoDownloadEntry entry) {
        try {
            VideoDownloadEnvironment env = new VideoDownloadEnvironment(
                    mDownloadDir, entry.avid, entry.page);
            env.saveEntry(entry);
        } catch (Exception e) {
            // ignore
        }
    }

    private void notifyComplete(final VideoDownloadEntry entry) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mNotifHelper.notifyDownloadComplete(entry);
            }
        });
    }

    private void onDownloadSuccess(final VideoDownloadTask task) {
        mAllTaskKeys.remove(task.entry.getKey());
        task.entry.state = VideoDownloadEntry.STATE_STOPPED;
        notifyComplete(task.entry);
        if (mCurrentTask == task) mCurrentTask = null;
        if (mWorkHandler != null) {
            mWorkHandler.sendEmptyMessage(MSG_START_NEXT);
        }
    }

    private void onDownloadFailed(final VideoDownloadTask task, final String error) {
        mAllTaskKeys.remove(task.entry.getKey());
        task.entry.state = VideoDownloadEntry.STATE_STOPPED;
        task.entry.lastErrorMessage = error;
        if (!task.isCancelled()) {
            mMainHandler.post(new Runnable() {
                @Override
                public void run() {
                    mNotifHelper.notifyDownloadFailed(task.entry, error);
                }
            });
        }
        if (mCurrentTask == task) mCurrentTask = null;
        if (mWorkHandler != null) {
            mWorkHandler.sendEmptyMessage(MSG_START_NEXT);
        }
    }

    static class VideoDownloadTask {
        final VideoDownloadEntry entry;
        String videoUrl;
        private volatile boolean cancelled;
        private volatile boolean paused;

        VideoDownloadTask(VideoDownloadEntry entry) {
            this.entry = entry;
        }

        boolean isCancelled() { return cancelled; }
        void cancel() { cancelled = true; resume(); }

        synchronized boolean isPaused() { return paused; }
        synchronized void pause() { paused = true; }
        synchronized void resume() { paused = false; notifyAll(); }

        synchronized void waitIfPaused() {
            while (paused && !cancelled) {
                try { wait(); } catch (InterruptedException e) { }
            }
        }
    }
}
