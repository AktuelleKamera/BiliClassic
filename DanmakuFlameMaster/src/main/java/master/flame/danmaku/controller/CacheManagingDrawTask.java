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

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.SystemClock;

import master.flame.danmaku.danmaku.model.AbsDisplayer;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.IDanmakuIterator;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.IDrawingCache;
import master.flame.danmaku.danmaku.model.android.DanmakuGlobalConfig;
import master.flame.danmaku.danmaku.model.android.DanmakuGlobalConfig.DanmakuConfigTag;
import master.flame.danmaku.danmaku.model.android.AndroidDisplayer;
import master.flame.danmaku.danmaku.model.android.Danmakus;
import master.flame.danmaku.danmaku.model.android.DrawingCache;
import master.flame.danmaku.danmaku.model.android.DrawingCachePoolManager;
import master.flame.danmaku.danmaku.model.objectpool.Pool;
import master.flame.danmaku.danmaku.model.objectpool.Pools;
import master.flame.danmaku.danmaku.parser.DanmakuFactory;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;
import master.flame.danmaku.danmaku.util.DanmakuUtils;
import tv.cjump.jni.NativeBitmapFactory;

public class CacheManagingDrawTask extends DrawTask {

    private static final int MAX_CACHE_SCREEN_SIZE = 3;

    private int mMaxCacheSize = 2;

    private final boolean mBatchViewCache;
    private final boolean mCatchUpCache;
    private final boolean mIndexViewCache;
    private final boolean mBackgroundCacheThread;
    private final boolean mReadyBeforeCacheWarmup;

    private CacheManager mCacheManager;

    private DanmakuTimer mCacheTimer;
    
    private final Object mDrawingNotify = new Object();

    public CacheManagingDrawTask(DanmakuTimer timer, AbsDisplayer<?> disp,
            TaskListener taskListener, int maxCacheSize) {
        this(timer, disp, taskListener, maxCacheSize, false, false, false, false, false);
    }

    CacheManagingDrawTask(DanmakuTimer timer, AbsDisplayer<?> disp,
            TaskListener taskListener, int maxCacheSize, boolean batchViewCache, boolean catchUpCache,
            boolean indexViewCache, boolean backgroundCacheThread, boolean readyBeforeCacheWarmup) {
        super(timer, disp, taskListener);
        mBatchViewCache = batchViewCache;
        mCatchUpCache = catchUpCache;
        mIndexViewCache = indexViewCache;
        mBackgroundCacheThread = backgroundCacheThread;
        mReadyBeforeCacheWarmup = readyBeforeCacheWarmup;
        NativeBitmapFactory.loadLibs();
        mMaxCacheSize = maxCacheSize;
        if (NativeBitmapFactory.isInNativeAlloc()) {
            mMaxCacheSize = maxCacheSize * 2;
        }
        mCacheManager = new CacheManager(maxCacheSize, MAX_CACHE_SCREEN_SIZE);
    }

    @Override
    protected void initTimer(DanmakuTimer timer) {
        mTimer = timer;
        mCacheTimer = new DanmakuTimer();
        mCacheTimer.update(timer.currMillisecond);
    }

    @Override
    public void addDanmaku(BaseDanmaku danmaku) {
        super.addDanmaku(danmaku);
        if (mCacheManager == null)
            return;
        mCacheManager.addDanmaku(danmaku);
    }

    // 删除节流（上游 0.9.25 语义）：每 6 条移除才请求一次超时缓存清理，
    // 避免弹幕密集时清理消息风暴占满缓存线程消息队列。
    private int mRemainingCacheCount = 0;

    @Override
    protected void onDanmakuRemoved(BaseDanmaku danmaku) {
        super.onDanmakuRemoved(danmaku);
        if (mCacheManager != null) {
            if (++mRemainingCacheCount > 5) {  // control frequency (it does not require very precise)
                mCacheManager.requestClearTimeout();
                mRemainingCacheCount = 0;
            }
        } else if (danmaku.hasDrawingCache()) {
            // Without CacheManager, this task owns cache lifetime directly.
            if (danmaku.cache.hasReferences()) {
                danmaku.cache.decreaseReference();
            } else {
                danmaku.cache.destroy();
            }
            danmaku.cache = null;
        }
    }

    @Override
    public RenderingState draw(AbsDisplayer<?> displayer) {
        RenderingState result = super.draw(displayer);
        synchronized (mDrawingNotify) {
            mDrawingNotify.notify();
        }
        if(result != null && mCacheManager != null) {
            if(result.incrementCount < -20) {
                mCacheManager.requestClearTimeout();
                mCacheManager.requestBuild(-DanmakuFactory.MAX_DANMAKU_DURATION);
            }
        }
        return result;
    }

    @Override
    public void reset() {
        // mCacheTimer.update(mTimer.currMillisecond);
        if (mRenderer != null)
            mRenderer.clear();
    }

    @Override
    public void seek(long mills) {
        super.seek(mills);
        mCacheManager.seek(mills);
    }

    @Override
    public void start() {
        super.start();
        NativeBitmapFactory.loadLibs();
        if (mCacheManager == null) {
            mCacheManager = new CacheManager(mMaxCacheSize, MAX_CACHE_SCREEN_SIZE);
            mCacheManager.begin();
        } else {
            mCacheManager.resume();
        }
    }

    @Override
    public void quit() {
        if (mCacheManager != null) {
            mCacheManager.end();
            mCacheManager = null;
        }
        super.quit();
        reset();
        NativeBitmapFactory.releaseLibs();
    }

    @Override
    public void prepare() {
        assert (mParser != null);
        loadDanmakus(mParser);
        if (mReadyBeforeCacheWarmup && mTaskListener != null) {
            // GLES can rasterize cache misses while the cache thread warms up.
            // Wait for the parsed timeline, not the first batch of bitmaps.
            mTaskListener.ready();
        }
        mCacheManager.begin();
    }

    @Override
    public void clearCache() {
        if (mCacheManager != null) {
            mCacheManager.requestClearAll();
            mCacheManager.requestBuild(-DanmakuFactory.MAX_DANMAKU_DURATION);
        }
    }

    public class CacheManager {

        @SuppressWarnings("unused")
        private static final String TAG = "CacheManager";
        public static final byte RESULT_SUCCESS = 0;
        public static final byte RESULT_FAILED = 1;
        public static final byte RESULT_FAILED_OVERSIZE = 2;

        public HandlerThread mThread;

        Danmakus mCaches = new Danmakus(Danmakus.ST_BY_LIST);

        DrawingCachePoolManager mCachePoolManager = new DrawingCachePoolManager();

        Pool<DrawingCache> mCachePool = Pools.finitePool(mCachePoolManager, 800);

        private int mMaxSize;

        private int mRealSize;

        private final ExactTextCacheIndex<DrawingCache> mExactIndex = mIndexViewCache
                ? new ExactTextCacheIndex<DrawingCache>(1024) : null;
        private volatile boolean mInvalidateExactIndex;

        private int mScreenSize = 3;

        private CacheHandler mHandler;

        private boolean mEndFlag;

        public CacheManager(int maxSize, int screenSize) {
            mEndFlag = false;
            mRealSize = 0;
            mMaxSize = maxSize;
            mScreenSize = screenSize;
        }

        public void seek(long mills) {
            if (mHandler == null)
                return;
            mHandler.requestCancelCaching();
            mHandler.removeMessages(CacheHandler.BUILD_CACHES);
            mHandler.obtainMessage(CacheHandler.SEEK, mills).sendToTarget();
        }

        public void addDanmaku(BaseDanmaku danmaku) {
            if (mHandler != null) {
                if (danmaku.isLive) {
                    if (danmaku.isTimeOut()) {
                        return;
                    }
                    mHandler.createCache(danmaku);
                } else {
                    mHandler.obtainMessage(CacheHandler.ADD_DANMAKKU, danmaku).sendToTarget();
                }
            }
        }

        public void begin() {
            if (mThread == null) {
                mThread = new HandlerThread("DFM Cache-Building Thread",
                        mBackgroundCacheThread ? android.os.Process.THREAD_PRIORITY_BACKGROUND
                                : android.os.Process.THREAD_PRIORITY_DEFAULT);
                mThread.start();
            }
            if (mHandler == null)
                mHandler = new CacheHandler(mThread.getLooper());
            mHandler.begin();
        }

        public void end() {
            mEndFlag = true;
            synchronized (mDrawingNotify) {
                mDrawingNotify.notifyAll();
            }
            if (mHandler != null) {
                mHandler.pause();
                mHandler = null;
            }
            if (mThread != null) {
                try {
                    mThread.join();
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
                // HandlerThread.quit() 是 API 18+，改用 Looper.quit()（API 1）
                try {
                    mThread.getLooper().quit();
                } catch (Throwable t) {
                }
                mThread = null;
            }
        }

        public void resume() {
            if (mHandler != null) {
                mHandler.resume();
            } else {
                begin();
            }
        }
        
        public float getPoolPercent(){
            if(mMaxSize == 0){
                return 0;
            }
            return mRealSize/(float)mMaxSize;
        }
        
        public boolean isPoolFull(){
            return mRealSize + 5120 >= mMaxSize; 
        }

        private void evictAll() {
            if (mExactIndex != null) mExactIndex.clear();
            if (mCaches != null) {
                IDanmakuIterator it = mCaches.iterator();
                while(it.hasNext()) {
                    BaseDanmaku danmaku = it.next();
                    entryRemoved(true, danmaku, null);
                }
                mCaches.clear();
            }            
            mRealSize = 0;
        }
        
        private void evictAllNotInScreen() {
            evictAllNotInScreen(false);
        }

        private void evictAllNotInScreen(boolean removeAllReferences) {
            if (mCaches != null) {
                IDanmakuIterator it = mCaches.iterator();
                while (it.hasNext()) {
                    BaseDanmaku danmaku = it.next();
                    IDrawingCache<?> cache = danmaku.cache;
                    boolean hasReferences = cache != null && cache.hasReferences();
                    if (removeAllReferences && hasReferences) {
                        entryRemoved(true, danmaku, null);
                        it.remove();
                        continue;
                    }
                    if (danmaku.hasDrawingCache() == false || danmaku.isOutside()) {
                        entryRemoved(true, danmaku, null);
                        it.remove();
                    }
                }
                // mCaches.clear();
            }
        }

        protected void entryRemoved(boolean evicted, BaseDanmaku oldValue, BaseDanmaku newValue) {
            if (oldValue.cache != null) {
                if (oldValue.cache.hasReferences()) {
                    oldValue.cache.decreaseReference();
                    oldValue.cache = null;
                    return;
                }
                if (mExactIndex != null) mExactIndex.remove((DrawingCache) oldValue.cache);
                mRealSize -= sizeOf(oldValue);
                if (mRealSize < 0) {
                    mRealSize = 0;
                }
                oldValue.cache.destroy();
                mCachePool.release((DrawingCache) oldValue.cache);
                oldValue.cache = null;
            }
        }

        protected int sizeOf(BaseDanmaku value) {
            if (value.cache != null && !value.cache.hasReferences()) {                
                return value.cache.size();
            }
            return 0;
        }

        private void clearCachePool() {
            DrawingCache item;
            while ((item = mCachePool.acquire()) != null) {
                item.destroy();
            }
        }

        private boolean push(BaseDanmaku item, int itemSize) {
            int size = itemSize; //sizeOf(item);
            while (mRealSize + size > mMaxSize && mCaches.size() > 0) {
                BaseDanmaku oldValue = mCaches.first();
                if (oldValue.isTimeOut()) {
                    entryRemoved(false, oldValue, item);
                    mCaches.removeItem(oldValue);
                } else {
                    return false;
                }
            }
            this.mCaches.addItem(item);
            mRealSize += size;
//Log.e("CACHE", "realsize:"+mRealSize + ",size" + size);
            return true;
        }

        private boolean clearTimeOutCaches() {
            IDanmakuIterator it = mCaches.iterator();
            long start = mCatchUpCache ? SystemClock.uptimeMillis() : 0;
            int freed = 0;
            while (it.hasNext() && !mEndFlag) {
                BaseDanmaku val = it.next();
                if (val.isTimeOut()) {
                    if (mCatchUpCache) {
                        if (freed >= 16 || SystemClock.uptimeMillis() - start >= 3) {
                            return true;
                        }
                    } else synchronized (mDrawingNotify) {
                        try {
                            mDrawingNotify.wait(30);
                        } catch (InterruptedException e) {
                            e.printStackTrace();
                            break;
                        }
                    }
                    entryRemoved(false, val, null);
                    it.remove();
                    freed++;
                } else {
                    break;
                }
            }
            return false;
        }
        
        // 复用查找扫描上限（上游 0.9.25 CachingPolicy 默认值），避免缓存池
        // 较大时在缓存构建线程执行无界 O(n) 扫描。
        private static final int MAX_STRICT_REUSE_FINDS = 20;
        private static final int MAX_LOOSE_REUSE_FINDS = 150;

        private BaseDanmaku findReuseableCache(BaseDanmaku refDanmaku,
                boolean strictMode, boolean exactExtent) {
            IDanmakuIterator it = mCaches.iterator();
            int slopPixel = 0;
            if (!strictMode) {
                slopPixel = mDisp.getSlopPixel() * 2;
            }
            int maximumTimes = strictMode ? MAX_STRICT_REUSE_FINDS : MAX_LOOSE_REUSE_FINDS;
            int expectedWidth = exactExtent ? (int) Math.ceil(refDanmaku.paintWidth) : 0;
            int expectedHeight = exactExtent ? (int) Math.ceil(refDanmaku.paintHeight) : 0;
            int count = 0;
            while (it.hasNext()) {
                if (++count > maximumTimes) {
                    break;
                }
                BaseDanmaku danmaku = it.next();
                if (!danmaku.hasDrawingCache()) {
                    continue;
                }
                if (strictMode) {
                    if (DanmakuUtils.isExactDrawingCacheMatch(danmaku, refDanmaku)) return danmaku;
                    continue;
                }
                // Loose reuse rewrites the bitmap; it must never take a live cache.
                if (!danmaku.isTimeOut()) {
                    break;
                }
                if (danmaku.cache.hasReferences()) {
                    continue;
                }
                if (exactExtent) {
                    if (danmaku.cache.width() == expectedWidth && danmaku.cache.height() == expectedHeight) {
                        return danmaku;
                    }
                    continue;
                }
                float widthGap = danmaku.cache.width() - refDanmaku.paintWidth;
                float heightGap = danmaku.cache.height() - refDanmaku.paintHeight;
                if (widthGap >= 0 && widthGap <= slopPixel &&  
                    heightGap >= 0 && heightGap <= slopPixel) {
                    return danmaku;
                }
            }
            return null;
        }
        
        int danmakuAddedCount = 0;
        public class CacheHandler extends Handler {

            private static final int PREPARE = 0x1;

            public static final int ADD_DANMAKKU = 0x2;

            public static final int BUILD_CACHES = 0x3;

            public static final int CLEAR_TIMEOUT_CACHES = 0x4;
            
            public static final int SEEK = 0x5;
            
            public static final int QUIT = 0x6;

            public static final int CLEAR_ALL_CACHES = 0x7;
            
            public static final int CLEAR_OUTSIDE_CACHES = 0x8;
            
            public static final int CLEAR_OUTSIDE_CACHES_AND_RESET = 0x9;
            
            public static final int DISPATCH_ACTIONS = 0x10;

            private volatile boolean mPause;

            private boolean mSeekedFlag;

            private volatile boolean mCancelFlag;

            private final CacheBuildPacer mBuildPacer = mBatchViewCache || mCatchUpCache ? new CacheBuildPacer() : null;
            private int mIndexedShares, mRasterized;

            public CacheHandler(android.os.Looper looper) {
                super(looper);
            }

            public void requestCancelCaching() {
                mCancelFlag = true;
            }

            @Override
            public void handleMessage(Message msg) {
                int what = msg.what;
                switch (what) {
                    case PREPARE:
                        evictAllNotInScreen();
                        for (int i = 0; i < 300; i++) {
                            mCachePool.release(new DrawingCache());
                        }
                    case DISPATCH_ACTIONS:
//Log.e(TAG,"dispatch_actions:"+mCacheTimer.currMillisecond+":"+mTimer.currMillisecond);
                        long delayed = dispatchAction();
                        if (delayed <= 0) {
                            delayed = DanmakuFactory.MAX_DANMAKU_DURATION / 2;
                        }
                        sendEmptyMessageDelayed(DISPATCH_ACTIONS, delayed);
                        break;
                    case BUILD_CACHES:
                        removeMessages(BUILD_CACHES);
                        boolean repositioned = ((mTaskListener != null && mReadyState == false) || mSeekedFlag);
                        prepareCaches(repositioned);
                        if (repositioned)
                            mSeekedFlag = false;
                        if (mTaskListener != null && mReadyState == false) {
                            if (!mReadyBeforeCacheWarmup) mTaskListener.ready();
                            mReadyState = true;
                        }
//                        Log.i(TAG,"BUILD_CACHES:"+mCacheTimer.currMillisecond+":"+mTimer.currMillisecond);
                        break;
                    case ADD_DANMAKKU:
                        BaseDanmaku item = (BaseDanmaku) msg.obj;
                        addDanmakuAndBuildCache(item);
                        break;
                    case CLEAR_TIMEOUT_CACHES:
                        if (clearTimeOutCaches() && !mPause && !hasMessages(CLEAR_TIMEOUT_CACHES)) {
                            sendEmptyMessageDelayed(CLEAR_TIMEOUT_CACHES, 16);
                        }
                        break;
                    case SEEK:
                        Long seekMills = (Long) msg.obj;
                        if (seekMills != null) {
                            mCacheTimer.update(seekMills.longValue());
                            mSeekedFlag = true;
                            evictAllNotInScreen();
                            resume();
                        }
                        break;
                    case QUIT:
                        removeCallbacksAndMessages(null);
                        mPause = true;
                        if (mExactIndex != null) android.util.Log.i("DfmGles", "dfmExactCache shares="
                                + mIndexedShares + " rasterized=" + mRasterized);
                        evictAll();                        
                        clearCachePool();
                        this.getLooper().quit();
                        break;
                    case CLEAR_ALL_CACHES:
                        evictAll();
                        mInvalidateExactIndex = false;
                        mCacheTimer.update(mTimer.currMillisecond - DanmakuFactory.MAX_DANMAKU_DURATION);
                        mSeekedFlag = true;
                        break;
                    case CLEAR_OUTSIDE_CACHES:
                        evictAllNotInScreen(true);
                        mCacheTimer.update(mTimer.currMillisecond);
                        break;
                    case CLEAR_OUTSIDE_CACHES_AND_RESET:
                        evictAllNotInScreen(true);
                        mCacheTimer.update(mTimer.currMillisecond);
                        requestClear();
                        break;
                }
            }
            
            private long dispatchAction() {
                float level = getPoolPercent();
                BaseDanmaku firstCache = mCaches.first();
                //TODO 如果firstcache大于当前时间超过半屏并且水位在0.5f以下,
                long gapTime = firstCache != null ? firstCache.time - mTimer.currMillisecond : 0;
                long doubleScreenDuration = DanmakuFactory.MAX_DANMAKU_DURATION * 2;
                if (level < 0.6f && gapTime > DanmakuFactory.MAX_DANMAKU_DURATION) {
                    mCacheTimer.update(mTimer.currMillisecond);
                    removeMessages(BUILD_CACHES);
                    sendEmptyMessage(BUILD_CACHES);
                    return 0;
                } else if (level > 0.4f && gapTime < -doubleScreenDuration) {
                    // clear timeout caches
                    removeMessages(CLEAR_TIMEOUT_CACHES);
                    sendEmptyMessage(CLEAR_TIMEOUT_CACHES);
                    return 0;
                }
                
                if (level >= 0.9f) {
                    if (mCatchUpCache) {
                        removeMessages(CLEAR_TIMEOUT_CACHES);
                        sendEmptyMessage(CLEAR_TIMEOUT_CACHES);
                        return 250;
                    }
                    return 0;
                }
                // check cache time
                long deltaTime = mCacheTimer.currMillisecond - mTimer.currMillisecond;
                if (deltaTime < 0) {
                    if (canCatchUp()) {
                        // Keep in-use and future bitmaps; resume from the first
                        // missing item that can still be on screen.
                        mCacheTimer.update(Math.max(mCacheTimer.currMillisecond,
                                mTimer.currMillisecond - DanmakuFactory.MAX_DANMAKU_DURATION));
                        sendEmptyMessage(BUILD_CACHES);
                        return 250;
                    } else {
                        mCacheTimer.update(mTimer.currMillisecond);
                        sendEmptyMessage(CLEAR_OUTSIDE_CACHES);
                        sendEmptyMessage(BUILD_CACHES);
                        return 0;
                    }
                } else if (deltaTime > doubleScreenDuration) {
                    return 0;
                }
                
                removeMessages(BUILD_CACHES);
                sendEmptyMessage(BUILD_CACHES);
                return 0;
            }

            private boolean canCatchUp() {
                return mCatchUpCache && !DanmakuFilters.getDefault().hasOrderSensitivePrimaryFilter();
            }

            private void releaseDanmakuCache(BaseDanmaku item, DrawingCache cache) {
                if (cache == null) {
                    cache = (DrawingCache) item.cache;
                }
                item.cache = null;
                if (cache == null) {
                    return;
                }
                if (mExactIndex != null) mExactIndex.remove(cache);
                cache.destroy();
                mCachePool.release(cache);
            }

            /**
             * 预测量（上游 0.9.25 移植）：提前对下一窗口（前 1 屏 + 后 2 屏）弹幕
             * 做 measure，把主绘制路径上的测量开销前移到缓存线程。
             * 不在这里执行 filter：本工程的数量过滤器依赖真实 order/total 参数，
             * 用预估参数标记 hasPassedFilter 会绕过 prepareCaches 中的正式过滤。
             */
            private void preMeasure() {
                IDanmakus danmakus = null;
                try {
                    long begin = mTimer.currMillisecond;
                    long end = begin + DanmakuFactory.MAX_DANMAKU_DURATION * 2;
                    danmakus = danmakuList.subnew(begin - DanmakuFactory.MAX_DANMAKU_DURATION, end);
                } catch (Exception e) {
                    // 集合并发修改：下次 dispatch 会重试，无需处理
                }
                if (danmakus == null) {
                    return;
                }
                IDanmakuIterator it = danmakus.iterator();
                while (it.hasNext()) {
                    if (mPause || mCancelFlag) {
                        break;
                    }
                    BaseDanmaku item = it.next();
                    if (item.hasPassedFilter() && item.isFiltered() && item.priority == 0) {
                        continue;
                    }
                    if (!item.isMeasured()) {
                        item.measure(mDisp);
                    }
                }
            }

            private long prepareCaches(boolean repositioned) {
                preMeasure();
                long curr = mCacheTimer.currMillisecond;
                long end = curr + DanmakuFactory.MAX_DANMAKU_DURATION * mScreenSize;
                if (end < mTimer.currMillisecond) {
                    return 0;
                }
                long startTime = System.currentTimeMillis();
                IDanmakus danmakus = null;
                int tryCount = 0;
                boolean hasException = false;
                do {
                    try {
                        danmakus = danmakuList.subnew(curr, end);
                    } catch (Exception e) {
                        hasException = true;
                        SystemClock.sleep(10);
                    }
                } while (++tryCount < 3 && danmakus == null && hasException);
                if (danmakus == null) {
                    mCacheTimer.update(end);
                    return 0;
                }
                BaseDanmaku first = danmakus.first();
                BaseDanmaku last = danmakus.last();
                if (first == null || last == null) {
                    mCacheTimer.update(end);
                    return 0;
                }
                long deltaTime = first.time - mTimer.currMillisecond;
                long sleepTime = 30 + 10 * deltaTime / DanmakuFactory.MAX_DANMAKU_DURATION;
                sleepTime = Math.max(1, Math.min(100, sleepTime));
                final CacheBuildPacer pacer = !repositioned && mBuildPacer != null
                        && !DanmakuFilters.getDefault().hasOrderSensitivePrimaryFilter() ? mBuildPacer : null;
                final boolean catchUp = !repositioned && canCatchUp();
                if (pacer != null) pacer.reset();
                
                IDanmakuIterator itr = danmakus.iterator();
                BaseDanmaku item = null;
                long consumingTime = 0;
                int orderInScreen = 0;
                int currScreenIndex = 0;
                int sizeInScreen = danmakus.size();
//                String message = "";
                while (!mPause && !mCancelFlag) {
                    boolean hasNext = itr.hasNext();
                    if(!hasNext){
//                        message = "break at not hasNext";
                        break;
                    }
                    item = itr.next();
                    
                    if (!catchUp && last.time < mTimer.currMillisecond) {
//                        message = "break at last.time < mTimer.currMillisecond";
                        break;
                    }
                    
                    if(item.hasDrawingCache()){
                        continue;
                    }
                    
                    if (!repositioned && (item.isTimeOut() || (!item.isOutside()
                            && !(catchUp && item.hasPassedFilter())))) {
                        continue;
                    }

                    if (!item.hasPassedFilter()) {
                        DanmakuFilters.getDefault().filter(item, orderInScreen, sizeInScreen, null, true);
                    }

//Log.e("prepareCache", currScreenIndex+","+orderInScreen+"," + item.time+"skip:"+skip);
                    if (item.priority == 0 && item.isFiltered()) {
                        continue;
                    }
                    
                    if(item.getType() == BaseDanmaku.TYPE_SCROLL_RL){
                        // 同屏弹幕密度只对滚动弹幕有效
                        int screenIndex = (int) ((item.time - curr)/DanmakuFactory.MAX_DANMAKU_DURATION);
                        if(currScreenIndex == screenIndex)
                            orderInScreen++;
                        else{
                            orderInScreen = 0;
                            currScreenIndex = screenIndex;
                        }
                    }
                    
                    if (!repositioned) {
                        long lead = item.time - mTimer.currMillisecond;
                        if (pacer == null || !pacer.canBuildNow(SystemClock.uptimeMillis(),
                                catchUp ? Math.max(1L, lead) : lead)) {
                            try {
                                synchronized (mDrawingNotify) {
                                    if (!mPause && !mCancelFlag) mDrawingNotify.wait(sleepTime);
                                }
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                            if (pacer != null) pacer.beginBatch(SystemClock.uptimeMillis());
                        }
                        if (mPause || mCancelFlag) break;
                        if (catchUp && item.isTimeOut()) continue;
                        if (pacer != null) pacer.onBuildStarted();
                    }

                    // build cache
                    if (buildCache(item) == RESULT_FAILED) {
                        // message = "break at build failed";
                        break;
                    }

                    if (!repositioned) {
                        consumingTime = System.currentTimeMillis() - startTime;
                        if (consumingTime >= DanmakuFactory.COMMON_DANMAKU_DURATION * mScreenSize) {
//                            message = "break at consumingTime out:" + consumingTime;
                            break;
                        }
                    }
                    
                }
                consumingTime = System.currentTimeMillis() - startTime;
                if (item != null) {
                    mCacheTimer.update(item.time);
//Log.i("cache","stop at :"+item.time+","+count+",size:"+danmakus.size()+","+message);
                }else {
                    mCacheTimer.update(end);
                }
                return consumingTime;
            }

            public boolean createCache(BaseDanmaku item) {
                // measure
                if (!item.isMeasured()) {
                    item.measure(mDisp);
                }
                DrawingCache cache = null;
                try {
                    cache = mCachePool.acquire();
                    cache = DanmakuUtils.buildDanmakuDrawingCache(item, mDisp, cache);
                    item.cache = cache;
                } catch (OutOfMemoryError e) {
//Log.e("cache", "break at error: oom");
                    if (cache != null) {
                        mCachePool.release(cache);
                    }
                    item.cache = null;
                    return false;
                } catch (Exception e) {
//Log.e("cache", "break at exception:" + e.getMessage());
                    if (cache != null) {
                        mCachePool.release(cache);
                    }
                    item.cache = null;
                    return false;
                }
                return true;
            }

            private ExactTextCacheIndex.Key exactKey(BaseDanmaku item) {
                if (mExactIndex == null || mInvalidateExactIndex || !AndroidDisplayer.usesSimpleTextRasterizer()) {
                    return null;
                }
                if (item.paintWidth > mDisp.getMaximumCacheWidth()
                        || item.paintHeight > mDisp.getMaximumCacheHeight()) return null;
                return ExactTextCacheIndex.Key.of(item);
            }

            private boolean shareIndexedCache(BaseDanmaku item, ExactTextCacheIndex.Key key) {
                if (key == null || mInvalidateExactIndex) return false;
                DrawingCache existing = mExactIndex.get(key);
                if (existing == null) return false;
                if (existing.get() == null) {
                    mExactIndex.remove(existing);
                    return false;
                }
                existing.increaseReference();
                if (!mCacheManager.push(item, 0)) {
                    existing.decreaseReference();
                    return false;
                }
                item.cache = existing;
                mIndexedShares++;
                return true;
            }

            private byte buildCache(BaseDanmaku item) {
                if (!item.isMeasured()) {
                    item.measure(mDisp);
                }
                ExactTextCacheIndex.Key key = exactKey(item);
                if (shareIndexedCache(item, key)) return RESULT_SUCCESS;

                DrawingCache cache = null;
                try {
                    // try to find reuseable cache
                    BaseDanmaku danmaku = key == null ? findReuseableCache(item, true, false) : null;
                    if (danmaku != null) {
                        cache = (DrawingCache) danmaku.cache;
                    }
                    if (cache != null) {
                        cache.increaseReference();
                        item.cache = cache;
                        mCacheManager.push(item, sizeOf(item));
                        return RESULT_SUCCESS;
                    }
                    
                    // Indexed entries use exact bitmap extents. A larger reused
                    // bitmap can rasterize pixels that the exact bounds would clip.
                    danmaku = findReuseableCache(item, false, key != null);
                    if (danmaku != null) {
                        cache = (DrawingCache) danmaku.cache;
                    }
                    if (cache != null) {
                        danmaku.cache = null;
                        if (mExactIndex != null) mExactIndex.remove(cache);
//Log.e("cache", danmaku.text+"DrawingCache hit!!:" + item.paintWidth + "," + danmaku.paintWidth);
                        cache = DanmakuUtils.buildDanmakuDrawingCache(item, mDisp, cache);  //redraw
                        mRasterized++;
                        item.cache = cache;
                        if (!mCacheManager.push(item, 0)) {
                            releaseDanmakuCache(item, cache);
                            return RESULT_FAILED;
                        }
                        if (key != null && !mInvalidateExactIndex) mExactIndex.put(key, cache);
                        return RESULT_SUCCESS;
                    }

                    // guess cache size
                    int cacheSize = DanmakuUtils.getCacheSize((int) item.paintWidth,
                            (int) item.paintHeight);
                    if (mRealSize + cacheSize > mMaxSize) {
//                        Log.d("cache", "break at MaxSize:"+mMaxSize);
                        return RESULT_FAILED;
                    }

                    cache = mCachePool.acquire();
                    cache = DanmakuUtils.buildDanmakuDrawingCache(item, mDisp, cache);
                    mRasterized++;
                    item.cache = cache;
                    boolean pushed = mCacheManager.push(item, sizeOf(item));
                    if (!pushed) {
                        releaseDanmakuCache(item, cache);
//Log.e("cache", "break at push failed:" + mMaxSize);
                    } else if (key != null && !mInvalidateExactIndex) mExactIndex.put(key, cache);
                    return pushed ? RESULT_SUCCESS : RESULT_FAILED;

                } catch (OutOfMemoryError e) {
//Log.e("cache", "break at error: oom");
                    releaseDanmakuCache(item, cache);
                    return RESULT_FAILED;
                } catch (Exception e) {
//Log.e("cache", "break at exception:" + e.getMessage());
                    releaseDanmakuCache(item, cache);
                    return RESULT_FAILED;
                }
            }

            private final void addDanmakuAndBuildCache(BaseDanmaku danmaku) {
                if (danmaku.isTimeOut()) {
                    return;
                }
                if (danmaku.priority == 0 && danmaku.isFiltered()) {
                    return;
                }
                if (!danmaku.isLive && danmaku.isLate() && danmaku.time > mCacheTimer.currMillisecond + DanmakuFactory.MAX_DANMAKU_DURATION) {
                    return;
                }
                if (!danmaku.hasDrawingCache()) {
                    buildCache(danmaku);
                }
                if (danmaku.isLive) {
                    mCacheTimer.update(mTimer.currMillisecond
                            + DanmakuFactory.MAX_DANMAKU_DURATION * mScreenSize);
                }
            }

            public void begin() {
                sendEmptyMessage(PREPARE);
                sendEmptyMessageDelayed(CLEAR_TIMEOUT_CACHES, DanmakuFactory.MAX_DANMAKU_DURATION);
            }

            public void pause() {
                mPause = true;
                removeCallbacksAndMessages(null);
                sendEmptyMessage(QUIT);
            }

            public void resume() {
                mCancelFlag = false;
                mPause = false;
                removeMessages(DISPATCH_ACTIONS);
                sendEmptyMessage(DISPATCH_ACTIONS);
                sendEmptyMessageDelayed(CLEAR_TIMEOUT_CACHES, DanmakuFactory.MAX_DANMAKU_DURATION);
            }

            public boolean isPause() {
                return mPause;
            }

            public void requestBuildCacheAndDraw(long correctionTime) {
                removeMessages(CacheHandler.BUILD_CACHES);
                mSeekedFlag = true;
                mCancelFlag = false;
                mCacheTimer.update(mTimer.currMillisecond + correctionTime);
                sendEmptyMessage(CacheHandler.BUILD_CACHES);
            }
        }

        public long getFirstCacheTime() {
            if (mCaches != null && mCaches.size() > 0) {
                BaseDanmaku firstItem = mCaches.first();
                if (firstItem == null)
                    return 0;
                return firstItem.time;
            }
            return 0;
        }

        public void requestBuild(long correctionTime) {
            if(mHandler != null) {
                mHandler.requestBuildCacheAndDraw(correctionTime);
            }
        }

        public void requestClearAll() {
            if (mHandler == null) {
                return;
            }
            mInvalidateExactIndex = true;
            mHandler.removeMessages(CacheHandler.BUILD_CACHES);
            mHandler.requestCancelCaching();
            mHandler.removeMessages(CacheHandler.CLEAR_ALL_CACHES);
            mHandler.sendEmptyMessage(CacheHandler.CLEAR_ALL_CACHES);
        }

        public void requestClearUnused() {
            if (mHandler == null) {
                return;
            }
            mHandler.removeMessages(CacheHandler.CLEAR_OUTSIDE_CACHES_AND_RESET);
            mHandler.sendEmptyMessage(CacheHandler.CLEAR_OUTSIDE_CACHES_AND_RESET);
        }

        public void requestClearTimeout() {
            if (mHandler == null) {
                return;
            }
            mHandler.removeMessages(CacheHandler.CLEAR_TIMEOUT_CACHES);
            mHandler.sendEmptyMessage(CacheHandler.CLEAR_TIMEOUT_CACHES);
        }

        public void post(Runnable runnable) {
            if (mHandler == null) {
                return;
            }
            mHandler.post(runnable);
        }

    }
    
    @Override
    public boolean onDanmakuConfigChanged(DanmakuGlobalConfig config, DanmakuConfigTag tag,
            Object... values) {
        if (super.handleOnDanmakuConfigChanged(config, tag, values)) {
            // do nothing
        } else if (DanmakuConfigTag.SCROLL_SPEED_FACTOR.equals(tag)) {
            mDisp.resetSlopPixel(DanmakuGlobalConfig.DEFAULT.scaleTextSize);
            requestClear();
        } else if (tag.isVisibilityRelatedTag()) {
            if (values != null && values.length > 0) {
                if (values[0] != null && ((values[0] instanceof Boolean) == false || ((Boolean) values[0]).booleanValue())) {
                    if (mCacheManager != null) {
                        mCacheManager.requestBuild(0l);
                    }
                }
            }
            requestClear();
        } else if (DanmakuConfigTag.TRANSPARENCY.equals(tag) || DanmakuConfigTag.SCALE_TEXTSIZE.equals(tag) || DanmakuConfigTag.DANMAKU_STYLE.equals(tag)) {
            if (DanmakuConfigTag.SCALE_TEXTSIZE.equals(tag)) {
                mDisp.resetSlopPixel(DanmakuGlobalConfig.DEFAULT.scaleTextSize);
            }
            if (mCacheManager != null) {
                mCacheManager.requestClearAll();
                mCacheManager.requestBuild(-DanmakuFactory.MAX_DANMAKU_DURATION);
            }
        } else {
            if (mCacheManager != null) {
                mCacheManager.requestClearUnused();
                mCacheManager.requestBuild(0l);
            }
        }

        if (mTaskListener != null && mCacheManager != null) {
            mCacheManager.post(new Runnable() {

                @Override
                public void run() {
                    mTaskListener.onDanmakuConfigChanged();
                }
            });
        }
        return true;
    }
}
