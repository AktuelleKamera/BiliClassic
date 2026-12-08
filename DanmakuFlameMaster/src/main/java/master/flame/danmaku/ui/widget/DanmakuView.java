/*
 * Copyright (C) 2013 Chen Hui <calmer91@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package master.flame.danmaku.ui.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.LinkedList;
import java.util.Locale;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.controller.DrawHandler.Callback;
import master.flame.danmaku.controller.DrawHelper;
import master.flame.danmaku.controller.IDanmakuViewContext;
import master.flame.danmaku.controller.IDanmakuViewController;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;
import master.flame.danmaku.util.DiagLogger;

public class DanmakuView extends View implements IDanmakuViewContext, IDanmakuViewController {

    public static final String TAG = "DanmakuView";

    private static int sSdkInt = -1;

    private static int getSdkInt() {
        if (sSdkInt < 0) {
            try {
                sSdkInt = Build.VERSION.class.getField("SDK_INT").getInt(null);
            } catch (Exception e) {
                try {
                    sSdkInt = Integer.parseInt(Build.VERSION.SDK);
                } catch (Exception e2) {
                    sSdkInt = 0;
                }
            }
        }
        return sSdkInt;
    }

    private Callback mCallback;

    private DanmakuContext mDanmakuContext = DanmakuContext.legacy();

    private HandlerThread mHandlerThread;

    private volatile DrawHandler handler;
    
    private boolean isSurfaceCreated;

    private boolean mEnableDanmakuDrwaingCache = true;

    private OnDanmakuClickListener mOnDanmakuClickListener;

    private DanmakuTouchHelper mTouchHelper;
    
    private boolean mShowFps;

    private boolean mDanmakuVisible = true;

    protected int mDrawingThreadType = THREAD_TYPE_NORMAL_PRIORITY;

    private Object mDrawMonitor = new Object();

    private boolean mDrawFinished = false;
    private long mCompletedDraws;
    private final Object mOffscreenLock = new Object();
    private Bitmap mOffscreenFront, mOffscreenBack;
    private Canvas mOffscreenFrontCanvas, mOffscreenBackCanvas;
    private volatile long mOffscreenFrameSequence;
    private volatile long mOffscreenSourceTimeMs;

    private boolean mRequestRender = false;

    private long mUiThreadId;

    public DanmakuView(Context context) {
        super(context);
        init();
    }

    private void init() {
        mUiThreadId = Thread.currentThread().getId();
        setBackgroundColor(Color.TRANSPARENT);
        setDrawingCacheBackgroundColor(Color.TRANSPARENT);
        DrawHelper.useDrawColorToClearCanvas(true, false);
        mTouchHelper = DanmakuTouchHelper.instance(this);
    }

    public DanmakuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init();
    }

    public void addDanmaku(BaseDanmaku item) {
        if (handler != null) {
            handler.addDanmaku(item);
        }
    }
    
    @Override
    public void removeAllDanmakus() {
        if (handler != null) {
            handler.removeAllDanmakus();
        }
    }
    
    @Override
    public void removeAllLiveDanmakus() {
        if (handler != null) {
            handler.removeAllLiveDanmakus();
        }
    }

    @Override
    public IDanmakus getCurrentVisibleDanmakus() {
        if (handler != null) {
            return handler.getCurrentVisibleDanmakus();
        }

        return null;
    }

    public void setCallback(Callback callback) {
        mCallback = callback;
        if (handler != null) {
            handler.setCallback(callback);
        }
    }

    private DrawHandler.Clock mClock;

    @Override
    public void setClock(DrawHandler.Clock clock) {
        mClock = clock;
        if (handler != null) {
            handler.setClock(clock);
        }
    }

    @Override
    public void release() {
        stop();
        if(mDrawTimes!= null) mDrawTimes.clear();
    }

    @Override
    public void stop() {
        stopDraw();
    }

    private void stopDraw() {
        if (handler != null) {
            handler.quit();
            handler = null;
        }
        if (mHandlerThread != null) {
            final HandlerThread ht = mHandlerThread;
            mHandlerThread = null;
            Thread recycler = new Thread(new Runnable() {
                public void run() {
                    try {
                        ht.join();
                    } catch (InterruptedException e) {
                    }
                    // HandlerThread.quit() 是 API 18+，直接引用会在 API<18 上 VerifyError。
                    // Looper.quit() 自 API 1 就有，且功能等价。
                    try {
                        ht.getLooper().quit();
                    } catch (Throwable t) {
                    }
                }
            }, "DFM-ThreadRecycler");
            recycler.setDaemon(true);
            recycler.start();
        }
    }
    
    protected Looper getLooper(int type){
        if (mHandlerThread != null) {
            try {
                mHandlerThread.getLooper().quit();
            } catch (Throwable t) {
            }
            mHandlerThread = null;
        }
        
        int priority;
        switch (type) {
            case THREAD_TYPE_MAIN_THREAD:
                return Looper.getMainLooper();
            case THREAD_TYPE_HIGH_PRIORITY:
                priority = android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY;
                break;
            case THREAD_TYPE_LOW_PRIORITY:
                priority = android.os.Process.THREAD_PRIORITY_LOWEST;
                break;
            case THREAD_TYPE_NORMAL_PRIORITY:
            default:
                priority = android.os.Process.THREAD_PRIORITY_DEFAULT;
                break;
        }
        String threadName = "DFM Handler Thread #"+priority;
        mHandlerThread = new HandlerThread(threadName, priority);
        mHandlerThread.start();
        return mHandlerThread.getLooper();
    }

    private void prepare() {
        if (handler == null)
            handler = new DrawHandler(getLooper(mDrawingThreadType), this, mDanmakuVisible);
        handler.setDanmakuContext(mDanmakuContext);
        handler.setClock(mClock);
    }

    @Override
    public void prepare(BaseDanmakuParser parser) {
        prepare(parser, DanmakuContext.legacy());
    }

    @Override
    public void prepare(BaseDanmakuParser parser, DanmakuContext context) {
        DanmakuContext nextContext = context != null ? context : DanmakuContext.legacy();
        if (handler != null && mDanmakuContext != nextContext) {
            stopDraw();
        }
        mDanmakuContext = nextContext;
        prepare();
        handler.setParser(parser);
        handler.setCallback(mCallback);
        handler.prepare();
    }

    @Override
    public DanmakuContext getDanmakuContext() {
        return mDanmakuContext;
    }

    @Override
    public boolean isPrepared() {
        return handler != null && handler.isPrepared();
    }

    @Override
    public void showFPS(boolean show){
        mShowFps = show;
    }
    private static final int MAX_RECORD_SIZE = 50;
    private static final int ONE_SECOND = 1000;
    private LinkedList<Long> mDrawTimes;

    private boolean mClearFlag;
    private float fps() {
        long lastTime = System.currentTimeMillis();
        mDrawTimes.addLast(lastTime);
        float dtime = lastTime - mDrawTimes.getFirst();
        int frames = mDrawTimes.size();
        if (frames > MAX_RECORD_SIZE) {
            mDrawTimes.removeFirst();
        }
        return dtime > 0 ? mDrawTimes.size() * ONE_SECOND / dtime : 0.0f;
    }
    @Override
    public long drawDanmakus() {
        if (!isSurfaceCreated)
            return 0;
        if (!isShown())
            return -1;
        if (usesOffscreenCanvasDrawing()) return drawOffscreenFrame();
        long stime = System.currentTimeMillis();
        lockCanvas();
        return System.currentTimeMillis() - stime;
    }

    private long drawOffscreenFrame() {
        DrawHandler owner = handler;
        int width = getWidth(), height = getHeight();
        if (owner == null || width <= 0 || height <= 0) return 0;
        long startMs = SystemClock.uptimeMillis();
        if (mOffscreenBack == null || mOffscreenBack.getWidth() != width || mOffscreenBack.getHeight() != height) {
            synchronized (mOffscreenLock) {
                if (mOffscreenBack == null || mOffscreenBack.getWidth() != width || mOffscreenBack.getHeight() != height) {
                    recycleOffscreenBitmaps();
                    mOffscreenFront = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    mOffscreenBack = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    mOffscreenFrontCanvas = new Canvas(mOffscreenFront);
                    mOffscreenBackCanvas = new Canvas(mOffscreenBack);
                }
            }
        }
        Bitmap target = mOffscreenBack;
        Canvas targetCanvas = mOffscreenBackCanvas;
        target.eraseColor(Color.TRANSPARENT);
        long sourceTimeMs = owner.getFrameSourceTime();
        long drawStartNs = shouldMeasureDanmakuFrames() ? System.nanoTime() : 0L;
        long threadStartMs = shouldMeasureDanmakuFrames() ? SystemClock.currentThreadTimeMillis() : 0L;
        RenderingState state = owner.draw(targetCanvas);
        long frameNs = shouldMeasureDanmakuFrames() ? System.nanoTime() : 0L;
        if (shouldMeasureDanmakuFrames()) onDanmakuFrameRendered(state, frameNs,
                SystemClock.currentThreadTimeMillis() - threadStartMs, drawStartNs,
                owner.getFrameTime(), sourceTimeMs);
        synchronized (mOffscreenLock) {
            mOffscreenBack = mOffscreenFront;
            mOffscreenBackCanvas = mOffscreenFrontCanvas;
            mOffscreenFront = target;
            mOffscreenFrontCanvas = targetCanvas;
            mOffscreenSourceTimeMs = sourceTimeMs;
            mOffscreenFrameSequence++;
        }
        mRequestRender = true;
        if (getSdkInt() >= 16) master.flame.danmaku.util.DanmakuCompat.V16.postInvalidateOnAnimation(this);
        else postInvalidate();
        return SystemClock.uptimeMillis() - startMs;
    }

    private void recycleOffscreenBitmaps() {
        if (mOffscreenFront != null) mOffscreenFront.recycle();
        if (mOffscreenBack != null) mOffscreenBack.recycle();
        mOffscreenFront = mOffscreenBack = null;
        mOffscreenFrontCanvas = mOffscreenBackCanvas = null;
    }

    private void drawOffscreenFrameToView(Canvas canvas) {
        if (mClearFlag) {
            DrawHelper.clearCanvas(canvas);
            mClearFlag = false;
            return;
        }
        synchronized (mOffscreenLock) {
            if (mOffscreenFront != null && !mOffscreenFront.isRecycled())
                canvas.drawBitmap(mOffscreenFront, 0, 0, null);
        }
    }
    
    @SuppressLint("NewApi")
    private void postInvalidateCompat() {
        mRequestRender = true;
        // 必须走 postInvalidateOnAnimation：
        // - postInvalidateOnAnimation 经 ViewRootImpl → Choreographer.postCallback，
        //   在更新线程调用时就会立刻请求 VSYNC，请求频率 = 更新线程帧率（约 16ms 一次），
        //   vsync 流水线始终处于热态，每帧 16ms 内完成。
        // - postInvalidate 只向主线程队列投递一条同步消息，VSYNC 要等主线程处理该消息、
        //   执行 scheduleTraversals 时才首次请求；在部分 ROM（如实测 I9508V, 5.0.1 ART）
        //   上这种"每帧现请求"的应答延迟高达 ~600ms，期间同步栅栏常驻，主线程所有消息
        //   （invalidate/探测/播放器进度 Handler/MediaSession）全部被压住，实测
        //   lockWait/mainThreadProbe 恒为 600-700ms，整个 UI 掉到 ~1.5fps。
        //   （"post 探测消息队列响应 <20ms" 是在无栅栏状态下测的，不能反映此场景。）
        // API<16 没有 postInvalidateOnAnimation，只能 postInvalidate。
        if (getSdkInt() >= 16) {
            master.flame.danmaku.util.DanmakuCompat.V16.postInvalidateOnAnimation(this);
        } else {
            this.postInvalidate();
        }
    }

    private void lockCanvas() {
        if(mDanmakuVisible == false) {
            return;
        }
        if (getSdkInt() >= 19 && usesDrawAcknowledgement()) {
            awaitNextDraw();
            return;
        }
        boolean diagnose = DiagLogger.hasSink();
        long tStart = diagnose ? SystemClock.uptimeMillis() : 0L;
        postInvalidateCompat();
        // The draw callback already acknowledges the request. Only diagnose actual stalls.
        int waitRounds = 0;
        synchronized (mDrawMonitor) {
            while ((!mDrawFinished) && (handler != null)) {
                try {
                    mDrawMonitor.wait(200);
                    if (diagnose && !mDrawFinished && handler != null) {
                        long elapsed = SystemClock.uptimeMillis() - tStart;
                        if (elapsed >= 200 && (++waitRounds == 1 || waitRounds % 2 == 0)) {
                            DiagLogger.diag("Danmaku", "lockWait elapsed=" + elapsed
                                    + "ms mRequestRender=" + mRequestRender + " visible=" + mDanmakuVisible);
                            if (waitRounds == 2) dumpMainThreadStack();
                        }
                    }
                } catch (InterruptedException e) {
                    if (mDanmakuVisible == false || handler == null || handler.isStop()) {
                        break;
                    } else {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            mDrawFinished = false;
        }
    }

    private void awaitNextDraw() {
        DrawHandler owner = handler;
        if (owner == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            postInvalidateCompat();
            return;
        }
        synchronized (mDrawMonitor) {
            long previous = mCompletedDraws;
            postInvalidateCompat();
            while (previous == mCompletedDraws && handler == owner && isShown()) {
                try {
                    mDrawMonitor.wait(32L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (previous == mCompletedDraws && handler == owner && isShown()) {
                    postInvalidateCompat();
                }
            }
        }
    }

    private void dumpMainThreadStack() {
        try {
            android.os.Looper mainLooper = android.os.Looper.getMainLooper();
            if (mainLooper == null) return;
            java.lang.Thread mainThread = null;
            try {
                java.lang.reflect.Method gt = android.os.Looper.class.getMethod("getThread");
                mainThread = (java.lang.Thread) gt.invoke(mainLooper);
            } catch (Throwable t) {
                mainThread = null;
            }
            if (mainThread == null) return;
            java.lang.StackTraceElement[] st = mainThread.getStackTrace();
            if (st == null) return;
            StringBuilder sb = new StringBuilder();
            sb.append("MAIN_STACK thread=").append(mainThread.getName()).append(":\n");
            for (int i = 0; i < st.length && i < 20; i++) {
                sb.append("  at ").append(st[i].getClassName())
                        .append(".").append(st[i].getMethodName())
                        .append("(").append(st[i].getFileName())
                        .append(":").append(st[i].getLineNumber()).append(")\n");
            }
            master.flame.danmaku.util.DiagLogger.diag("Danmaku", sb.toString());
        } catch (Throwable t) {
        }
    }
    
    private void lockCanvasAndClear() {
        mClearFlag = true;
        lockCanvas();
    }
    
    private void unlockCanvasAndPost() {
        synchronized (mDrawMonitor) {
            mDrawFinished = true;
            mCompletedDraws++;
            mDrawMonitor.notifyAll();
        }
    }
    
    @Override
    protected void onDraw(Canvas canvas) {
        boolean diagnose = DiagLogger.hasSink();
        long tStart = diagnose ? SystemClock.uptimeMillis() : 0L;
        if ((!mDanmakuVisible) && (!mRequestRender)) {
            super.onDraw(canvas);
            return;
        }
        if (usesOffscreenCanvasDrawing()) {
            drawOffscreenFrameToView(canvas);
            mRequestRender = false;
            onOffscreenFramePresented(mOffscreenFrameSequence, System.nanoTime(), mOffscreenSourceTimeMs);
            unlockCanvasAndPost();
            return;
        }
        if (mClearFlag) {
            DrawHelper.clearCanvas(canvas);
            mClearFlag = false;
        } else {
            DrawHandler owner = handler;
            if (owner != null) {
                boolean measure = shouldMeasureDanmakuFrames();
                long sourceTimeMs = measure ? owner.getFrameSourceTime() : 0L;
                long frameTimeMs = measure ? owner.getFrameTime() : 0L;
                long drawStartNs = measure ? System.nanoTime() : 0L;
                RenderingState rs = owner.draw(canvas);
                if (measure) {
                    onDanmakuFrameRendered(rs, System.nanoTime(),
                            SystemClock.currentThreadTimeMillis(), drawStartNs, frameTimeMs, sourceTimeMs);
                }
                if (mShowFps) {
                    if (mDrawTimes == null)
                        mDrawTimes = new LinkedList<Long>();
                    String fps = String.format(Locale.getDefault(),
                            "fps %.2f,time:%d s,cache:%d,miss:%d", fps(), getCurrentTime() / 1000,
                            rs.cacheHitCount, rs.cacheMissCount);
                    DrawHelper.drawFPS(canvas, fps);
                }
            }
        }
        mRequestRender = false;
        unlockCanvasAndPost();
        if (diagnose) {
            long tDraw = SystemClock.uptimeMillis() - tStart;
            if (tDraw > 100) DiagLogger.diag("Danmaku", "onDrawCost=" + tDraw + "ms visible=" + mDanmakuVisible);
        }
    }

    /** Optional per-frame hook for renderer diagnostics; the default path does no accounting. */
    protected void onDanmakuFrameRendered(RenderingState state, long frameNs, long threadTimeMs,
                                          long drawStartNs, long frameTimeMs, long sourceTimeMs) {
    }

    public boolean usesVideoClockFramePacing() {
        // Keep the established pacing: the experimental policy regressed the dense View path.
        return false;
    }

    public boolean usesCacheCatchUp() {
        return false;
    }

    public boolean usesExactCacheIndex() {
        return false;
    }

    public boolean usesDrawAcknowledgement() {
        return false;
    }

    public boolean usesBackgroundCacheThread() {
        return isHardwareAccelerated();
    }

    public boolean usesBatchedViewCache() {
        return false;
    }

    public boolean usesOffscreenCanvasDrawing() { return false; }

    protected void onOffscreenFramePresented(long sequence, long frameNs, long sourceTimeMs) { }

    public boolean usesDisplayPriorityUpdateThread() {
        return false;
    }

    protected boolean shouldMeasureDanmakuFrames() {
        return false;
    }
    
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (handler != null) {
            handler.notifyDispSizeChanged(right - left, bottom - top);
        }
        isSurfaceCreated = true;
    }

    public void toggle() {
        if (isSurfaceCreated) {
            if (handler == null)
                start();
            else if (handler.isStop()) {
                resume();
            } else
                pause();
        }
    }

    @Override
    public void pause() {
        if (handler != null)
            handler.pause();
    }

    @Override
    public void resume() {
        if (handler != null && handler.isPrepared())
            handler.resume();
        else if (handler == null) {
            restart();
        }
    }
    
    @Override
    public boolean isPaused() {
        if(handler != null) {
            return handler.isStop();
        }
        return false;
    }

    public void restart() {
        stop();
        start();
    }

    @Override
    public void start() {
        start(0);
    }

    @Override
    public void start(long postion) {
        if (handler == null) {
            prepare();
        }else{
            handler.removeCallbacksAndMessages(null);
        }
        handler.obtainMessage(DrawHandler.START, postion).sendToTarget();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (null != mTouchHelper) {
            mTouchHelper.onTouchEvent(event);
        }

        return super.onTouchEvent(event);
    }

    public void seekTo(Long ms) {
        if(handler != null){
            handler.seekTo(ms);
        }
    }


    public void enableDanmakuDrawingCache(boolean enable) {
        mEnableDanmakuDrwaingCache = enable;
    }

    @Override
    public boolean isDanmakuDrawingCacheEnabled() {
        return mEnableDanmakuDrwaingCache;
    }

    @Override
    public boolean isViewReady() {
        return isSurfaceCreated;
    }

    @Override
    public View getView() {
        return this;
    }
      
    @Override
    public void show() {
        showAndResumeDrawTask(null);
    }
    
    @Override
    public void showAndResumeDrawTask(Long position) {
        mDanmakuVisible = true;
        mClearFlag = false;
        if (handler == null) {
            return;
        }
        handler.showDanmakus(position);
    }

    @Override
    public void hide() {
        mDanmakuVisible = false;
        if (handler == null) {
            return;
        }
        handler.hideDanmakus(false);
    }
    
    @Override
    public long hideAndPauseDrawTask() {
        mDanmakuVisible = false;
        if (handler == null) {
            return 0;
        }
        return handler.hideDanmakus(true);
    }

    @Override
    public void clear() {
        if (!isViewReady()) {
            return;
        }
        if (!mDanmakuVisible || Thread.currentThread().getId() == mUiThreadId) {
            mClearFlag = true;
            postInvalidateCompat();
        } else {
            lockCanvasAndClear();
        }
    }

    @Override
    public boolean isShown() {
        return mDanmakuVisible && super.isShown();
    }

    @Override
    public void setDrawingThreadType(int type) {
        mDrawingThreadType  = type;
    }

    @Override
    public long getCurrentTime() {
        if (handler != null) {
            return handler.getCurrentTime();
        }
        return 0;
    }

    @Override
    @SuppressLint("NewApi")
    public boolean isHardwareAccelerated() {
        if (getSdkInt() < 11) {
            return false;
        }
        try {
            java.lang.reflect.Field attachField = android.view.View.class.getDeclaredField("mAttachInfo");
            attachField.setAccessible(true);
            Object attachInfo = attachField.get(this);
            if (attachInfo != null) {
                java.lang.reflect.Field hwField =
                        attachInfo.getClass().getDeclaredField("mHardwareAccelerated");
                hwField.setAccessible(true);
                return hwField.getBoolean(attachInfo);
            }
        } catch (Throwable t) {
        }
        // if 个别 ROM 改了 AttachInfo 字段名时，向上找到未重写该方法的装饰根代查。
        // （mHardwareAccelerated 是窗口级标志，任意挂在同一窗口的非 DanmakuView 结果一致。）
        try {
            android.view.View p = (android.view.View) getParent();
            android.view.View root = null;
            while (p != null) {
                root = p;
                p = p.getParent() instanceof android.view.ViewGroup
                        ? (android.view.View) ((android.view.ViewGroup) p.getParent()) : null;
            }
            if (root != null) {
                java.lang.reflect.Method m = android.view.View.class.getMethod("isHardwareAccelerated");
                return ((Boolean) m.invoke(root)).booleanValue();
            }
        } catch (Throwable t) {
        }
        return false;
    }

    @Override
    public void clearDanmakusOnScreen() {
        if (handler != null) {
            handler.clearDanmakusOnScreen();
        }
    }

    @Override
    public void clearCache() {
        if (handler != null) {
            handler.clearCache();
        }
    }

    @Override
    public void setOnDanmakuClickListener(OnDanmakuClickListener listener) {
        mOnDanmakuClickListener = listener;
        setClickable(null != listener);
    }

    @Override
    public OnDanmakuClickListener getOnDanmakuClickListener() {
        return mOnDanmakuClickListener;
    }

}
