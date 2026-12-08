package tv.biliclassic.player.danmaku;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.PopupWindow;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.RadioGroup;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.Inflater;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.danmaku.loader.ILoader;
import master.flame.danmaku.danmaku.loader.IllegalDataException;
import master.flame.danmaku.danmaku.loader.android.DanmakuLoaderFactory;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.android.DanmakuGlobalConfig;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.parser.IDataSource;
import master.flame.danmaku.danmaku.parser.android.BiliDanmukuParser;
import master.flame.danmaku.controller.IDanmakuView;
import master.flame.danmaku.ui.widget.DanmakuSurfaceView;
import master.flame.danmaku.ui.widget.DanmakuView;
import tv.biliclassic.R;
import tv.biliclassic.api.DanmakuApi;
import tv.biliclassic.api.LiveApi;
import tv.biliclassic.model.LiveDanmaku;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

import tv.biliclassic.util.SdkHelper;
public class DanmakuManager {

    private static String getCpuAbi() {
        return tv.biliclassic.util.CpuAbi.getCpuAbi();
    }

    private static final String KEY_TEXT_SIZE = "danmaku_text_size";
    private static final String KEY_TRANSPARENCY = "danmaku_transparency";
    private static final String KEY_SPEED = "danmaku_speed";
    private static final String KEY_STROKE_SCALE = "danmaku_stroke_scale";
    private static final String KEY_MAX_SCREEN = "danmaku_max_screen";
    private static final String KEY_BLOCK_TOP = "danmaku_block_top";
    private static final String KEY_BLOCK_SCROLL = "danmaku_block_scroll";
    private static final String KEY_BLOCK_BOTTOM = "danmaku_block_bottom";
    private static final String KEY_BLOCK_GUEST = "danmaku_block_guest";
    private static final String KEY_BLOCK_COLORFUL = "danmaku_block_colorful";
    private static final String KEY_DUP_MERGE = "danmaku_duplicate_merge";
    private static final float DEFAULT_TEXT_SIZE = 1.0f;
    public static final String KEY_ENGINE_MANUAL = "danmaku_engine_mode_manual";

    private static final String KEY_RENDER_MODE = "danmaku_render_mode";

    // 直播弹幕轮询间隔（gethistory 拉取周期）
    private static final long LIVE_POLL_INTERVAL_MS = 4000L;
    private static final int LIVE_SEEN_MAX = 2000;

    private final Activity mActivity;
    private final FrameLayout mContainer;
    private final long mAid;
    private final long mCid;
    private final boolean mIsLive;
    private final long mLiveRoomId;

    private IDanmakuView mDanmakuView;
    private SimpleDanmakuEngine mSimpleEngine;
    private IjkMediaPlayer mSharedDanmakuPlayer;
    private boolean mRequestIndependentGles;
    private boolean mVideoTextureView;
    private String mDanmakuUrl;
    private File mDanmakuCacheFile;
    private boolean mEnabled = true;
    private boolean mLoaded;
    private boolean mPaused = true;
    private OnLoadListener mLoadListener;
    private boolean mDanmakuLoadStarted;
    private Runnable mOpeningFrameReady;
    private long mOpeningFramePosition;

    public interface OnLoadListener {
        void onLoadStarted();
        void onLoadFinished(boolean success);
    }

    public void setOnLoadListener(OnLoadListener listener) {
        mLoadListener = listener;
    }

    private void notifyLoadStarted() {
        if (mLoadListener != null) {
            mActivity.runOnUiThread(new Runnable() {
                public void run() {
                    if (mLoadListener != null) mLoadListener.onLoadStarted();
                }
            });
        }
    }

    private void notifyLoadFinished(final boolean success) {
        if (mLoadListener != null) {
            mActivity.runOnUiThread(new Runnable() {
                public void run() {
                    if (mLoadListener != null) mLoadListener.onLoadFinished(success);
                }
            });
        }
    }
    private File mOfflineDanmakuFile;
    private boolean mUseSimpleEngine;

    private IMediaPlayer mMediaPlayer;
    private PositionProvider mPosProvider;
    private boolean mVideoPrepared;
    private boolean mVideoStarted;
    private boolean mDanmakuStarted;
    private boolean mTransparencyHidden;
    private boolean mSeekPending;
    private boolean mReleased;

    // ===== 生放送弹幕专用状态 =====
    private IDisplayer mLiveDisplayer;
    private Thread mLivePollThread;
    private volatile boolean mLivePolling;
    private final Set<String> mSeenIds = new HashSet<String>();
    private final List<LiveDanmaku> mPendingLive = new ArrayList<LiveDanmaku>();

    private PopupWindow mOptionsPanel;
    private ViewStub mInputStub;
    private View mInputOverlay;
    private boolean mWasPlayingBeforeInput;
    private int mInputColor = DanmakuApi.COLOR_WHITE;

    private final Resources mRes;

    public DanmakuManager(Activity activity, FrameLayout container, long aid, long cid,
                          ViewStub danmakuInputStub) {
        this(activity, container, aid, cid, danmakuInputStub, false, 0);
    }

    public DanmakuManager(Activity activity, FrameLayout container, long aid, long cid,
                          ViewStub danmakuInputStub, boolean isLive, long liveRoomId) {
        mActivity = activity;
        mContainer = container;
        mAid = aid;
        mCid = cid;
        mInputStub = danmakuInputStub;
        mIsLive = isLive;
        mLiveRoomId = liveRoomId > 0 ? liveRoomId : aid;
        mRes = activity.getResources();
    }

    public void setOfflineDanmakuFile(File danmakuFile) {
        mOfflineDanmakuFile = danmakuFile;
    }

    public void setVideoTextureView(boolean textureView) {
        mVideoTextureView = textureView;
    }

    public static boolean isSimpleEngineEnabled() {
        int mode = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, -1);
        if (SharedPreferencesUtil.getBoolean(KEY_ENGINE_MANUAL, false)) {
            return mode == 1;
        }
        String abi = getCpuAbi();
        boolean isLegacyCpu = tv.biliclassic.util.CpuAbi.isLegacyArm();
        boolean hasDsp = tv.biliclassic.util.DeviceUtils.hasHardwareVideoDsp();
        String migratedKey = "danmaku_engine_dsp_migrated";
        if (mode < 0) {
            mode = (!isLegacyCpu || hasDsp) ? 0 : 1;
            SharedPreferencesUtil.putInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, mode);
        } else if (mode == 1 && hasDsp
                && !SharedPreferencesUtil.getBoolean(migratedKey, false)) {
            mode = 0;
            SharedPreferencesUtil.putInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, mode);
        }
        if (hasDsp && !SharedPreferencesUtil.getBoolean(migratedKey, false)) {
            SharedPreferencesUtil.putBoolean(migratedKey, true);
        }
        if (tv.biliclassic.SettingsActivity.isConvertPlayEnabled()
                && tv.biliclassic.SettingsActivity.getDecoderType() == 0) {
            mode = 0;
            SharedPreferencesUtil.putInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, mode);
        }
        return mode == 1;
    }

    public void init() {
        mReleased = false;
        mPaused = true;
        mDanmakuStarted = false;
        mVideoStarted = mIsLive;
        mUseSimpleEngine = getDfmGlesBenchmarkVersion() == 0 && !isDfmCanvasBenchmark()
                && (isIndependentGlesBenchmark() || isSimpleEngineEnabled());

        // 应用内诊断日志（无需 adb，开关默认关）：记录引擎选择与设备关键信息，供卡顿/崩溃排查
        try {
            tv.biliclassic.util.LogFileUtil.diag("Danmaku",
                    "sdk=" + tv.biliclassic.util.SdkHelper.getSdkInt()
                            + " abi=" + getCpuAbi()
                            + " simpleEngine=" + mUseSimpleEngine
                            + " cpus=" + Runtime.getRuntime().availableProcessors()
                            + " model=" + android.os.Build.MODEL
                            + " release=" + android.os.Build.VERSION.RELEASE);
        } catch (Throwable t) {
        }

        if (mUseSimpleEngine) {
            initSimpleEngine();
        } else {
            try {
                initFullEngine();
            } catch (Throwable t) {
                // 完整版引擎（DFM）在老平台可能因 TextureView/SurfaceTexture 等
                // 依赖无法通过类校验/链接，降级到 BT-5 简易引擎
                mUseSimpleEngine = true;
                initSimpleEngine();
            }
        }

        // 生放送：走独立弹幕机制（历史弹幕轮询 + 收到即显示），不加载视频弹幕 XML
        if (mIsLive) {
            if (mUseSimpleEngine && mSimpleEngine != null) {
                mSimpleEngine.setLiveMode(true);
            } else {
                prepareLiveFullEngine();
            }
            startLivePolling();
            return;
        }

        if (mCid > 0) {
            mDanmakuUrl = "https://comment.bilibili.com/" + mCid + ".xml";
            mDanmakuCacheFile = new File(mActivity.getCacheDir(), "danmaku_" + mCid + ".xml");
        }

        if (mOfflineDanmakuFile != null && mOfflineDanmakuFile.exists() && mOfflineDanmakuFile.length() > 0) {
            mDanmakuCacheFile = mOfflineDanmakuFile;
            mDanmakuUrl = null;
        }

        if (mDanmakuUrl != null || (mDanmakuCacheFile != null && mDanmakuCacheFile.exists())) {
            startLoadDanmaku();
        }
    }

    // ===================== 生放送弹幕机制 =====================

    /**
     * 直播弹幕没有 XML/时间轴数据，用空解析器把完整版引擎准备好，
     * 后续通过 addDanmaku(isLive=true) 逐条即时注入。
     */
    private void prepareLiveFullEngine() {
        if (mDanmakuView == null) return;
        BaseDanmakuParser parser = new BaseDanmakuParser() {
            @Override
            protected IDanmakus parse() {
                return new master.flame.danmaku.danmaku.model.android.Danmakus();
            }

            @Override
            public BaseDanmakuParser setDisplayer(IDisplayer disp) {
                mLiveDisplayer = disp;
                return super.setDisplayer(disp);
            }
        };

        mDanmakuView.setCallback(new DrawHandler.Callback() {
            @Override
            public void prepared() {
                mActivity.runOnUiThread(new Runnable() {
                    public void run() {
                        if (mReleased || mDanmakuView == null) return;
                        mLoaded = true;
                        flushPendingLive();
                        startFullEngineIfReady();
                    }
                });
            }

            @Override
            public void updateTimer(DanmakuTimer timer) {
            }
        });

        mDanmakuView.enableDanmakuDrawingCache(true);
        mDanmakuView.prepare(parser);
    }

    /** 启动历史弹幕轮询线程（直播弹幕唯一数据来源） */
    private void startLivePolling() {
        if (mLivePolling) return;
        mLivePolling = true;
        mLivePollThread = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean firstPoll = true;
                while (!mReleased && mLivePolling
                        && !Thread.currentThread().isInterrupted()) {
                    try {
                        final List<LiveDanmaku> list = LiveApi.getHistoryDanmaku(mLiveRoomId);
                        boolean seedOnly = firstPoll;
                        if (list != null) firstPoll = false;
                        if (list != null && list.size() > 0) {
                            if (seedOnly) {
                                // 首次仅记录已有历史，不回放进房前的旧弹幕
                                synchronized (mSeenIds) {
                                    for (int i = 0; i < list.size(); i++) {
                                        LiveDanmaku dm = list.get(i);
                                        if (dm != null && dm.text != null && dm.text.length() > 0) {
                                            mSeenIds.add(dm.dedupKey());
                                        }
                                    }
                                    if (mSeenIds.size() > LIVE_SEEN_MAX) mSeenIds.clear();
                                }
                            } else {
                                List<LiveDanmaku> fresh = new ArrayList<LiveDanmaku>();
                                for (int i = 0; i < list.size(); i++) {
                                    LiveDanmaku dm = list.get(i);
                                    if (dm == null || dm.text == null || dm.text.length() == 0) continue;
                                    synchronized (mSeenIds) {
                                        if (mSeenIds.add(dm.dedupKey())) {
                                            fresh.add(dm);
                                        }
                                    }
                                }
                                synchronized (mSeenIds) {
                                    if (mSeenIds.size() > LIVE_SEEN_MAX) mSeenIds.clear();
                                }
                                if (fresh.size() > 0) postLiveDanmakus(fresh);
                            }
                        }
                    } catch (Throwable t) {
                        android.util.Log.e("DanmakuManager",
                                "直播弹幕轮询失败: " + t.getMessage());
                    }
                    try {
                        Thread.sleep(LIVE_POLL_INTERVAL_MS);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        }, "LiveDanmakuPoll");
        mLivePollThread.setPriority(Thread.MIN_PRIORITY);
        mLivePollThread.start();
    }

    /** 在 UI 线程把新弹幕注入当前渲染引擎（避免与绘制并发） */
    private void postLiveDanmakus(final List<LiveDanmaku> list) {
        if (mReleased || list == null || list.size() == 0) return;
        mActivity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mReleased) return;
                for (int i = 0; i < list.size(); i++) {
                    addLiveDanmakuToEngine(list.get(i));
                }
            }
        });
    }

    private void flushPendingLive() {
        List<LiveDanmaku> pending;
        synchronized (mPendingLive) {
            if (mPendingLive.size() == 0) return;
            pending = new ArrayList<LiveDanmaku>(mPendingLive);
            mPendingLive.clear();
        }
        for (int i = 0; i < pending.size(); i++) {
            addLiveDanmakuToEngine(pending.get(i));
        }
    }

    private void addLiveDanmakuToEngine(LiveDanmaku dm) {
        if (dm == null || dm.text == null || dm.text.length() == 0) return;
        int type = getDanmakuType(dm.mode);
        int color = 0xFF000000 | (dm.color & 0xFFFFFF);

        if (mSimpleEngine != null) {
            mSimpleEngine.addLiveDanmaku(dm.text, color, type);
            return;
        }
        if (mDanmakuView == null) return;
        if (!mLoaded) {
            // 完整版引擎尚未 prepare 完成，先缓存，prepared() 后再注入
            synchronized (mPendingLive) {
                if (mPendingLive.size() < 200) mPendingLive.add(dm);
            }
            return;
        }

        BaseDanmaku danmaku;
        if (mLiveDisplayer != null) {
            danmaku = master.flame.danmaku.danmaku.parser.DanmakuFactory
                    .createDanmaku(type, mLiveDisplayer);
        } else {
            danmaku = master.flame.danmaku.danmaku.parser.DanmakuFactory.createDanmaku(type);
        }
        if (danmaku == null) return;
        danmaku.text = dm.text;
        danmaku.padding = 5;
        danmaku.priority = 0;
        danmaku.textColor = color;
        // 与视频弹幕一致：按屏幕密度缩放，避免高分辨率低密度设备上字号过大
        float density = mLiveDisplayer != null
                ? mLiveDisplayer.getDensity() : mRes.getDisplayMetrics().density;
        danmaku.textSize = 25f * (density - 0.6f);
        danmaku.time = mDanmakuView.getCurrentTime() + 100;
        danmaku.isLive = true;
        mDanmakuView.addDanmaku(danmaku);
    }

    private void initSimpleEngine() {
        mSimpleEngine = new SimpleDanmakuEngine(mActivity);
        mSimpleEngine.setScaleTextSize(getSavedTextSize());
        mContainer.removeAllViews();
        boolean gpuBenchmark = isIndependentGlesBenchmark();
        String mode = gpuBenchmark ? "surface" : resolveRenderMode();
        String benchMode = tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                ? mActivity.getIntent().getStringExtra("bili_bench_surface") : null;
        int requestedGles = requestedGlesVersion(mode);
        boolean es2 = requestedGles == 2;
        boolean es3 = requestedGles == 3 || (gpuBenchmark && "timeline-es3".equals(benchMode));
        mRequestIndependentGles = es2 || es3 || gpuBenchmark;
        View host;
        if ("view".equals(mode)) {
            host = new SimpleDanmakuViewPresenter(mActivity, mSimpleEngine);
        } else if (("texture".equals(mode) || mode.startsWith("texture-es"))
                && SdkHelper.getSdkInt() >= 14) {
            try {
                host = SimpleDanmakuTexturePresenterFactory.create(mActivity, mSimpleEngine, requestedGles);
            } catch (Throwable t) {
                host = new SimpleDanmakuViewPresenter(mActivity, mSimpleEngine);
            }
        } else {
            host = new SimpleDanmakuSurfacePresenter(mActivity, mSimpleEngine, es3);
        }
        mSimpleEngine.setPresenter((SimpleDanmakuEngine.Presenter) host);
        boolean surfaceHost = host instanceof SimpleDanmakuSurfacePresenter;
        boolean textureHost = host instanceof SimpleDanmakuEngine.TimelineTexturePresenter;
        String defaultSurfaceMode = SdkHelper.getSdkInt() >= 8 ? "timeline" : "copy";
        String surfaceMode = getSystemProperty("persist.biliclassic.bt5.surface", defaultSurfaceMode);
        boolean measureSurface = "1".equals(
                getSystemProperty("persist.biliclassic.bt5.measure", "0"));
        int renderPriority = Thread.MIN_PRIORITY;
        boolean compactTimeline = "1".equals(getSystemProperty("persist.biliclassic.bt5.compact", "0"));
        if (es2 || es3) {
            surfaceMode = "timeline";
        }
        if (es3) {
            compactTimeline = true;
        }
        if (tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK) {
            if ("copy".equals(benchMode) || "direct".equals(benchMode)
                    || "timeline".equals(benchMode)) surfaceMode = benchMode;
            if ("timeline-legacy".equals(benchMode)) surfaceMode = "timeline";
            if ("timeline-shared".equals(benchMode) || gpuBenchmark) surfaceMode = "timeline";
            compactTimeline = "timeline".equals(benchMode) || "timeline-shared".equals(benchMode)
                    || gpuBenchmark || es3;
            measureSurface = mActivity.getIntent().getBooleanExtra("bili_bench_surface_measure", false);
            int benchPriority = mActivity.getIntent().getIntExtra("bili_bench_danmaku_priority", 0);
            if (benchPriority >= Thread.MIN_PRIORITY && benchPriority <= Thread.MAX_PRIORITY) {
                renderPriority = benchPriority;
            }
        }
        boolean timelineSurface = (surfaceHost || (textureHost && requestedGles != 0))
                && "timeline".equals(surfaceMode);
        boolean directSurface = timelineSurface || (surfaceHost && "direct".equals(surfaceMode));
        if (timelineSurface && textureHost) compactTimeline = true;
        if (timelineSurface && !tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK) {
            renderPriority = 3;
        }
        mSimpleEngine.configureSurface(directSurface, timelineSurface, measureSurface, renderPriority);
        mSimpleEngine.setCompactTimeline(compactTimeline);
        if (timelineSurface && tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK) {
            int tilePriority = mActivity.getIntent().getIntExtra("bili_bench_tile_priority", 0);
            if (tilePriority >= Thread.MIN_PRIORITY && tilePriority <= Thread.MAX_PRIORITY) {
                mSimpleEngine.setTimelineWorkerPriority(tilePriority);
            }
        }
        String hostKind = surfaceHost ? "surface" : textureHost ? "texture" : "view";
        android.util.Log.i("BT-5", "host=" + hostKind
                + " directSurface=" + directSurface + " timelineSurface=" + timelineSurface
                + " measure=" + measureSurface
                + " priority=" + renderPriority);
        mContainer.addView(host, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private boolean isIndependentGlesBenchmark() {
        if (!tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                || !mActivity.getIntent().getBooleanExtra("bili_playback_benchmark", false)) return false;
        String mode = mActivity.getIntent().getStringExtra("bili_bench_surface");
        return "timeline-es2".equals(mode) || "timeline-es3".equals(mode);
    }

    private int getDfmGlesBenchmarkVersion() {
        if (!tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                || !mActivity.getIntent().getBooleanExtra("bili_playback_benchmark", false)) return 0;
        String mode = mActivity.getIntent().getStringExtra("bili_bench_surface");
        return "dfm-gles3".equals(mode) ? 3 : "dfm-gles2".equals(mode) ? 2 : 0;
    }

    private boolean isDfmCanvasBenchmark() {
        return tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                && mActivity.getIntent().getBooleanExtra("bili_playback_benchmark", false)
                && "dfm-view".equals(mActivity.getIntent().getStringExtra("bili_bench_surface"));
    }

    private static String getSystemProperty(String key, String fallback) {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            Object value = properties.getMethod("get", String.class, String.class)
                    .invoke(null, key, fallback);
            return value instanceof String ? (String) value : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /**
     * 解析弹幕渲染方式：
     * TextureView 视频只能和窗口内的弹幕层合成，避免透明 SurfaceView 挖洞。
     */
    private String resolveRenderMode() {
        if (isDfmCanvasBenchmark()) return "dfm-view";
        int sdk = SdkHelper.getSdkInt();
        if (mVideoTextureView) {
            String mode = SharedPreferencesUtil.getString(KEY_RENDER_MODE, "view");
            int gles = requestedGlesVersion(mode);
            if (gles != 0) return mUseSimpleEngine ? "texture-es" + gles : "dfm-gles" + gles;
            return "texture".equals(mode) ? "texture" : "view";
        }
        String defaultMode = sdk < 5 ? "view" : "surface";
        String mode = SharedPreferencesUtil.getString(KEY_RENDER_MODE, defaultMode);
        int gles = requestedGlesVersion(mode);
        if (gles != 0) return mUseSimpleEngine ? "surface-es" + gles : "dfm-gles" + gles;
        return "view".equals(mode) ? "view" : "surface";
    }

    private int requestedGlesVersion(String mode) {
        int sdk = SdkHelper.getSdkInt();
        if (sdk < (mVideoTextureView ? 14 : mUseSimpleEngine ? 8 : 12)) return 0;
        if ("gles2".equals(mode) || "surface-es2".equals(mode) || "texture-es2".equals(mode)
                || "dfm-gles2".equals(mode)) return 2;
        if ("gles3".equals(mode) || "surface-es3".equals(mode) || "texture-es3".equals(mode)
                || "dfm-gles3".equals(mode) || "gles-auto".equals(mode)) return sdk >= 18 ? 3 : 2;
        return 0;
    }

    private IDanmakuView createDanmakuWidget() {
        String mode = resolveRenderMode();
        if ("dfm-view".equals(mode)) return new DanmakuCanvasBenchmarkView(mActivity,
                mActivity.getIntent().getBooleanExtra("bili_bench_legacy_view_pacing", true),
                mActivity.getIntent().getBooleanExtra("bili_bench_cache_catch_up", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_exact_view_cache", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_view_draw_ack", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_background_cache_thread", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_display_priority", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_legacy_cache_schedule", true),
                mActivity.getIntent().getBooleanExtra("bili_bench_display_update_priority", false),
                mActivity.getIntent().getBooleanExtra("bili_bench_offscreen_canvas", false));
        int benchVersion = getDfmGlesBenchmarkVersion();
        int version = benchVersion != 0 ? benchVersion
                : "dfm-gles3".equals(mode) ? 3 : "dfm-gles2".equals(mode) ? 2 : 0;
        if (version != 0 && SdkHelper.getSdkInt() >= (version == 3 ? 18 : 12)) {
            try {
                Class<?> factory = Class.forName("tv.biliclassic.player.danmaku.DanmakuGlesViewFactory");
                return (IDanmakuView) factory.getMethod(mVideoTextureView ? "createTexture" : "create",
                        android.content.Context.class, Integer.TYPE,
                        Boolean.TYPE).invoke(null, mActivity, Integer.valueOf(version),
                        Boolean.valueOf(benchVersion != 0));
            } catch (RuntimeException e) {
                android.util.Log.w("DfmGles", "Cannot create DFM GLES View", e);
            } catch (Exception e) {
                android.util.Log.w("DfmGles", "Cannot load DFM GLES View", e);
            } catch (LinkageError e) {
                android.util.Log.w("DfmGles", "DFM GLES View unavailable", e);
            }
        }
        if ("view".equals(mode)) {
            return new DanmakuView(mActivity);
        }
        if ("texture".equals(mode) && SdkHelper.getSdkInt() >= 14) {
            try {
                return DanmakuTextureViewFactory.create(mActivity);
            } catch (Throwable t) {
                // Keep the fallback in the same window as the video.
            }
        }
        return mVideoTextureView ? new DanmakuView(mActivity) : new DanmakuSurfaceView(mActivity);
    }

    private void initFullEngine() {
        for (int i = mContainer.getChildCount() - 1; i >= 0; i--) {
            View child = mContainer.getChildAt(i);
            if (child instanceof IDanmakuView) {
                try { ((IDanmakuView) child).release(); } catch (Throwable t) {}
            }
        }
        mContainer.removeAllViews();
        mDanmakuView = createDanmakuWidget();
        mContainer.addView(mDanmakuView.getView(),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        // 注入「视频位置」时钟：完整版弹幕时间轴改为跟随视频位置，从而跟随倍速 / 暂停 / 拖动
        // （DFM 默认走内部墙钟，恒 1x，倍速时弹幕不加速）
        mDanmakuView.setClock(new DrawHandler.Clock() {
            public long getCurrentTime() {
                long pos = getCurrentVideoPosition();
                return pos >= 0 ? pos : 0;
            }
        });

        float textSize = getSavedTextSize();
        float transparency = SharedPreferencesUtil.getFloat(KEY_TRANSPARENCY, 0.4f);
        float speed = SharedPreferencesUtil.getFloat(KEY_SPEED, 1.0f);
        int maxScreen = SharedPreferencesUtil.getInt(KEY_MAX_SCREEN, -1);
        boolean blockTop = SharedPreferencesUtil.getBoolean(KEY_BLOCK_TOP, false);
        boolean blockScroll = SharedPreferencesUtil.getBoolean(KEY_BLOCK_SCROLL, false);
        boolean blockBottom = SharedPreferencesUtil.getBoolean(KEY_BLOCK_BOTTOM, false);
        boolean dupMerge = SharedPreferencesUtil.getBoolean(KEY_DUP_MERGE, false);

        DanmakuGlobalConfig.DEFAULT.setScrollSpeedFactor(1.0f / speed);
        DanmakuGlobalConfig.DEFAULT.setScaleTextSize(textSize);
        applyDanmakuTransparency(transparency);
        DanmakuGlobalConfig.DEFAULT.setMaximumVisibleSizeInScreen(maxScreen);
        DanmakuGlobalConfig.DEFAULT.setFTDanmakuVisibility(!blockTop);
        DanmakuGlobalConfig.DEFAULT.setR2LDanmakuVisibility(!blockScroll);
        DanmakuGlobalConfig.DEFAULT.setFBDanmakuVisibility(!blockBottom);
        DanmakuGlobalConfig.DEFAULT.setL2RDanmakuVisibility(true);
        DanmakuGlobalConfig.DEFAULT.setSpecialDanmakuVisibility(true);
        DanmakuGlobalConfig.DEFAULT.setDuplicateMergingEnabled(dupMerge);

        applyStrokeScale();

        if (mCid > 0) {
            mDanmakuUrl = "https://comment.bilibili.com/" + mCid + ".xml";
            mDanmakuCacheFile = new File(mActivity.getCacheDir(), "danmaku_" + mCid + ".xml");
        }

        if (mOfflineDanmakuFile != null && mOfflineDanmakuFile.exists() && mOfflineDanmakuFile.length() > 0) {
            mDanmakuCacheFile = mOfflineDanmakuFile;
            mDanmakuUrl = null;
        }

        if (mDanmakuUrl != null || (mDanmakuCacheFile != null && mDanmakuCacheFile.exists())) {
            startLoadDanmaku();
        }
    }

    private static float getSavedTextSize() {
        return SharedPreferencesUtil.getFloat(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE);
    }

    private void applyDanmakuTransparency(float v) {
        float alpha = 1.0f - v;
        DanmakuGlobalConfig.DEFAULT.setDanmakuTransparency(alpha);
        SharedPreferencesUtil.putFloat(KEY_TRANSPARENCY, v);
        mTransparencyHidden = alpha <= 0.01f;
        if (mContainer != null) {
            if (mTransparencyHidden) {
                if (mDanmakuView != null) mDanmakuView.pause();
                if (mSimpleEngine != null) mSimpleEngine.pauseDanmaku();
                mContainer.setVisibility(View.INVISIBLE);
            } else if (mEnabled) {
                mContainer.setVisibility(View.VISIBLE);
                if (mVideoStarted && !mPaused) {
                    if (mSimpleEngine != null) {
                        if (mSeekPending) mSimpleEngine.seekTo(Math.max(0L, getCurrentVideoPosition()));
                        mSeekPending = false;
                        mSimpleEngine.resumeDanmaku();
                    } else if (mDanmakuStarted && mDanmakuView != null) {
                        if (mSeekPending) {
                            mSeekPending = false;
                            mDanmakuView.seekTo(Math.max(0L, getCurrentVideoPosition()));
                        } else {
                            mDanmakuView.resume();
                        }
                    } else {
                        startFullEngineIfReady();
                    }
                }
            }
        }
        if (mSimpleEngine != null) mSimpleEngine.setDanmakuOpacity(alpha);
    }

    public boolean isTransparencyHidden() {
        return mTransparencyHidden;
    }

    private void applyStrokeScale() {
        float scale = SharedPreferencesUtil.getFloat(KEY_STROKE_SCALE, 1.0f);
        master.flame.danmaku.danmaku.model.android.AndroidDisplayer.setShadowRadius(4.0f * scale);
        master.flame.danmaku.danmaku.model.android.AndroidDisplayer.setPaintStorkeWidth(3.5f * scale);
        master.flame.danmaku.danmaku.model.android.AndroidDisplayer.clearTextHeightCache();
        if (mDanmakuView != null) {
            mDanmakuView.clearCache();
        }
    }

    public void release() {
        mReleased = true;
        cancelOpeningFrame();
        mDanmakuLoadStarted = false;
        stopLivePolling();
        dismissAllPanels();
        if (mSharedDanmakuPlayer != null) {
            mSharedDanmakuPlayer.setSharedDanmaku(null);
            mSharedDanmakuPlayer = null;
        }
        if (mSimpleEngine != null) {
            mSimpleEngine.releaseDanmaku();
            mSimpleEngine = null;
        }
        if (mDanmakuView != null) {
            if (mDanmakuView instanceof DanmakuCanvasBenchmarkView)
                ((DanmakuCanvasBenchmarkView) mDanmakuView).logBenchmarkSummary();
            mDanmakuView.release();
            mDanmakuView = null;
        }
        mLoaded = false;
        mDanmakuStarted = false;
        mVideoStarted = false;
    }

    private void stopLivePolling() {
        mLivePolling = false;
        Thread t = mLivePollThread;
        mLivePollThread = null;
        if (t != null) t.interrupt();
        synchronized (mSeenIds) {
            mSeenIds.clear();
        }
        synchronized (mPendingLive) {
            mPendingLive.clear();
        }
    }

    public interface PositionProvider {
        long getCurrentPosition();
    }

    public boolean attachSharedDanmaku(IjkMediaPlayer player) {
        if (mSharedDanmakuPlayer == player) return true;
        if (mSimpleEngine == null || mRequestIndependentGles || mIsLive || SdkHelper.getSdkInt() < 8
                || !tv.biliclassic.player.LegacyGles2Probe.isAvailable())
            return false;
        try {
            Class<?> impl = Class.forName("tv.biliclassic.player.danmaku.SimpleDanmakuSharedRenderer");
            IjkMediaPlayer.SharedDanmaku callback = (IjkMediaPlayer.SharedDanmaku)
                    impl.getConstructor(SimpleDanmakuEngine.class).newInstance(mSimpleEngine);
            if (!player.setSharedDanmaku(callback)) return false;
            mSharedDanmakuPlayer = player;
            mSimpleEngine.enableSharedTimeline();
            mSimpleEngine.setSurfaceRenderer("timeline-shared");
            mContainer.removeAllViews();
            return true;
        } catch (Exception e) {
            android.util.Log.w("BT-5", "Shared video surface unavailable", e);
            return false;
        } catch (LinkageError e) {
            android.util.Log.w("BT-5", "Shared GLES2 renderer unavailable", e);
            return false;
        }
    }

    public boolean hasSharedDanmaku(IMediaPlayer player) {
        return player != null && mSharedDanmakuPlayer == player;
    }

    public void onVideoPrepared(IMediaPlayer mp) {
        mMediaPlayer = mp;
        setPositionProvider(new PositionProvider() {
            public long getCurrentPosition() {
                try {
                    return mMediaPlayer.getCurrentPosition();
                } catch (Exception e) {
                    android.util.Log.e("BT-5", "getCurrentPosition error: " + e.getMessage());
                    return 0;
                }
            }
        });
    }

    // 通用播放位置源（兼容系统 MediaPlayer 等非 IJK 播放器）
    public void setPositionProvider(PositionProvider provider) {
        mPosProvider = provider;
        mVideoPrepared = true;
        if (mSimpleEngine != null) {
        mSimpleEngine.setTimeProvider(new SimpleDanmakuEngine.VideoTimeProvider() {
                public long getCurrentPosition() {
                    long pos = getCurrentVideoPosition();
                    return pos >= 0 ? pos : 0;
                }
            });
        }
    }

    // 当前弹幕时钟（ms）：全引擎返回视图时钟，简易引擎直接跟随视频位置
    public void onVideoStarted() {
        mVideoStarted = true;
        startFullEngineIfReady();
    }

    public boolean supportsOpeningFrame() {
        return !mIsLive && !mReleased && mDanmakuLoadStarted && mEnabled && !mTransparencyHidden
                && !mDanmakuStarted && mDanmakuView instanceof IDanmakuView.OpeningFrame;
    }

    public void prepareOpeningFrame(long position, Runnable onPresented) {
        mOpeningFramePosition = position;
        mOpeningFrameReady = onPresented;
        prepareOpeningFrameIfLoaded();
    }

    private void prepareOpeningFrameIfLoaded() {
        if (mOpeningFrameReady == null || !mLoaded || !supportsOpeningFrame()) return;
        Runnable onPresented = mOpeningFrameReady;
        mOpeningFrameReady = null;
        ((IDanmakuView.OpeningFrame) mDanmakuView).prepareOpeningFrame(mOpeningFramePosition, onPresented);
    }

    public void cancelOpeningFrame() {
        mOpeningFrameReady = null;
        if (mDanmakuView instanceof IDanmakuView.OpeningFrame) {
            ((IDanmakuView.OpeningFrame) mDanmakuView).cancelOpeningFrame();
        }
    }

    private void startFullEngineIfReady() {
        if (mVideoStarted && mLoaded && mEnabled && !mPaused && !mTransparencyHidden
                && mDanmakuView != null && !mDanmakuStarted && !mReleased) {
            mDanmakuView.start(mIsLive ? 0L : Math.max(0L, getCurrentVideoPosition()));
            mDanmakuStarted = true;
            mSeekPending = false;
        }
    }

    public long getCurrentTime() {
        if (mSimpleEngine != null) {
            return mVideoPrepared ? getCurrentVideoPosition() : 0;
        }
        if (mDanmakuView != null) {
            return mDanmakuView.getCurrentTime();
        }
        return 0;
    }

    private long getCurrentVideoPosition() {
        if (mPosProvider != null) {
            try { return mPosProvider.getCurrentPosition(); } catch (Exception e) {}
        }
        if (mMediaPlayer != null) {
            try { return mMediaPlayer.getCurrentPosition(); } catch (Exception e) {}
        }
        return 0;
    }

    public void alignAfterSeek() {
        // DFM seekTo also starts its frame loop. Defer it until video may run.
        if (!mIsLive) mSeekPending = true;
    }

    public void pause() {
        boolean wasPaused = mPaused;
        mPaused = true;
        if (mSimpleEngine != null) {
            mSimpleEngine.setPlaybackAllowed(false);
            mSimpleEngine.pauseDanmaku();
        } else if (mDanmakuView != null && mDanmakuStarted && !wasPaused) {
            mDanmakuView.pause();
        }
    }

    public void resume() {
        boolean wasPaused = mPaused;
        mPaused = false;
        if (mTransparencyHidden || !mEnabled) return;
        if (mSimpleEngine != null) {
            mSimpleEngine.setPlaybackAllowed(true);
            if (!mSimpleEngine.isLoaded()) mSimpleEngine.start();
            if (mSeekPending) mSimpleEngine.seekTo(Math.max(0L, getCurrentVideoPosition()));
            mSeekPending = false;
            mSimpleEngine.resumeDanmaku();
        } else if (!mDanmakuStarted) {
            startFullEngineIfReady();
        } else if (mDanmakuView != null) {
            if (mSeekPending) {
                mSeekPending = false;
                mDanmakuView.seekTo(Math.max(0L, getCurrentVideoPosition()));
            } else if (wasPaused) {
                mDanmakuView.resume();
            }
        }
    }

    public void toggleVisibility() {
        mEnabled = !mEnabled;
        updateVisibility();
    }

    public boolean isEnabled() { return mEnabled; }
    public boolean isLoaded() { return mLoaded; }

    private void updateVisibility() {
        if (mSimpleEngine != null) {
            if (mEnabled != mSimpleEngine.isEnabled()) mSimpleEngine.toggleVisibility();
        } else if (mDanmakuView != null) {
            if (mEnabled) mDanmakuView.show(); else mDanmakuView.hide();
        }
    }

    // 用 FrameLayout 包裹视图并右对齐，MATCH_PARENT PopupWindow 时安全区挤压左侧空白区域
    private android.view.View wrapRight(android.view.View content) {
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(mActivity);
        wrapper.setBackgroundDrawable(null);
        wrapper.addView(content, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.RIGHT));
        return wrapper;
    }

    public void showOptionsPanel() {
        if (mOptionsPanel != null && mOptionsPanel.isShowing()) {
            mOptionsPanel.dismiss();
            return;
        }
        dismissAllPanels();

        if (mUseSimpleEngine) {
            showSimpleOptionsPanel();
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(mActivity);
        View panel = inflater.inflate(R.layout.bili_app_player_options_pannel_danmaku, null);

        TextView titleView = (TextView) panel.findViewById(R.id.title);
        if (titleView != null) {
            titleView.setText(R.string.Player_danmaku_options_pannel_title);
        }

        View closeBtn = panel.findViewById(R.id.close);
        if (closeBtn != null) {
            closeBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dismissAllPanels(); }
            });
        }

        wireBlockCb(panel, R.id.option_block_top,
                SharedPreferencesUtil.getBoolean(KEY_BLOCK_TOP, false), "顶部弹幕",
                new BlockToggle() { public void set(boolean b) {
                    DanmakuGlobalConfig.DEFAULT.setFTDanmakuVisibility(!b);
                    SharedPreferencesUtil.putBoolean(KEY_BLOCK_TOP, b);
                }});
        wireBlockCb(panel, R.id.option_block_scroll,
                SharedPreferencesUtil.getBoolean(KEY_BLOCK_SCROLL, false), "滚动弹幕",
                new BlockToggle() { public void set(boolean b) {
                    DanmakuGlobalConfig.DEFAULT.setR2LDanmakuVisibility(!b);
                    SharedPreferencesUtil.putBoolean(KEY_BLOCK_SCROLL, b);
                }});
        wireBlockCb(panel, R.id.option_block_bottom,
                SharedPreferencesUtil.getBoolean(KEY_BLOCK_BOTTOM, false), "底部弹幕",
                new BlockToggle() { public void set(boolean b) {
                    DanmakuGlobalConfig.DEFAULT.setFBDanmakuVisibility(!b);
                    SharedPreferencesUtil.putBoolean(KEY_BLOCK_BOTTOM, b);
                }});
        wireBlockCb(panel, R.id.option_block_guest, false, "游客弹幕",
                new BlockToggle() { public void set(boolean b) {
                    DanmakuGlobalConfig.DEFAULT.blockGuestDanmaku(b);
                    SharedPreferencesUtil.putBoolean(KEY_BLOCK_GUEST, b);
                }});

        wireBlockCb(panel, R.id.option_block_colorful, false, "彩色弹幕",
                new BlockToggle() { public void set(boolean b) {
                    if (b) {
                        DanmakuGlobalConfig.DEFAULT.setColorValueWhiteList(0xFFFFFF, 0xFFFFFFFF);
                    } else {
                        DanmakuGlobalConfig.DEFAULT.setColorValueWhiteList((Integer[]) null);
                    }
                    SharedPreferencesUtil.putBoolean(KEY_BLOCK_COLORFUL, b);
                }});

        CheckBox dupCb = (CheckBox) panel.findViewById(R.id.options_duplicate_merging_enable);
        if (dupCb != null) {
            dupCb.setChecked(SharedPreferencesUtil.getBoolean(KEY_DUP_MERGE, false));
            dupCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton b, boolean c) {
                    DanmakuGlobalConfig.DEFAULT.setDuplicateMergingEnabled(c);
                    SharedPreferencesUtil.putBoolean(KEY_DUP_MERGE, c);
                    toast((c ? "已开启" : "已关闭") + "合并重复弹幕");
                }
            });
        }

        wireSeek(panel, R.id.option_danmaku_textsize, 0.5f, 3.0f,
                DanmakuGlobalConfig.DEFAULT.scaleTextSize, "字号缩放",
                new SeekCallback() { public void onChanged(float v) {
                    DanmakuGlobalConfig.DEFAULT.setScaleTextSize(v);
                    SharedPreferencesUtil.putFloat(KEY_TEXT_SIZE, v);
                }});
        wireSeek(panel, R.id.option_danmaku_max_on_screen, 1f, 100f,
                DanmakuGlobalConfig.DEFAULT.maximumNumsInScreen < 0 ? 50f : DanmakuGlobalConfig.DEFAULT.maximumNumsInScreen,
                "同屏密度",
                new SeekCallback() { public void onChanged(float v) {
                    DanmakuGlobalConfig.DEFAULT.setMaximumVisibleSizeInScreen((int) v);
                    SharedPreferencesUtil.putInt(KEY_MAX_SCREEN, (int) v);
                }});
        wireSeek(panel, R.id.option_danmaku_scroll_speed_factor, 0.5f, 3.0f,
                1.0f / DanmakuGlobalConfig.DEFAULT.scrollSpeedFactor, "弹幕速度",
                new SeekCallback() { public void onChanged(float v) {
                    DanmakuGlobalConfig.DEFAULT.setScrollSpeedFactor(1.0f / v);
                    SharedPreferencesUtil.putFloat(KEY_SPEED, v);
                }});
        wireSeek(panel, R.id.option_danmaku_transparency, 0f, 1.0f,
                1.0f - DanmakuGlobalConfig.DEFAULT.transparency / 255f, "弹幕透明度",
                new SeekCallback() { public void onChanged(float v) {
                    applyDanmakuTransparency(v);
                }});
        final float savedStroke = SharedPreferencesUtil.getFloat(KEY_STROKE_SCALE, 1.0f);
        wireSeek(panel, R.id.option_danmaku_stroke_width_scaling, 0.5f, 2.0f, savedStroke, "描边大小",
                new SeekCallback() { public void onChanged(float v) {
                    SharedPreferencesUtil.putFloat(KEY_STROKE_SCALE, v);
                    applyStrokeScale();
                }});

        mOptionsPanel = new PopupWindow(wrapRight(panel),
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, true);
        mOptionsPanel.setAnimationStyle(R.style.Animation_SidePannel);
        mOptionsPanel.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        tv.biliclassic.util.SdkHelper.setOnDismissListener(mOptionsPanel, new Runnable() {
            public void run() { mOptionsPanel = null; }
        });

        View root = mActivity.getWindow().getDecorView();
        mOptionsPanel.showAtLocation(root, Gravity.RIGHT, 0, 0);
        if (SdkHelper.getSdkInt() >= 28) {
            tv.biliclassic.util.SdkHelper.onViewAttached(panel, new Runnable() {
                public void run() {
                    tv.biliclassic.player.BiliPlayerActivity.applyPopupCutout(mOptionsPanel);
                }
            });
        }
    }

    public void showInputPanel(final PlayControl playControl) {
        if (mUseSimpleEngine) {
            toast("简易引擎暂不支持发送弹幕");
            return;
        }
        if (mInputOverlay == null && mInputStub != null) {
            if (!(mInputStub.getParent() instanceof android.view.ViewGroup)) {
                mInputStub = null;
                return;
            }
            try {
                mInputOverlay = mInputStub.inflate();
                mInputStub = null;
            } catch (Exception e) {
                mInputStub = null;
                return;
            }
            if (mInputOverlay != null) {
                final EditText inputEdit = (EditText) mInputOverlay.findViewById(R.id.input);
                View clearBtn = mInputOverlay.findViewById(R.id.clear);
                View sendBtn = mInputOverlay.findViewById(R.id.send);

                View optionsView = mInputOverlay.findViewById(R.id.danmaku_input_options);
                final RadioGroup modeGroup = (RadioGroup) optionsView.findViewById(R.id.input_options_group_type);
                final RadioGroup sizeGroup = (RadioGroup) optionsView.findViewById(R.id.input_options_group_textsize);
                final View basicOptions = optionsView.findViewById(R.id.input_options_basic);
                final View moreOptions = optionsView.findViewById(R.id.input_options_more);
                final RadioButton currentColor = (RadioButton) optionsView.findViewById(
                        R.id.input_options_color_current);
                final RadioGroup colorGroup = (RadioGroup) optionsView.findViewById(
                        R.id.input_options_color_group);

                if (currentColor != null) {
                    currentColor.setBackgroundColor(0xFF000000 | mInputColor);
                }
                if (colorGroup != null) {
                    colorGroup.setVisibility(View.GONE);
                }
                if (moreOptions != null && colorGroup != null) {
                    moreOptions.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            if (basicOptions != null) basicOptions.setVisibility(View.GONE);
                            moreOptions.setVisibility(View.GONE);
                            ViewGroup.LayoutParams params = colorGroup.getLayoutParams();
                            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                            colorGroup.setLayoutParams(params);
                            colorGroup.setVisibility(View.VISIBLE);
                        }
                    });
                }
                if (colorGroup != null) {
                    for (int i = 0; i < colorGroup.getChildCount(); i++) {
                        View colorOption = colorGroup.getChildAt(i);
                        colorOption.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                Object tag = v.getTag();
                                if (tag != null) {
                                    try {
                                        mInputColor = Integer.parseInt(tag.toString(), 16);
                                    } catch (NumberFormatException ignored) {
                                        mInputColor = DanmakuApi.COLOR_WHITE;
                                    }
                                }
                                if (currentColor != null) {
                                    currentColor.setBackgroundColor(0xFF000000 | mInputColor);
                                }
                                colorGroup.setVisibility(View.GONE);
                                if (basicOptions != null) basicOptions.setVisibility(View.VISIBLE);
                                if (moreOptions != null) moreOptions.setVisibility(View.VISIBLE);
                            }
                        });
                    }
                }

                if (clearBtn != null) {
                    clearBtn.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { hideInputPanel(playControl); }
                    });
                }
                if (sendBtn != null) {
                    sendBtn.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            String text = inputEdit != null ? inputEdit.getText().toString().trim() : "";
                            if (text.length() == 0) {
                                toast("请输入弹幕内容");
                                return;
                            }
                            int mode = 1;
                            if (modeGroup != null) {
                                int checkedId = modeGroup.getCheckedRadioButtonId();
                                if (checkedId == R.id.input_options_top_type) {
                                    mode = 5;
                                } else if (checkedId == R.id.input_options_bottom_type) {
                                    mode = 4;
                                } else {
                                    mode = 1;
                                }
                            }
                            int textSize = 25;
                            if (sizeGroup != null) {
                                int checkedId = sizeGroup.getCheckedRadioButtonId();
                                if (checkedId == R.id.input_options_small_textsize) {
                                    textSize = 18;
                                } else {
                                    textSize = 25;
                                }
                            }
                            hideInputPanel(playControl);
                            sendDanmaku(text, mode, textSize, mInputColor);
                        }
                    });
                }
            }
        }
        mWasPlayingBeforeInput = playControl.isPlaying();
        if (mWasPlayingBeforeInput) {
            playControl.pausePlayer();
            if (mSimpleEngine != null && mLoaded) {
                mSimpleEngine.pauseDanmaku();
            } else if (mDanmakuView != null && mLoaded) {
                mDanmakuView.pause();
            }
        }
        if (mInputOverlay != null) {
            View optionsView = mInputOverlay.findViewById(R.id.danmaku_input_options);
            if (optionsView != null) {
                View basicOptions = optionsView.findViewById(R.id.input_options_basic);
                View moreOptions = optionsView.findViewById(R.id.input_options_more);
                View colorGroup = optionsView.findViewById(R.id.input_options_color_group);
                if (basicOptions != null) basicOptions.setVisibility(View.VISIBLE);
                if (moreOptions != null) moreOptions.setVisibility(View.VISIBLE);
                if (colorGroup != null) colorGroup.setVisibility(View.GONE);
            }
            mInputOverlay.setVisibility(View.VISIBLE);
        }
    }

    public void hideInputPanel(PlayControl playControl) {
        if (mInputOverlay != null) {
            mInputOverlay.setVisibility(View.GONE);
        }
        if (mSimpleEngine != null && mLoaded) {
            mSimpleEngine.resumeDanmaku();
        } else if (mDanmakuView != null && mLoaded) {
            mDanmakuView.resume();
        }
        if (mWasPlayingBeforeInput && playControl.isPrepared()) {
            playControl.resumePlayer();
        }
    }

    public boolean isInputVisible() {
        return mInputOverlay != null && mInputOverlay.getVisibility() == View.VISIBLE;
    }

    public boolean isOptionsPanelShowing() {
        return mOptionsPanel != null && mOptionsPanel.isShowing();
    }

    public void dismissAllPanels() {
        if (mOptionsPanel != null && mOptionsPanel.isShowing()) {
            mOptionsPanel.dismiss();
            mOptionsPanel = null;
        }
    }

    private void startLoadDanmaku() {
        if (mDanmakuLoadStarted) return;
        mDanmakuLoadStarted = true;
        notifyLoadStarted();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    downloadDanmakuXml();
                    if (!mReleased) {
                        mActivity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!mReleased) prepareDanmakuParser();
                            }
                        });
                    }
                } catch (final Exception e) {
                    android.util.Log.e("DanmakuManager", "弹幕加载失败: " + e.getMessage());
                }
            }
        }).start();
    }

    private void downloadDanmakuXml() throws Exception {
        if (mDanmakuCacheFile != null && mDanmakuCacheFile.exists() && mDanmakuCacheFile.length() > 0) {
            android.util.Log.e("DanmakuManager", "使用缓存的弹幕文件: " + mDanmakuCacheFile.getAbsolutePath());
            return;
        }

        java.net.URL url = new java.net.URL(mDanmakuUrl);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();

        if (mDanmakuUrl.startsWith("https")) {
            try {
                javax.net.ssl.SSLSocketFactory sslFactory = NetWorkUtil.getTrustAllSSLSocketFactory();
                if (sslFactory != null) {
                    ((javax.net.ssl.HttpsURLConnection) conn).setSSLSocketFactory(sslFactory);
                }
                ((javax.net.ssl.HttpsURLConnection) conn).setHostnameVerifier(NetWorkUtil.TRUST_ALL_HOSTNAMES);
            } catch (Exception e) {
                android.util.Log.e("DanmakuManager", "SSL设置失败: " + e.getMessage());
            }
        }

        conn.setRequestProperty("Referer", "https://www.bilibili.com/");
        conn.setRequestProperty("User-Agent", NetWorkUtil.USER_AGENT_WEB);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.connect();

        InputStream is = null;
        ByteArrayOutputStream baos = null;
        try {
            is = conn.getInputStream();
            baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int len;
            while ((len = is.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            byte[] rawData = baos.toByteArray();
            byte[] decompressed = decompress(rawData);
            if (decompressed != null) {
                rawData = decompressed;
            }
            if (rawData == null || rawData.length == 0) {
                throw new java.io.IOException("empty danmaku file");
            }
            if (mDanmakuCacheFile != null) {
                FileOutputStream fos = new FileOutputStream(mDanmakuCacheFile);
                fos.write(rawData);
                fos.close();
            }
        } finally {
            if (baos != null) baos.close();
            if (is != null) is.close();
            conn.disconnect();
        }
    }

    private byte[] decompress(byte[] data) {
        if (data.length > 0 && data[0] == '<') return null;
        Inflater decompresser = new Inflater(true);
        decompresser.reset();
        decompresser.setInput(data);
        ByteArrayOutputStream o = new ByteArrayOutputStream(data.length);
        try {
            byte[] buf = new byte[2048];
            while (!decompresser.finished()) {
                o.write(buf, 0, decompresser.inflate(buf));
            }
            return o.toByteArray();
        } catch (Exception e) {
            android.util.Log.e("DanmakuManager", "弹幕解压失败: " + e.getMessage());
            return null;
        } finally {
            try { o.close(); } catch (Exception e) {}
            decompresser.end();
        }
    }

    private void prepareSimpleEngine() {
        try {
            mSimpleEngine.setDanmakuData(mDanmakuCacheFile);
            mLoaded = true;
            notifyLoadFinished(true);
        } catch (Exception e) {
            android.util.Log.e("DanmakuManager", "简易弹幕初始化失败: " + e.getMessage());
        }
    }

    private void prepareDanmakuParser() {
        if (mDanmakuCacheFile == null || !mDanmakuCacheFile.exists()) return;

        if (mUseSimpleEngine) {
            prepareSimpleEngine();
            return;
        }

        if (mDanmakuView == null) return;

        try {
            ILoader loader = DanmakuLoaderFactory.create(DanmakuLoaderFactory.TAG_BILI);
            if (loader == null) return;
            loader.load(mDanmakuCacheFile.getAbsolutePath());
            BaseDanmakuParser parser = new BiliDanmukuParser();
            IDataSource<?> dataSource = loader.getDataSource();
            parser.load(dataSource);

            mDanmakuView.setCallback(new DrawHandler.Callback() {
                @Override
                public void prepared() {
                    mActivity.runOnUiThread(new Runnable() {
                        public void run() {
                            if (mReleased || mDanmakuView == null) return;
                            mLoaded = true;
                            notifyLoadFinished(true);
                            prepareOpeningFrameIfLoaded();
                            startFullEngineIfReady();
                        }
                    });
                }

                @Override
                public void updateTimer(DanmakuTimer timer) {
                }
            });

            mDanmakuView.enableDanmakuDrawingCache(true);
            mDanmakuView.prepare(parser);
            android.util.Log.e("DanmakuManager", "弹幕 prepare 已调用");
        } catch (IllegalDataException e) {
            android.util.Log.e("DanmakuManager", "弹幕数据异常: " + e.getMessage());
        } catch (Exception e) {
            android.util.Log.e("DanmakuManager", "弹幕解析异常: " + e.getMessage());
        }
    }

    private void sendDanmaku(final String text, final int mode, final int textSize,
                             final int color) {
        if (mIsLive) {
            sendLiveDanmaku(text, mode, textSize, color);
            return;
        }
        if (mCid <= 0) {
            toast("无法发送弹幕：缺少视频信息");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    long progress = 0;
                    if (mVideoPrepared) {
                        progress = getCurrentVideoPosition();
                    }
                    int result = DanmakuApi.sendVideoDanmakuByAid(
                            mCid, text, mAid, progress,
                            color, mode);
                    final String msg;
                    if (result == 0) {
                        msg = "弹幕发送成功";
                        if (mDanmakuView != null && mLoaded) {
                            BaseDanmaku danmaku = master.flame.danmaku.danmaku.parser.DanmakuFactory
                                    .createDanmaku(getDanmakuType(mode));
                            if (danmaku != null) {
                                danmaku.text = text;
                                danmaku.padding = 5;
                                danmaku.priority = 1;
                                danmaku.textColor = 0xFF000000 | color;
                                danmaku.textSize = textSize * (mDanmakuView.getWidth() / 640f);
                                danmaku.time = mDanmakuView.getCurrentTime() + 100;
                                danmaku.isLive = false;
                                mDanmakuView.addDanmaku(danmaku);
                            }
                        }
                    } else {
                        msg = "弹幕发送失败，code=" + result;
                    }
                    mActivity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() { toast(msg); }
                    });
                } catch (final Exception e) {
                    android.util.Log.e("DanmakuManager", "发送弹幕异常: " + e.getMessage());
                    final String errMsg = e.getMessage();
                    mActivity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() { toast("弹幕发送失败: " + errMsg); }
                    });
                }
            }
        }).start();
    }

    /** 发送直播弹幕：调用 msg/send，成功后本地即时上屏 */
    private void sendLiveDanmaku(final String text, final int mode, final int textSize,
                                 final int color) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int result = LiveApi.sendLiveDanmaku(mLiveRoomId, text, color, mode,
                            textSize > 0 ? textSize : 25);
                    final String msg;
                    if (result == 0) {
                        msg = "弹幕发送成功";
                        final LiveDanmaku dm = new LiveDanmaku();
                        dm.text = text;
                        dm.color = color;
                        dm.mode = mode;
                        mActivity.runOnUiThread(new Runnable() {
                            public void run() { addLiveDanmakuToEngine(dm); }
                        });
                    } else {
                        msg = "弹幕发送失败，code=" + result;
                    }
                    mActivity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() { toast(msg); }
                    });
                } catch (final Exception e) {
                    android.util.Log.e("DanmakuManager", "发送直播弹幕异常: " + e.getMessage());
                    final String errMsg = e.getMessage();
                    mActivity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() { toast("弹幕发送失败: " + errMsg); }
                    });
                }
            }
        }).start();
    }

    private int getDanmakuType(int mode) {
        if (mode == 5) {
            return BaseDanmaku.TYPE_FIX_TOP;
        } else if (mode == 4) {
            return BaseDanmaku.TYPE_FIX_BOTTOM;
        } else {
            return BaseDanmaku.TYPE_SCROLL_RL;
        }
    }

    private void showSimpleOptionsPanel() {
        LayoutInflater inflater = LayoutInflater.from(mActivity);
        View panel = inflater.inflate(R.layout.bili_app_player_options_pannel_danmaku, null);

        TextView titleView = (TextView) panel.findViewById(R.id.title);
        if (titleView != null) {
            titleView.setText(R.string.Player_danmaku_options_pannel_title);
        }

        View closeBtn = panel.findViewById(R.id.close);
        if (closeBtn != null) {
            closeBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dismissAllPanels(); }
            });
        }

        hideIfNotNull(panel, R.id.options_block_group);
        hideIfNotNull(panel, R.id.option_block_top);
        hideIfNotNull(panel, R.id.option_block_scroll);
        hideIfNotNull(panel, R.id.option_block_bottom);
        hideIfNotNull(panel, R.id.option_block_guest);
        hideIfNotNull(panel, R.id.option_block_colorful);
        hideIfNotNull(panel, R.id.options_duplicate_merging_enable);
        hideIfNotNull(panel, R.id.option_danmaku_stroke_width_scaling);

        hideSectionHeaders(panel);

        float textScale = getSavedTextSize();
        float speed = SharedPreferencesUtil.getFloat(KEY_SPEED, 1.0f);
        float alpha = 1.0f - SharedPreferencesUtil.getFloat(KEY_TRANSPARENCY, 0.4f);
        int maxScreen = SharedPreferencesUtil.getInt(KEY_MAX_SCREEN, 50);

        wireSimpleSeek(panel, R.id.option_danmaku_transparency,
                0f, 1.0f, SharedPreferencesUtil.getFloat(KEY_TRANSPARENCY, 0.4f),
                new SeekCallback() { public void onChanged(float v) {
                    applyDanmakuTransparency(v);
                }});

        wireSimpleSeek(panel, R.id.option_danmaku_textsize,
                0.5f, 3.0f, textScale, "字号",
                new SeekCallback() { public void onChanged(float v) {
                    mSimpleEngine.setScaleTextSize(v);
                    SharedPreferencesUtil.putFloat(KEY_TEXT_SIZE, v);
                }});

        wireSimpleSeek(panel, R.id.option_danmaku_scroll_speed_factor,
                0.3f, 3.0f, speed, "速度",
                new SeekCallback() { public void onChanged(float v) {
                    mSimpleEngine.setScrollSpeedFactor(v);
                    SharedPreferencesUtil.putFloat(KEY_SPEED, v);
                }});

        wireSimpleSeek(panel, R.id.option_danmaku_max_on_screen,
                1f, 100f, maxScreen > 0 ? maxScreen : 50f, "密度",
                new SeekCallback() { public void onChanged(float v) {
                    mSimpleEngine.setMaximumVisibleSizeInScreen((int) v);
                    SharedPreferencesUtil.putInt(KEY_MAX_SCREEN, (int) v);
                }});

        mOptionsPanel = new PopupWindow(wrapRight(panel),
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, true);
        mOptionsPanel.setAnimationStyle(R.style.Animation_SidePannel);
        mOptionsPanel.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        tv.biliclassic.util.SdkHelper.setOnDismissListener(mOptionsPanel, new Runnable() {
            public void run() { mOptionsPanel = null; }
        });

        View root = mActivity.getWindow().getDecorView();
        mOptionsPanel.showAtLocation(root, Gravity.RIGHT, 0, 0);
        if (SdkHelper.getSdkInt() >= 28) {
            tv.biliclassic.util.SdkHelper.onViewAttached(panel, new Runnable() {
                public void run() {
                    tv.biliclassic.player.BiliPlayerActivity.applyPopupCutout(mOptionsPanel);
                }
            });
        }
    }

    private void hideIfNotNull(View panel, int id) {
        View v = panel.findViewById(id);
        if (v != null) v.setVisibility(View.GONE);
    }

    private void hideSectionHeaders(View panel) {
        hideSectionTexts(panel);
    }

    private void hideSectionTexts(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                hideSectionTexts(group.getChildAt(i));
            }
        }
        if (view instanceof TextView && view.getId() == View.NO_ID) {
            CharSequence t = ((TextView) view).getText();
            if (t != null && (t.toString().contains("屏蔽") || t.toString().contains("描边"))) {
                view.setVisibility(View.GONE);
            }
        }
    }

    private void wireSimpleSeek(View panel, int containerId, final float min, final float max,
                                float curr, final SeekCallback callback) {
        wireSimpleSeek(panel, containerId, min, max, curr, null, callback);
    }

    private void wireSimpleSeek(View panel, int containerId, final float min, final float max,
                                float curr, String label, final SeekCallback callback) {
        View container = panel.findViewById(containerId);
        if (container == null) return;
        SeekBar sb = (SeekBar) container.findViewById(R.id.seekbar);
        final TextView labelView = (TextView) container.findViewById(R.id.label);
        if (sb == null) return;
        final float range = max - min;
        sb.setMax(100);
        sb.setProgress((int) ((curr - min) / range * 100));
        if (labelView != null) labelView.setText(sb.getProgress() + "%");
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (labelView != null) labelView.setText(progress + "%");
            }
            public void onStartTrackingTouch(SeekBar seekBar) {}
            public void onStopTrackingTouch(SeekBar seekBar) {
                callback.onChanged(min + range * seekBar.getProgress() / 100f);
            }
        });
    }

    private interface BlockToggle { void set(boolean blocked); }
    private interface SeekCallback { void onChanged(float value); }

    private void wireBlockCb(View panel, int cbId, boolean initChecked, final String label, final BlockToggle toggle) {
        CheckBox cb = (CheckBox) panel.findViewById(cbId);
        if (cb == null) return;
        cb.setChecked(initChecked);
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                toggle.set(checked);
                toast((checked ? "已屏蔽" : "已取消屏蔽") + label + "弹幕");
            }
        });
    }

    private void wireSeek(View panel, int containerId, final float min, final float max,
                          float curr, final String label, final SeekCallback callback) {
        View container = panel.findViewById(containerId);
        if (container == null) return;
        SeekBar sb = (SeekBar) container.findViewById(R.id.seekbar);
        final TextView labelView = (TextView) container.findViewById(R.id.label);
        if (sb == null) return;
        final float range = max - min;
        sb.setMax(100);
        sb.setProgress((int) ((curr - min) / range * 100));
        if (labelView != null) labelView.setText(sb.getProgress() + "%");
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (labelView != null) labelView.setText(progress + "%");
            }
            public void onStartTrackingTouch(SeekBar seekBar) {}
            public void onStopTrackingTouch(SeekBar seekBar) {
                callback.onChanged(min + range * seekBar.getProgress() / 100f);
            }
        });
    }

    private void toast(String msg) {
        Toast.makeText(mActivity, msg, Toast.LENGTH_SHORT).show();
    }

    public interface PlayControl {
        boolean isPlaying();
        boolean isPrepared();
        void pausePlayer();
        void resumePlayer();
    }
}
