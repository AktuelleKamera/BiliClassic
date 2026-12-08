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

package master.flame.danmaku.controller;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import master.flame.danmaku.danmaku.model.AbsDisplayer;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.GlobalFlagValues;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.android.AndroidDisplayer;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.model.android.DanmakuGlobalConfig;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.parser.DanmakuFactory;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;
import master.flame.danmaku.danmaku.util.AndroidUtils;
import master.flame.danmaku.ui.widget.DanmakuView;
import master.flame.danmaku.util.DanmakuCompat;
import tv.cjump.jni.DeviceUtils;

public class DrawHandler extends Handler implements DanmakuCompat.FrameListener {

    public interface Callback {
        public void prepared();

        public void updateTimer(DanmakuTimer timer);
    }

    /**
     * 外部时钟（由 App 注入）：返回弹幕时间轴当前时间（ms）。
     * 注入后弹幕时间轴直接跟随该时钟（通常是视频播放位置），从而跟随倍速 / 暂停 / 拖动；
     * 未注入时退回内部墙钟（1x）。
     */
    public interface Clock {
        long getCurrentTime();
    }

    public static final int START = 1;

    public static final int UPDATE = 2;

    public static final int RESUME = 3;

    public static final int SEEK_POS = 4;

    public static final int PREPARE = 5;

    private static final int QUIT = 6;

    private static final int PAUSE = 7;
    
    private static final int SHOW_DANMAKUS = 8;
    
    private static final int HIDE_DANMAKUS = 9;

    private static final int NOTIFY_DISP_SIZE_CHANGED = 10;
    
    private static final int NOTIFY_RENDERING = 11;

    private static final int UPDATE_WHEN_PAUSED = 12;

    private static final int CLEAR_DANMAKUS_ON_SCREEN = 13;

    private static final int CLEAR_CACHE = 14;

    private static final long INDEFINITE_TIME = 10000000;

    private long pausedPosition = 0;

    private boolean quitFlag = true;

    private long mTimeBase;

    private Clock mClock;

    private boolean mReady;

    private Callback mCallback;

    private DanmakuTimer timer = new DanmakuTimer();

    private BaseDanmakuParser mParser;

    public IDrawTask drawTask;

    private IDanmakuViewController mDanmakuView;

    private boolean mDanmakusVisible = true;

    private AbsDisplayer<Canvas> mDisp;

    private final RenderingState mRenderingState = new RenderingState();

    @SuppressLint("Deprecated")
    private int mSkipFrames;

    private static final int MAX_RECORD_SIZE = 500;

    private final FrameTimeHistory mDrawTimes = new FrameTimeHistory(MAX_RECORD_SIZE);

    private UpdateThread mThread;

    private boolean mUpdateInNewThread;


    private final boolean mThreadConfined;

    private DanmakuContext mDanmakuContext = DanmakuContext.legacy();

    // vsync 帧驱动（API≥16 且高刷屏时启用）：帧回调来自 Choreographer，
    // 帧时机与屏幕刷新天然对齐；null 表示当前设备回落到旧节拍模式。
    private DanmakuCompat.FrameTick mFrameTick;

    // 是否启用 Choreographer vsync 驱动；在 PREPARE（DrawHandler 线程）时判定。
    // FrameTick 构造失败（无 Looper 等）时回落 false。
    private boolean mUseChoreographer;

    // 设备刷新率（Hz），ensureFrameTick 时测定；检测失败时回落 60。
    private float mDeviceRefreshRate = 60f;

    private static int sSdkInt = -1;

    private long mCordonTime = 30;
    
    @SuppressWarnings("unused")
    private long mCordonTime2 = 60;

    private long mFrameUpdateRate = 16;

    @SuppressWarnings("unused")
    private long mThresholdTime;

    private long mLastDeltaTime;

    // 应用内诊断：每 30 帧记录一次绘制耗时（无需 adb，供卡顿排查）。
    // 卡顿时帧率极低（几帧/秒），间隔太大（如 200 帧）要等几十秒才有一条，难捕获。
    private int mDiagFrameCount;
    private static final int DIAG_FRAME_INTERVAL = 30;

    private void diagDraw(long drawMs) {
        if (!master.flame.danmaku.util.DiagLogger.hasSink()) return;
        // 是否写文件由 sink（App 层注入的 LogFileUtil）自行判断，
        // 这里不依赖 DiagLogger.enabled 开关，避免两套开关不同步导致抓不到日志
        mDiagFrameCount++;
        // 首帧写一次（确认 diagDraw 被调用），之后每 30 帧写一次（卡顿采样）
        if (mDiagFrameCount == 1 || mDiagFrameCount % DIAG_FRAME_INTERVAL == 0) {
            master.flame.danmaku.util.DiagLogger.diag("Danmaku",
                    "drawMs=" + drawMs
                            + " renderMs=" + mRenderingState.consumingTime
                            + " updateNewThread=" + mUpdateInNewThread
                            + " visible=" + mDanmakusVisible
                            + " rate=" + mFrameUpdateRate);
        }
        // 额外：drawMs 明显偏大（>200ms）时单独记录，避免卡顿被采样间隔漏掉
        if (drawMs > 200) {
            long maxMem = Runtime.getRuntime().maxMemory() / 1024 / 1024;
            long usedMem = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024 / 1024;
            master.flame.danmaku.util.DiagLogger.diag("Danmaku",
                    "SLOW drawMs=" + drawMs
                            + " frame=" + mDiagFrameCount
                            + " memUsed=" + usedMem + "/" + maxMem + "MB");
        }
    }

    private boolean mInSeekingAction;

    private long mRemainingTime;

    private boolean mInSyncAction;

    private boolean mInWaitingState;

    private boolean mIdleSleep;

    private final boolean mPaceVideoClockView;
    private final boolean mDisplayPriorityUpdateThread;

    public DrawHandler(Looper looper, IDanmakuViewController view, boolean danmakuVisibile) {
        this(looper, view, danmakuVisibile, false);
    }

    public DrawHandler(Looper looper, IDanmakuViewController view, boolean danmakuVisibile,
                       boolean threadConfined) {
        super(looper);
        mThreadConfined = threadConfined;
        mPaceVideoClockView = getSdkInt() >= 19 && view instanceof DanmakuView
                && ((DanmakuView) view).usesVideoClockFramePacing();
        mDisplayPriorityUpdateThread = getSdkInt() >= 19 && view instanceof DanmakuView
                && ((DanmakuView) view).usesDisplayPriorityUpdateThread();
        mUpdateInNewThread = Runtime.getRuntime().availableProcessors() > 3;
        mIdleSleep = !DeviceUtils.isProblemBoxDevice();
        bindView(view);
        if(danmakuVisibile){
            showDanmakus(null);
        }else{
            hideDanmakus(false);
        }
        mDanmakusVisible = danmakuVisibile;
    }

    private void bindView(IDanmakuViewController view) {
        this.mDanmakuView = view;
    }

    /**
     * 帧驱动模式判定与 FrameTick 构造（PREPARE 时在 DrawHandler 线程调用）。
     * Choreographer 驱动的启用条件（全部满足）：
     *  - API≥16（FrameTick 类含 API 16 API，低版本不加载，防 VerifyError）
     *  - 屏幕刷新率 > 60Hz（60Hz 及以下维持旧节拍，行为与历史版本一致）
     * 任一不满足回落旧模式，老设备零行为变化。
     */
    private void ensureFrameTick() {
        if (mFrameTick != null) {
            return;
        }
        mDeviceRefreshRate = getDeviceRefreshRate(
                mDanmakuView != null ? mDanmakuView.getContext() : null);
        boolean apiSupportsChoreographer = getSdkInt() >= 16;
        boolean highRefresh = mDanmakuContext.isRefreshRateAware() && mDeviceRefreshRate > 60f;
        byte updateMethod = mDanmakuContext.getUpdateMethod();
        if (updateMethod == DanmakuContext.UPDATE_METHOD_AUTO) {
            mUpdateInNewThread = Runtime.getRuntime().availableProcessors() > 3;
            mUseChoreographer = apiSupportsChoreographer && highRefresh;
        } else if (updateMethod == DanmakuContext.UPDATE_METHOD_NEW_THREAD) {
            mUpdateInNewThread = true;
            mUseChoreographer = false;
        } else if (updateMethod == DanmakuContext.UPDATE_METHOD_HANDLER) {
            mUpdateInNewThread = false;
            mUseChoreographer = false;
        } else {
            // Explicit Choreographer mode is the modern default. On API<16 or when high-refresh
            // timing is disabled for a >60Hz display, preserve the old CPU-count fallback.
            mUseChoreographer = apiSupportsChoreographer
                    && (mDeviceRefreshRate <= 60f || mDanmakuContext.isRefreshRateAware());
            mUpdateInNewThread = !mUseChoreographer
                    && Runtime.getRuntime().availableProcessors() > 3;
        }
        if (mUseChoreographer) {
            try {
                mFrameTick = new DanmakuCompat.FrameTick(this);
            } catch (Throwable t) {
                mFrameTick = null;
                mUseChoreographer = false;
                mUpdateInNewThread = Runtime.getRuntime().availableProcessors() > 3;
                mDeviceRefreshRate = 60f;
            }
        } else {
            mFrameTick = null;
            mUseChoreographer = false;
        }
        if (mThreadConfined && !mUseChoreographer) mUpdateInNewThread = false;
    }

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

    /** Choreographer vsync 回调：只发 UPDATE 消息，绘制在 DrawHandler 线程同步执行。 */
    @Override
    public void onFrame(long frameTimeNanos) {
        sendEmptyMessage(UPDATE);
    }

    /**
     * 读取设备屏幕刷新率（Hz）。Display.getRefreshRate 为 API 14 新增，工程 minSdk 9，
     * 因此用反射调用（init 时一次性调用，无每帧开销）；任何异常回落 60Hz。
     * 返回值恒 > 0，供后续 1000/rate 换算帧间隔使用。
     */
    private static float getDeviceRefreshRate(Context context) {
        float rate = 60f;
        try {
            Display display = null;
            if (context != null) {
                Object wm = context.getSystemService(Context.WINDOW_SERVICE);
                if (wm instanceof WindowManager) {
                    display = ((WindowManager) wm).getDefaultDisplay();
                }
            }
            if (display == null) {
                return rate;
            }
            java.lang.reflect.Method m = Display.class.getMethod("getRefreshRate");
            Object result = m.invoke(display);
            if (result instanceof Float) {
                float r = (Float) result;
                if (r >= 30f && r <= 360f) {
                    rate = r;
                }
            }
        } catch (Throwable t) {
            // API<14 或 ROM 异常：回落 60Hz
        }
        return rate;
    }

    public void setParser(BaseDanmakuParser parser) {
        mParser = parser;
    }

    public void setCallback(Callback cb) {
        mCallback = cb;
    }

    public void setClock(Clock clock) {
        mClock = clock;
    }

    public void setDanmakuContext(DanmakuContext context) {
        mDanmakuContext = context != null ? context : DanmakuContext.legacy();
    }

    public void quit() {
        sendEmptyMessage(QUIT);
    }

    public void quit(Runnable cleanup) {
        obtainMessage(QUIT, cleanup).sendToTarget();
    }

    public boolean isStop() {
        return quitFlag;
    }

    @Override
    public void handleMessage(Message msg) {
        int what = msg.what;
        switch (what) {
            case PREPARE:
                if (mParser == null || !mDanmakuView.isViewReady()) {
                    sendEmptyMessageDelayed(PREPARE, 100);
                } else {
                    // FrameTick 持有本线程的 Choreographer，必须在此线程构造
                    ensureFrameTick();
                    prepare(new Runnable() {
                        @Override
                        public void run() {
                            mReady = true;
                            if (mCallback != null) {
                                mCallback.prepared();
                            }
                        }
                    });
                }
                break;
            case SEEK_POS:
            case START:
                Long position = (Long) msg.obj;
                pausedPosition = position != null ? position : 0L;
                if (what == SEEK_POS) {
                    quitFlag = true;
                    quitUpdateThread();
                    removeFrameCallback();
                    removeMessages(UPDATE);
                    timer.update(pausedPosition);
                    if (drawTask != null) drawTask.seek(pausedPosition);
                }
                // Resume in this message, never behind a later PAUSE.
            case RESUME:
                quitFlag = false;
                if (mReady) {
                    mRenderingState.reset();
                    mDrawTimes.clear();
                    mTimeBase = System.currentTimeMillis() - pausedPosition;
                    timer.update(pausedPosition);
                    sendEmptyMessage(UPDATE);
                    drawTask.start();
                    notifyRendering();
                    mInSeekingAction = false;
                } else {
                    sendEmptyMessageDelayed(RESUME, 100);
                }
                break;
            case UPDATE:
                if (mUseChoreographer) {
                    updateInChoreographer();
                } else if (mUpdateInNewThread && !mThreadConfined) {
                    updateInNewThread();
                } else {
                    updateInCurrentThread();
                }
                break;
            case NOTIFY_DISP_SIZE_CHANGED:
                DanmakuFactory.notifyDispSizeChanged(mDisp);
                Boolean updateFlag = (Boolean) msg.obj;
                if(updateFlag != null && updateFlag){
                    GlobalFlagValues.updateMeasureFlag();
                }
                break;
            case SHOW_DANMAKUS:
                Long start = (Long) msg.obj;
                if(drawTask != null) {
                    if (start == null) {
                        timer.update(getCurrentTime());
                        drawTask.requestClear();
                    } else {
                        drawTask.start();
                        drawTask.seek(start);
                        drawTask.requestClear();
                        obtainMessage(START, start).sendToTarget();
                    }
                }
                mDanmakusVisible = true;
                if(quitFlag && mDanmakuView != null) {
                    mDanmakuView.drawDanmakus(); 
                }
                notifyRendering();
                break;
            case HIDE_DANMAKUS:
                mDanmakusVisible = false;
                if (mDanmakuView != null) {
                    mDanmakuView.clear();
                }
                if(this.drawTask != null) {
                    this.drawTask.requestClear();
                    this.drawTask.requestHide();
                }
                Boolean quitDrawTask = (Boolean) msg.obj;
                if (quitDrawTask && this.drawTask != null) {
                    this.drawTask.quit();
                }
                if (!quitDrawTask) {
                    break;
                }
            case PAUSE:
                removeMessages(UPDATE);
            case QUIT:
                if (what == QUIT) {
                    removeCallbacksAndMessages(null);
                }
                quitFlag = true;
                syncTimerIfNeeded();
                mSkipFrames = 0;
                if (mThread != null) {
                    notifyRendering();
                    quitUpdateThread();
                }
                // PAUSE 与 QUIT 共享段：注销 vsync 回调（覆盖直接 quit() 不经过
                // PAUSE 的路径）。FrameTick 仅在本线程使用，无跨线程问题。
                removeFrameCallback();
                pausedPosition = timer.currMillisecond;
                if (what == QUIT){
                    if (msg.obj instanceof Runnable) ((Runnable) msg.obj).run();
                    if (this.drawTask != null){
                        this.drawTask.quit();
                    }
                    if (mParser != null) {
                        mParser.release();
                    }
                    if (this.getLooper() != Looper.getMainLooper())
                        this.getLooper().quit();
                }
                break;
            case NOTIFY_RENDERING:
                notifyRendering();
                break;
            case UPDATE_WHEN_PAUSED:
                if (quitFlag && mDanmakuView != null) {
                    drawTask.requestClear();
                    mDanmakuView.drawDanmakus();
                    notifyRendering();
                }
                break;
            case CLEAR_DANMAKUS_ON_SCREEN:
                if (drawTask != null) {
                    drawTask.clearDanmakusOnScreen(getCurrentTime());
                }
                break;
            case CLEAR_CACHE:
                if (drawTask != null) {
                    drawTask.clearCache();
                    drawTask.clearDanmakusOnScreen(getCurrentTime());
                }
                break;
        }
    }

    /**
     * 注销 vsync 回调（PAUSE/QUIT 与空闲休眠路径调用）。
     * FrameTick 仅在带 Looper 的 DrawHandler 线程上构造/注销，无跨线程问题。
     */
    private void removeFrameCallback() {
        if (mFrameTick != null) {
            mFrameTick.remove();
        }
    }

    private void quitUpdateThread() {
        if (mThread != null) {
            synchronized (drawTask) {
                drawTask.notifyAll();
            }
            // UpdateThread 是自定义 Thread 子类，quit() 是它自己的方法（非 API 18 的 HandlerThread.quit()）
            mThread.quit();
            // notifyAll 存在丢失通知的竞态（线程在设置 mInWaitingState 后、进入
            // drawTask.wait() 前，通知已被消费掉），此时线程会永久阻塞在 wait()。
            // interrupt() 可打破该等待并让其在下一次循环退出。
            mThread.interrupt();
            try {
                mThread.join(500);
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
            mThread = null;
        }
    }

    /**
     * Choreographer vsync 驱动的帧循环（API≥16 且高刷屏启用）。
     * 与自驱动模式的差异：帧时机由屏幕 vsync 决定（120Hz 屏上每 8.33ms 一帧），
     * 不再用 sendEmptyMessage(Delayed) 节拍；时间推进仍走 syncTimer 平滑分摊，
     * 弹幕时钟按真实帧间隔推进，高刷屏上动画步长自动变小、不再 60fps 封顶。
     * Choreographer 帧回调是一次性的，须在每帧开头重新注册保证循环不断流。
     */
    private void updateInChoreographer() {
        if (quitFlag || mFrameTick == null) {
            return;
        }
        // 同一 vsync 内可能堆积多条 UPDATE（帧回调与 notifyRendering 同时触发）：
        // 只处理一条，避免重复绘制与重复 post 引发回调级联
        removeMessages(UPDATE);
        // 先注册下一帧再干活：d<0、空闲休眠等 early-return 路径不断流；
        // 进入等待态时由 waitRendering 前的 removeFrameCallback 取消已注册回调
        mFrameTick.post();
        // 注意：本工程的 mTimeBase/syncTimer 均基于 currentTimeMillis（非上游的
        // uptimeMillis），帧循环时钟源必须与其一致，否则弹幕时间轴偏移开机时长
        long startMS = System.currentTimeMillis();
        long d = syncTimer(startMS);
        if (d < 0) {
            // 计时超前（时钟回拨/seek 抖动）：本帧跳过绘制，等下一 vsync
            return;
        }
        d = mDanmakuView.drawDanmakus();
        diagDraw(d);
        if (d > mCordonTime2) {
            // 绘制耗时异常（通常是 DanmakuView 等待 UI 线程）：
            // 立即补齐时钟并重置渲染耗时统计，避免平滑分摊把延迟摊到后续帧
            if (!usesVideoClockViewPacing()) timer.add(d);
            mDrawTimes.clear();
        }
        if (!mDanmakusVisible) {
            removeFrameCallback();
            waitRendering(INDEFINITE_TIME);
            return;
        } else if (mRenderingState.nothingRendered && mIdleSleep) {
            long dTime = mRenderingState.endTime - timer.currMillisecond;
            if (dTime > 500) {
                removeFrameCallback();
                waitRendering(dTime - 10);
                return;
            }
        }
    }

    private void updateInCurrentThread() {
        if (quitFlag) {
            return;
        }
        long startMS = System.currentTimeMillis();
        long d = syncTimer(startMS);
        if (d < 0) {
            removeMessages(UPDATE);
            sendEmptyMessageDelayed(UPDATE, 60 - d);
            return;
        }
        d = mDanmakuView.drawDanmakus();
        diagDraw(d);
        removeMessages(UPDATE);
        if (!mDanmakusVisible) {
            waitRendering(INDEFINITE_TIME);
            return;
        } else if (mRenderingState.nothingRendered && mIdleSleep) {
            long dTime = mRenderingState.endTime - timer.currMillisecond;
            if (dTime > 500) {
                waitRendering(dTime - 10);
                return;
            }
        }

        if (d < mFrameUpdateRate) {
            sendEmptyMessageDelayed(UPDATE, mFrameUpdateRate - d);
            return;
        }
        sendEmptyMessage(UPDATE);
    }

    private void updateInNewThread() {
        if (mThread != null) {
            return;
        }
        mThread = new UpdateThread("DFM Update") {
            @Override
            public void run() {
                if (mDisplayPriorityUpdateThread) {
                    try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); }
                    catch (Throwable ignored) {}
                }
                long lastTime = System.currentTimeMillis();
                long dTime = 0;
                while (!isQuited() && !quitFlag) {
                    long startMS = System.currentTimeMillis();
                    dTime = System.currentTimeMillis() - lastTime;
                    long diffTime = mFrameUpdateRate - dTime;
                    if (diffTime > 1) {
                        SystemClock.sleep(diffTime > 4 ? diffTime - 2 : 1);
                        continue;
                    }
                    lastTime = startMS;
                    long d = syncTimer(startMS);
                    if (d < 0) {
                        SystemClock.sleep(60 - d);
                        continue;
                    }
                    d = mDanmakuView.drawDanmakus();
                    diagDraw(d);
                    if (!mDanmakusVisible) {
                        waitRendering(INDEFINITE_TIME);
                    } else if (mRenderingState.nothingRendered && mIdleSleep) {
                        dTime = mRenderingState.endTime - timer.currMillisecond;
                        if (dTime > 500) {
                            notifyRendering();
                            waitRendering(dTime - 10);
                        }
                    }
                }
            }
        };
        mThread.start();
    }

    private final long syncTimer(long startMS) {
        if (mInSeekingAction || mInSyncAction) {
            return 0;
        }
        mInSyncAction = true;
        long d = 0;
        // 时钟存在时用视频位置，否则用内部墙钟；下方平滑推进逻辑照旧，
        // 这样既跟随倍速（视频位置的推进速率），又不会因位置粒度粗而抖动
        long time = (mClock != null) ? mClock.getCurrentTime() : (startMS - mTimeBase);
        if (usesVideoClockViewPacing()) {
            // The previous frame's completion interval includes UI scheduling time.
            // Using it as media progression feeds missed vsyncs back into the clock.
            // Explicit start/seek already initialize timer on the new timeline.
            long current = timer.currMillisecond;
            d = Math.max(0L, time - current);
            timer.update(current + d);
            mRemainingTime = 0;
        } else if (!mDanmakusVisible || mRenderingState.nothingRendered || mInWaitingState) {
            timer.update(time);
            mRemainingTime = 0;
        } else {
            long gapTime = time - timer.currMillisecond;
            long averageTime = Math.max(mFrameUpdateRate, mDrawTimes.average());
            if (gapTime > 2000 || mRenderingState.consumingTime > mCordonTime || averageTime > mCordonTime) {
                d = gapTime;
                gapTime = 0;
            } else {
                d = averageTime + gapTime / mFrameUpdateRate;
                d = Math.max(mFrameUpdateRate, d);
                d = Math.min(mCordonTime, d);
                long a = d - mLastDeltaTime;
                long jitterLow = Math.max(1, mFrameUpdateRate * 3 / 16);
                long jitterHigh = Math.max(jitterLow + 1, mFrameUpdateRate * 8 / 16);
                if (a > jitterLow && a < jitterHigh
                        && mLastDeltaTime >= mFrameUpdateRate && mLastDeltaTime <= mCordonTime) {
                    d = mLastDeltaTime;
                }
                gapTime -= d;
                mLastDeltaTime = d;
            }
            mRemainingTime = gapTime;
            timer.add(d);
//            Log.e("DrawHandler", time+"|d:" + d  + "RemaingTime:" + mRemainingTime + ",gapTime:" + gapTime + ",rtim:" + mRenderingState.consumingTime + ",average:" + averageTime);
        }
        if (mCallback != null) {
            mCallback.updateTimer(timer);
        }
        mInSyncAction = false;
        return d;
    }

    private boolean usesVideoClockViewPacing() {
        return mPaceVideoClockView && mClock != null;
    }

    public long getFrameTime() {
        return timer.currMillisecond;
    }

    public long getFrameSourceTime() {
        return mClock != null ? mClock.getCurrentTime() : getFrameTime();
    }

    
    private void syncTimerIfNeeded() {
        if (mInWaitingState) {
            syncTimer(System.currentTimeMillis());
        }
    }
    
    private void initRenderingConfigs() {
        // AUTO 及其 legacy 行为下按刷新率适配帧间隔；现代显式 Context 可关闭此项。
        // 帧间隔向下取整，确保 syncTimer 的推进下限不高于真实 vsync 间隔。
        long averageFrameConsumingTime = 16;
        if (mDanmakuContext.isRefreshRateAware() && mDeviceRefreshRate > 60f) {
            long frameMs = (long) (1000f / mDeviceRefreshRate);
            averageFrameConsumingTime = Math.max(4, Math.min(16, frameMs));
        }
        mCordonTime = Math.max(33, (long) (averageFrameConsumingTime * 2.5f));
        mCordonTime2 = mCordonTime * 2;
        mFrameUpdateRate = averageFrameConsumingTime;
        mThresholdTime = mFrameUpdateRate + 3;
    }

    private void prepare(final Runnable runnable) {
        if (drawTask == null) {
            drawTask = createDrawTask(mDanmakuView.isDanmakuDrawingCacheEnabled(), timer,
                    mDanmakuView.getContext(), mDanmakuView.getWidth(), mDanmakuView.getHeight(),
                    mDanmakuView.isHardwareAccelerated(), new IDrawTask.TaskListener() {
                        @Override
                        public void ready() {
                            initRenderingConfigs();
                            runnable.run();
                        }

                        @Override
                        public void onDanmakuAdd(BaseDanmaku danmaku) {
                            obtainMessage(NOTIFY_RENDERING).sendToTarget();
                        }

                        @Override
                        public void onDanmakuConfigChanged() {
                            if (quitFlag && mDanmakusVisible) {
                                obtainMessage(UPDATE_WHEN_PAUSED).sendToTarget();
                            }
                        }
                    });
        } else {
            runnable.run();
        }
    }

    public boolean isPrepared() {
        return mReady;
    }

    private IDrawTask createDrawTask(boolean useDrwaingCache, DanmakuTimer timer, Context context,
            int width, int height, boolean isHardwareAccelerated,
            IDrawTask.TaskListener taskListener) {
        mDisp = new AndroidDisplayer();
        mDisp.setSize(width, height);
        DisplayMetrics displayMetrics = context.getResources().getDisplayMetrics();
        int densityDpi = 160;
        try {
            java.lang.reflect.Field f = DisplayMetrics.class.getField("densityDpi");
            densityDpi = f.getInt(displayMetrics);
        } catch (Throwable t) {
        }
        mDisp.setDensities(displayMetrics.density, densityDpi,
                displayMetrics.scaledDensity);
        mDisp.resetSlopPixel(DanmakuGlobalConfig.DEFAULT.scaleTextSize);
        mDisp.setHardwareAccelerated(isHardwareAccelerated);

        boolean batchViewCache = isHardwareAccelerated && mDanmakuView instanceof DanmakuView
                && ((DanmakuView) mDanmakuView).usesBatchedViewCache();
        boolean catchUpCache = getSdkInt() >= 19 && isHardwareAccelerated && mDanmakuView instanceof DanmakuView
                && ((DanmakuView) mDanmakuView).usesCacheCatchUp();
        boolean indexViewCache = getSdkInt() >= 19 && isHardwareAccelerated && mDanmakuView instanceof DanmakuView
                && ((DanmakuView) mDanmakuView).usesExactCacheIndex();
        boolean backgroundCacheThread = isHardwareAccelerated && mDanmakuView instanceof DanmakuView
                && ((DanmakuView) mDanmakuView).usesBackgroundCacheThread();
        IDrawTask task = useDrwaingCache ? new CacheManagingDrawTask(timer, mDisp,
                 taskListener, 1024 * 1024 * AndroidUtils.getMemoryClass(context) / 3,
                 batchViewCache, catchUpCache, indexViewCache, backgroundCacheThread, mThreadConfined)
                : new DrawTask(timer, mDisp, taskListener);
            task.setParser(mParser);
            task.prepare();
        obtainMessage(NOTIFY_DISP_SIZE_CHANGED, false).sendToTarget();
        return task;
    }

    public void seekTo(Long ms) {
        mInSeekingAction = true;
        removeMessages(DrawHandler.UPDATE);
        removeMessages(DrawHandler.RESUME);
        removeMessages(DrawHandler.SEEK_POS);
        obtainMessage(DrawHandler.SEEK_POS, ms).sendToTarget();
    }

    public void addDanmaku(BaseDanmaku item) {
        if (drawTask != null) {
            item.setTimer(timer);
            drawTask.addDanmaku(item);
            obtainMessage(NOTIFY_RENDERING).sendToTarget();
        }
    }

    public void resume() {
        sendEmptyMessage(DrawHandler.RESUME);
    }

    public void prepare() {
        sendEmptyMessage(DrawHandler.PREPARE);
    }

    public void pause() {
        syncTimerIfNeeded();
        sendEmptyMessage(DrawHandler.PAUSE);
    }

    public void showDanmakus(Long position) {
        if (mDanmakusVisible)
            return;
        removeMessages(SHOW_DANMAKUS);
        removeMessages(HIDE_DANMAKUS);
        obtainMessage(SHOW_DANMAKUS, position).sendToTarget();
    }

    public long hideDanmakus(boolean quitDrawTask) {
        if (!mDanmakusVisible)
            return timer.currMillisecond;
        removeMessages(SHOW_DANMAKUS);
        removeMessages(HIDE_DANMAKUS);
        obtainMessage(HIDE_DANMAKUS, quitDrawTask).sendToTarget();
        return timer.currMillisecond;
    }

    public boolean getVisibility() {
        return mDanmakusVisible;
    }

    public RenderingState draw(Canvas canvas) {
        if (drawTask == null)
            return mRenderingState;
        mDisp.setExtraData(canvas);
        mRenderingState.set(drawTask.draw(mDisp));
        recordRenderingTime();
        return mRenderingState;
    }
    
    public RenderingState drawBitmaps(AndroidDisplayer.BitmapTarget target, int width, int height) {
        if (drawTask == null) return mRenderingState;
        AndroidDisplayer displayer = (AndroidDisplayer) mDisp;
        displayer.setBitmapTarget(target, width, height);
        try {
            mRenderingState.set(drawTask.draw(displayer));
            recordRenderingTime();
            return mRenderingState;
        } finally {
            displayer.setBitmapTarget(null, width, height);
        }
    }

    public RenderingState drawOpeningBitmaps(AndroidDisplayer.BitmapTarget target, int width, int height,
                                              long position) {
        // Equality is outside the DFM visibility interval, so sample just inside it.
        // This runs on the owning Looper before START; it does not start the clock.
        timer.update(position + 1);
        return drawBitmaps(target, width, height);
    }

    private void notifyRendering() {
        if (!mInWaitingState) {
            return;
        }
        if(drawTask != null) {
            drawTask.requestClear();
        }
        mSkipFrames = 0;
        // Choreographer 模式没有独立 Update 线程，唤醒必须走 UPDATE 消息
        // （mUpdateInNewThread 分支的 drawTask.notifyAll() 会通知到无人等待的锁，
        //   循环永久停摆），因此即使多核设备也强制走消息分支。
        if (mUpdateInNewThread && !mUseChoreographer) {
            mDrawTimes.clear();
            synchronized (drawTask) {
                drawTask.notifyAll();
            }
        } else {
            mDrawTimes.clear();
            removeMessages(UPDATE);
            sendEmptyMessage(UPDATE);
        }
        mInWaitingState = false;
    }
        
    private void waitRendering(long dTime) {
        mRenderingState.sysTime = System.currentTimeMillis();
        mInWaitingState = true;
        // 与 notifyRendering 对称：Choreographer 模式走消息分支（定时 NOTIFY_RENDERING
        // 醒来后发 UPDATE 重启帧循环），绝不能在 DrawHandler 线程上 drawTask.wait()——
        // 该线程还承担帧循环，阻塞后无人处理消息队列。
        if (mUpdateInNewThread && !mUseChoreographer) {
            try {
                synchronized (drawTask) {
                    if (dTime == INDEFINITE_TIME) {
                        drawTask.wait();
                    } else {
                        drawTask.wait(dTime);
                    }
                    sendEmptyMessage(NOTIFY_RENDERING);
                }
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        } else {
            if (dTime == INDEFINITE_TIME) {
                removeMessages(NOTIFY_RENDERING);
                removeMessages(UPDATE);
            } else {
                removeMessages(NOTIFY_RENDERING);
                removeMessages(UPDATE);
                sendEmptyMessageDelayed(NOTIFY_RENDERING, dTime);
            }
        }
    }

    private void recordRenderingTime() {
        mDrawTimes.add(System.currentTimeMillis());
    }
    
    public IDisplayer getDisplayer(){
        return mDisp;
    }

    public void notifyDispSizeChanged(int width, int height) {
        if (mDisp == null) {
            return;
        }
        if (mDisp.getWidth() != width || mDisp.getHeight() != height) {
            mDisp.setSize(width, height);
            obtainMessage(NOTIFY_DISP_SIZE_CHANGED, true).sendToTarget();
        }
    }

    public void removeAllDanmakus() {
        if (drawTask != null) {
            drawTask.removeAllDanmakus();
        }
    }

    public void removeAllLiveDanmakus() {
        if (drawTask != null) {
            drawTask.removeAllLiveDanmakus();
        }
    }

    public IDanmakus getCurrentVisibleDanmakus() {
        if (drawTask != null) {
            return drawTask.getVisibleDanmakusOnTime(getCurrentTime());
        }

        return null;
    }

    public long getCurrentTime() {
        if (quitFlag || !mInWaitingState) {
            return timer.currMillisecond - mRemainingTime;
        }
        return (mClock != null) ? mClock.getCurrentTime() : (System.currentTimeMillis() - mTimeBase);
    }

    public void clearDanmakusOnScreen() {
        obtainMessage(CLEAR_DANMAKUS_ON_SCREEN).sendToTarget();
    }

    public void clearCache() {
        obtainMessage(CLEAR_CACHE).sendToTarget();
    }

}
