package tv.biliclassic.player;

import tv.biliclassic.util.Quality;

import tv.biliclassic.util.DeviceUtil;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Message;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import tv.biliclassic.CommentAdapter;
import tv.biliclassic.CommentFragment;
import tv.biliclassic.ProxyStreamService;
import tv.biliclassic.R;
import tv.biliclassic.SettingsActivity;
import tv.biliclassic.UserProfileActivity;
import tv.biliclassic.api.PlayerApi;
import tv.biliclassic.api.SubtitleApi;
import tv.biliclassic.model.PlayerData;
import org.json.JSONArray;
import org.json.JSONObject;
import tv.biliclassic.player.danmaku.DanmakuManager;
import tv.biliclassic.subsettings.DecoderSettingsActivity;
import tv.biliclassic.util.CookieGenerator;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.ImageLoader;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.biliclassic.widget.MarqueeTextView;
import tv.biliclassic.widget.RadioGridGroup;
import tv.danmaku.ijk.media.player.AndroidMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.biliclassic.widget.BatteryView2;
import tv.biliclassic.util.DeviceUtils;
import tv.biliclassic.util.FileProviderCompat;
import tv.biliclassic.util.MediaSessionHelper;
import tv.biliclassic.util.LocalStreamProxy;

import tv.biliclassic.util.DialogUtil;
import tv.biliclassic.util.SdkHelper;
public class BiliPlayerActivity extends Activity implements
        SurfaceHolder.Callback,
        IMediaPlayer.OnPreparedListener,
        IMediaPlayer.OnCompletionListener,
        IMediaPlayer.OnErrorListener,
        IMediaPlayer.OnInfoListener,
        IMediaPlayer.OnBufferingUpdateListener,
        IMediaPlayer.OnSeekCompleteListener {

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        // 播放器不走 BaseActivity，需自己套 Locale，否则跟随系统语言
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 17) {
            super.attachBaseContext(tv.biliclassic.util.LocaleHelper.wrapContext(newBase));
        } else {
            super.attachBaseContext(newBase);
        }
    }

    @Override
    public android.content.res.Resources getResources() {
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 17) {
            return super.getResources();
        }
        android.content.res.Resources res = super.getResources();
        android.content.res.Configuration config = res.getConfiguration();
        config.locale = tv.biliclassic.util.LocaleHelper.getLocale();
        res.updateConfiguration(config, res.getDisplayMetrics());
        return res;
    }

    private static final int MSG_HIDE_CONTROLS = 1;
    private static final int MSG_UPDATE_PROGRESS = 2;
    private static final int MSG_UPDATE_TIME = 3;
    private static final int MSG_UPDATE_SUBTITLE = 4;
    private static final int CONTROL_HIDE_DELAY = 5000;
    private static final int PROGRESS_UPDATE_INTERVAL = 500;
    private long mLastPlaybackStatsTime;
    private static final int TIME_UPDATE_INTERVAL = 30000;
    // 凉腕播放器返回播放进度（测试用）
    private static final int REQ_LIANGWAN_PROGRESS = 0x5A11;

    private static final int DECODER_SYSTEM = 0;
    private static final int DECODER_IJK_HARD = 1;
    private static final int DECODER_IJK_SOFT = 2;

    private static final int COMPLETION_ACTION_LOOP = 0;
    private static final int COMPLETION_ACTION_NEXT = 1;
    private static final int COMPLETION_ACTION_NEXT_LOOP = 2;
    private static final int COMPLETION_ACTION_PAUSE = 3;
    private static final int COMPLETION_ACTION_EXIT = 4;

    private static final int ASPECT_RATIO_ADJUST_CONTENT = 0;
    private static final int ASPECT_RATIO_FILL = 1;
    private static final int ASPECT_RATIO_ADJUST_SCREEN = 2;
    private static final int ASPECT_RATIO_4_3_INSIDE = 3;
    private static final int ASPECT_RATIO_16_9_INSIDE = 4;
    private static final int ASPECT_RATIO_9_16_INSIDE = 5;
    private static final int ASPECT_RATIO_COUNT = 6;

    private static final int RENDERER_SURFACEVIEW = 0;
    private static final int RENDERER_TEXTUREVIEW = 1;

    private static final long BACK_PRESS_INTERVAL = 2000; // 2秒内按两次退出

    private static final int SWIPE_THRESHOLD = 200;

    private View videoView;
    private android.widget.ImageView mBufferingSnapshot;
    private android.graphics.Bitmap mBufferingSnapshotBitmap;
    private SurfaceHolder surfaceHolder;
    private FrameLayout mDanmakuContainer;
    private FrameLayout mResetScaleContainer;
    private Surface mVideoSurface;
    private int mRendererType = RENDERER_SURFACEVIEW;
    private File mOfflineDanmakuFile;
    private IMediaPlayer mediaPlayer;
    private AndroidMediaPlayer splitAudioPlayer;
    private boolean splitAudioEnabled;
    private boolean splitAudioPrepared;
    private long lastSplitAudioSync;
    private View topBar;
    private View bottomBar;
    private ImageView btnBack;
    private ImageView btnPlayPause;
    private SeekBar seekBar;
    private TextView tvCurrentTime;
    private TextView tvTotalTime;
    private TextView tvTitle;
    private TextView tvDateTime;
    private TextView tvNetworkStatus;
    private View mBatteryView;
    private TextView btnResetScale;
    private LinearLayout bufferingGroup;
    private ProgressBar bufferingView;
    private TextView btnAspectRatio;
    private TextView btnDanmaku;
    private TextView btnLock;
    private TextView btnSendDanmaku;
    private TextView btnMediaInfo;
    private BatteryView2 batteryView;

    private String videoUrl;
    private String audioUrl;
    private long mProxyDurationMs;
    private String videoTitle;
    private String cachePath;
    private boolean isLiveStream;
    private int decoderType;
    private LocalStreamProxy localProxy;
    private tv.biliclassic.util.DashTsProxy mDashTsProxy;
    private boolean mDashTsEnabled;
    /** 直播 HLS-TS：LiveTsProxy 串联分片成无界 TS 流（系统解码器专用）。 */
    private tv.biliclassic.util.LiveTsProxy mLiveTsProxy;
    /** LiveInfoActivity 检测到系统解码器 + HLS-TS 分片时传入。 */
    private boolean mLiveTsProxyRequested;

    private boolean isPlaying = false;
    private boolean isPrepared = false;
    private MediaSessionHelper mediaSessionHelper;
    private Runnable mRehideNavRunnable = new Runnable() {
        public void run() { hideSystemUI(); }
    };
    private boolean mIsFirstInit = true;
    private boolean mPlaybackCompleted;
    private boolean controlsVisible = true;
    private boolean surfaceReady = false;
    private boolean pendingPrepare = false;
    private int mSeekWhenPrepared = 0;
    private boolean mNativeStartupPreroll;
    private boolean mStartAfterSeek = false;
    private int mInitialSeekTarget = 0;
    private boolean mInitialSeekHold = false;
    private boolean mInitialSeekAccurateDone = false;
    private boolean mInitialSeekVideoRendered = false;
    private final Runnable mInitialSeekTimeout = new Runnable() {
        public void run() { finishInitialSeekHold(); }
    };

    private boolean mSeekPending = false;
    private long mSeekTarget = 0L;
    private long mQueuedSeekTarget = -1L;
    private final Runnable mSeekTimeout = new Runnable() {
        public void run() {
            if (mSeekPending && mediaPlayer != null) {
                Log.w("BiliPlayer", "Seek callback timed out at " + mSeekTarget);
                finishVideoSeek(mediaPlayer);
            }
        }
    };
    private long mDashTsSeekTargetMs = 0L;
    private boolean mWasPlayingBeforeDashTsSeek = false;
    private Thread mDashTsSeekThread = null;
    /** Extractor position is relative to the restarted TS stream; add this base. */
    private long mDashTsPositionBaseMs = 0L;

    private long mLastUserSeekAt = 0L;
    private long mLastUserSeekPosition = -1L;
    private long mPausedSeekTarget = -1L;
    private long mSeekDisplayTarget = 0L;
    private long mSeekDisplayHoldUntil = 0L;
    private boolean mShowResumeTipOnPrepare = false;
    private int mPendingResumeTipPosition = 0;

    private boolean mTextureViewConfigured = false;
    private static int sPendingSeekPosition = 0;
    private boolean playerLocked = false;
    private DanmakuManager mDanmakuManager;
    private long mAid;
    private long mCid;
    private long mLastBackPressTime = 0;
    private static final long OK_DOUBLE_CLICK_INTERVAL = 300;
    private Handler mOkHandler = new Handler();
    private Runnable mOkSingleClick = new Runnable() {
        public void run() {
            if (!isPrepared) return;
            showControlsWithAutoHide();
        }
    };
    private boolean mAllowDecoderFallback = true;
    private int mLastReportProgress = -1;
    private int mLastKnownPosition = 0;
    private int mPrematureCompletionRetries = 0;
    private int mLastPrematureCompletionPosition = -1;
    private FileInputStream mFileInputStream;

    private final DanmakuManager.PlayControl mPlayControl = new DanmakuManager.PlayControl() {
        public boolean isPlaying() { return isPlaying; }
        public boolean isPrepared() { return isPrepared; }
        public void pausePlayer() {
            if (mediaPlayer != null && isPlaying) togglePlayPause();
        }
        public void resumePlayer() {
            if (mediaPlayer != null && isPrepared && !isPlaying) togglePlayPause();
        }
    };

    private void cancelAutoResume() {
    if (!isPrepared || mediaPlayer == null) return;
    mStartAfterSeek = false;
    seekVideo(0L);
    mLastKnownPosition = 0;
    if (!isPlaying) {
        try {
            mediaPlayer.start();
            isPlaying = true;
        } catch (Throwable ignored) {
        }
    }
    syncDanmakuPlaybackState();
    updatePlayPauseButton();
    updateTimeDisplay();
    restartProgressUpdates();
    }

    private boolean optionsMenuInflated = false;
    private boolean aspectRatioFixed = false;

    private int mDuration = 0;
    private int videoWidth = 0;
    private int videoHeight = 0;
    private float videoDisplayAspectRatio;
    private final IMediaPlayer.OnVideoSizeChangedListener videoSizeListener =
            new IMediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(IMediaPlayer player, int width, int height,
                                               int sarNum, int sarDen) {
                    if (player != mediaPlayer || !isPrepared || width <= 0 || height <= 0) return;
                    float ratio = displayAspectRatio(width, height, sarNum, sarDen);
                    if (videoWidth == width && videoHeight == height && videoDisplayAspectRatio == ratio) return;
                    videoWidth = width;
                    videoHeight = height;
                    videoDisplayAspectRatio = ratio;
                    if (mRendererType == RENDERER_TEXTUREVIEW) {
                        configureTextureViewBufferSize(PlayerCompat.getSurfaceTexture(videoView));
                    }
                    refreshVideoLayout();
                }
            };
    private int currentAspectRatio = ASPECT_RATIO_ADJUST_CONTENT;
    private long mLastApplyTime = 0;

    private int completionAction = COMPLETION_ACTION_PAUSE;
    private boolean enableGesture = true;
    // 右边缘侧滑呼出评论区开关（可在播放选项面板关闭）
    private boolean commentSwipeEnabled = true;
    private boolean keepBackground;
    private boolean backgroundRestoreEnabled = true;
    private boolean autoRotation;
    private boolean portraitRotation;

    private View optionsMenuBtn;
    private ViewStub optionsMenuStub;
    private ViewGroup optionsMenuItems;
    private View optionsMenuItemPlayer;
    private View optionsMenuItemDanmaku;
    private View optionsMenuItemSubtitle;
    private View optionsMenuItemBlock;
    private View optionsMenuItemInfo;
    private View optionsMenuItemSpeed;
    private ViewStub lockOverlayStub;
    private View lockOverlay;
    private View lockUnlockLeft;
    private View lockUnlockRight;
    private boolean lockIconsVisible = false;
    private Runnable lockIconsHideRunnable;
    private ViewStub danmakuInputStub;
    private View commentOverlay;
    private View commentScrim;
    private View commentClose;
    private ListView commentList;
    private TextView commentEmpty;
    private List<CommentFragment.CommentItem> commentItems;
    private CommentAdapter commentAdapter;
    private boolean commentLoaded;
    private float touchStartX;
    private float touchStartY;
    private Set<Long> commentIdSet = new HashSet<Long>();
    private String commentNextCursor = "";
    private boolean commentIsLoading = false;
    private boolean commentIsEnd = false;
    private boolean commentIsLoadingMore = false;
    private tv.biliclassic.widget.LoadingBarView commentFooterBar;
    private float commentTouchStartX = 0;
    private float commentTouchStartY = 0;
    private boolean commentIsSwiping = false;

    private PopupWindow mPlayerOptionsPannel;
    private PopupWindow mPlayerSpeedPannel;
    // 面板自定义倍速（0.25x~3.0x）
    private float mPanelSpeed = 1.0f;
    private static final float SPEED_MIN = 0.25f;
    private static final float SPEED_STEP = 0.05f;
    private static final int SPEED_MAX_PROGRESS = 55; // 0.25 + 55*0.05 = 3.00

    private int mHardwareDecodeRetryCount = 0;
    private static final int MAX_HARDWARE_RETRY = 5;
    private boolean mIsDragging;

    // 流式播放缓冲水位看门狗：预取垫即将耗尽时主动暂停攒数据（转圈），
    // 恢复到安全水位后续播，避免 OpenCore 因数据停滞报错退出
    private boolean mRebuffering = false;
    private static final int PF_PAUSE_AHEAD_BYTES = 48 * 1024;
    private static final int PF_RESUME_AHEAD_BYTES = 320 * 1024;

    private final Runnable mRebufferWatchdog = new Runnable() {
        public void run() {
            maybeRebuffer();
            if (localProxy != null && isPrepared) {
                handler.postDelayed(this, 700);
            }
        }
    };

    private PlayerQualityManager mQualityManager;
    private String[] mQualityNames;
    private int[] mQualityValues;
    private int mCurrentQn;
    private boolean mOfflineMode;
    private boolean mExternalViewIntent;
    private boolean mHideControls;
    private boolean mHideLoading;
    private boolean mForceHwDecode;
    private int mQualitySwitchSeekPos = 0;
    private boolean mErrorToastShown;

    private long[] mCids;
    private String[] mPartNames;
    private int mCurrentPartIndex;

    private TextView mSubtitleView;
    private JSONArray mSubtitleList;
    private SubtitleTimeline mSubtitleTimeline;
    private String mSubtitleLan = "auto";
    private long mSubtitleCid = -1;
    private int mSubtitleCueIndex = -1;
    private int mSubtitleCursor = -1;
    private int mSubtitleRequest;
    private long mSubtitleSeekUntil;
    private boolean mSubtitleForeground;
    private boolean mSubtitleBuffering;
    private boolean mSubtitleLoading;
    private boolean mPendingSubtitleMenu;

    private Handler handler = new Handler() {
        @Override
        public void handleMessage(Message msg) {
            switch (msg.what) {
                case MSG_HIDE_CONTROLS:
                    hideControls();
                    break;
                case MSG_UPDATE_PROGRESS:
                    updateProgress();
                    break;
                case MSG_UPDATE_TIME:
                    updateDateTime();
                    break;
                case MSG_UPDATE_SUBTITLE:
                    updateSubtitle();
                    break;
            }
        }
    };

    private GestureController mGestureController;

    // 加载动画（preloading 布局，动画由 AnimationDrawable 自动播放）
    private View mLoadingOverlay;
    private static final long OPENING_DANMAKU_TIMEOUT_MS = 2500L;
    private boolean mStartWithOpeningDanmaku;
    private OpeningPlayback mOpeningPlayback;

    private final class OpeningPlayback implements Runnable {
        final IMediaPlayer player;
        final DanmakuManager danmaku;
        boolean ready;
        boolean hasOpeningFrame;
        boolean started;
        long videoTimestampBeforeStart;

        OpeningPlayback(IMediaPlayer player, DanmakuManager danmaku) {
            this.player = player;
            this.danmaku = danmaku;
        }

        void startIfReady() {
            if (mOpeningPlayback != this || player != mediaPlayer || isFinishing() || started || !ready
                    || (!mSubtitleForeground && !keepBackground)) return;
            handler.removeCallbacks(this);
            started = true;
            if (hasOpeningFrame) {
                videoTimestampBeforeStart = PlayerCompat.getSurfaceTextureTimestamp(
                        PlayerCompat.getSurfaceTexture(videoView));
            }
            if (isPlaybackBenchmark()) Log.i("BiliBench", "opening video start danmakuReady=" + hasOpeningFrame);
            if (!hasOpeningFrame) mOpeningPlayback = null;
            startPlayerAndRefresh(player, false);
            if (mOpeningPlayback == this) handler.postDelayed(this, 1000L);
        }

        @Override public void run() {
            if (mOpeningPlayback != this) return;
            if (started) {
                cancelOpeningPlayback();
                syncDanmakuPlaybackState();
            } else {
                danmaku.cancelOpeningFrame();
                ready = true;
                startIfReady();
            }
        }
    }
    private ImageView mLoadingIcon;
    private int mLoadingFrameIndex;
    private Runnable mLoadingFrameRunnable;
    private boolean mExitCleanupDone;
    private boolean mKeepPendingSeekForNextActivity;
    private android.graphics.drawable.Drawable[] mLoadingFrameDrawables;
    // 两阶段加载状态：都在左下角状态栏上，第一行（获取播放地址）显示在第二行（正在加载视频）上方
    private TextView mLoadingStep1;
    private PlayerStageEcho mStageEcho;
    private String mLoadStep1Text;
    private String mLoadStep2Text;
    private String mDanmakuStageText;
    private boolean mUrlResolved = false;

    private PlayerCompat.SurfaceTextureCallback createSurfaceTextureListener() {
        return new PlayerCompat.SurfaceTextureCallback() {
            private boolean loggedVideoUpdate;

            public void onSurfaceTextureAvailable(Object st, int width, int height) {
                mVideoSurface = PlayerCompat.createSurfaceFromTexture(st);
                surfaceReady = mVideoSurface != null;
                if (!surfaceReady) return;
                configureTextureViewBufferSize(st);
                if (pendingPrepare) {
                    pendingPrepare = false;
                    resolveAndPrepare();
                } else if (mediaPlayer != null) {
                    setDisplayOnPlayer();
                }
            }

            public void onSurfaceTextureSizeChanged(Object st, int width, int height) {
                configureTextureViewBufferSize(st);
                if (mediaPlayer != null) {
                    try {
                        mediaPlayer.setSurface(mVideoSurface);
                    } catch (Exception e) {}
                }
            }

            public boolean onSurfaceTextureDestroyed(Object st) {
                surfaceReady = false;
                if (mediaPlayer != null && mRendererType != RENDERER_SURFACEVIEW) {
                    if (isPrepared && !keepBackground) {
                        try {
                            mSeekWhenPrepared = (int) mediaPlayer.getCurrentPosition();
                        } catch (Exception e) {}
                    }
                    // Background playback must not keep writing to an abandoned buffer queue.
                    try {
                        mediaPlayer.setSurface(null);
                    } catch (Exception ignored) {}
                }
                if (mVideoSurface != null) {
                    mVideoSurface.release();
                    mVideoSurface = null;
                }
                return true;
            }

            public void onSurfaceTextureUpdated(Object st, int width, int height) {
                OpeningPlayback opening = mOpeningPlayback;
                final boolean measureFirstFrame = !loggedVideoUpdate && isPlaybackBenchmark();
                long timestamp = (opening != null && opening.started) || measureFirstFrame
                        ? PlayerCompat.getSurfaceTextureTimestamp(st) : 0;
                if (opening != null && opening.started && timestamp != 0
                        && timestamp != opening.videoTimestampBeforeStart) {
                    cancelOpeningPlayback();
                    syncDanmakuPlaybackState();
                }
                if (measureFirstFrame && timestamp != 0) {
                    loggedVideoUpdate = true;
                    Log.i("BiliBench", "video TextureView received frame");
                }
            }
        };
    }

    private void configureTextureViewBufferSize(Object surfaceTexture) {
        if (surfaceTexture == null || videoWidth <= 0 || videoHeight <= 0) return;
        try {
            surfaceTexture.getClass().getMethod("setDefaultBufferSize", int.class, int.class)
                    .invoke(surfaceTexture, Integer.valueOf(videoWidth), Integer.valueOf(videoHeight));
            mTextureViewConfigured = true;
        } catch (Throwable t) {
            mTextureViewConfigured = false;
            android.util.Log.w("BiliPlayer", "TextureView buffer size setup failed "
                    + videoWidth + "x" + videoHeight, t);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (SdkHelper.getSdkInt() < 9) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }

        // 全面屏挖孔适配：API 28+ 延伸到挖孔区域
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (SdkHelper.getSdkInt() >= 28) {
            try {
                android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
                java.lang.reflect.Field f = android.view.WindowManager.LayoutParams.class.getField("layoutInDisplayCutoutMode");
                f.setInt(attrs, 1);
                getWindow().setAttributes(attrs);
            } catch (Exception e) {
            }
        }
        if (SdkHelper.getSdkInt() >= 19) {
            hideSystemUI();
            // OnSystemUiVisibilityChangeListener 是 API 11+ 接口，硬失败平台上
            // 匿名实现会导致整类拒载，统一走 PlayerCompat 的 Proxy 实现。
            // 导航栏意外重新可见（如边缘滑动、ROM 行为）时 3 秒后自动再隐藏。
            PlayerCompat.setAutoRehideSystemUiListener(
                    getWindow().getDecorView(), handler, mRehideNavRunnable);
        }
        // 屏幕常亮由 updateKeepScreenOn() 按播放状态统一管理（功耗优化：
        // 暂停/播完/后台不再点亮屏幕），见 updatePlayPauseButton()。
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF000000));
        // API 21+ 消费所有系统窗口插入，防止旋转后安全区/挖孔推回布局
        // （WindowInsets 为 API 20+ 类，同样必须经 PlayerCompat 反射）
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        setContentView(R.layout.bili_app_player_view_new);
        if (SdkHelper.getSdkInt() < 4) {
            SdkHelper.disableSoundEffects(getWindow().getDecorView());
        }
        initSubtitleView();
        // 表冠滚动：播放器内控制音量（向下转=增大），复用手势音量 HUD（API<12 内部自动跳过）
        tv.biliclassic.util.CrownScrollHelper.attachVolume(this,
                new tv.biliclassic.util.CrownScrollHelper.CrownVolumeListener() {
                    @Override
                    public void onCrownVolume(int steps) {
                        if (mGestureController != null) {
                            mGestureController.adjustVolumeBySteps(steps);
                        }
                    }
                });

        mHideControls = getIntent().getBooleanExtra("hide_controls", false);
        mHideLoading = getIntent().getBooleanExtra("hide_loading", false);
        mForceHwDecode = getIntent().getBooleanExtra("force_hw_decode", false);
        isLiveStream = getIntent().getBooleanExtra("live", false);
        mLiveTsProxyRequested = isLiveStream
                && getIntent().getBooleanExtra("live_hls_ts", false);
        boolean onlineMode = getIntent().getBooleanExtra("online_mode", false);
        decoderType = SettingsActivity.getDecoderType();
        // Android 1.x: allow manually selected IJK software decoding.
        if (SdkHelper.getSdkInt() < 3 && decoderType == DECODER_IJK_HARD) {
            decoderType = DECODER_IJK_SOFT;
        }
        // System Stagefright cannot parse fragmented DASH MP4. We now
        // transmux DASH to MPEG-TS in-process (DashTsProxy). MPEG2TSExtractor
        // has shipped and registered its sniffer since 2010-06 (Froyo era;
        // present in the gingerbread DataSource.cpp RegisterDefaultSniffers),
        // so the practical gate is API 9+. Older platforms still fall back
        // to IJK.
        if (SdkHelper.getSdkInt() >= 4 && onlineMode
                && SettingsActivity.getPlayStreamFormat() == 16
                && decoderType == DECODER_SYSTEM) {
            if (SdkHelper.getSdkInt() >= 9) {
                mDashTsEnabled = true; // 交给 preparePlayerIfReady 里的 DashTsProxy 探测
            } else {
                decoderType = DECODER_IJK_SOFT;
                Toast.makeText(this, getString(R.string.dash_requires_ijk), Toast.LENGTH_LONG).show();
            }
        }
        // 直播系统解码器依赖 MPEG2TSExtractor（同 DASH-TS，API 9+）。2.2 及以下
        // 连 FLVExtractor（2010-08 gingerbread 提交）也没有，直播流必然解不了，
        // 直接强制 IJK 软解，避免"选 FLV -> 系统播放器失败 -> onError 兜底"的白试。
        if (mLiveTsProxyRequested && SdkHelper.getSdkInt() < 9) {
            mLiveTsProxyRequested = false;
            decoderType = DECODER_IJK_SOFT;
            Toast.makeText(this, getString(R.string.dash_requires_ijk), Toast.LENGTH_LONG).show();
        }
        if (mForceHwDecode && SdkHelper.getSdkInt() >= 16) {
            decoderType = DECODER_IJK_HARD;
        }
        if (!getIntent().getBooleanExtra("offline_mode", false) && !mHideLoading) {
            initLoadingOverlay();
        }

        videoUrl = getIntent().getStringExtra("video_url");
        if (isPlaybackBenchmark()) {
            decoderType = DECODER_IJK_SOFT;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
        audioUrl = getIntent().getStringExtra("audio_url");
        mProxyDurationMs = getIntent().getLongExtra("duration_ms", 0);
        videoTitle = getIntent().getStringExtra("video_title");
        cachePath = getIntent().getStringExtra("cache_path");
        Uri viewData = getIntent() == null ? null : getIntent().getData();
        if ((videoUrl == null || videoUrl.length() == 0) && viewData != null) {
            mExternalViewIntent = true;
            String scheme = viewData.getScheme() == null ? "" : viewData.getScheme();
            if ("file".equalsIgnoreCase(scheme)) {
                cachePath = viewData.getPath();
                videoUrl = cachePath;
            } else {
                videoUrl = viewData.toString();
            }
            if (videoTitle == null || videoTitle.length() == 0) {
                videoTitle = getIntent().getStringExtra(Intent.EXTRA_TITLE);
            }
            if (videoTitle == null || videoTitle.length() == 0) {
                String last = viewData.getLastPathSegment();
                videoTitle = last == null || last.length() == 0 ? "Video" : last;
            }
        }
        final String coverUrl = getIntent().getStringExtra("cover_url");

        mediaSessionHelper = new MediaSessionHelper(this, BiliPlayerActivity.class);
        mediaSessionHelper.setPlayPauseListener(new MediaSessionHelper.PlayPauseListener() {
            @Override
            public void onPlayPause() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        togglePlayPause();
                    }
                });
            }
        });
        if (coverUrl != null && coverUrl.length() > 0) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final Bitmap bitmap = loadCoverBitmap(coverUrl);
                    if (bitmap != null) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (mediaSessionHelper != null) {
                                    mediaSessionHelper.setCoverBitmap(bitmap);
                                    mediaSessionHelper.setMetadata(videoTitle, "");
                                }
                            }
                        });
                    }
                }
            }).start();
        }
        mRendererType = SettingsActivity.getRendererType();
        if (isPlaybackBenchmark()) {
            String mode = getIntent().getStringExtra("bili_bench_surface");
            if ("dfm-gles2".equals(mode) || "dfm-gles3".equals(mode)) {
                mRendererType = getIntent().getBooleanExtra("bili_bench_texture", false)
                        ? RENDERER_TEXTUREVIEW : RENDERER_SURFACEVIEW;
            } else if ("timeline-es2".equals(mode) || "timeline-es3".equals(mode) || "dfm-view".equals(mode)) {
                mRendererType = RENDERER_SURFACEVIEW;
            }
        }
        if (mRendererType == RENDERER_TEXTUREVIEW && SdkHelper.getSdkInt() < 14) {
            mRendererType = RENDERER_SURFACEVIEW;
        }

        mAid = getIntent().getLongExtra("aid", 0);
        mCid = getIntent().getLongExtra("cid", 0);
        String danmakuCachePath = getIntent().getStringExtra("danmaku_cache_path");
        if (danmakuCachePath != null && danmakuCachePath.length() > 0) {
            File danmakuFile = new File(danmakuCachePath);
            if (danmakuFile.isFile() && danmakuFile.length() > 0) mOfflineDanmakuFile = danmakuFile;
        }

        if (!isLiveStream && mAid > 0
                && !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)) {
            tv.biliclassic.util.LocalHistoryStore.record(
                    mAid, mCid, videoTitle, coverUrl,
                    getIntent().getStringExtra("up_name"),
                    getIntent().getIntExtra("resume_position", 0));
        }

        mCids = getIntent().hasExtra("cids") ? getIntent().getLongArrayExtra("cids") : null;
        mPartNames = getIntent().hasExtra("pagenames") ? getIntent().getStringArrayExtra("pagenames") : null;
        mCurrentPartIndex = getIntent().getIntExtra("part_index", 0);

        mQualityNames = getIntent().getStringArrayExtra("qn_str_array");
        mQualityValues = getIntent().getIntArrayExtra("qn_value_array");
        mCurrentQn = getIntent().getIntExtra("current_qn", 0);
        mOfflineMode = getIntent().getBooleanExtra("offline_mode", false);
        loadSubtitles();

        // 非内置播放器且在线模式 → 自动关闭在线播放，交给外部播放器
        if (!mOfflineMode && !mExternalViewIntent
                && !getIntent().getBooleanExtra("_from_external_redirect", false)) {
            int pref = SettingsActivity.getPlayerPreference();
            if (pref != 8) {
                String playerPkg = SettingsActivity.getPlayerPackageName();
                if (videoUrl != null && videoUrl.length() > 0 && (audioUrl == null || audioUrl.length() == 0)) {
                    Intent extIntent;
                    // 在线播放：给所有外部播放器传本地代理地址（代理带 Referer/Cookie/UA 请求头
                    // 转发，外部播放器无法携带请求头，B 站 CDN 会 403 拒绝直连）
                    boolean isNet = videoUrl.startsWith("http://") || videoUrl.startsWith("https://");
                    String playUrl = videoUrl;
                    if (isNet) {
                        try {
                            String proxied = ProxyStreamService.startProxyForExternal(this,
                                    videoUrl, getProxyHeaders());
                            if (proxied != null && proxied.length() > 0) {
                                playUrl = proxied;
                            }
                        } catch (Throwable t) {
                        }
                    }
                    if ("com.aliangmaker.media".equals(playerPkg)) {
                        // 凉腕播放器：直接跳转其 PlayVideoActivity，并按凉腕约定附加在线播放信息。
                        // 用 startActivityForResult 接收凉腕返回的播放进度（setResult putExtra("progress")），
                        // 便于上报 B 站历史记录续播位置。
                        extIntent = new Intent();
                        extIntent.setClassName("com.aliangmaker.media",
                                "com.aliangmaker.media.PlayVideoActivity");
                        extIntent.setAction(Intent.ACTION_VIEW);
                        extIntent.setData(Uri.parse(playUrl));
                        putLiangwanExtras(extIntent);
                        extIntent.putExtra("_from_external_redirect", true);
                        try {
                            startActivityForResult(extIntent, REQ_LIANGWAN_PROGRESS);
                            releaseBatteryReceiver();
                            return;
                        } catch (Exception e) {
                        }
                    } else if (ExternalPlayerExtras.isRetro(playerPkg)) {
                        extIntent = ExternalPlayerExtras.newRetroIntent();
                        putExternalPlayerExtras(extIntent, playUrl);
                    } else {
                        extIntent = new Intent(Intent.ACTION_VIEW);
                        extIntent.setDataAndType(Uri.parse(playUrl), "video/mp4");
                        if (playerPkg != null) {
                            try { Intent.class.getMethod("setPackage", String.class).invoke(extIntent, new Object[]{playerPkg}); } catch (Exception ignored) {};
                        }
                        putExternalPlayerExtras(extIntent, playUrl);
                    }
                    extIntent.putExtra("_from_external_redirect", true);
                    try {
                        startActivity(extIntent);
                        // 跳转前注销电池广播，避免 Activity finish 时 view 未 detach 导致 receiver 泄漏
                        releaseBatteryReceiver();
                        finish();
                        return;
                    } catch (Exception e) {
                    }
                }
            }
        }

        if (onlineMode) {
            if (videoUrl == null || videoUrl.length() == 0) {
                Toast.makeText(this, this.getString(R.string.online_empty_url), Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
        } else {
            if ((videoUrl == null || videoUrl.length() == 0) && cachePath != null && cachePath.length() > 0) {
                File cacheFile = new File(cachePath);
                if (cacheFile.exists()) {
                    videoUrl = cachePath;
                }
            }
        }

        mSeekWhenPrepared = sPendingSeekPosition;
        sPendingSeekPosition = 0;
        // 断点续播：从 B 站播放地址接口带回的上次进度（毫秒）作为默认 seek 位置。
        // 仅在没有任何其他待跳转位置（如画质切换/后台恢复）时生效；直播不续播。
        if (tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK) {
            mSeekWhenPrepared = 0;
        } else if (mSeekWhenPrepared <= 0 && !isLiveStream) {
            int resumePosition = getIntent().getIntExtra("resume_position", 0);
            if (resumePosition <= 0 && mAid > 0 && mCid > 0
                    && !tv.biliclassic.util.LocalHistoryStore.isLoggedIn()) {
                resumePosition = tv.biliclassic.util.LocalHistoryStore.getProgress(mAid, mCid);
            }
            mSeekWhenPrepared = resumePosition;
            mShowResumeTipOnPrepare = resumePosition > 0;
        }
        enableGesture = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.ENABLE_GESTURE, true);
        commentSwipeEnabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.COMMENT_SWIPE_ENABLE, true);
        keepBackground = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.KEEP_BACKGROUND, false);
        if (mRendererType != RENDERER_TEXTUREVIEW) {
            keepBackground = false;
        }
        backgroundRestoreEnabled = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.SURFACE_BACKGROUND_RESTORE, true);
        completionAction = SharedPreferencesUtil.getInt(SharedPreferencesUtil.COMPLETION_ACTION, COMPLETION_ACTION_PAUSE);
        autoRotation = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.PLAYER_AUTO_ROTATION, false);
        portraitRotation = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.PLAYER_PORTRAIT_ROTATION, false);

        initViews();
        initPlayer();
        initGestureController();
        if (mGestureController != null) {
            mGestureController.setEnableGesture(mLoadingOverlay == null && enableGesture);
        }
    }

    /**
     * 给外部播放器 intent 附加 B 站在线播放所需信息：
     * cookie（含 Cookie + Referer 头）、agent（网页版 UA）、progress（进度）、
     * name（标题）、R.string.danmaku（弹幕 XML 地址）、live_mode（直播标记）。
     * 支持这些 extras 的播放器（如凉腕）可据此直接在线播放。
     */
    private void putExternalPlayerExtras(Intent extIntent, String sourceUrl) {
        try {
            ExternalPlayerExtras.putForOnline(extIntent, videoTitle, mCid,
                    getIntent().getIntExtra("resume_position", 0), sourceUrl);
            String cookie = CookieGenerator.getCookieString(true);
            String referer = "https://www.bilibili.com/";
            if (cookie != null && cookie.length() > 0) {
                extIntent.putExtra("cookie", cookie);
                extIntent.putExtra("referer", referer);
            }
            extIntent.putExtra("agent", NetWorkUtil.USER_AGENT_WEB);
            if (videoTitle != null) {
                extIntent.putExtra("name", videoTitle);
            }
            if (mCid > 0) {
                extIntent.putExtra("danmaku", "https://comment.bilibili.com/" + mCid + ".xml");
            }
            // 断点续播进度（毫秒）：从 B 站获取的上次观看位置
            extIntent.putExtra("progress", getIntent().getIntExtra("resume_position", 0));
            extIntent.putExtra("live_mode", false);
        } catch (Throwable t) {
        }
    }

    /**
     * 凉腕播放器（com.aliangmaker.media）在线播放附加信息（凉腕端约定）：
     * cookie 必须是可序列化的 HashMap<String,String>（Cookie + Referer 头），
     * agent 为网页 UA，progress 为毫秒，name/danmaku/live_mode 见文档。
     */
    private void putLiangwanExtras(Intent extIntent) {
        try {
            if (videoTitle != null) {
                extIntent.putExtra("name", videoTitle);
            }
            if (mCid > 0) {
                extIntent.putExtra("danmaku", "https://comment.bilibili.com/" + mCid + ".xml");
            }
            extIntent.putExtra("live_mode", false);

            // 在线视频必须带请求头，绕过 B 站防盗链
            java.util.Map<String, String> headers = new java.util.HashMap<String, String>();
            String cookie = CookieGenerator.getCookieString(true);
            if (cookie != null && cookie.length() > 0) {
                headers.put("Cookie", cookie);
            }
            headers.put("Referer", "https://www.bilibili.com/");
            extIntent.putExtra("cookie", (java.io.Serializable) headers);

            extIntent.putExtra("agent", NetWorkUtil.USER_AGENT_WEB);
            // 续播进度（毫秒）：从 B 站获取的上次观看位置
            extIntent.putExtra("progress", (long) getIntent().getIntExtra("resume_position", 0));
        } catch (Throwable t) {
        }
    }

    /**
     * 注销电池广播 receiver，防止外部播放器跳转/退出时
     * BatteryView2 未 detach 导致 IntentReceiver 泄漏。
     */
    private void releaseBatteryReceiver() {
        try {
            if (batteryView != null) {
                batteryView.release();
            } else if (mBatteryView instanceof BatteryView2) {
                ((BatteryView2) mBatteryView).release();
            } else {
                View bv = findViewById(R.id.battery_view);
                if (bv instanceof BatteryView2) {
                    ((BatteryView2) bv).release();
                }
            }
        } catch (Throwable t) {
        }
    }

    private void initLoadingOverlay() {
        FrameLayout root = (FrameLayout) findViewById(android.R.id.content);
        if (root == null) return;

        View embeddedOverlay = findViewById(R.id.preloading_view);
        if (embeddedOverlay != null) {
            mLoadingOverlay = embeddedOverlay;
            mLoadingOverlay.setVisibility(View.VISIBLE);
            mLoadingOverlay.bringToFront();
        } else {
            mLoadingOverlay = LayoutInflater.from(this).inflate(
                    R.layout.bili_app_player_preloading, root, false);
            mLoadingOverlay.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mLoadingIcon = (ImageView) mLoadingOverlay.findViewById(R.id.tv_chan_animation);
        if (mLoadingIcon != null) {
            mLoadingIcon.setBackgroundColor(0x00000000);
        }
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 11
                && SdkHelper.getSdkInt() < 21) {
            PlayerCompat.setLayerType(mLoadingOverlay, View.LAYER_TYPE_SOFTWARE);
            if (mLoadingIcon != null) {
                PlayerCompat.setLayerType(mLoadingIcon, View.LAYER_TYPE_SOFTWARE);
            }
        }
        // 两阶段加载状态：都放在左下角状态栏（样式与「正在加载…」一致），
        // 第一行"获取播放地址"显示在第二行"正在加载视频"上方。
        mLoadingStep1 = (TextView) mLoadingOverlay.findViewById(R.id.video_preloading_status_bar);
        if (tv.biliclassic.util.UiSkin.isNight()) {
            mLoadingOverlay.setBackgroundColor(0xFF171717);
            if (mLoadingStep1 != null) {
                mLoadingStep1.setTextColor(0xFFE6E6E6);
            }
        }
        if (mLoadingStep1 != null
                && tv.biliclassic.util.SdkHelper.getSdkInt() >= 11
                && tv.biliclassic.util.SdkHelper.getSdkInt() < 21) {
            PlayerCompat.setLayerType(mLoadingStep1, View.LAYER_TYPE_SOFTWARE);
        }
        // preloading 布局里用不到的杂项元素（重试/返回/随机提示等）一律隐藏，
        // 加载失败由本 Activity 自己的逻辑处理
        hidePreloadingExtraViews(mLoadingOverlay);
        // 底部状态栏文字：默认"正在加载视频……"，转码/准备阶段再逐行覆盖
        String mode = decoderType == DECODER_SYSTEM
                ? getString(R.string.player_loading_mode_system)
                : getString(R.string.player_loading_mode_ijk);
        setLoadingStep1(getString(R.string.player_loading_device_info,
                DeviceUtils.getDeviceManufacturer(), DeviceUtils.getDeviceModel(), DeviceUtils.getAndroidVersion(),
                String.valueOf(SdkHelper.getSdkInt()), mode));
        mStageEcho = new PlayerStageEcho(mLoadingStep1);
        mStageEcho.appendFinished(getString(R.string.player_loading_device_info,
                DeviceUtils.getDeviceManufacturer(), DeviceUtils.getDeviceModel(), DeviceUtils.getAndroidVersion(),
                String.valueOf(SdkHelper.getSdkInt()), mode));
        mStageEcho.setPending(getString(R.string.player_loading_step_get_url));
        if (mLoadingOverlay.getParent() == null) {
            root.addView(mLoadingOverlay);
        }
        startLoadingAnimation();
    }

    private void startLoadingAnimation() {
        try {
            if (mLoadingIcon == null) return;
            if (tv.biliclassic.util.SdkHelper.getSdkInt() < 11) {
                mLoadingFrameIndex = 0;
                mLoadingIcon.setImageDrawable(getLoadingFrame(0));
                mLoadingFrameRunnable = new Runnable() {
                    public void run() {
                        if (mLoadingIcon == null) return;
                        mLoadingFrameIndex = (mLoadingFrameIndex + 1)
                                % LoadingFrames.TV_CHAN.length;
                        mLoadingIcon.setImageDrawable(getLoadingFrame(mLoadingFrameIndex));
                        mLoadingIcon.invalidate();
                        // 0.5.0/0.5.1 频率：每帧 100ms（c4f06ae 曾降到 220ms 导致老设备抖动过慢）
                        handler.postDelayed(this, 100L);
                    }
                };
                handler.postDelayed(mLoadingFrameRunnable, 100L);
                return;
            }
            mLoadingIcon.setImageResource(R.anim.bili_loading_tv_chan);
            android.graphics.drawable.AnimationDrawable ad =
                    (android.graphics.drawable.AnimationDrawable) mLoadingIcon.getDrawable();
            if (ad != null) {
                ad.stop();
                ad.start();
            }
        } catch (Throwable t) {
        }
    }

    private android.graphics.drawable.Drawable getLoadingFrame(int index) {
        if (mLoadingFrameDrawables == null) {
            mLoadingFrameDrawables = new android.graphics.drawable.Drawable[LoadingFrames.TV_CHAN.length];
            for (int i = 0; i < LoadingFrames.TV_CHAN.length; i++) {
                mLoadingFrameDrawables[i] = getResources().getDrawable(LoadingFrames.TV_CHAN[i]);
            }
        }
        return mLoadingFrameDrawables[index];
    }

    private void stopLoadingAnimation() {
        try {
            if (mLoadingFrameRunnable != null) {
                handler.removeCallbacks(mLoadingFrameRunnable);
                mLoadingFrameRunnable = null;
            }
            if (mLoadingIcon != null) {
                android.graphics.drawable.Drawable d = mLoadingIcon.getDrawable();
                if (d instanceof android.graphics.drawable.AnimationDrawable) {
                    ((android.graphics.drawable.AnimationDrawable) d).stop();
                }
            }
        } catch (Throwable t) {
        }
    }

    private void hidePreloadingExtraViews(View overlay) {
        int[] extraIds = {
                R.id.press_back_to_exit,
                R.id.random_tips,
                R.id.preloading_overlay,
                R.id.refresh,
                R.id.retry_tips,
                R.id.refresh_tips
        };
        for (int id : extraIds) {
            try {
                View v = overlay.findViewById(id);
                if (v != null) v.setVisibility(View.GONE);
            } catch (Throwable t) {
            }
        }
        // 保留返回按钮：点击退出播放器
        try {
            View backBtn = overlay.findViewById(R.id.back);
            if (backBtn != null) {
                backBtn.setVisibility(View.VISIBLE);
                backBtn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        finish();
                    }
                });
            }
        } catch (Throwable t) {
        }
    }

    private void finishInitialSeekHold() {
        if (!mInitialSeekHold) return;
        mInitialSeekHold = false;
        handler.removeCallbacks(mInitialSeekTimeout);
        try {
            if (!mNativeStartupPreroll && mediaPlayer != null) mediaPlayer.setVolume(1f, 1f);
        } catch (Throwable ignored) {
        }
        hideLoadingOverlay();
        showBuffering(false);
        updateTimeDisplay();
        refreshSubtitleSchedule();
        syncDanmakuPlaybackState();
    }

    private void hideLoadingOverlay() {
        View overlay = mLoadingOverlay;
        if (overlay == null) return;

        // Hide the whole opaque overlay before touching the animation drawable.
        // Keep it in the layout so the video Surface is not resized during the handoff.
        overlay.setVisibility(View.INVISIBLE);
        stopLoadingAnimation();
        View content = findViewById(android.R.id.content);
        if (content != null) content.invalidate();
        mLoadingOverlay = null;
        mLoadingIcon = null;
        mLoadingStep1 = null;
        mStageEcho = null;
        if (mGestureController != null) {
            mGestureController.setEnableGesture(enableGesture);
        }
        if (mPendingResumeTipPosition > 0) {
            int position = mPendingResumeTipPosition;
            mPendingResumeTipPosition = 0;
            showResumeTipForPosition(position);
        }
    }

    private void initGestureController() {
        View rootView = findViewById(android.R.id.content);
        mGestureController = new GestureController(this, handler, rootView,
                new GestureController.OnGestureActionListener() {
                    public void onToggleControls() {
                        toggleControls();
                    }

                    public void onTogglePlayPause() {
                        togglePlayPause();
                    }

                    public void onSeekTo(long position) {
                        requestUserSeek(position);
                    }

                    public void onSeekPreviewDiscarded() {
                        updateTimeDisplay();
                    }
                });
        mGestureController.setLiveStream(isLiveStream);

        mGestureController.setOnScaleChangeListener(new GestureController.OnScaleChangeListener() {
            @Override
            public void onScaleChange(float scale, float translateX, float translateY) {
                applyVideoScale(scale, translateX, translateY);
                updateResetScaleButtonVisibility(scale);
            }

            @Override
            public void onScaleReset() {
                applyVideoScale(1.0f, 0, 0);
                updateResetScaleButtonVisibility(1.0f);
            }
        });
    }

    /**
     * 应用视频缩放
     * @param scale 缩放倍数 (1.0 = 原始大小)
     */
    private float resolveTargetRatio(int mode, float videoRatio, float containerRatio) {
        switch (mode) {
            case ASPECT_RATIO_ADJUST_SCREEN:
                return containerRatio;
            case ASPECT_RATIO_4_3_INSIDE:
                return 4f / 3f;
            case ASPECT_RATIO_16_9_INSIDE:
                return 16f / 9f;
            case ASPECT_RATIO_9_16_INSIDE:
                return 9f / 16f;
            case ASPECT_RATIO_ADJUST_CONTENT:
            case ASPECT_RATIO_FILL:
            default:
                return videoRatio;
        }
    }

    private static float displayAspectRatio(int width, int height, int sarNum, int sarDen) {
        float ratio = (float) width / height;
        return sarNum > 0 && sarDen > 0 ? ratio * ((float) sarNum / sarDen) : ratio;
    }

    private float getVideoDisplayAspectRatio() {
        return videoDisplayAspectRatio > 0 ? videoDisplayAspectRatio : (float) videoWidth / videoHeight;
    }

    private void refreshVideoLayout() {
        if (videoView == null || !isPrepared) return;
        if (mGestureController != null) {
            applyVideoScale(mGestureController.getCurrentScale(),
                    mGestureController.getTranslateX(), mGestureController.getTranslateY());
        } else {
            applyAspectRatio(currentAspectRatio);
        }
    }

    private void applyVideoScale(float scale, float translateX, float translateY) {
        if (videoView == null) return;
        if (videoWidth == 0 || videoHeight == 0) {
            if (mediaPlayer != null) {
                videoWidth = mediaPlayer.getVideoWidth();
                videoHeight = mediaPlayer.getVideoHeight();
            }
            if (videoWidth == 0 || videoHeight == 0) return;
        }

        FrameLayout container = (FrameLayout) findViewById(R.id.video_container);
        if (container == null) return;

        int containerWidth = container.getWidth();
        int containerHeight = container.getHeight();

        if (containerWidth == 0 || containerHeight == 0) {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getMetrics(dm);
            containerWidth = dm.widthPixels;
            containerHeight = dm.heightPixels;
        }

        // 计算目标比例
        float containerRatio = (float) containerWidth / containerHeight;
        float videoRatio = getVideoDisplayAspectRatio();

        float targetRatio = resolveTargetRatio(currentAspectRatio, videoRatio, containerRatio);

        float baseScaleX = (float) containerWidth / videoWidth;
        float baseScaleY = (float) containerHeight / videoHeight;

        float adjustedScale;
        if (currentAspectRatio == ASPECT_RATIO_FILL) {
            adjustedScale = Math.max(baseScaleX, baseScaleY);
        } else if (targetRatio > containerRatio) {
            adjustedScale = (float) containerWidth / videoWidth;
        } else {
            adjustedScale = (float) containerHeight / videoHeight;
        }

        float finalScale = adjustedScale * scale;

        int scaledWidth = (int) (videoWidth * finalScale);
        int scaledHeight = (int) (videoHeight * finalScale);

        float maxTranslateX = Math.max(0, (scaledWidth - containerWidth) / 2.0f);
        float maxTranslateY = Math.max(0, (scaledHeight - containerHeight) / 2.0f);

        float finalTranslateX = translateX * maxTranslateX;
        float finalTranslateY = translateY * maxTranslateY;

        if (finalTranslateX > maxTranslateX) finalTranslateX = maxTranslateX;
        if (finalTranslateX < -maxTranslateX) finalTranslateX = -maxTranslateX;
        if (finalTranslateY > maxTranslateY) finalTranslateY = maxTranslateY;
        if (finalTranslateY < -maxTranslateY) finalTranslateY = -maxTranslateY;

        if (scale <= 1.0f) {
            finalTranslateX = 0;
            finalTranslateY = 0;
        }
       // TextureView
        if (mRendererType == RENDERER_TEXTUREVIEW) {
            // TextureView 是 API 14+ 类，check-cast/getSurfaceTexture 都不能直接出现在字节码里
            if (PlayerCompat.getSurfaceTexture(videoView) == null) return;

            final FrameLayout tvContainer = (FrameLayout) findViewById(R.id.video_container);
            if (tvContainer == null) return;

            final float fScale = scale;
            final float fTranslateX = translateX;
            final float fTranslateY = translateY;

            videoView.post(new Runnable() {
                @Override
                public void run() {
                    int containerWidth = tvContainer.getWidth();
                    int containerHeight = tvContainer.getHeight();
                    if (containerWidth == 0 || containerHeight == 0) return;
                    if (videoWidth == 0 || videoHeight == 0) return;

                    float containerRatio = (float) containerWidth / containerHeight;
                    float videoRatio = getVideoDisplayAspectRatio();

                    float targetRatio = resolveTargetRatio(currentAspectRatio, videoRatio, containerRatio);

                    int baseWidth, baseHeight;
                    if (targetRatio > containerRatio) {
                        baseWidth = containerWidth;
                        baseHeight = (int) (containerWidth / targetRatio);
                    } else {
                        baseHeight = containerHeight;
                        baseWidth = (int) (containerHeight * targetRatio);
                    }

                    if (baseWidth < 1) baseWidth = 1;
                    if (baseHeight < 1) baseHeight = 1;

                    // Android 4.x HWUI can pick nearest-neighbor even when the video
                    // buffer and its TextureView have different sizes. Android 5.0+
                    // AOSP checks the buffer size itself. Preserve the 1:1 path on
                    // older systems, too; gesture zoom already has a View transform.
                    int sdk = SdkHelper.getSdkInt();
                    boolean needsLegacyFiltering = sdk >= 14 && sdk < 21
                            && (videoWidth != baseWidth || videoHeight != baseHeight);
                    // Expand symmetrically and scale back to the exact display bounds.
                    int filterPadding = needsLegacyFiltering ? 2 : 0;
                    int layoutWidth = baseWidth + filterPadding;
                    int layoutHeight = baseHeight + filterPadding;

                    // 布局尺寸固定为基础尺寸（容器适配），避免尺寸变化触发
                    // onSurfaceTextureSizeChanged → Surface 重建 → 放大抖动
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) videoView.getLayoutParams();
                    if (lp == null) {
                        lp = new FrameLayout.LayoutParams(layoutWidth, layoutHeight);
                    }
                    lp.width = layoutWidth;
                    lp.height = layoutHeight;
                    lp.gravity = android.view.Gravity.CENTER;
                    lp.leftMargin = 0;
                    lp.topMargin = 0;
                    lp.rightMargin = 0;
                    lp.bottomMargin = 0;
                    videoView.setLayoutParams(lp);

                    // 缩放/平移走 View 变换层（不改变布局尺寸、不触发 surface 重建）
                    float userScale = fScale;
                    if (currentAspectRatio == ASPECT_RATIO_FILL) {
                        userScale *= Math.max((float) containerWidth / baseWidth,
                                (float) containerHeight / baseHeight);
                    }
                    if (userScale < 1.0f) userScale = 1.0f;

                    float maxTranslateX = Math.max(0, (baseWidth * userScale - containerWidth) / 2.0f);
                    float maxTranslateY = Math.max(0, (baseHeight * userScale - containerHeight) / 2.0f);
                    float finalTranslateX = fTranslateX * maxTranslateX;
                    float finalTranslateY = fTranslateY * maxTranslateY;

                    if (finalTranslateX > maxTranslateX) finalTranslateX = maxTranslateX;
                    if (finalTranslateX < -maxTranslateX) finalTranslateX = -maxTranslateX;
                    if (finalTranslateY > maxTranslateY) finalTranslateY = maxTranslateY;
                    if (finalTranslateY < -maxTranslateY) finalTranslateY = -maxTranslateY;

                    if (userScale <= 1.0f) {
                        finalTranslateX = 0;
                        finalTranslateY = 0;
                    }

                    // pivot 设在视图中心：缩放围绕中心，不产生位置偏移。
                    // setPivotX/setScaleX/setTranslationX 等是 API 11+ 方法，
                    // 经 PlayerCompat 反射调用，老平台自动跳过
                    PlayerCompat.setViewTransform(videoView,
                            layoutWidth / 2.0f, layoutHeight / 2.0f,
                            needsLegacyFiltering ? userScale * baseWidth / layoutWidth : userScale,
                            needsLegacyFiltering ? userScale * baseHeight / layoutHeight : userScale,
                            finalTranslateX, finalTranslateY);
                    videoView.requestLayout();
                }
            });
            return;
        }
        // ===== SurfaceView（IJK硬解/软解/系统解码器）：恢复正常版本的"改 LayoutParams 尺寸"缩放路径。
        // 旧版安卓上 SurfaceView 的 View 变换（setScaleX/setScaleY）不缩放 Surface 内容，
        // 只能通过改变 SurfaceView 的 LayoutParams 尺寸 + setFixedSize 真实缩放。
        if (mRendererType == RENDERER_SURFACEVIEW) {
            if (containerWidth == 0 || containerHeight == 0) {
                final float fScale = scale;
                final float fTranslateX = translateX;
                final float fTranslateY = translateY;
                videoView.post(new Runnable() {
                    @Override
                    public void run() {
                        applyVideoScale(fScale, fTranslateX, fTranslateY);
                    }
                });
                return;
            }

            float svContainerRatio = (float) containerWidth / containerHeight;
            float svVideoRatio = getVideoDisplayAspectRatio();

            float svTargetRatio = resolveTargetRatio(currentAspectRatio, svVideoRatio, svContainerRatio);

            int svTargetWidth, svTargetHeight;
            if (svTargetRatio > svContainerRatio) {
                svTargetWidth = containerWidth;
                svTargetHeight = (int) (containerWidth / svTargetRatio);
            } else {
                svTargetHeight = containerHeight;
                svTargetWidth = (int) (containerHeight * svTargetRatio);
            }
            if (svTargetWidth < 1) svTargetWidth = 1;
            if (svTargetHeight < 1) svTargetHeight = 1;

            // 按用户缩放倍率放大目标尺寸
            float svUserScale = scale;
            if (currentAspectRatio == ASPECT_RATIO_FILL) {
                svUserScale *= Math.max((float) containerWidth / svTargetWidth,
                        (float) containerHeight / svTargetHeight);
            }
            if (svUserScale < 1.0f) svUserScale = 1.0f;
            int svFinalW = (int) (svTargetWidth * svUserScale);
            int svFinalH = (int) (svTargetHeight * svUserScale);
            if (svFinalW < 1) svFinalW = 1;
            if (svFinalH < 1) svFinalH = 1;

            float svMaxTranslateX = Math.max(0, (svFinalW - containerWidth) / 2.0f);
            float svMaxTranslateY = Math.max(0, (svFinalH - containerHeight) / 2.0f);
            float svFinalTranslateX = translateX * svMaxTranslateX;
            float svFinalTranslateY = translateY * svMaxTranslateY;

            if (svFinalTranslateX > svMaxTranslateX) svFinalTranslateX = svMaxTranslateX;
            if (svFinalTranslateX < -svMaxTranslateX) svFinalTranslateX = -svMaxTranslateX;
            if (svFinalTranslateY > svMaxTranslateY) svFinalTranslateY = svMaxTranslateY;
            if (svFinalTranslateY < -svMaxTranslateY) svFinalTranslateY = -svMaxTranslateY;

            if (scale <= 1.0f) {
                svFinalTranslateX = 0;
                svFinalTranslateY = 0;
            }

            if (applySharedVideoRect(containerWidth, containerHeight, svFinalW, svFinalH,
                    svFinalTranslateX, svFinalTranslateY)) return;

            FrameLayout.LayoutParams svLp = (FrameLayout.LayoutParams) videoView.getLayoutParams();
            if (svLp == null) {
                svLp = new FrameLayout.LayoutParams(svFinalW, svFinalH);
            }
            svLp.width = svFinalW;
            svLp.height = svFinalH;
            svLp.leftMargin = (containerWidth - svFinalW) / 2 + (int) svFinalTranslateX;
            svLp.topMargin = (containerHeight - svFinalH) / 2 + (int) svFinalTranslateY;
            svLp.rightMargin = 0;
            svLp.bottomMargin = 0;
            svLp.gravity = android.view.Gravity.LEFT | android.view.Gravity.TOP;
            videoView.setLayoutParams(svLp);
            videoView.requestLayout();

            // SurfaceView 内容随 View 尺寸变化而拉伸/放大（改尺寸缩放路径）
            if (surfaceHolder != null && videoWidth > 0 && videoHeight > 0) {
                try {
                    if (usesLegacyGles2Surface()) {
                        surfaceHolder.setSizeFromLayout();
                        return;
                    }
                    int bufferW = (int) (videoWidth * svUserScale);
                    int bufferH = (int) (videoHeight * svUserScale);
                    if (bufferW < 1) bufferW = 1;
                    if (bufferH < 1) bufferH = 1;
                    surfaceHolder.setFixedSize(bufferW, bufferH);
                } catch (Exception e) {
                }
            }
            return;
        }
    }

    private void createVideoView() {
        FrameLayout container = (FrameLayout) findViewById(R.id.video_container);
        if (container == null) return;

        container.removeAllViews();
        mTextureViewConfigured = false;

        // TextureView 是 API 14+ 类，new-instance 直接出现在字节码里会让
        // 硬失败平台拒载整类，统一经 PlayerCompat 反射创建
        View tv = null;
        boolean useTextureView = mRendererType == RENDERER_TEXTUREVIEW && SdkHelper.getSdkInt() >= 14;
        if (useTextureView) {
            tv = PlayerCompat.createTextureView(this, createSurfaceTextureListener());
            useTextureView = tv != null;
        }
        if (useTextureView) {
            videoView = tv;
            surfaceHolder = null;
            mVideoSurface = null;
        } else {
            mRendererType = RENDERER_SURFACEVIEW;
            SurfaceView sv = new SurfaceView(this);
            videoView = sv;
            mVideoSurface = null;
            surfaceHolder = sv.getHolder();
            if (decoderType == DECODER_SYSTEM) {
                // 视频 surface 留在最底层 media 层，不调用 setZOrderMediaOverlay：
                // 弹幕 SurfaceView 会把自己设为 media overlay 叠在视频之上；若这里也设 overlay，
                // 两者抢同一层会导致视频盖住弹幕（Android 2.2 + 系统解码实测）
                surfaceHolder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
            }
            surfaceHolder.addCallback(this);
        }

        videoView.setKeepScreenOn(isPlaying);
        container.addView(videoView, 0);
        ensureBufferingSnapshot(container);
    }

    private void setDisplayOnPlayer() {
        if (mediaPlayer == null) return;
        try {
            if (mRendererType == RENDERER_TEXTUREVIEW && mVideoSurface != null) {
                configureTextureViewBufferSize(PlayerCompat.getSurfaceTexture(videoView));
                mediaPlayer.setSurface(mVideoSurface);
            } else if (surfaceHolder != null) {
                mediaPlayer.setDisplay(surfaceHolder);
            }
        } catch (Exception e) {}
    }

    private void initViews() {
        createVideoView();
        final View videoContainer = findViewById(R.id.video_container);
        if (isPlaybackBenchmark() && getIntent().getBooleanExtra("bili_bench_canvas_16_9", false)
                && videoContainer != null) {
            final View danmaku = findViewById(R.id.danmaku_view);
            final View root = (View) videoContainer.getParent();
            root.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                public void onGlobalLayout() {
                    int width = Math.min(root.getWidth(), root.getHeight() * 16 / 9);
                    if (width <= 0) return;
                    setBenchmarkCanvas(videoContainer, width);
                    if (danmaku != null) setBenchmarkCanvas(danmaku, width);
                }
            });
        }
        if (videoContainer != null) {
            videoContainer.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                        private int width;
                        private int height;

                        @Override
                        public void onGlobalLayout() {
                            int newWidth = videoContainer.getWidth();
                            int newHeight = videoContainer.getHeight();
                            if (width == newWidth && height == newHeight) return;
                            width = newWidth;
                            height = newHeight;
                            if (width > 0 && height > 0) refreshVideoLayout();
                        }
                    });
        }

        lockOverlayStub = (ViewStub) findViewById(R.id.lock_view);
        danmakuInputStub = (ViewStub) findViewById(R.id.danmaku_sender_viewstub);

        bufferingGroup = (LinearLayout) findViewById(R.id.buffering_group);
        bufferingView = (ProgressBar) findViewById(R.id.buffering_view);

        View controllerView = findViewById(R.id.controller_view);
        if (controllerView != null) {
            topBar = controllerView.findViewById(R.id.top);
            bottomBar = controllerView.findViewById(R.id.bottom);
            btnBack = (ImageView) controllerView.findViewById(R.id.back);
            btnPlayPause = (ImageView) controllerView.findViewById(R.id.play_pause);
            seekBar = (SeekBar) controllerView.findViewById(R.id.seekbar);
            tvCurrentTime = (TextView) controllerView.findViewById(R.id.time_current);
            tvTotalTime = (TextView) controllerView.findViewById(R.id.time_total);
            tvTitle = (TextView) controllerView.findViewById(R.id.title);

            tvDateTime = (TextView) controllerView.findViewById(R.id.date_time);
            tvNetworkStatus = (TextView) controllerView.findViewById(R.id.network_status);
            mBatteryView = controllerView.findViewById(R.id.battery_view);

            View toggleAspect = controllerView.findViewById(R.id.toggle_aspect_ratio_button);
            View toggleDanmaku = controllerView.findViewById(R.id.toggle_danmaku_button);
            View lockPlayer = controllerView.findViewById(R.id.lock_player);
            View sendDanmaku = controllerView.findViewById(R.id.send_danmaku);
            View mediaInfo = controllerView.findViewById(R.id.media_info);

            if (toggleAspect instanceof TextView) btnAspectRatio = (TextView) toggleAspect;
            if (toggleDanmaku instanceof TextView) btnDanmaku = (TextView) toggleDanmaku;
            if (lockPlayer instanceof TextView) btnLock = (TextView) lockPlayer;
            if (sendDanmaku instanceof TextView) btnSendDanmaku = (TextView) sendDanmaku;
            if (mediaInfo instanceof TextView) btnMediaInfo = (TextView) mediaInfo;

            optionsMenuBtn = controllerView.findViewById(R.id.options_menu);
            optionsMenuStub = (ViewStub) controllerView.findViewById(R.id.options_menu_items_stub);

            // 生放送没有时长，隐藏视频时间与进度条
            if (isLiveStream) {
                if (tvCurrentTime != null) tvCurrentTime.setVisibility(View.GONE);
                if (tvTotalTime != null) tvTotalTime.setVisibility(View.GONE);
                if (seekBar != null) seekBar.setVisibility(View.GONE);
                View splitView = controllerView.findViewById(R.id.split_view);
                if (splitView != null) splitView.setVisibility(View.GONE);
            }
        }

        // 选集按钮
        if (tvCurrentTime != null) tvCurrentTime.setSingleLine(true);
        if (tvTotalTime != null) tvTotalTime.setSingleLine(true);
        applyCompactControllerIfNeeded(controllerView);

        View pageListSelector = controllerView != null ? controllerView.findViewById(R.id.page_list_selector) : null;
        if (pageListSelector != null) {
            if (mCids != null && mCids.length > 1) {
                pageListSelector.setVisibility(View.VISIBLE);
                pageListSelector.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        showPartSelector();
                    }
                });
            } else {
                pageListSelector.setVisibility(View.GONE);
            }
        }

        // 设置标题
        if (videoTitle != null && tvTitle != null) {
            tvTitle.setText(videoTitle);

            if (tvTitle instanceof MarqueeTextView) {
                final MarqueeTextView marqueeTv = (MarqueeTextView) tvTitle;
                marqueeTv.setFps(DecoderSettingsActivity.getMaxFps());
                marqueeTv.setAutoStartMarquee(false);
                marqueeTv.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        boolean needScroll = false;
                        try {
                            float textWidth = marqueeTv.getPaint().measureText(videoTitle);
                            int viewWidth = marqueeTv.getWidth() - marqueeTv.getPaddingLeft() - marqueeTv.getPaddingRight();
                            needScroll = textWidth > viewWidth;
                        } catch (Exception e) {
                            needScroll = videoTitle.length() > 18;
                        }
                        if (needScroll) {
                            marqueeTv.initMarquee();
                        } else {
                            marqueeTv.stopMarquee();
                        }
                    }
                }, 300);
            } else {
                tvTitle.setSelected(false);
                tvTitle.setFocusable(false);
                tvTitle.setFocusableInTouchMode(false);
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
                  SdkHelper.setMarqueeRepeatLimit(tvTitle, 0);
            }
        }

        // 评论覆盖层
        commentOverlay = findViewById(R.id.comment_overlay);
        if (commentOverlay != null) {
            commentScrim = commentOverlay.findViewById(R.id.comment_scrim);
            commentClose = commentOverlay.findViewById(R.id.comment_close);
            commentList = (ListView) commentOverlay.findViewById(R.id.comment_overlay_list);
            commentEmpty = (TextView) commentOverlay.findViewById(R.id.comment_overlay_empty);

            // 添加底部加载Footer
            commentFooterBar = (tv.biliclassic.widget.LoadingBarView)
                    LayoutInflater.from(this).inflate(R.layout.list_footer, null);
            commentFooterBar.hide();
            commentList.addFooterView(commentFooterBar);

            commentItems = new ArrayList<CommentFragment.CommentItem>();
            commentAdapter = new CommentAdapter(this, commentItems, mAid, null);
            commentList.setAdapter(commentAdapter);

            // 设置点击用户跳转
            commentAdapter.setOnUserClickListener(new CommentAdapter.OnUserClickListener() {
                @Override
                public void onUserClick(long mid, String userName) {
                    if (mid != 0) {
                        Intent intent = new Intent(BiliPlayerActivity.this, UserProfileActivity.class);
                        intent.putExtra("mid", mid);
                        startActivity(intent);
                    } else {
                        Toast.makeText(BiliPlayerActivity.this, BiliPlayerActivity.this.getString(R.string.load_user_info_failed), Toast.LENGTH_SHORT).show();
                    }
                }
            });

            if (commentClose != null) {
                commentClose.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideCommentOverlay();
                    }
                });
            }
            if (commentScrim != null) {
                commentScrim.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideCommentOverlay();
                    }
                });
            }

            // 分页加载
            commentList.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(AbsListView view, int scrollState) {
                    if (scrollState == SCROLL_STATE_IDLE) {
                        int lastVisible = view.getLastVisiblePosition();
                        int totalCount = commentAdapter.getCount();
                        if (lastVisible >= totalCount - 1 && !commentIsLoadingMore && !commentIsEnd && totalCount > 0) {
                            loadMoreCommentsForOverlay();
                        }
                    }
                }

                @Override
                public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                    if (!commentIsLoadingMore && !commentIsEnd && totalItemCount > 0) {
                        if (firstVisibleItem + visibleItemCount >= totalItemCount - 3) {
                            loadMoreCommentsForOverlay();
                        }
                    }
                }
            });

            // 设置触摸事件实现右滑关闭
            commentOverlay.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    return handleCommentTouch(event);
                }
            });
        }

        if (btnBack != null) {
            btnBack.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    finish();
                }
            });
        }

        if (btnPlayPause != null) {
            btnPlayPause.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    togglePlayPause();
                }
            });
        }

        if (btnAspectRatio != null) {
            btnAspectRatio.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    currentAspectRatio = (currentAspectRatio + 1) % ASPECT_RATIO_COUNT;
                    applyAspectRatio(currentAspectRatio);
                    if (btnAspectRatio.getCompoundDrawables()[1] != null) {
                        btnAspectRatio.getCompoundDrawables()[1].setLevel(currentAspectRatio);
                    }
                    showControlsWithAutoHide();
                }
            });
        }

        if (optionsMenuBtn != null) {
            optionsMenuBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    toggleOptionsMenu();
                    showControlsWithAutoHide();
                }
            });
        }

        if (btnDanmaku != null) {
            btnDanmaku.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (mDanmakuManager != null) {
                        mDanmakuManager.toggleVisibility();
                        if (btnDanmaku.getCompoundDrawables()[1] != null) {
                            btnDanmaku.getCompoundDrawables()[1].setLevel(
                                    mDanmakuManager.isEnabled() ? 0 : 1);
                        }
                        int toastId = mDanmakuManager.isEnabled()
                                ? R.string.PlayerController_toast_message_danmaku_state_visible
                                : R.string.PlayerController_toast_message_danmaku_state_hidden;
                        Toast.makeText(BiliPlayerActivity.this, getString(toastId),
                                Toast.LENGTH_SHORT).show();
                    }
                    showControlsWithAutoHide();
                }
            });
        }

        if (btnSendDanmaku != null) {
            btnSendDanmaku.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (mDanmakuManager != null) {
                        mDanmakuManager.showInputPanel(mPlayControl);
                    }
                }
            });
        }

        if (btnLock != null) {
            // 竖屏时隐藏锁屏按钮
            if (isPortraitLayout()) {
                btnLock.setVisibility(View.GONE);
            }
            btnLock.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    playerLocked = true;
                    hideControls();
                    ensureLockOverlay();
                    if (lockOverlay != null) {
                        lockOverlay.setVisibility(View.VISIBLE);
                    }
                    hideLockIcons();
                    Toast.makeText(BiliPlayerActivity.this, BiliPlayerActivity.this.getString(R.string.locked),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (seekBar != null) {
            seekBar.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            // 先标记按下位置，不立即跳转
                            return false; // 让 SeekBar 自己处理

                        case MotionEvent.ACTION_UP:
                            // 检查是否是点击（没有移动）
                            SeekBar sb = (SeekBar) v;
                            float touchX = event.getX();
                            float width = sb.getWidth();
                            if (width > 0 && touchX >= 0) {
                                int newProgress = (int) ((touchX / width) * sb.getMax());
                                // 限制范围
                                if (newProgress < 0) newProgress = 0;
                                if (newProgress > sb.getMax()) newProgress = sb.getMax();
                                sb.setProgress(newProgress);
                                // 执行跳转；onStopTrackingTouch 可能还会回调同一位置，
                                // requestUserSeek 会去重，避免重复 seek 导致音频轨重建。
                                requestUserSeek(((long) newProgress) * mDuration / 1000);
                            }
                            return false;

                        default:
                            return false;
                    }
                }
            });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && mediaPlayer != null && isPrepared && mDuration > 0) {
                        long newPosition = ((long) progress) * mDuration / 1000;
                        Log.d("SeekBarDebug", "onProgressChanged: progress=" + progress + ", position=" + newPosition + "ms, duration=" + mDuration);
                        if (tvCurrentTime != null) {
                            tvCurrentTime.setText(formatTime((int) newPosition));
                        }
                    }
                }
                public void onStartTrackingTouch(SeekBar seekBar) {
                    mIsDragging = true;
                    syncDanmakuPlaybackState();
                    handler.removeMessages(MSG_HIDE_CONTROLS);
                    Log.d("SeekBarDebug", "onStartTrackingTouch: max=" + seekBar.getMax() + ", progress=" + seekBar.getProgress());
                }
                public void onStopTrackingTouch(SeekBar seekBar) {
                    mIsDragging = false;
                    int progress = seekBar.getProgress();
                    Log.d("SeekBarDebug", "onStopTrackingTouch: progress=" + progress + ", max=" + seekBar.getMax());
                    if (mediaPlayer != null && isPrepared && mDuration > 0) {
                        mInitialSeekTarget = 0;
                        long position = ((long) progress) * mDuration / 1000;
                        Log.d("SeekBarDebug", "seek to: " + position + "ms");
                        requestUserSeek(position);
                    }
                    syncDanmakuPlaybackState();
                    showControlsWithAutoHide();
                }
            });
        }

        // 初始化弹幕管理器
        mDanmakuContainer = (FrameLayout) findViewById(R.id.danmaku_view);
        if (mDanmakuContainer != null) {
            mDanmakuManager = createDanmakuManager();
            mDanmakuManager.init();
            // Keep the VOD TextureView host attached and drawable while loading.
            // DFM cannot prepare or parse until its SurfaceTexture is available.
            if (mRendererType != RENDERER_TEXTUREVIEW || isLiveStream) {
                mDanmakuContainer.setVisibility(View.INVISIBLE);
            }
        }

        showControlsWithAutoHide();
        initQualityManager();
        createResetScaleButton();
    }

    /**
     * 创建弹幕管理器：生放送传入直播标识与真实房间号，走独立直播弹幕机制。
     */
    private DanmakuManager createDanmakuManager() {
        long liveRoomId = getIntent().getLongExtra("live_room_id", mAid);
        DanmakuManager manager = new DanmakuManager(this, mDanmakuContainer, mAid, mCid,
                danmakuInputStub, isLiveStream, liveRoomId);
        manager.setVideoTextureView(mRendererType == RENDERER_TEXTUREVIEW);
        manager.setOfflineDanmakuFile(mOfflineDanmakuFile);
        manager.setOnLoadListener(new DanmakuManager.OnLoadListener() {
            public void onLoadStarted() {
                if (mStageEcho != null) mStageEcho.setPending("全舰弹幕装填");
            }
            public void onLoadFinished(boolean success) {
                if (mStageEcho != null) {
                    mStageEcho.appendFinishedWithStatus("全舰弹幕装填", success);
                }
            }
        });
        return manager;
    }

    private boolean handleCommentTouch(MotionEvent event) {
                float x = PlayerCompat.getRawX(event);
                float y = PlayerCompat.getRawY(event);
        final View panel = commentOverlay.findViewById(R.id.comment_panel);

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                commentTouchStartX = x;
                commentTouchStartY = y;
                commentIsSwiping = false;
                return false;

            case MotionEvent.ACTION_MOVE:
                float dx = x - commentTouchStartX;
                float dy = y - commentTouchStartY;

                // 判断是否为水平滑动（水平距离大于垂直距离）
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 50) {
                    commentIsSwiping = true;
                    if (panel != null) {
                        // 使用 layout 实现滑动，限制最大滑动距离
                        int offset = (int) Math.min(dx, panel.getWidth());
                        if (offset < 0) offset = 0;
                        panel.layout(offset, panel.getTop(), offset + panel.getWidth(), panel.getBottom());

                        // 通过透明度变化实现淡出效果（使用 setAlpha 的兼容方式）
                        float progress = offset / (float) panel.getWidth();
                        int alpha = (int) (255 * (1.0f - progress * 0.6f));
                        // View.setAlpha 是 API 11+ 方法，经 PlayerCompat 反射调用
                        if (commentScrim != null) {
                            PlayerCompat.setAlpha(commentScrim, alpha);
                        }
                    }
                    return true;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                float dx2 = x - commentTouchStartX;

                if (commentIsSwiping && panel != null) {
                    if (dx2 > SWIPE_THRESHOLD) {
                        // 右滑超过阈值，关闭评论
                        final int targetX = panel.getWidth();
                        android.view.animation.TranslateAnimation anim = new android.view.animation.TranslateAnimation(
                                0, targetX, 0, 0);
                        anim.setDuration(200);
                        anim.setFillAfter(true);
                        anim.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
                            @Override
                            public void onAnimationStart(android.view.animation.Animation animation) {}
                            @Override
                            public void onAnimationEnd(android.view.animation.Animation animation) {
                                panel.clearAnimation();
                                hideCommentOverlay();
                            }
                            @Override
                            public void onAnimationRepeat(android.view.animation.Animation animation) {}
                        });
                        panel.startAnimation(anim);
                    } else {
                        // 回弹
                        android.view.animation.TranslateAnimation anim = new android.view.animation.TranslateAnimation(
                                panel.getLeft(), 0, 0, 0);
                        anim.setDuration(200);
                        anim.setFillAfter(true);
                        anim.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
                            @Override
                            public void onAnimationStart(android.view.animation.Animation animation) {}
                            @Override
                            public void onAnimationEnd(android.view.animation.Animation animation) {
                                panel.clearAnimation();
                                panel.layout(0, panel.getTop(), panel.getWidth(), panel.getBottom());
                                // View.setAlpha 是 API 11+ 方法，经 PlayerCompat 反射调用
                                if (commentScrim != null) {
                                    PlayerCompat.setAlpha(commentScrim, 255);
                                }
                            }
                            @Override
                            public void onAnimationRepeat(android.view.animation.Animation animation) {}
                        });
                        panel.startAnimation(anim);
                    }
                    commentIsSwiping = false;
                    return true;
                }
                break;
        }
        return false;
    }

    private void createResetScaleButton() {
        FrameLayout parent = (FrameLayout) findViewById(android.R.id.content);
        if (parent == null) return;

        // 容器 - 和2.0x一样
        FrameLayout container = new FrameLayout(this);
        FrameLayout.LayoutParams containerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        containerParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        containerParams.bottomMargin = DeviceUtil.dpToPx(80);
        container.setLayoutParams(containerParams);
        container.setVisibility(View.GONE);

        btnResetScale = new TextView(this);
        btnResetScale.setText(getString(R.string.restore_screen));
        btnResetScale.setTextSize(16);
        btnResetScale.setTextColor(0xFFD86DA5);
        btnResetScale.setGravity(Gravity.CENTER);
        btnResetScale.setBackgroundColor(0x88000000);
        btnResetScale.setPadding(DeviceUtil.dpToPx(24), DeviceUtil.dpToPx(12), DeviceUtil.dpToPx(24), DeviceUtil.dpToPx(12));
        btnResetScale.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mGestureController != null) {
                    mGestureController.resetScale();
                }
            }
        });

        container.addView(btnResetScale);
        parent.addView(container);
        mResetScaleContainer = container;

        container.bringToFront();
    }

    private void updateResetScaleButtonVisibility(float scale) {
        if (mResetScaleContainer == null) return;
        if (scale > 1.0f) {
            mResetScaleContainer.setVisibility(View.VISIBLE);
        } else {
            mResetScaleContainer.setVisibility(View.GONE);
        }
    }


    //评论加载
    private void loadCommentsForOverlay() {
        if (commentLoaded || mAid == 0) return;
        if (commentIsLoading) return;

        commentIsLoading = true;
        commentNextCursor = "";
        commentIsEnd = false;
        commentIsLoadingMore = false;

        commentItems.clear();
        commentIdSet.clear();

        if (commentEmpty != null) {
            commentEmpty.setVisibility(View.VISIBLE);
            commentEmpty.setText(getString(R.string.login_working_hard));
        }

        commentFooterBar.hide();

        final String oidParam = String.valueOf(mAid);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = "https://api.bilibili.com/x/v2/reply/main?type=1&oid=" + oidParam;
                    String response = NetWorkUtil.get(url);
                    if (response == null || response.length() == 0) {
                        showCommentError("网络返回为空");
                        return;
                    }

                    org.json.JSONObject json = new org.json.JSONObject(response);
                    if (json.optInt("code", -1) == 0) {
                        org.json.JSONObject data = json.optJSONObject("data");
                        if (data != null) {
                            org.json.JSONObject cursor = data.optJSONObject("cursor");
                            if (cursor != null) {
                                commentNextCursor = cursor.optString("next", "");
                                commentIsEnd = cursor.optBoolean("is_end", true);
                            }

                            org.json.JSONArray replies = data.optJSONArray("replies");
                            org.json.JSONArray topReplies = data.optJSONArray("top_replies");
                            boolean isBegin = cursor != null && cursor.optBoolean("is_begin", false);
                            if (topReplies != null && topReplies.length() > 0 && isBegin) {
                                if (replies != null && replies.length() > 0) {
                                    org.json.JSONArray merged = new org.json.JSONArray();
                                    for (int t = 0; t < topReplies.length(); t++) {
                                        merged.put(topReplies.get(t));
                                    }
                                    for (int r = 0; r < replies.length(); r++) {
                                        merged.put(replies.get(r));
                                    }
                                    replies = merged;
                                } else {
                                    replies = topReplies;
                                }
                            }
                            if (replies != null && replies.length() > 0) {
                                parseCommentReplies(replies, false);
                                commentLoaded = true;
                                return;
                            }
                        }
                    }
                    showCommentEmpty("暂无评论");
                } catch (Exception e) {
                    showCommentError("加载失败: " + e.getMessage());
                } finally {
                    commentIsLoading = false;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (commentEmpty != null) {
                                commentEmpty.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private void loadMoreCommentsForOverlay() {
        if (commentIsLoadingMore || commentIsEnd || commentIsLoading) return;
        if (commentNextCursor == null || commentNextCursor.length() == 0) {
            commentIsEnd = true;
            commentFooterBar.hide();
            return;
        }

        commentIsLoadingMore = true;
        commentFooterBar.showLoading();

        final String oidParam = String.valueOf(mAid);
        final String cursor = commentNextCursor;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = "https://api.bilibili.com/x/v2/reply/main?type=1&oid=" + oidParam + "&next=" + cursor;
                    String response = NetWorkUtil.get(url);

                    if (response == null || response.length() == 0) {
                        showLoadMoreError("网络返回为空");
                        return;
                    }

                    org.json.JSONObject json = new org.json.JSONObject(response);
                    if (json.optInt("code", -1) == 0) {
                        org.json.JSONObject data = json.optJSONObject("data");
                        if (data != null) {
                            org.json.JSONObject cursor = data.optJSONObject("cursor");
                            if (cursor != null) {
                                commentNextCursor = cursor.optString("next", "");
                                commentIsEnd = cursor.optBoolean("is_end", true);
                            }

                            org.json.JSONArray replies = data.optJSONArray("replies");
                            if (replies != null && replies.length() > 0) {
                                parseCommentReplies(replies, true);
                                return;
                            }
                        }
                    }
                    showLoadMoreError("没有更多评论");
                } catch (final Exception e) {
                    showLoadMoreError("加载失败: " + e.getMessage());
                }
            }
        }).start();
    }

    private void parseCommentReplies(final org.json.JSONArray replies, final boolean isMore) {
        final java.util.List<CommentFragment.CommentItem> newItems =
                new java.util.ArrayList<CommentFragment.CommentItem>();

        for (int i = 0; i < replies.length(); i++) {
            try {
                org.json.JSONObject reply = replies.getJSONObject(i);
                if (reply == null) continue;

                long replyId = reply.optLong("rpid", 0);
                if (replyId == 0) continue;

                if (commentIdSet.contains(replyId)) {
                    continue;
                }
                commentIdSet.add(replyId);

                CommentFragment.CommentItem item = new CommentFragment.CommentItem();
                item.rpid = replyId;

                org.json.JSONObject member = reply.optJSONObject("member");
                if (member != null) {
                    item.userName = member.optString("uname", "匿名用户");
                    item.mid = member.optLong("mid", 0);
                    String avatar = member.optString("avatar", "");
                    if (avatar != null && avatar.length() > 0) {
                        avatar = avatar.replace("/64", "/48");
                        if (avatar.startsWith("https://")) {
                            avatar = "http://" + avatar.substring(8);
                        }
                    }
                    item.userAvatar = avatar;
                } else {
                    item.userName = "匿名用户";
                    item.userAvatar = null;
                    item.mid = 0;
                }

                org.json.JSONObject content = reply.optJSONObject("content");
                item.message = content != null ? content.optString("message", "") : "";
                item.likeCount = reply.optInt("like", 0);
                item.time = reply.optLong("ctime", 0);
                item.replyCount = reply.optInt("rcount", 0);
                org.json.JSONObject replyCtrl = reply.optJSONObject("reply_control");
                item.isTop = replyCtrl != null && replyCtrl.optBoolean("is_up_top", false);
                if (content != null) {
                    org.json.JSONArray pictures = content.optJSONArray("pictures");
                    if (pictures != null && pictures.length() > 0) {
                        item.pictureList = new java.util.ArrayList<String>();
                        for (int p = 0; p < pictures.length(); p++) {
                            try {
                                org.json.JSONObject pic = pictures.getJSONObject(p);
                                String imgSrc = pic.optString("img_src", "");
                                if (imgSrc != null && imgSrc.length() > 0) {
                                    if (imgSrc.startsWith("https://")) {
                                        imgSrc = "http://" + imgSrc.substring(8);
                                    }
                                    item.pictureList.add(imgSrc);
                                }
                            } catch (Exception e) { }
                        }
                    }
                }

                org.json.JSONArray replyReplies = reply.optJSONArray("replies");
                if (replyReplies != null && replyReplies.length() > 0) {
                    item.replies = new java.util.ArrayList<CommentFragment.ReplyItem>();
                    for (int j = 0; j < replyReplies.length(); j++) {
                        try {
                            org.json.JSONObject rr = replyReplies.getJSONObject(j);
                            CommentFragment.ReplyItem ri = new CommentFragment.ReplyItem();
                            org.json.JSONObject rmember = rr.optJSONObject("member");
                            if (rmember != null) {
                                ri.userName = rmember.optString("uname", "");
                                ri.mid = rmember.optLong("mid", 0);
                            }
                            org.json.JSONObject rcontent = rr.optJSONObject("content");
                            ri.message = rcontent != null ? rcontent.optString("message", "") : "";
                            item.replies.add(ri);
                        } catch (Exception e) { }
                    }
                }
                newItems.add(item);
            } catch (Exception e) { }
        }

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isMore) {
                    commentItems.addAll(newItems);
                    commentAdapter.updateData(commentItems);

                    commentFooterBar.hide();
                    commentIsLoadingMore = false;

                    if (commentIsEnd) {
                        commentFooterBar.showStatus(getString(R.string.emoticon__no_more_data));
                    }
                } else {
                    commentItems.clear();
                    commentItems.addAll(newItems);
                    commentAdapter.updateData(commentItems);

                    if (commentItems.size() == 0) {
                        commentEmpty.setText(getString(R.string.no_comments));
                        commentEmpty.setVisibility(View.VISIBLE);
                    } else {
                        commentEmpty.setVisibility(View.GONE);
                        if (!commentIsEnd && commentNextCursor != null && commentNextCursor.length() > 0) {
                            commentFooterBar.show();
                        }
                    }
                }
            }
        });
    }

    private void showCommentError(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                commentIsLoading = false;
                commentEmpty.setText(msg);
                commentEmpty.setVisibility(View.VISIBLE);
                Toast.makeText(BiliPlayerActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showCommentEmpty(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                commentIsLoading = false;
                commentEmpty.setText(msg);
                commentEmpty.setVisibility(View.VISIBLE);
            }
        });
    }

    private void showLoadMoreError(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                commentIsLoadingMore = false;
                commentFooterBar.showStatus("没有更多评论".equals(msg)
                        ? getString(R.string.emoticon__no_more_data) : msg);
            }
        });
    }

    private void showCommentOverlay() {
        if (commentOverlay == null || commentOverlay.getVisibility() == View.VISIBLE) return;

        // 显示评论前完全禁用所有手势（包括长按）
        if (mGestureController != null) {
            mGestureController.setEnableGesture(false);
            // 强制取消长按计时
            mGestureController.cancelLongPressForComment();
        }

        // 重置滑动状态
        touchStartX = 0;
        touchStartY = 0;

        commentOverlay.setVisibility(View.VISIBLE);
        View panel = commentOverlay.findViewById(R.id.comment_panel);
        if (panel != null) {
            panel.layout(0, panel.getTop(), panel.getWidth(), panel.getBottom());
            android.view.animation.Animation anim = android.view.animation.AnimationUtils.loadAnimation(this,
                    R.anim.options_pannel_in);
            panel.startAnimation(anim);
        }
        if (commentScrim != null) {
            commentScrim.setVisibility(View.VISIBLE);
        }
        commentOverlay.requestFocus();
        if (!commentLoaded) {
            loadCommentsForOverlay();
        }
    }

    private void hideCommentOverlay() {
        if (commentOverlay == null || commentOverlay.getVisibility() != View.VISIBLE) return;
        View panel = commentOverlay.findViewById(R.id.comment_panel);
        if (panel != null) {
            android.view.animation.Animation anim = android.view.animation.AnimationUtils.loadAnimation(this,
                    R.anim.options_pannel_out);
            anim.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
                @Override
                public void onAnimationStart(android.view.animation.Animation animation) {}
                @Override
                public void onAnimationEnd(android.view.animation.Animation animation) {
                    commentOverlay.setVisibility(View.GONE);
                    // 评论关闭后恢复手势
                    if (mGestureController != null) {
                        mGestureController.setEnableGesture(true);
                        // 重置长按状态
                        mGestureController.cancelLongPressForComment();
                    }
                }
                @Override
                public void onAnimationRepeat(android.view.animation.Animation animation) {}
            });
            panel.startAnimation(anim);
        } else {
            commentOverlay.setVisibility(View.GONE);
            if (mGestureController != null) {
                mGestureController.setEnableGesture(true);
                mGestureController.cancelLongPressForComment();
            }
        }
    }

    private void initQualityManager() {
        mQualityManager = new PlayerQualityManager(this);
        boolean allowSwitch = !mOfflineMode && !isLiveStream && mAid > 0 && mCid > 0
                && mQualityNames != null && mQualityNames.length > 1;
        mQualityManager.init(mQualityNames, mQualityValues, mCurrentQn, allowSwitch);
        mQualityManager.setOnQualityChangeListener(new PlayerQualityManager.OnQualityChangeListener() {
            public void onQualityChange(int newQn) {
                switchQuality(newQn);
            }
        });
    }

    private void restartWithVideo(String newUrl, String newAudioUrl, long newDurationMs,
                                   int actualQn, String newTitle, long newCid, int newPartIndex,
                                   String[] newQnStrs, int[] newQnVals, int seekPos,
                                   boolean isPartSwitch) {
        if (decoderType == DECODER_SYSTEM) {
            releasePlayer();
            mKeepPendingSeekForNextActivity = true;
            sPendingSeekPosition = seekPos;
            mQualitySwitchSeekPos = 0;
            Intent intent = getIntent();
            intent.putExtra("video_url", newUrl);
            if (newAudioUrl != null && newAudioUrl.length() > 0) {
                intent.putExtra("audio_url", newAudioUrl);
            }
            if (newDurationMs > 0) {
                intent.putExtra("duration_ms", newDurationMs);
            }
            intent.putExtra("current_qn", actualQn);
            if (newQnStrs != null) intent.putExtra("qn_str_array", newQnStrs);
            if (newQnVals != null) intent.putExtra("qn_value_array", newQnVals);
            if (isPartSwitch) {
                intent.putExtra("video_title", newTitle);
                intent.putExtra("cid", newCid);
                intent.putExtra("part_index", newPartIndex);
            }
            PlayerCompat.overridePendingTransition(BiliPlayerActivity.this, 0, 0);
            finish();
            startActivity(intent);
            PlayerCompat.overridePendingTransition(BiliPlayerActivity.this, 0, 0);
        } else {
            cleanupAndRestartWithQuality();
        }
    }

    private void switchQuality(final int newQn) {
        // 转码播放时强制360P
        final int effectiveQn = tv.biliclassic.util.ConvertPlayUtil.isConvertEnabled() ? Quality.Q360P : newQn;
        if (mediaPlayer != null && isPrepared) {
            try {
                mQualitySwitchSeekPos = (int) mediaPlayer.getCurrentPosition();
            } catch (Exception e) {
                mQualitySwitchSeekPos = 0;
            }
        }

        showBuffering(true);

        new Thread(new Runnable() {
            public void run() {
                try {
                    PlayerData playerData = new PlayerData();
                    playerData.aid = mAid;
                    playerData.cid = mCid;
                    playerData.qn = effectiveQn;
                    playerData.timeStamp = 0;

                    PlayerApi.getVideo(playerData, false);
                    final String newUrl = playerData.videoUrl;
                    final String newAudioUrl = playerData.audioUrl;
                    final long newDurationMs = playerData.durationMs;
                    // DASH 下实际画质可能与请求不同（目标画质不可用时被降级）
                    final int actualQn = playerData.qn;

                    if (newUrl != null && newUrl.length() > 0) {
                        final String[] newQnStrs = playerData.qnStrList;
                        final int[] newQnVals = playerData.qnValueList;

                        runOnUiThread(new Runnable() {
                            public void run() {
                                videoUrl = newUrl;
                                audioUrl = newAudioUrl;
                                mProxyDurationMs = newDurationMs;
                                mCurrentQn = actualQn;
                                if (newQnStrs != null && newQnVals != null) {
                                    mQualityNames = newQnStrs;
                                    mQualityValues = newQnVals;
                                }
                                if (mQualityManager != null) {
                                    mQualityManager.updateCurrentQuality(actualQn);
                                }
                                if (decoderType == DECODER_SYSTEM) {
                                    restartWithVideo(newUrl, newAudioUrl, newDurationMs, actualQn,
                                            videoTitle, mCid, mCurrentPartIndex, newQnStrs, newQnVals,
                                            mQualitySwitchSeekPos, false);
                                } else {
                                    cleanupAndRestartWithQuality();
                                }
                            }
                        });
                    } else {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                showBuffering(false);
                                Toast.makeText(BiliPlayerActivity.this, BiliPlayerActivity.this.getString(R.string.switch_quality_failed), Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            showBuffering(false);
                            Toast.makeText(BiliPlayerActivity.this,
                                    "切换画质失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void switchToPart(final int newPartIndex) {
        if (mCids == null || newPartIndex < 0 || newPartIndex >= mCids.length) return;
        flushLegacyPlaybackHistory();

        final long newCid = mCids[newPartIndex];
        final String newTitle = (mPartNames != null && newPartIndex < mPartNames.length)
                ? mPartNames[newPartIndex] : videoTitle;
        final String upName = getIntent().getStringExtra("up_name");
        final String cover = getIntent().getStringExtra("cover_url");

        if (mediaPlayer != null && isPrepared) {
            try {
                int oldPosition = (int) mediaPlayer.getCurrentPosition();
                tv.biliclassic.util.LocalHistoryStore.record(
                        mAid, mCid, videoTitle, cover, upName, oldPosition);
            } catch (Exception ignored) {
            }
        }

        int newPosition = tv.biliclassic.util.LocalHistoryStore.isLoggedIn()
                ? 0 : tv.biliclassic.util.LocalHistoryStore.getProgress(mAid, newCid);
        mQualitySwitchSeekPos = newPosition;
        mLastReportProgress = -1;
        tv.biliclassic.util.LocalHistoryStore.record(
                mAid, newCid, newTitle, cover, upName, newPosition);

        showBuffering(true);

        new Thread(new Runnable() {
            public void run() {
                try {
                    PlayerData playerData = new PlayerData();
                    playerData.aid = mAid;
                    playerData.cid = newCid;
                    playerData.qn = mCurrentQn;
                    playerData.timeStamp = 0;

                    PlayerApi.getVideo(playerData, false);
                    final String newUrl = playerData.videoUrl;
                    final String newAudioUrl = playerData.audioUrl;
                    final long newDurationMs = playerData.durationMs;
                    final int actualQn = playerData.qn;

                    if (newUrl != null && newUrl.length() > 0) {
                        final String[] newQnStrs = playerData.qnStrList;
                        final int[] newQnVals = playerData.qnValueList;

                        runOnUiThread(new Runnable() {
                            public void run() {
                                videoUrl = newUrl;
                                audioUrl = newAudioUrl;
                                mProxyDurationMs = newDurationMs;
                                mCurrentQn = actualQn;
                                videoTitle = newTitle;
                                if (mediaSessionHelper != null) {
                                    mediaSessionHelper.setMetadata(videoTitle, "");
                                }
                                mCid = newCid;
                                mOfflineDanmakuFile = null;
                                resetSubtitleTrack(true);
                                loadSubtitles();
                                mCurrentPartIndex = newPartIndex;
                                if (newQnStrs != null && newQnVals != null) {
                                    mQualityNames = newQnStrs;
                                    mQualityValues = newQnVals;
                                }
                                if (mQualityManager != null) {
                                    mQualityManager.updateCurrentQuality(mCurrentQn);
                                }
                                if (mDanmakuManager != null) {
                                    mDanmakuManager.pause();
                                    mDanmakuManager.release();
                                    mDanmakuManager = null;
                                }
                                if (tvTitle != null) tvTitle.setText(videoTitle);
                                if (decoderType == DECODER_SYSTEM) {
                                    restartWithVideo(newUrl, newAudioUrl, newDurationMs, actualQn,
                                            newTitle, newCid, newPartIndex, newQnStrs, newQnVals,
                                            mQualitySwitchSeekPos, true);
                                } else {
                                    cleanupAndRestartWithQuality();
                                }
                            }
                        });
                    } else {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                showBuffering(false);
                                Toast.makeText(BiliPlayerActivity.this, BiliPlayerActivity.this.getString(R.string.switch_part_failed), Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            showBuffering(false);
                            Toast.makeText(BiliPlayerActivity.this, "换P失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void showPartSelector() {
        if (mCids == null || mCids.length <= 1) return;
        String[] items = new String[mCids.length];
        for (int i = 0; i < mCids.length; i++) {
            items[i] = (i + 1) + ". " + (mPartNames != null && i < mPartNames.length ? mPartNames[i] : "P" + (i + 1));
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.select_episode))
                .setSingleChoiceItems(items, mCurrentPartIndex, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which != mCurrentPartIndex) {
                            switchToPart(which);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void recreateVideoView() {
        FrameLayout container = (FrameLayout) findViewById(R.id.video_container);
        if (container == null) {
            container = (FrameLayout) videoView.getParent();
        }
        if (container == null) return;

        if (videoView != null) {
            container.removeView(videoView);
        }
        mTextureViewConfigured = false;

        View tv = null;
        boolean useTextureView = mRendererType == RENDERER_TEXTUREVIEW && SdkHelper.getSdkInt() >= 14;
        if (useTextureView) {
            tv = PlayerCompat.createTextureView(this, createSurfaceTextureListener());
            useTextureView = tv != null;
        }
        if (useTextureView) {
            videoView = tv;
            surfaceHolder = null;
            mVideoSurface = null;
        } else {
            mRendererType = RENDERER_SURFACEVIEW;
            SurfaceView sv = new SurfaceView(this);
            videoView = sv;
            mVideoSurface = null;
            surfaceHolder = sv.getHolder();
            if (decoderType == DECODER_SYSTEM) {
                // 同 createVideoView：视频保持底层 media 层，弹幕 overlay 才能叠在它之上
                surfaceHolder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
            }
            surfaceHolder.addCallback(this);
        }

        videoView.setKeepScreenOn(isPlaying);
        container.addView(videoView, 0);
        ensureBufferingSnapshot(container);
    }

    private boolean isPlaybackBenchmark() {
        return tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                && getIntent().getBooleanExtra("bili_playback_benchmark", false)
                && videoUrl != null && videoUrl.startsWith("/mnt/sdcard/bili-perf-");
    }

    private boolean tryLoadIjkLibrary() {
        try {
            if (SdkHelper.getSdkInt() <= 3) {
                return IjkLegacyLoader.loadCupcakeLibraries(this);
            }
            System.loadLibrary("ijkffmpeg");
            System.loadLibrary("ijksdl");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean usesRuntimeIjkLoader() {
        return SdkHelper.getSdkInt() <= 3;
    }

    // 运行时加载器已按依赖顺序用绝对路径加载 native 库。
    private static final tv.danmaku.ijk.media.player.IjkLibLoader LEGACY_LIB_LOADER =
            new tv.danmaku.ijk.media.player.IjkLibLoader() {
                public void loadLibrary(String libName)
                        throws UnsatisfiedLinkError, SecurityException {
                }
            };

    private void cleanupAndRestartWithQuality() {
        if (localProxy != null) {
            localProxy.stop();
            localProxy = null;
        }
if (mDashTsProxy != null) {
    mDashTsProxy.stop();
    mDashTsProxy = null;
}
mDashTsSeekTargetMs = 0L;
mWasPlayingBeforeDashTsSeek = false;
mDashTsSeekThread = null;
        if (mLiveTsProxy != null) {
            mLiveTsProxy.stop();
            mLiveTsProxy = null;
        }

        if (mDanmakuManager != null) {
            mDanmakuManager.pause();
            mDanmakuManager.release();
            mDanmakuManager = null;
        }

        releasePlayer();

        recreateVideoView();

        surfaceReady = false;
        pendingPrepare = false;
        isPrepared = false;
        isPlaying = false;
        updatePlayPauseButton();
        mSeekWhenPrepared = mQualitySwitchSeekPos;
        mQualitySwitchSeekPos = 0;

        handler.postDelayed(new Runnable() {
            public void run() {
                if (mDanmakuManager == null && mDanmakuContainer != null) {
                    mDanmakuManager = createDanmakuManager();
                    mDanmakuManager.init();
                }

                if (surfaceReady) {
                    resolveAndPrepare();
                } else {
                    pendingPrepare = true;
                }
            }
        }, 300);
    }

    private void initPlayer() {
        showBuffering(true);

        if (surfaceReady) {
            resolveAndPrepare();
        } else {
            pendingPrepare = true;
        }
    }

    /**
     * 取地址 + 加载序列：需要转码时先在小电视动画里显示「获取播放地址……」，
     * 后台取到 240P 地址后标【完成】并显示「正在加载视频……」，再走 preparePlayer。
     */
    private void resolveAndPrepare() {
        if (mediaPlayer != null) {
            preparePlayer();
            return;
        }
        if (videoUrl == null || videoUrl.length() == 0) {
            preparePlayer();
            return;
        }
        if (!mUrlResolved && videoUrl.startsWith("http")
                && tv.biliclassic.util.ConvertPlayUtil.isConvertEnabled()) {
            mUrlResolved = true;
            showBuffering(true);
            // 转码期间只显示「获取播放地址……」，成功拿到地址后再追加第二行「正在加载视频……」
            setLoadingStep1(getString(R.string.player_loading_step_get_url));
            setLoadingStep2(null);
            final String rawUrl = videoUrl;
            new Thread(new Runnable() {
                public void run() {
                    final String resolved = tv.biliclassic.util.ConvertPlayUtil.fetchTranscodedUrl(rawUrl, null);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (resolved != null && resolved.length() > 0) {
                                videoUrl = resolved;
                            }
                            finishUrlStage();
                            setLoadingStep2(getString(R.string.player_loading_step_loading_video));
                            preparePlayer();
                        }
                    });
                }
            }).start();
            return;
        }
        if (videoUrl.startsWith("http")) {
            showBuffering(true);
            finishUrlStage();
            setLoadingStep2(getString(R.string.player_loading_step_loading_video));
        }
        preparePlayer();
    }

    private void finishUrlStage() {
        String text = getString(R.string.player_loading_step_get_url)
                + getString(R.string.player_loading_step_done);
        if (mStageEcho != null) {
            mStageEcho.appendFinished(text);
        } else {
            mLoadStep1Text = text;
            renderLoadingStatus();
        }
    }

    private void setLoadingStep1(String text) {
        if (mStageEcho != null) {
            mStageEcho.setPending(text);
        } else {
            mLoadStep1Text = text;
            renderLoadingStatus();
        }
    }

    private void setLoadingStep2(String text) {
        if (mStageEcho != null) {
            mStageEcho.setPending(text);
        } else {
            mLoadStep2Text = text;
            renderLoadingStatus();
        }
    }

    private void markLoadingStep2Done() {
        if (mStageEcho != null) {
            mStageEcho.appendFinished(getString(R.string.player_loading_step_loading_video)
                    + getString(R.string.player_loading_step_done));
        } else {
            mLoadStep2Text = getString(R.string.player_loading_step_loading_video)
                    + getString(R.string.player_loading_step_done);
            renderLoadingStatus();
        }
    }

    /** 加载失败：状态栏显示「正在加载视频……【失败】」，小电视动画停下。 */
    private void showLoadingFailed() {
        String step2 = mLoadStep2Text;
        if (step2 == null || step2.length() == 0) {
            step2 = getString(R.string.player_loading_step_loading_video);
        }
        // 若已拼过【完成】则先去掉，避免出现「【完成】【失败】」
        String done = getString(R.string.player_loading_step_done);
        if (step2.endsWith(done)) {
            step2 = step2.substring(0, step2.length() - done.length());
        }
        mLoadStep2Text = step2 + getString(R.string.player_loading_step_fail);
        mLoadStep1Text = null;
        renderLoadingStatus();
        stopLoadingAnimation();
    }

    /** 把两行状态合并写进左下角状态栏：第一行（获取播放地址）在第二行（正在加载视频）上方。 */
    private void renderLoadingStatus() {
        if (mLoadingStep1 == null) return;
        StringBuilder sb = new StringBuilder();
        if (mLoadStep1Text != null && mLoadStep1Text.length() > 0) {
            sb.append(mLoadStep1Text);
        }
        if (mDanmakuStageText != null && mDanmakuStageText.length() > 0) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(mDanmakuStageText);
        }
        if (mLoadStep2Text != null && mLoadStep2Text.length() > 0) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(mLoadStep2Text);
        }
        mLoadingStep1.setText(sb.toString());
        mLoadingStep1.setVisibility(View.VISIBLE);
    }

    private void prepareSplitAudio(String source) {
        try {
            android.util.Log.d("BiliPlayer", "split audio: system MediaPlayer");
            splitAudioPlayer = new AndroidMediaPlayer();
            splitAudioPlayer.setDataSource(source);
            splitAudioPlayer.setOnPreparedListener(new IMediaPlayer.OnPreparedListener() {
                public void onPrepared(IMediaPlayer mp) {
                    android.util.Log.d("BiliPlayer", "split audio prepared");
                    splitAudioPrepared = true;
                    startSplitAudioIfReady();
                }
            });
            splitAudioPlayer.setOnErrorListener(new IMediaPlayer.OnErrorListener() {
                public boolean onError(IMediaPlayer mp, int what, int extra) {
                    android.util.Log.w("BiliPlayer", "split audio error " + what + "/" + extra);
                    splitAudioEnabled = false;
                    releaseSplitAudio();
                    return true;
                }
            });
            splitAudioPlayer.setOnCompletionListener(new IMediaPlayer.OnCompletionListener() {
                public void onCompletion(IMediaPlayer mp) {
                    if (!isPlaying || !isPrepared || mPlaybackCompleted
                            || !splitAudioEnabled || splitAudioPlayer == null
                            || mediaPlayer == null) {
                        return;
                    }
                    // 正片已经接近结尾时不要“续播”分离音轨，否则 EOF 后会
                    // 反复 seek/start，AudioTrack 迟迟不释放。
                    long videoPos = 0;
                    try {
                        videoPos = mediaPlayer == null ? 0 : mediaPlayer.getCurrentPosition();
                    } catch (Throwable ignored) {
                    }
                    if (mDuration > 0 && videoPos >= mDuration - 2000) {
                        return;
                    }
                    try {
                        splitAudioPlayer.seekTo((int) Math.max(0, videoPos));
                        splitAudioPlayer.start();
                    } catch (Throwable ignored) {
                    }
                }
            });
            splitAudioPlayer.prepareAsync();
        } catch (Throwable t) {
            splitAudioEnabled = false;
            releaseSplitAudio();
        }
    }

    private void startSplitAudioIfReady() {
        if (!splitAudioEnabled || !splitAudioPrepared || !isPrepared
                || !isPlaying || splitAudioPlayer == null) return;
        try {
            splitAudioPlayer.start();
        } catch (Throwable ignored) {
        }
    }

    private void pauseSplitAudio() {
        if (splitAudioPlayer == null) return;
        try {
            splitAudioPlayer.pause();
        } catch (Throwable ignored) {
        }
    }

    private void seekSplitAudio(int positionMs) {
        if (!splitAudioEnabled || splitAudioPlayer == null) return;
        try {
            splitAudioPlayer.seekTo(positionMs);
        } catch (Throwable ignored) {
        }
    }

    private void syncSplitAudio() {
        if (!splitAudioEnabled || !splitAudioPrepared || !isPlaying
                || splitAudioPlayer == null || mediaPlayer == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastSplitAudioSync < 5000) return;
        lastSplitAudioSync = now;
        try {
            long video = mediaPlayer.getCurrentPosition();
            long audio = splitAudioPlayer.getCurrentPosition();
            if (video < 1000 || audio < 1000) return;
            if (Math.abs(video - audio) > 5000) {
                android.util.Log.d("BiliPlayer", "split audio drift " + (video - audio));
                splitAudioPlayer.seekTo((int) Math.max(0, video));
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseSplitAudio() {
        splitAudioPrepared = false;
        if (splitAudioPlayer != null) {
            try { splitAudioPlayer.pause(); } catch (Throwable ignored) {}
            try { splitAudioPlayer.stop(); } catch (Throwable ignored) {}
            try { splitAudioPlayer.reset(); } catch (Throwable ignored) {}
            try { splitAudioPlayer.release(); } catch (Throwable ignored) {}
            splitAudioPlayer = null;
        }
    }

    private static boolean isExynos4412Device() {
        String hw = tv.biliclassic.util.DeviceUtils.getHardware()
                .toUpperCase(java.util.Locale.US);
        String board = tv.biliclassic.util.DeviceUtils.getBoard()
                .toUpperCase(java.util.Locale.US);
        if (hw.contains("SMDK4X12") || board.contains("SMDK4X12")
                || hw.contains("EXYNOS4") || board.contains("EXYNOS4")
                || hw.contains("MIDAS") || board.contains("MIDAS")) {
            return true;
        }
        String m = tv.biliclassic.util.DeviceUtils.getDeviceModel()
                .toUpperCase(java.util.Locale.US);
        return m.equals("GT-I9300") || m.equals("GT-I9305")
                || m.equals("GT-N7100") || m.startsWith("GT-N710")
                || m.startsWith("GT-N8000") || m.startsWith("GT-N801")
                || m.startsWith("GT-N802") || m.startsWith("GT-N510")
                || m.startsWith("GT-N511") || m.startsWith("GT-N512");
    }

    private void preparePlayer() {
        if (mStageEcho != null) {
            mStageEcho.appendFinished(decoderType == DECODER_SYSTEM
                    ? "初始化播放器: 系统硬解"
                    : "初始化播放器: IJK");
            mStageEcho.setPending(getString(R.string.player_loading_step_loading_video));
        }
        releasePlayer();
        mErrorToastShown = false;

        // Preserve the retry budget when preparePlayer is re-entered by a retry.
        mAllowDecoderFallback = SdkHelper.getSdkInt() >= 3;

        boolean isNetworkUrl = videoUrl != null && videoUrl.startsWith("http");

        String actualUrl = videoUrl;
        if (isNetworkUrl) {
            final Map<String, String> proxyHeaders = getProxyHeaders();
            if (isLiveStream && mLiveTsProxyRequested && decoderType == DECODER_SYSTEM) {
                // 直播 HLS：轮询 m3u8、串联 TS 分片成无界流，系统解码器经
                // MPEG2TSExtractor 播放。fetchPlaylist 在构造后立即发起网络
                // 请求，必须离开主线程（NetworkOnMainThreadException）；与
                // DashTsProxy 同款后台线程 + join 保持同步时序。
                final tv.biliclassic.util.LiveTsProxy tsProxy =
                        new tv.biliclassic.util.LiveTsProxy(videoUrl, proxyHeaders);
                Thread prepThread = new Thread(new Runnable() {
                    public void run() {
                        try {
                            tsProxy.start();
                        } catch (IOException e) {
                            android.util.Log.w("BiliPlayer", "LiveTsProxy start failed", e);
                        }
                    }
                }, "LiveTsPrepare");
                prepThread.start();
                try {
                    prepThread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (tsProxy.isStarted()) {
                    actualUrl = tsProxy.getLocalUrl();
                    mLiveTsProxy = tsProxy;
                    android.util.Log.i("BiliPlayer", "live HLS-TS proxy active");
                }
                if (mLiveTsProxy == null) {
                    // 代理起不来（端口/线程异常）：直接喂 m3u8 交给 IJK；
                    // 系统解码器解不了 HLS（API<14 无 HTTPLiveSource）。
                    decoderType = DECODER_IJK_SOFT;
                    Toast.makeText(this, "直播 TS 代理失败，使用内置播放器",
                            Toast.LENGTH_LONG).show();
                }
            } else if (mDashTsEnabled && decoderType == DECODER_SYSTEM
                    && audioUrl != null && audioUrl.length() > 0) {
                // DASH 双轨：fMP4 转 TS 流，系统解码器经 MPEG2TSExtractor 播放。
                // prepare() 会做网络请求（拉 moov/sidx），必须离开主线程
                //（NetworkOnMainThreadException）；串行后台线程 + join，
                // 保持本方法后续逻辑的同步时序不变。
                final tv.biliclassic.util.DashTsProxy tsProxy =
                        new tv.biliclassic.util.DashTsProxy(
                                videoUrl, audioUrl, mProxyDurationMs, proxyHeaders);
                // 诊断 dump/tee（每帧双写外置存储）默认关闭，仅排查 PTS 问题时
                // 临时在 DashTsProxy 里打开；常开会把播放限速到闪存写带宽。
                Thread prepThread = new Thread(new Runnable() {
                    public void run() {
                        if (tsProxy.prepare() ) {
                            try {
                                tsProxy.start();
                            } catch (IOException e) {
                                android.util.Log.w("BiliPlayer", "DashTsProxy start failed", e);
                            }
                        }
                    }
                }, "DashTsPrepare");
                prepThread.start();
                try {
                    prepThread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (tsProxy.isStarted()) {
                    actualUrl = tsProxy.getLocalUrl();
                    mDashTsProxy = tsProxy;
                    mDashTsPositionBaseMs = 0L;
                    // sidx 参考表给出真实时长：修 UI 时长 00:00（MPEG2TSExtractor
                    // 对无界流时长解析不可靠，实测出负值 -140462710ms）
                    long sidxMs = tsProxy.getSidxDurationMs();
                    if (sidxMs > 0 && (mProxyDurationMs <= 0 || mProxyDurationMs > sidxMs)) {
                        mProxyDurationMs = sidxMs;
                    }
                    // 无界 TS 无 EOS：代理写完全部分片后，等播放位置追上真实时长
                    // 再模拟 onCompletion（NuPlayer 对 HTTP 流 EOS 不可靠，实测
                    // 卡最后一帧；立即触发会撞上 recoverFromPrematureCompletion）
                    tsProxy.setStreamEndListener(new tv.biliclassic.util.DashTsProxy.StreamEndListener() {
                        public void onStreamEnd() {
                            handler.post(new Runnable() {
                                public void run() {
                                    maybeFinishDashTsPlayback();
                                }
                            });
                        }
                    });
                    android.util.Log.i("BiliPlayer", "DASH-TS transmux proxy active");
                }
                if (mDashTsProxy == null) {
                    // 转封装不可用：回退 IJK 软解（老 Stagefright 解不了 fMP4）
                    decoderType = DECODER_IJK_SOFT;
                    Toast.makeText(this, "DASH 转封装失败，使用内置播放器", Toast.LENGTH_LONG).show();
                }
            }
            // 直播 HLS-TS 成功走 LiveTsProxy 时跳过 LocalStreamProxy：它只做
            // Range 透传，对 m3u8 文本会整段塞给 MPEG2TSExtractor 直接播坏。
            // 失败回退时 actualUrl 保持 m3u8 原地址，交给 IJK（ffmpeg 有 HLS demuxer）。
            boolean liveTsActive = mLiveTsProxy != null;
            if (!liveTsActive && mDashTsProxy == null && !(isLiveStream && mLiveTsProxyRequested)) {
                if (audioUrl != null && audioUrl.length() > 0) {
                    localProxy = new LocalStreamProxy(videoUrl, audioUrl, mProxyDurationMs, proxyHeaders);
                } else {
                    localProxy = new LocalStreamProxy(videoUrl, proxyHeaders);
                }
                try {
                    actualUrl = localProxy.start();
                } catch (IOException e) {
                    actualUrl = videoUrl;
                }
            }
        }

        if (decoderType != DECODER_SYSTEM) {
            // IJK 需要加载 native 库；部分 ROM 上 libijkffmpeg.so 加载失败（如缺少 libOpenSLES 符号）
            boolean ijkLoaded = tryLoadIjkLibrary();
            if (!ijkLoaded && decoderType == DECODER_IJK_HARD) {
                // 硬解失败，无感切换软解
                decoderType = DECODER_IJK_SOFT;
                ijkLoaded = tryLoadIjkLibrary();
                if (ijkLoaded) {
                    Toast.makeText(this, "硬件解码失败，已切换软件解码", Toast.LENGTH_LONG).show();
                }
            }
            if (!ijkLoaded) {
                android.util.Log.w("BiliPlayer", "IJK native 加载失败，回退到系统解码器");
                decoderType = DECODER_SYSTEM;
                Toast.makeText(this, "内置播放器加载失败，使用系统解码器", Toast.LENGTH_LONG).show();
            }
        }

        splitAudioEnabled = !isPlaybackBenchmark() && videoUrl != null
                && decoderType == DECODER_IJK_SOFT
                && DecoderSettingsActivity.isSplitAudioEnabled()
                && (audioUrl == null || audioUrl.length() == 0);

        if (decoderType == DECODER_SYSTEM) {
            AndroidMediaPlayer androidPlayer;
            try {
                androidPlayer = new AndroidMediaPlayer();
            } catch (Throwable t) {
                // 老平台上 ijk 的 Java 包装类可能未通过安装期 dexopt 验证，
                // 首次实例化时抛 VerifyError；此处无更多回退手段，只能报错退出
                android.util.Log.w("BiliPlayer", "系统播放器初始化失败: " + t);
                Toast.makeText(this, "系统播放器初始化失败", Toast.LENGTH_LONG).show();
                showLoadingFailed();
                finish();
                return;
            }
            mediaPlayer = androidPlayer;

            try {
                if (isNetworkUrl) {
                    androidPlayer.setDataSource(this, Uri.parse(actualUrl));
                } else {
                    String localPath = null;
                    if (cachePath != null && new File(cachePath).exists()) {
                        localPath = cachePath;
                    } else if (videoUrl != null && new File(videoUrl).exists()) {
                        localPath = videoUrl;
                    }

                    if (localPath != null) {
                        try {
                            mFileInputStream = new FileInputStream(localPath);
                            androidPlayer.setDataSource(mFileInputStream.getFD());
                        } catch (Exception e) {
                            try {
                                if (SdkHelper.getSdkInt() >= 24) {
                                    Uri localUri = FileProviderCompat.getUriForFile(BiliPlayerActivity.this, new File(localPath));
                                    androidPlayer.setDataSource(this, localUri);
                                } else {
                                    androidPlayer.setDataSource(localPath);
                                }
                            } catch (Exception e2) {
                                androidPlayer.setDataSource(localPath);
                            }
                        }
                    } else {
                        Toast.makeText(this, this.getString(R.string.biliplayeractivity_toast_65e0_1), Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                }
            } catch (Exception e) {
                Toast.makeText(this, "设置数据源失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                finish();
                return;
            }

            mediaPlayer.setOnPreparedListener(this);
            mediaPlayer.setOnCompletionListener(this);
            mediaPlayer.setOnSeekCompleteListener(this);
            mediaPlayer.setOnErrorListener(this);
            mediaPlayer.setOnInfoListener(this);
            mediaPlayer.setOnBufferingUpdateListener(this);
            mediaPlayer.setOnVideoSizeChangedListener(videoSizeListener);

            setDisplayOnPlayer();

            if (mGestureController != null) {
                mGestureController.setMediaPlayer(mediaPlayer);
                mGestureController.setDecoderType(decoderType);
            }

            try {
                mediaPlayer.prepareAsync();
            } catch (Exception e) {
                Toast.makeText(this, "准备播放失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                showLoadingFailed();
                finish();
            }
            return;
        }

        IjkMediaPlayer ijkPlayer;
        try {
            if (usesRuntimeIjkLoader()) {
                ijkPlayer = new IjkMediaPlayer(LEGACY_LIB_LOADER);
            } else {
                ijkPlayer = new IjkMediaPlayer();
            }
            IjkMediaPlayer.native_setLogLevel(IjkMediaPlayer.IJK_LOG_SILENT);
        } catch (Throwable t) {
            // tryLoadIjkLibrary 只覆盖 native 库加载；ijk 的 Java 类在老平台
            // （2.1 及以下硬失败校验）可能未通过 dexopt 验证，实例化时抛 VerifyError。
            // 捕获后降级系统解码器并重走一遍准备流程（decoderType 已是 SYSTEM，不会死循环）
            android.util.Log.w("BiliPlayer", "IJK 初始化失败，回退到系统播放器: " + t);
            decoderType = DECODER_SYSTEM;
            preparePlayer();
            return;
        }
        mediaPlayer = ijkPlayer;

        boolean enableHardware = (decoderType == DECODER_IJK_HARD);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", enableHardware ? 1L : 0L);
        String overlayFormat = resolveIjkOverlayFormat();
        if (overlayFormat != null && overlayFormat.length() > 0) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "overlay-format", overlayFormat);
        }

        if (enableHardware) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-all-videos", 1L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", 1L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change", 1L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-timeout", 10000L);
        }

        boolean openSLEnabled = DecoderSettingsActivity.isOpenSLESEnabled();
        int openslesBufferMs = DecoderSettingsActivity.getOpenSLESBufferMs();
        int audioTrackBuffer = DecoderSettingsActivity.getAudioTrackBufferSize();
        if (audioTrackBuffer >= 512 && audioTrackBuffer <= 32768) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "audiotrack-buffer", (long) audioTrackBuffer);
        }
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 1L);
        if (decoderType == DECODER_IJK_HARD && isExynos4412Device()) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-reorder", 1L);
        }
        int framedrop = DecoderSettingsActivity.getFramedrop();
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", (long) framedrop);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-fps",
                (long) DecoderSettingsActivity.getMaxFps());
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "video-pictq-size",
                (long) DecoderSettingsActivity.getVideoPictqSize());
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn",
                DecoderSettingsActivity.isVideoDisabled() ? 1L : 0L);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "an",
                (splitAudioEnabled || DecoderSettingsActivity.isAudioDisabled()) ? 1L : 0L);
        int benchMinFrames = getIntent().getIntExtra("bili_bench_min_frames", 0);
        if (tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                && benchMinFrames >= 2 && benchMinFrames <= 500) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "min-frames", (long) benchMinFrames);
        }

        int skipLoopFilter = DecoderSettingsActivity.getSkipLoopFilter();
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", (long) skipLoopFilter);
        int skipFrame = DecoderSettingsActivity.getSkipFrame();
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", (long) skipFrame);
        if (DecoderSettingsActivity.isAacFixedEnabled() || DeviceUtils.needsNoVfpIjk()) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "audio-codec", "aac_fixed");
        }
        if (decoderType == DECODER_IJK_SOFT && DeviceUtils.isArmv6WithVfp()
                && mCurrentQn > 0 && mCurrentQn <= Quality.Q360P) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "threads", 1L);
        }
        final boolean playbackBenchmark = isPlaybackBenchmark();
        final boolean startupBenchmark = playbackBenchmark
                && getIntent().getBooleanExtra("bili_bench_startup", false);
        final boolean largeStartupPreroll = tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK
                && getIntent().getBooleanExtra("bili_bench_preroll", false);
        final boolean legacySmoothStart = !playbackBenchmark && framedrop == 0
                && mCurrentQn <= Quality.Q360P;
        if (playbackBenchmark) {
            final int benchQueue = getIntent().getIntExtra("bili_bench_pictq", 3);
            openSLEnabled = getIntent().getBooleanExtra("bili_bench_opensles", false);
            if (getIntent().getBooleanExtra("bili_bench_texture_ring", false)) {
                ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "bench-texture-ring", 1L);
            }
            final String benchAudioCodec = getIntent().getStringExtra("bili_bench_audio_codec");
            if (benchAudioCodec != null && ("aac".equals(benchAudioCodec)
                    || "aac_fixed".equals(benchAudioCodec))) {
                ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "audio-codec", benchAudioCodec);
            }
            String benchThreads = getIntent().getStringExtra("bili_bench_threads");
            if ("auto".equals(benchThreads) || "1".equals(benchThreads)) {
                ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "threads", benchThreads);
            }
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "overlay-format", "fcc-_es2");
            if (!startupBenchmark) {
                openslesBufferMs = 15;
            }
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "audiotrack-buffer", 12288L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 0L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-fps", 30L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "video-pictq-size",
                    Math.max(3, Math.min(benchQueue, 8)));
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 0L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "an", 0L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", -16L);
            mSeekWhenPrepared = 0;
        }

        mNativeStartupPreroll = decoderType == DECODER_IJK_SOFT && DeviceUtils.isArmv6WithVfp()
                && !isLiveStream
                && (legacySmoothStart || (mSeekWhenPrepared == 0 && (startupBenchmark || largeStartupPreroll)))
                && (startupBenchmark || "fcc-_es2".equals(overlayFormat));
        if (mNativeStartupPreroll) {
            // Warm the legacy GLES renderer and queue decoded frames before starting the audio sink.
            // A resume already decodes from the preceding keyframe; a short
            // runway is enough to warm the output without adding a full second.
            long prerollFrames = largeStartupPreroll ? 60L : 31L;
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "video-pictq-size",
                    largeStartupPreroll ? 64L : prerollFrames + 1L);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "video-preroll-frames", prerollFrames);
        }
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles", openSLEnabled ? 1L : 0L);
        if (openslesBufferMs >= 5 && openslesBufferMs <= 50) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles-buffer", (long) openslesBufferMs);
        }
        if (DeviceUtils.isArmv6WithVfp()) {
            android.util.Log.d("BiliPlaybackStats", "skipFrame=" + (playbackBenchmark ? -16 : skipFrame)
                    + " framedrop=" + (playbackBenchmark ? 0 : framedrop)
                    + " loopFilter=" + (playbackBenchmark ? 48 : skipLoopFilter)
                    + " overlay=" + (playbackBenchmark ? "fcc-_es2" : overlayFormat)
                    + " openSL=" + openSLEnabled
                    + " openSLMs=" + openslesBufferMs + " audioTrackBytes=" + (playbackBenchmark ? 12288 : audioTrackBuffer));
        }
        mStartWithOpeningDanmaku = mLoadingOverlay != null && mDanmakuManager != null
                && mDanmakuManager.supportsOpeningFrame();
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared",
                mStartWithOpeningDanmaku ? 0L : 1L);
        if (mSeekWhenPrepared > 0) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "seek-at-start",
                    (long) mSeekWhenPrepared);
        }
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 100L);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1L);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_clear", 1L);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "flush_packets");
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1L);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", NetWorkUtil.USER_AGENT_WEB);
        // 隔离测试：仅设置 headers（Referer/Cookie），MPD 仍走本地代理
        try {
            Map<String, String> hdrs = getProxyHeaders();
            StringBuilder hb = new StringBuilder();
            for (Map.Entry<String, String> e : hdrs.entrySet()) {
                if ("User-Agent".equalsIgnoreCase(e.getKey())) continue;
                hb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
            if (hb.length() > 0) {
                ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "headers", hb.toString());
            }
        } catch (Throwable t) {
        }

        if (isNetworkUrl) {
            // 直播不因下溢暂停（尽量播当前已到的数据），点播则暂停攒够再播
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering",
                    isLiveStream ? 0L : 1L);
            // max-buffer-size 是压缩包队列的预读上限（见 ff_ffplay_options.h MAX_QUEUE_SIZE）。
            // 与 0.5.1 一致，按目标画质和堆内存动态设置：
            //   直播                -> 高内存 8MB / 低内存 4MB
            //   4K 及以上(120/125/126/127) -> 10MB
            //   1080P 系列(80/112/116)     -> 2MB
            //   其余（720P 及以下）        -> 高内存 4MB / 低内存 512KB
            // 注意：直播没有 qn（mCurrentQn=0），必须单列，否则会落到默认档
            long maxBufferSize;
            if (isLiveStream) {
                maxBufferSize = SdkHelper.isHighMemoryDevice()
                        ? 8 * 1024 * 1024L : 4 * 1024 * 1024L;
            } else if (mCurrentQn >= Quality.Q4K) {
                maxBufferSize = 10 * 1024 * 1024L;
            } else if (mCurrentQn >= Quality.Q1080P) {
                maxBufferSize = 2 * 1024 * 1024L;
            } else {
                maxBufferSize = SdkHelper.isHighMemoryDevice()
                        ? 4 * 1024 * 1024L : 512 * 1024L;
            }
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", maxBufferSize);
        }

        try {
            if (isNetworkUrl) {
                Map<String, String> headers = new HashMap<String, String>();
                headers.put("Referer", "https://www.bilibili.com/");
                String cookie = CookieGenerator.getCookieString(true);
                if (cookie != null && cookie.length() > 0) {
                    headers.put("Cookie", cookie);
                }
                ijkPlayer.setDataSource(actualUrl, headers);
            } else {
                if (cachePath != null && new File(cachePath).exists()) {
                    ijkPlayer.setDataSource(cachePath);
                } else if (videoUrl != null && new File(videoUrl).exists()) {
                    ijkPlayer.setDataSource(videoUrl);
                } else {
                    Toast.makeText(this, this.getString(R.string.biliplayeractivity_toast_65e0_1), Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
            }
        } catch (IOException e) {
            Toast.makeText(this, "设置数据源失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        if (splitAudioEnabled) {
            prepareSplitAudio(actualUrl);
        }

        mediaPlayer.setOnPreparedListener(this);
        mediaPlayer.setOnCompletionListener(this);
        mediaPlayer.setOnSeekCompleteListener(this);
        mediaPlayer.setOnErrorListener(this);
        mediaPlayer.setOnInfoListener(this);
        mediaPlayer.setOnBufferingUpdateListener(this);
        mediaPlayer.setOnVideoSizeChangedListener(videoSizeListener);

        setDisplayOnPlayer();

        if (mGestureController != null && mediaPlayer != null) {
            mGestureController.setMediaPlayer(mediaPlayer);
            mGestureController.setDecoderType(decoderType);
        }

        try {
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            Toast.makeText(this, "准备播放失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            showLoadingFailed();
            finish();
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (holder != surfaceHolder) return;
        surfaceReady = true;
        if (decoderType == DECODER_SYSTEM && SdkHelper.getSdkInt() < 14) {
            holder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
        }
        if (pendingPrepare) {
            pendingPrepare = false;
            resolveAndPrepare();
        } else if (mediaPlayer != null) {
            setDisplayOnPlayer();
            if (isPrepared && isPlaying) {
                try {
                    mediaPlayer.start();
                } catch (Throwable ignored) {
                }
            }
            // surface 重建（如休眠唤醒）后必须按当前比例/缩放重设 LayoutParams + setFixedSize，
            // 否则旧版 surfaceFlinger 上视频会缩到左下角（Android 2.2 Desire HD 实测）
            if (isPrepared && videoWidth > 0 && videoHeight > 0) {
                videoView.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mGestureController != null) {
                            applyVideoScale(mGestureController.getCurrentScale(),
                                    mGestureController.getTranslateX(),
                                    mGestureController.getTranslateY());
                        } else {
                            applyVideoScale(1.0f, 0, 0);
                        }
                    }
                });
            }
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (holder != surfaceHolder) return;
        setDisplayOnPlayer();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (holder != surfaceHolder) return;
        surfaceReady = false;
        if (mediaPlayer != null && !(decoderType == DECODER_SYSTEM && SdkHelper.getSdkInt() < 14)) {
            if (isPrepared) {
                try {
                    mSeekWhenPrepared = (int) mediaPlayer.getCurrentPosition();
                } catch (Exception e) {}
            }
        }
    }

    @Override
    public void onPrepared(IMediaPlayer mp) {
        android.util.Log.i("BiliPlayer", "onPrepared: mp=" + (mp == null ? "null"
                : Integer.toHexString(System.identityHashCode(mp)))
                + " mediaPlayer=" + (mediaPlayer == null ? "null"
                : Integer.toHexString(System.identityHashCode(mediaPlayer)))
                + " dashTsTarget=" + mDashTsSeekTargetMs);
        if (mp != mediaPlayer) return;
        isPrepared = true;
        if (deferPlaybackHistory()) {
            // Keep the loading cover, but stop invalidating it during decoder warm-up.
            stopLoadingAnimation();
        }
        if (mGestureController != null) mGestureController.setPrepared(true);
        markLoadingStep2Done();
        showBuffering(false);

        // 启动缓冲水位看门狗
        handler.removeCallbacks(mRebufferWatchdog);
        handler.post(mRebufferWatchdog);

        setDisplayOnPlayer();

        mDuration = (int) mp.getDuration();
        // DASH-TS is restarted at each app-level seek. The extractor reports
        // only the restarted stream's remaining/estimated duration, not the
        // media's full duration. sidx remains authoritative for the UI.
        if (mDashTsProxy != null && mProxyDurationMs > 0) {
            android.util.Log.i("BiliPlayer", "duration fix: extractor=" + mDuration
                    + " -> sidx=" + mProxyDurationMs);
            mDuration = (int) mProxyDurationMs;
        }
        if (seekBar != null && !isLiveStream) {
            seekBar.setMax(1000);
            seekBar.setEnabled(mDuration > 0);
        }
        if (tvTotalTime != null) {
            tvTotalTime.setText(formatTime(mDuration));
        }

        int initialTarget = mSeekWhenPrepared;
        // DashTs proxy seek: the reconnected stream is already rebased to the
        // target time (proxy muxes from the seek segment, PTS offset applied).
        // No seekTo is needed; restore display, clear seek state, resume.
        if (mDashTsSeekTargetMs > 0) {
            long target = mDashTsSeekTargetMs;
            mDashTsSeekTargetMs = 0L;
            mDashTsPositionBaseMs = mDashTsProxy != null
                    ? mDashTsProxy.getActiveStartMs() : target;
            handler.removeCallbacks(mSeekTimeout);
            mSeekPending = false;
            // Queue-behind support: another seek arrived while reconnecting.
            long queued = mQueuedSeekTarget;
            mQueuedSeekTarget = -1L;
            mSubtitleSeekUntil = 0;
            mSubtitleCursor = -1;
            refreshSubtitleSchedule();
            mSeekDisplayTarget = target;
            mSeekDisplayHoldUntil = android.os.SystemClock.elapsedRealtime() + 2500L;
            mLastKnownPosition = (int) target;
            if (seekBar != null && mDuration > 0) {
                seekBar.setProgress((int) (1000L * target / mDuration));
            }
            if (tvCurrentTime != null) tvCurrentTime.setText(formatTime((int) target));
            android.util.Log.i("BiliPlayer", "DashTs seek reconnect prepared at " + target);
            boolean shouldResumeAfterDashTsSeek = mWasPlayingBeforeDashTsSeek || mStartAfterSeek;
            mWasPlayingBeforeDashTsSeek = false;
            if (shouldResumeAfterDashTsSeek) {
                startPlayerAndRefresh(mp, true);
            } else {
                // Paused seek: stay paused; extractor position reports the
                // rebased time already.
                updateTimeDisplay();
                updatePlayPauseButton();
            }
            setupNfcSync();
            if (queued >= 0L && queued != target) {
                seekVideo(queued);
            }
            return;
        }
        if (initialTarget > 0 && mDuration > 0 && initialTarget <= mDuration) {
            mSeekDisplayTarget = initialTarget;
            mSeekDisplayHoldUntil = android.os.SystemClock.elapsedRealtime() + 2500L;
            mLastKnownPosition = initialTarget;
            if (seekBar != null) {
                seekBar.setProgress((int) (1000L * initialTarget / mDuration));
            }
            if (tvCurrentTime != null) {
                tvCurrentTime.setText(formatTime(initialTarget));
            }
        } else {
            mLastKnownPosition = 0;
            if (seekBar != null) seekBar.setProgress(0);
            if (tvCurrentTime != null) tvCurrentTime.setText("00:00");
        }
        mInitialSeekHold = decoderType != DECODER_SYSTEM && initialTarget > 0;
        mInitialSeekAccurateDone = false;
        mInitialSeekVideoRendered = false;
        if (mInitialSeekHold) {
            if (!mNativeStartupPreroll) {
                try { mp.setVolume(0f, 0f); } catch (Throwable ignored) {}
            }
            handler.postDelayed(mInitialSeekTimeout, 5000L);
        }
        if (mGestureController != null) {
            mGestureController.setDuration(mDuration);
        }

        // 获取视频尺寸
        videoWidth = mp.getVideoWidth();
        videoHeight = mp.getVideoHeight();
        if (mRendererType == RENDERER_TEXTUREVIEW) {
            configureTextureViewBufferSize(PlayerCompat.getSurfaceTexture(videoView));
            setDisplayOnPlayer();
        }
        videoDisplayAspectRatio = videoHeight > 0
                ? displayAspectRatio(videoWidth, videoHeight, mp.getVideoSarNum(), mp.getVideoSarDen()) : 0;

        // 竖屏视频切竖屏
        if (VideoAspectRatioHelper.isPortraitVideo(videoWidth, videoHeight)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else if (autoRotation) {
            // 横屏视频：应用旋转设置（portraitRotation 开启时允许竖持横屏视频）。
            // 之前 applyAutoRotation 只在设置面板勾选时调用，重进播放页后
            // 设置虽已持久化但方向仍锁在 manifest 的 sensorLandscape（用户反馈
            // "允许旋转至竖屏首次设置生效，重进不生效"），此处补上按当前设置应用。
            applyAutoRotation();
        }

        boolean requestSharedBenchmark = isPlaybackBenchmark()
                && "timeline-shared".equals(getIntent().getStringExtra("bili_bench_surface"));
        boolean requestSharedByPolicy = !isPlaybackBenchmark()
                && !getIntent().getBooleanExtra("bili_disable_shared_surface", false)
                && !"0".equals(getSystemProperty("persist.biliclassic.bt5.shared", "1"));
        boolean supportsSharedDanmaku = mp instanceof IjkMediaPlayer
                && decoderType == DECODER_IJK_SOFT
                && mRendererType == RENDERER_SURFACEVIEW
                && tv.biliclassic.util.CpuAbi.isLegacyArm()
                && DeviceUtils.getSdkInt() >= 8
                && LegacyGles2Probe.isAvailable()
                && usesLegacyGles2Surface();
        if ((requestSharedBenchmark || requestSharedByPolicy)
                && supportsSharedDanmaku && mDanmakuManager != null
                && !mDanmakuManager.attachSharedDanmaku((IjkMediaPlayer) mp)) {
            android.util.Log.i("BT-5", "Shared Surface not attached; retaining independent overlay");
        }

        // TextureView 不需要 adjustVideoSize
        if (mRendererType != RENDERER_TEXTUREVIEW) {
            adjustVideoSize();
        } else {
            applyAspectRatio(currentAspectRatio);
        }
        updateTopBarForOrientation();

        if (mDanmakuManager != null) mDanmakuManager.onVideoPrepared(mp);

        mStartAfterSeek = false;
        final int resumeTipPosition = mShowResumeTipOnPrepare ? mSeekWhenPrepared : 0;
        mShowResumeTipOnPrepare = false;
        boolean waitForInitialSeek = false;
        if (mSeekWhenPrepared > 0 && mDuration > 0
                && mSeekWhenPrepared <= mDuration) {
            mSeekDisplayTarget = mSeekWhenPrepared;
            mSeekDisplayHoldUntil = android.os.SystemClock.elapsedRealtime() + 2500L;
            if (decoderType == DECODER_SYSTEM) {
                mStartAfterSeek = true;
                waitForInitialSeek = seekVideo(mSeekWhenPrepared);
            }
        }
        applyVideoScale(1.0f, 0, 0);
        if (mStartWithOpeningDanmaku && mDanmakuManager != null && mDanmakuManager.supportsOpeningFrame()) {
            final OpeningPlayback opening = new OpeningPlayback(mp, mDanmakuManager);
            mOpeningPlayback = opening;
            handler.postDelayed(opening, OPENING_DANMAKU_TIMEOUT_MS);
            opening.danmaku.prepareOpeningFrame(Math.max(0, initialTarget), new Runnable() {
                @Override public void run() {
                    if (mOpeningPlayback != opening || opening.ready) return;
                    opening.hasOpeningFrame = true;
                    opening.ready = true;
                    opening.startIfReady();
                }
            });
        } else if (!waitForInitialSeek) {
            startPlayerAndRefresh(mp, false);
        } else {
            isPlaying = false;
            updatePlayPauseButton();
        }
        setupNfcSync();
        if (mDanmakuContainer != null
                && (mDanmakuManager == null || !mDanmakuManager.isTransparencyHidden())) {
            mDanmakuContainer.setVisibility(View.VISIBLE);
        }
        if (mediaSessionHelper != null) {
            mediaSessionHelper.setMetadata(videoTitle, "");
        }
        updatePlayPauseButton();
        if (mSeekWhenPrepared > 0) {
            mLastKnownPosition = mSeekWhenPrepared;
            mSeekWhenPrepared = 0;
            updateTimeDisplay();
        } else {
            mLastKnownPosition = 0;
        }
        if (resumeTipPosition > 0) {
            if (mLoadingOverlay != null) {
                mPendingResumeTipPosition = resumeTipPosition;
            } else {
                showResumeTipForPosition(resumeTipPosition);
            }
        }

        aspectRatioFixed = false;

        if (mGestureController != null) {
            mGestureController.setMaxScale(3.0f);
        }

        handler.sendEmptyMessage(MSG_UPDATE_TIME);
        updateNetworkStatus();

        if (btnAspectRatio != null) {
            if (isPortraitLayout()) {
                btnAspectRatio.setVisibility(View.GONE);
            } else {
                btnAspectRatio.setVisibility(View.VISIBLE);
            }
            if (btnAspectRatio.getCompoundDrawables()[1] != null) {
                btnAspectRatio.getCompoundDrawables()[1].setLevel(currentAspectRatio);
            }
        }
        if (btnDanmaku != null) {
            btnDanmaku.setVisibility(View.VISIBLE);
            if (btnDanmaku.getCompoundDrawables()[1] != null) {
                btnDanmaku.getCompoundDrawables()[1].setLevel(0);
            }
        }
        if (btnSendDanmaku != null) {
            btnSendDanmaku.setVisibility(View.VISIBLE);
        }
        if (btnLock != null) {
            btnLock.setVisibility(View.VISIBLE);
            if (btnLock.getCompoundDrawables()[1] != null) {
                btnLock.getCompoundDrawables()[1].setLevel(0);
            }
        }
        if (btnMediaInfo != null) btnMediaInfo.setVisibility(View.VISIBLE);
        showControlsWithAutoHide();
    }

    private void startPlayerAndRefresh(IMediaPlayer mp, boolean afterSeek) {
        mStartAfterSeek = false;
        try {
            mp.start();
            isPlaying = true;
            mPlaybackCompleted = false;
        } catch (Throwable t) {
            isPlaying = false;
        }
        if (afterSeek) {
            seekSplitAudio((int) mp.getCurrentPosition());
        }
        startSplitAudioIfReady();
        updatePlayPauseButton();
        if (afterSeek || decoderType == DECODER_SYSTEM) {
            hideLoadingOverlay();
        }
        syncDanmakuPlaybackState();
        if (mDanmakuContainer != null
                && (mDanmakuManager == null || !mDanmakuManager.isTransparencyHidden())) {
            mDanmakuContainer.setVisibility(View.VISIBLE);
        }
        if (afterSeek) {
            updateTimeDisplay();
        }
        restartProgressUpdates();
    }

    @Override
    public void onSeekComplete(IMediaPlayer mp) {
        if (mp != mediaPlayer || isFinishing()) return;
        if (mSeekPending) finishVideoSeek(mp);
    }

    private void finishVideoSeek(IMediaPlayer mp) {
        long completedTarget = mSeekTarget;
        handler.removeCallbacks(mSeekTimeout);
        mSeekPending = false;
        long queued = mQueuedSeekTarget;
        mQueuedSeekTarget = -1L;
        if (queued >= 0L && queued != completedTarget && seekVideo(queued)) return;
        showBuffering(false);
        if (mDanmakuManager != null) mDanmakuManager.alignAfterSeek();
        mSubtitleSeekUntil = 0;
        mSubtitleCursor = -1;
        refreshSubtitleSchedule();
        if (completedTarget > 0) {
            mSeekDisplayTarget = completedTarget;
            mSeekDisplayHoldUntil = android.os.SystemClock.elapsedRealtime() + 2500L;
        }
        if (!isPlaying && mPausedSeekTarget == completedTarget) mPausedSeekTarget = -1L;
        if (mStartAfterSeek) {
            startPlayerAndRefresh(mp, true);
            return;
        }
        syncDanmakuPlaybackState();
        if (!mIsDragging) {
            seekSplitAudio((int) (completedTarget > 0 ? completedTarget : mp.getCurrentPosition()));
            updateTimeDisplay();
        }
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 9) {
            setupNfcSync();
        }
    }

    /**
     * DASH-TS 无界流写完后的完成检测：等播放位置追上 sidx 真实时长
     *（-500ms 容差）再模拟 onCompletion；位置迟迟不动（解码器卡死/用户暂停）
     * 由 30s 上限兜底退出。期间用户 seek/暂停会自然推迟判定。
     */
    private void maybeFinishDashTsPlayback() {
        if (isFinishing() || mDashTsProxy == null || mediaPlayer == null || !isPrepared) return;
        final long durationMs = mProxyDurationMs > 0 ? mProxyDurationMs : mDuration;
        if (durationMs <= 0) {
            // 没有可靠时长：直接完成（流已全部写完，无更多数据可播）
            android.util.Log.i("BiliPlayer", "DASH-TS end: no duration, complete now");
            onCompletion(mediaPlayer);
            return;
        }
        final android.os.Handler h = handler;
        final long[] attempts = new long[]{0};
        final Runnable check = new Runnable() {
            public void run() {
                if (isFinishing() || mDashTsProxy == null || mediaPlayer == null || !isPrepared) return;
                long pos = 0;
                try {
                    pos = getPlaybackPositionMs(mediaPlayer);
                } catch (Throwable t) {
                    pos = 0;
                }
                attempts[0]++;
                if (pos + 500 >= durationMs || attempts[0] > 60) {
                    android.util.Log.i("BiliPlayer", "DASH-TS end: pos=" + pos + "/" + durationMs
                            + " attempts=" + attempts[0] + " -> complete");
                    onCompletion(mediaPlayer);
                    return;
                }
                h.postDelayed(this, 500);
            }
        };
        h.post(check);
    }

    @Override
    public void onCompletion(IMediaPlayer mp) {
        if (mp != mediaPlayer || isFinishing()) return;
        if (isPlaybackBenchmark()) {
            android.util.Log.i("BiliBench", "playback completed");
            finish();
            return;
        }
        if (recoverFromPrematureCompletion()) {
            return;
        }
        flushLegacyPlaybackHistory();
        if (tv.biliclassic.BuildConfig.PLAYBACK_BENCHMARK) {
            android.util.Log.i("BiliBench", "normal playback completed");
            finish();
            return;
        }
        if (getIntent().getBooleanExtra("_from_external_redirect", false)) {
            finish();
            return;
        }
        mPrematureCompletionRetries = 0;
        mLastPrematureCompletionPosition = -1;
        mLastKnownPosition = 0;
        isPlaying = false;
        handler.removeMessages(MSG_UPDATE_SUBTITLE);
        showSubtitleCue(-1);
        // EOF 后 IJK 的 native audio callback 可能还在反复重启 AudioTrack。
        // IJK 循环直接从完成态重启，不要先排入 pause 或 seek 命令。
        boolean restartIjk = completionAction == COMPLETION_ACTION_LOOP && mp instanceof IjkMediaPlayer;
        if (!restartIjk) {
            try {
                mp.pause();
            } catch (Throwable ignored) {
            }
        }
        pauseSplitAudio();
        mPlaybackCompleted = true;
        updatePlayPauseButton();
        if (seekBar != null) {
            seekBar.setProgress(0);
        }
        if (tvCurrentTime != null) {
            tvCurrentTime.setText("00:00");
        }
        showControls();
        showBuffering(false);

        switch (completionAction) {
            case COMPLETION_ACTION_LOOP:
                mSeekWhenPrepared = 0;
                mPausedSeekTarget = -1L;
                if (restartIjk) {
                    // IJK start() from COMPLETED already seeks to zero and resumes decoding.
                    if (mDanmakuManager != null) mDanmakuManager.alignAfterSeek();
                    seekSplitAudio(0);
                    startPlayerAndRefresh(mp, false);
                } else {
                    mStartAfterSeek = true;
                    if (!seekVideo(0L)) startPlayerAndRefresh(mp, true);
                }
                break;
            case COMPLETION_ACTION_EXIT:
                finish();
                break;
            case COMPLETION_ACTION_NEXT:
            case COMPLETION_ACTION_NEXT_LOOP:
                if (mCids == null || mCids.length <= 1) {
                    if (mDanmakuManager != null) mDanmakuManager.pause();
                } else if (mCurrentPartIndex < mCids.length - 1) {
                    switchToPart(mCurrentPartIndex + 1);
                } else if (completionAction == COMPLETION_ACTION_NEXT_LOOP) {
                    switchToPart(0);
                } else {
                    if (mDanmakuManager != null) mDanmakuManager.pause();
                }
                break;
            case COMPLETION_ACTION_PAUSE:
            default:
                if (mDanmakuManager != null) mDanmakuManager.pause();
                break;
        }
    }

    @Override
    public boolean onError(IMediaPlayer mp, int what, int extra) {
        if (mp != mediaPlayer || mExitCleanupDone || isFinishing()) return true;
        cancelOpeningPlayback();
        showBuffering(false);
        mRebuffering = false;
        handler.removeCallbacks(mRebufferWatchdog);

        int sdkInt = SdkHelper.getSdkInt();

        if (decoderType == DECODER_SYSTEM && mAllowDecoderFallback) {
            if (!isPrepared) {
                mAllowDecoderFallback = false;
                if (sdkInt < 16) {
                    decoderType = DECODER_IJK_SOFT;
                    Toast.makeText(this, this.getString(R.string.sys_decoder_fail_to_sw), Toast.LENGTH_LONG).show();
                } else {
                    decoderType = DECODER_IJK_HARD;
                    Toast.makeText(this, this.getString(R.string.sys_decoder_fail_to_sw), Toast.LENGTH_LONG).show();
                }
                mHardwareDecodeRetryCount = 0;
                cleanupAndRestart();
                return true;
            }

            if (mHardwareDecodeRetryCount < MAX_HARDWARE_RETRY) {
                mHardwareDecodeRetryCount++;
                handler.postDelayed(new Runnable() {
                    public void run() {
                        cleanupAndRestart();
                    }
                }, 500);
                return true;
            }

            mAllowDecoderFallback = false;
            if (sdkInt < 16) {
                decoderType = DECODER_IJK_SOFT;
                Toast.makeText(this, this.getString(R.string.sys_decoder_fail_to_sw), Toast.LENGTH_LONG).show();
            } else {
                decoderType = DECODER_IJK_HARD;
                Toast.makeText(this, this.getString(R.string.sys_decoder_fail_to_sw), Toast.LENGTH_LONG).show();
            }
            mHardwareDecodeRetryCount = 0;
            cleanupAndRestart();
            return true;
        }

        if (decoderType == DECODER_IJK_HARD && mAllowDecoderFallback) {
            if (mHardwareDecodeRetryCount < MAX_HARDWARE_RETRY) {
                mHardwareDecodeRetryCount++;
                handler.postDelayed(new Runnable() {
                    public void run() {
                        cleanupAndRestart();
                    }
                }, 500);
                return true;
            }

            mAllowDecoderFallback = false;
            decoderType = DECODER_IJK_SOFT;
            mHardwareDecodeRetryCount = 0;
            Toast.makeText(this, this.getString(R.string.ijk_hw_fail_to_sw), Toast.LENGTH_LONG).show();
            cleanupAndRestart();
            return true;
        }

        if (decoderType == DECODER_IJK_SOFT || !mAllowDecoderFallback) {
            if (!mErrorToastShown) {
                mErrorToastShown = true;
                Toast.makeText(this, this.getString(R.string.playback_failed_retry), Toast.LENGTH_LONG).show();
            }
            // 加载失败：显示「正在加载视频……【失败】」并停下小电视
            showLoadingFailed();
            finish();
            return true;
        }

        if (!mErrorToastShown) {
            mErrorToastShown = true;
            Toast.makeText(this, "播放出错: what=" + what + ", extra=" + extra, Toast.LENGTH_LONG).show();
        }
        return true;
    }

    private void cleanupAndRestart() {
        cleanupAndRestart(-1);
    }

    private void cleanupAndRestart(int resumePositionMs) {
        mRebuffering = false;
        handler.removeCallbacks(mRebufferWatchdog);

        if (resumePositionMs > 0) {
            mSeekWhenPrepared = resumePositionMs;
        } else if (mediaPlayer != null && isPrepared) {
            try {
                int current = (int) mediaPlayer.getCurrentPosition();
                if (current > 0) mSeekWhenPrepared = current;
            } catch (Exception e) {
            }
        }

        if (localProxy != null) {
            localProxy.stop();
            localProxy = null;
        }
if (mDashTsProxy != null) {
    mDashTsProxy.stop();
    mDashTsProxy = null;
}
mDashTsSeekTargetMs = 0L;
mWasPlayingBeforeDashTsSeek = false;
mDashTsSeekThread = null;
        if (mLiveTsProxy != null) {
            mLiveTsProxy.stop();
            mLiveTsProxy = null;
        }

        if (mDanmakuManager != null) {
            mDanmakuManager.pause();
            mDanmakuManager.release();
            mDanmakuManager = null;
        }

        releasePlayer();

        recreateVideoView();

        surfaceReady = false;
        pendingPrepare = false;

        handler.postDelayed(new Runnable() {
            public void run() {
                if (mDanmakuManager == null && mDanmakuContainer != null) {
                    mDanmakuManager = createDanmakuManager();
                    mDanmakuManager.init();
                }

                if (surfaceReady) {
                    resolveAndPrepare();
                } else {
                    pendingPrepare = true;
                }
            }
        }, 300);
    }

    private boolean recoverFromPrematureCompletion() {
        if (isFinishing() || isLiveStream || mediaPlayer == null || !isPrepared) {
            return false;
        }
        long duration = mDuration;
        if (mProxyDurationMs > duration) {
            duration = mProxyDurationMs;
        }
        if (duration <= 30000) {
            return false;
        }

        long position;
        try {
            position = getPlaybackPositionMs(mediaPlayer);
        } catch (Exception e) {
            position = 0;
        }
        if (position <= 0) {
            position = mSeekWhenPrepared > 0 ? mSeekWhenPrepared : mLastKnownPosition;
        }
        if (position <= 0 || position + 15000 >= duration) {
            return false;
        }
        if (mPrematureCompletionRetries >= 3) {
            return false;
        }
        if (mLastPrematureCompletionPosition >= 0
                && position - mLastPrematureCompletionPosition < 3000
                && mLastPrematureCompletionPosition - position < 3000) {
            return false;
        }

        mPrematureCompletionRetries++;
        mLastPrematureCompletionPosition = (int) position;
        mPlaybackCompleted = false;
        android.util.Log.w("BiliPlayer", "premature completion at " + position
                + "/" + duration + "ms, resume, retry=" + mPrematureCompletionRetries);
        showBuffering(true);
        cleanupAndRestart((int) position);
        return true;
    }

    @Override
    public boolean onInfo(IMediaPlayer mp, int what, int extra) {
        if (mp != mediaPlayer || isFinishing()) return false;
        switch (what) {
            case IMediaPlayer.MEDIA_INFO_BUFFERING_START:
                mSubtitleBuffering = true;
                syncDanmakuPlaybackState();
                handler.removeMessages(MSG_UPDATE_SUBTITLE);
                showBuffering(true);
                break;
            case IMediaPlayer.MEDIA_INFO_BUFFERING_END:
                mSubtitleBuffering = false;
                syncDanmakuPlaybackState();
                refreshSubtitleSchedule();
                if (!mRebuffering) showBuffering(false);
                break;
            case IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START:
                if (mp == mediaPlayer) refreshSubtitleSchedule();
                mInitialSeekVideoRendered = true;
                if (!mInitialSeekHold || mInitialSeekAccurateDone) {
                    if (mInitialSeekHold) finishInitialSeekHold();
                    else hideLoadingOverlay();
                }
                showBuffering(false);
                if (!aspectRatioFixed) {
                    aspectRatioFixed = true;
                }
                if (mInitialSeekTarget > 0) {
                    int target = mInitialSeekTarget;
                    mInitialSeekTarget = 0;
                    seekVideo(target);
                }
                break;
            case IMediaPlayer.MEDIA_INFO_MEDIA_ACCURATE_SEEK_COMPLETE:
                mInitialSeekAccurateDone = true;
                if (mInitialSeekVideoRendered) finishInitialSeekHold();
                break;
        }
        return false;
    }

    @Override
    public void onBufferingUpdate(IMediaPlayer mp, int percent) {
    }

    private void adjustVideoSize() {
        // TextureView 不在这里处理，由 applyVideoScale 的 Matrix 控制
        if (mRendererType == RENDERER_TEXTUREVIEW) {
            return;
        }

        videoWidth = mediaPlayer.getVideoWidth();
        videoHeight = mediaPlayer.getVideoHeight();
        videoDisplayAspectRatio = videoHeight > 0 ? displayAspectRatio(videoWidth, videoHeight,
                mediaPlayer.getVideoSarNum(), mediaPlayer.getVideoSarDen()) : 0;

        if (videoWidth == 0 || videoHeight == 0) {
            handler.postDelayed(new Runnable() {
                public void run() {
                    if (mediaPlayer != null) {
                        adjustVideoSize();
                    }
                }
            }, 200);
            return;
        }

        VideoAspectRatioHelper.autoRotateIfPortrait(this, videoWidth, videoHeight,
                !aspectRatioFixed, btnAspectRatio, mGestureController, enableGesture);

        applyAspectRatio(currentAspectRatio);
    }

    private void applyAspectRatio(int mode) {
        if (videoWidth == 0 || videoHeight == 0) return;

        FrameLayout container = (FrameLayout) findViewById(R.id.video_container);
        if (container == null) return;

        int containerWidth = container.getWidth();
        int containerHeight = container.getHeight();

        if (containerWidth == 0 || containerHeight == 0) {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getMetrics(dm);
            containerWidth = dm.widthPixels;
            containerHeight = dm.heightPixels;
        }

        currentAspectRatio = mode;

        if (decoderType == DECODER_IJK_HARD && mRendererType == RENDERER_SURFACEVIEW) {
            applyVideoScale(1.0f, 0, 0);
            return;
        }

        // TextureView 通过 Matrix 控制
        if (mRendererType == RENDERER_TEXTUREVIEW) {
            // 重新应用缩放
            if (mGestureController != null) {
                applyVideoScale(mGestureController.getCurrentScale(),
                        mGestureController.getTranslateX(),
                        mGestureController.getTranslateY());
            } else {
                applyVideoScale(1.0f, 0, 0);
            }
            return;
        }

        // SurfaceView 用 LayoutParams
        float containerRatio = (float) containerWidth / containerHeight;
        float videoRatio = getVideoDisplayAspectRatio();

        float targetRatio = resolveTargetRatio(mode, videoRatio, containerRatio);

        int targetWidth, targetHeight;
        if (mode == ASPECT_RATIO_FILL) {
            if (videoRatio > containerRatio) {
                targetHeight = containerHeight;
                targetWidth = (int) (containerHeight * videoRatio);
            } else {
                targetWidth = containerWidth;
                targetHeight = (int) (containerWidth / videoRatio);
            }
        } else if (targetRatio > containerRatio) {
            targetWidth = containerWidth;
            targetHeight = (int) (containerWidth / targetRatio);
        } else {
            targetHeight = containerHeight;
            targetWidth = (int) (containerHeight * targetRatio);
        }

        if (targetWidth < 1) targetWidth = 1;
        if (targetHeight < 1) targetHeight = 1;
        if (applySharedVideoRect(containerWidth, containerHeight, targetWidth, targetHeight, 0, 0)) return;

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) videoView.getLayoutParams();
        if (params == null) {
            params = new FrameLayout.LayoutParams(targetWidth, targetHeight);
            params.gravity = android.view.Gravity.CENTER;
        } else {
            params.width = targetWidth;
            params.height = targetHeight;
            params.gravity = android.view.Gravity.CENTER;
            params.leftMargin = 0;
            params.topMargin = 0;
            params.rightMargin = 0;
            params.bottomMargin = 0;
        }
        videoView.setLayoutParams(params);
        videoView.requestLayout();

        if (mRendererType == RENDERER_SURFACEVIEW && surfaceHolder != null) {
            try {
                if (usesLegacyGles2Surface()) {
                    surfaceHolder.setSizeFromLayout();
                } else {
                    surfaceHolder.setFixedSize(videoWidth, videoHeight);
                }
            } catch (Exception e) {}
        }
    }

    private static void setBenchmarkCanvas(View view, int width) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        int height = width * 9 / 16;
        if (params.width == width && params.height == height) return;
        params.width = width;
        params.height = height;
        params.gravity = android.view.Gravity.CENTER;
        view.setLayoutParams(params);
    }

    private boolean applySharedVideoRect(int canvasWidth, int canvasHeight, int videoWidth,
                                         int videoHeight, float panX, float panY) {
        if (mDanmakuManager == null || !mDanmakuManager.hasSharedDanmaku(mediaPlayer)) return false;
        // Keep the physical surface full-size. Letterbox, stretch and zoom affect only the video quad.
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) videoView.getLayoutParams();
        if (params == null || params.width != ViewGroup.LayoutParams.MATCH_PARENT
                || params.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            videoView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.CENTER));
            if (surfaceHolder != null) surfaceHolder.setSizeFromLayout();
        }
        ((IjkMediaPlayer) mediaPlayer).setSharedVideoRect(
                ((canvasWidth - videoWidth) * .5f + panX) / canvasWidth,
                ((canvasHeight - videoHeight) * .5f + panY) / canvasHeight,
                videoWidth / (float) canvasWidth, videoHeight / (float) canvasHeight);
        return true;
    }

    private String resolveIjkOverlayFormat() {
        String selected = DecoderSettingsActivity.getOverlayFormat();
        if (!"auto".equals(selected)) return selected;

        int sdk = SdkHelper.getSdkInt();
        // A PXA920H-based GT-S7508 can create an ES2 context, but IJK's ES2 and
        // YV12 output flickers. Until other Marvell GPUs are verified, use the
        // known-good RGB565 path for automatic software decoding on Marvell devices.
        if (decoderType == DECODER_IJK_SOFT
                && tv.biliclassic.util.DeviceUtils.isMarvellDevice()) {
            return "fcc-rv16";
        }
        // The legacy IJK GLES2 path needs ANativeWindow, available from API 9.
        // Overlay rendering is a GPU capability question: LegacyGles2Probe
        // verifies real ES2 support by creating an EGL context, so devices
        // without it (e.g. Adreno 130) fall through to the CPU formats below.
        if (sdk >= 9 && decoderType == DECODER_IJK_SOFT && LegacyGles2Probe.isAvailable()) {
            return "fcc-_es2";
        }
        return sdk < 14 ? "fcc-rv16" : null;
    }

    private boolean usesLegacyGles2Surface() {
        String format = resolveIjkOverlayFormat();
        return tv.biliclassic.util.CpuAbi.isLegacyArm()
                && decoderType == DECODER_IJK_SOFT
                && ("fcc-_es2".equals(format) || "fcc-gles2-rgba8888".equals(format)
                    || "fcc-gles2-rgb565".equals(format));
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

    // ---- Options Menu ----

    private void toggleOptionsMenu() {
        if (!optionsMenuInflated) {
            inflateOptionsMenu();
        }
        if (optionsMenuItems != null) {
            if (optionsMenuItems.getVisibility() == View.VISIBLE) {
                hideOptionsMenu();
            } else {
                optionsMenuItems.setVisibility(View.VISIBLE);
            }
        }
    }

    private void hideOptionsMenu() {
        if (optionsMenuItems != null) {
            optionsMenuItems.setVisibility(View.INVISIBLE);
        }
    }

    private void inflateOptionsMenu() {
        if (optionsMenuStub == null) return;
        View inflated = optionsMenuStub.inflate();
        if (inflated instanceof ViewGroup) {
            optionsMenuItems = (ViewGroup) inflated;
            optionsMenuItemPlayer = optionsMenuItems.findViewById(R.id.options_menu_item_player);
            optionsMenuItemDanmaku = optionsMenuItems.findViewById(R.id.options_menu_item_danmaku);
            optionsMenuItemSubtitle = optionsMenuItems.findViewById(R.id.options_menu_item_subtitle);
            optionsMenuItemBlock = optionsMenuItems.findViewById(R.id.options_menu_item_block);
            optionsMenuItemInfo = optionsMenuItems.findViewById(R.id.options_menu_item_info);
            optionsMenuItemSpeed = optionsMenuItems.findViewById(R.id.options_menu_item_speed);

            // 倍速仅 IJK 播放器可用（与长按 2x 加速一致）
            if (optionsMenuItemSpeed != null) {
                if (mediaPlayer instanceof IjkMediaPlayer) {
                    optionsMenuItemSpeed.setVisibility(View.VISIBLE);
                    optionsMenuItemSpeed.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            hideOptionsMenu();
                            showPlayerSpeedPanel();
                        }
                    });
                } else {
                    optionsMenuItemSpeed.setVisibility(View.GONE);
                }
            }

            if (optionsMenuItemPlayer != null) {
                optionsMenuItemPlayer.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideOptionsMenu();
                        showPlayerOptionsPannel();
                    }
                });
            }
            if (optionsMenuItemDanmaku != null) {
                optionsMenuItemDanmaku.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideOptionsMenu();
                        if (mDanmakuManager != null) mDanmakuManager.showOptionsPanel();
                    }
                });
            }
            if (optionsMenuItemSubtitle != null) {
                optionsMenuItemSubtitle.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideOptionsMenu();
                        showSubtitleMenu();
                        showControlsWithAutoHide();
                    }
                });
            }
            if (optionsMenuItemBlock != null) {
                optionsMenuItemBlock.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        hideOptionsMenu();
                        showUserBlockDialog();
                        showControlsWithAutoHide();
                    }
                });
            }
            if (optionsMenuItemInfo != null) {
                optionsMenuItemInfo.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        showMediaInfoDialog();
                        hideOptionsMenu();
                        showControlsWithAutoHide();
                    }
                });
            }
        }
        optionsMenuItems.setVisibility(View.GONE);
        optionsMenuInflated = true;
    }

    // ---- Player Options Pannel ----

    private void showPlayerOptionsPannel() {
        if (mPlayerOptionsPannel != null && mPlayerOptionsPannel.isShowing()) {
            mPlayerOptionsPannel.dismiss();
            return;
        }
        dismissAllPanels();

        LayoutInflater inflater = LayoutInflater.from(this);
        final View panel = inflater.inflate(R.layout.bili_app_player_options_pannel, null);

        // 用 FrameLayout 包裹并右对齐，满宽 PopupWindow 时安全区挤压左侧空白区域
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(this);
        wrapper.setBackgroundDrawable(null);
        wrapper.addView(panel, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.RIGHT));

        TextView titleView = (TextView) panel.findViewById(R.id.title);
        if (titleView != null) {
            titleView.setText(R.string.decoder_pref_category_playctl);
        }

        View closeBtn = panel.findViewById(R.id.close);
        if (closeBtn != null) {
            closeBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dismissAllPanels();
                }
            });
        }

        final CheckBox enableGestureCb = (CheckBox) panel.findViewById(
                R.id.player_options_enable_gesture);
        final CheckBox backgroundRestoreCb = (CheckBox) panel.findViewById(
                R.id.player_options_background_restore);
        final CheckBox keepBackgroundCb = (CheckBox) panel.findViewById(
                R.id.player_options_keep_background);
        final CheckBox autoRotationCb = (CheckBox) panel.findViewById(
                R.id.player_options_auto_rotation);
        final CheckBox portraitRotationCb = (CheckBox) panel.findViewById(
                R.id.player_options_portrait_rotation);
        View screenOrientation = panel.findViewById(R.id.player_options_screen_orientation);

        if (portraitRotationCb != null) {
            portraitRotationCb.setVisibility(autoRotation ? View.VISIBLE : View.GONE);
            portraitRotationCb.setChecked(portraitRotation);
        }
        if (screenOrientation != null) {
            screenOrientation.setVisibility(autoRotation ? View.GONE : View.VISIBLE);
        }

        RadioGridGroup completionGroup = (RadioGridGroup) panel.findViewById(
                R.id.player_options_completion_actions);
        if (completionGroup != null) {
            int checkedId;
            switch (completionAction) {
                case COMPLETION_ACTION_LOOP: checkedId = R.id.completion_actions_loop; break;
                case COMPLETION_ACTION_NEXT: checkedId = R.id.completion_actions_switch_part; break;
                case COMPLETION_ACTION_NEXT_LOOP: checkedId = R.id.completion_actions_switch_part_loop; break;
                case COMPLETION_ACTION_EXIT: checkedId = R.id.completion_actions_exit; break;
                default: checkedId = R.id.completion_actions_pause; break;
            }
            completionGroup.check(checkedId);
            completionGroup.setOnCheckedChangeListener(new RadioGridGroup.OnCheckedChangeListener() {
                public void onCheckedChanged(RadioGridGroup group, int checkedId) {
                    if (checkedId == R.id.completion_actions_loop) {
                        completionAction = COMPLETION_ACTION_LOOP;
                    } else if (checkedId == R.id.completion_actions_switch_part) {
                        completionAction = COMPLETION_ACTION_NEXT;
                    } else if (checkedId == R.id.completion_actions_switch_part_loop) {
                        completionAction = COMPLETION_ACTION_NEXT_LOOP;
                    } else if (checkedId == R.id.completion_actions_exit) {
                        completionAction = COMPLETION_ACTION_EXIT;
                    } else {
                        completionAction = COMPLETION_ACTION_PAUSE;
                    }
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.COMPLETION_ACTION, completionAction);
                }
            });
        }

        if (enableGestureCb != null) {
            enableGestureCb.setChecked(enableGesture);
            enableGestureCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    enableGesture = isChecked;
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.ENABLE_GESTURE, isChecked);
                    if (mGestureController != null) {
                        mGestureController.setEnableGesture(isChecked);
                    }
                }
            });
        }

        final CheckBox commentSwipeCb = (CheckBox) panel.findViewById(
                R.id.player_options_comment_swipe);
        if (commentSwipeCb != null) {
            commentSwipeCb.setChecked(commentSwipeEnabled);
            commentSwipeCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    commentSwipeEnabled = isChecked;
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.COMMENT_SWIPE_ENABLE, isChecked);
                }
            });
        }

        final CheckBox hapticFeedbackCb = (CheckBox) panel.findViewById(
                R.id.player_options_haptic_feedback);
        if (hapticFeedbackCb != null) {
            hapticFeedbackCb.setChecked(
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HAPTIC_FEEDBACK, true));
            hapticFeedbackCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.HAPTIC_FEEDBACK, isChecked);
                }
            });
        }

        if (backgroundRestoreCb != null) {
            View backgroundRestoreRow = panel.findViewById(
                    R.id.player_options_background_restore_row);
            if (backgroundRestoreRow != null) {
                backgroundRestoreRow.setVisibility(
                        mRendererType == RENDERER_SURFACEVIEW
                                ? View.VISIBLE : View.GONE);
            }
            backgroundRestoreCb.setChecked(backgroundRestoreEnabled);
            backgroundRestoreCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    backgroundRestoreEnabled = isChecked;
                    SharedPreferencesUtil.putBoolean(
                            SharedPreferencesUtil.SURFACE_BACKGROUND_RESTORE, isChecked);
                }
            });
        }

        if (keepBackgroundCb != null) {
            if (mRendererType != RENDERER_TEXTUREVIEW) {
                View keepRow = (View) keepBackgroundCb.getParent();
                if (keepRow != null) keepRow.setVisibility(View.GONE);
            }
            keepBackgroundCb.setChecked(keepBackground);
            keepBackgroundCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    keepBackground = isChecked;
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.KEEP_BACKGROUND, isChecked);
                }
            });
        }

        if (autoRotationCb != null) {
            autoRotationCb.setChecked(autoRotation);
            autoRotationCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    autoRotation = isChecked;
                    SharedPreferencesUtil.putBoolean(
                            SharedPreferencesUtil.PLAYER_AUTO_ROTATION, isChecked);
                    applyAutoRotation();
                    if (portraitRotationCb != null) {
                        portraitRotationCb.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                    }
                    updateTopBarForOrientation();
                    View orientationItem = panel.findViewById(
                            R.id.player_options_screen_orientation);
                    if (orientationItem != null) {
                        orientationItem.setVisibility(isChecked ? View.GONE : View.VISIBLE);
                    }
                }
            });
        }

        if (portraitRotationCb != null) {
            portraitRotationCb.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                            portraitRotation = isChecked;
                            SharedPreferencesUtil.putBoolean(
                                    SharedPreferencesUtil.PLAYER_PORTRAIT_ROTATION, isChecked);
                            applyAutoRotation();
                            updateTopBarForOrientation();
                        }
                    });
        }

        if (screenOrientation != null) {
            screenOrientation.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dismissAllPanels();
                    toggleScreenOrientation();
                    showControlsWithAutoHide();
                }
            });
        }

        if (SdkHelper.getSdkInt() < 4) {
            SdkHelper.disableSoundEffects(wrapper);
        }
        mPlayerOptionsPannel = new PopupWindow(wrapper,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, true);
        mPlayerOptionsPannel.setAnimationStyle(R.style.Animation_SidePannel);
        mPlayerOptionsPannel.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                android.graphics.Color.TRANSPARENT));
        tv.biliclassic.util.SdkHelper.setOnDismissListener(mPlayerOptionsPannel, new Runnable() {
            public void run() {
                mPlayerOptionsPannel = null;
            }
        });

        View root = getWindow().getDecorView();
        int panelOffsetY = 0;
        if (SdkHelper.getSdkInt() < 4) {
            panelOffsetY = -getPlayerStatusBarHeight();
            mPlayerOptionsPannel.setHeight(
                    getWindowManager().getDefaultDisplay().getHeight()
                            - panelOffsetY);
            mPlayerOptionsPannel.setClippingEnabled(false);
        }
        mPlayerOptionsPannel.showAtLocation(root, Gravity.RIGHT | Gravity.TOP,
                0, panelOffsetY);
        if (SdkHelper.getSdkInt() >= 28) {
            tv.biliclassic.util.SdkHelper.onViewAttached(wrapper, new Runnable() {
                public void run() {
                    applyPopupCutout(mPlayerOptionsPannel);
                }
            });
        }
        showControlsWithAutoHide();
    }

    private void dismissAllPanels() {
        if (mPlayerOptionsPannel != null && mPlayerOptionsPannel.isShowing()) {
            mPlayerOptionsPannel.dismiss();
            mPlayerOptionsPannel = null;
        }
        if (mPlayerSpeedPannel != null && mPlayerSpeedPannel.isShowing()) {
            mPlayerSpeedPannel.dismiss();
            mPlayerSpeedPannel = null;
        }
        if (mDanmakuManager != null) mDanmakuManager.dismissAllPanels();
        hideOptionsMenu();
    }

    // ---- Player Speed Pannel ----

    /** 倍速面板：右滑出、同款样式、拖动条 0.25x~3.0x（仅 IJK 可用） */
    private void showPlayerSpeedPanel() {
        if (!(mediaPlayer instanceof IjkMediaPlayer)) {
            return;
        }
        if (mPlayerSpeedPannel != null && mPlayerSpeedPannel.isShowing()) {
            mPlayerSpeedPannel.dismiss();
            return;
        }
        dismissAllPanels();

        LayoutInflater inflater = LayoutInflater.from(this);
        final View panel = inflater.inflate(R.layout.bili_app_player_speed_pannel, null);

        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(this);
        wrapper.setBackgroundDrawable(null);
        // 面板宽度写死：wrap_content 时只有一条 label seekbar 会把面板压成 52dp，
        // 带权重的 SeekBar 分到 0 宽，只剩一个滑块点
        int speedPanelWidth = (int) (280 * getResources().getDisplayMetrics().density + 0.5f);
        wrapper.addView(panel, new android.widget.FrameLayout.LayoutParams(
                speedPanelWidth,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.RIGHT));

        TextView titleView = (TextView) panel.findViewById(R.id.title);
        if (titleView != null) {
            titleView.setText(R.string.player_speed);
        }

        View closeBtn = panel.findViewById(R.id.close);
        if (closeBtn != null) {
            closeBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dismissAllPanels();
                }
            });
        }

        View speedOption = panel.findViewById(R.id.option_player_speed);
        final TextView valueTv = (TextView) speedOption.findViewById(R.id.label);
        final android.widget.SeekBar seek =
                (android.widget.SeekBar) speedOption.findViewById(R.id.seekbar);
        if (seek != null) {
            seek.setMax(SPEED_MAX_PROGRESS);
            int progress = Math.round((mPanelSpeed - SPEED_MIN) / SPEED_STEP);
            if (progress < 0) progress = 0;
            if (progress > SPEED_MAX_PROGRESS) progress = SPEED_MAX_PROGRESS;
            seek.setProgress(progress);
            updateSpeedValueText(valueTv, mPanelSpeed);
            seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                    float speed = SPEED_MIN + p * SPEED_STEP;
                    updateSpeedValueText(valueTv, speed);
                    applyPlayerSpeed(speed);
                }

                public void onStartTrackingTouch(android.widget.SeekBar sb) {
                }

                public void onStopTrackingTouch(android.widget.SeekBar sb) {
                }
            });
        }

        if (SdkHelper.getSdkInt() < 4) {
            SdkHelper.disableSoundEffects(wrapper);
        }
        mPlayerSpeedPannel = new PopupWindow(wrapper,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, true);
        mPlayerSpeedPannel.setAnimationStyle(R.style.Animation_SidePannel);
        mPlayerSpeedPannel.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                android.graphics.Color.TRANSPARENT));
        tv.biliclassic.util.SdkHelper.setOnDismissListener(mPlayerSpeedPannel, new Runnable() {
            public void run() {
                mPlayerSpeedPannel = null;
            }
        });

        View root = getWindow().getDecorView();
        int panelOffsetY = 0;
        if (SdkHelper.getSdkInt() < 4) {
            panelOffsetY = -getPlayerStatusBarHeight();
            mPlayerSpeedPannel.setHeight(
                    getWindowManager().getDefaultDisplay().getHeight()
                            - panelOffsetY);
            mPlayerSpeedPannel.setClippingEnabled(false);
        }
        mPlayerSpeedPannel.showAtLocation(root, Gravity.RIGHT | Gravity.TOP,
                0, panelOffsetY);
        if (SdkHelper.getSdkInt() >= 28) {
            tv.biliclassic.util.SdkHelper.onViewAttached(wrapper, new Runnable() {
                public void run() {
                    applyPopupCutout(mPlayerSpeedPannel);
                }
            });
        }
        showControlsWithAutoHide();
    }

    private void updateSpeedValueText(TextView tv, float speed) {
        if (tv != null) {
            tv.setText(String.format(java.util.Locale.US, "%.2fx", speed));
        }
    }

    private void applyPlayerSpeed(float speed) {
        mPanelSpeed = speed;
        if (mediaPlayer instanceof IjkMediaPlayer) {
            try {
                ((IjkMediaPlayer) mediaPlayer).setSpeed(speed);
                refreshSubtitleSchedule();
            } catch (Throwable t) {
            }
        }
    }

    // 为 PopupWindow 的独立窗口设置挖孔模式
    public static void applyPopupCutout(PopupWindow popup) {
        if (SdkHelper.getSdkInt() < 28 || popup == null || !popup.isShowing()) return;
        try {
            // 直接修改 PopupWindow 内部的 mWindowLayoutParams（原始 LayoutParams，非副本）
            java.lang.reflect.Field lpField = PopupWindow.class.getDeclaredField("mWindowLayoutParams");
            lpField.setAccessible(true);
            android.view.WindowManager.LayoutParams wlp = (android.view.WindowManager.LayoutParams) lpField.get(popup);
            if (wlp == null) return;
            java.lang.reflect.Field cutoutField = android.view.WindowManager.LayoutParams.class.getField("layoutInDisplayCutoutMode");
            if (cutoutField.getInt(wlp) == 1) return;
            cutoutField.setInt(wlp, 1);
            // 用修改后的原始 LayoutParams 更新窗口
            java.lang.reflect.Field decorField = PopupWindow.class.getDeclaredField("mDecorView");
            decorField.setAccessible(true);
            android.view.View decor = (android.view.View) decorField.get(popup);
            // isAttachedToWindow 是 API 19+ 方法，经 PlayerCompat 反射调用
            if (decor != null && PlayerCompat.isAttachedToWindow(decor)) {
                android.view.WindowManager wm = (android.view.WindowManager) decor.getContext()
                        .getSystemService(android.content.Context.WINDOW_SERVICE);
                wm.updateViewLayout(decor, wlp);
            }
        } catch (Exception e) {
            android.util.Log.e("BiliPlayer", "applyPopupCutout failed", e);
        }
    }

    private void toggleScreenOrientation() {
        int current = getRequestedOrientation();
        // REVERSE_LANDSCAPE 是 API 9+ 才识别的方向值，2.2 上会被当 unspecified，直接用横屏
        if (SdkHelper.getSdkInt() >= 9 && current == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
    }

    private void applyAutoRotation() {
        if (autoRotation) {
            if (isPrepared && VideoAspectRatioHelper.isPortraitVideo(videoWidth, videoHeight)) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            } else if (portraitRotation) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            } else if (SdkHelper.getSdkInt() >= 9) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            } else {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            }
        } else {
            if (SdkHelper.getSdkInt() < 9) {
                // 清单里的 sensorLandscape 在 Android 2.2 及以下不生效（按 unspecified 处理），
                // 若按当前配置判断会错误锁成竖屏，这里直接降级为固定横屏
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
                return;
            }
            int orientation = getResources().getConfiguration().orientation;
            if (orientation == Configuration.ORIENTATION_PORTRAIT) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            } else {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            }
        }
    }

    private void showUserBlockDialog() {
        final EditText input = new EditText(this);
        input.setHint("输入要屏蔽的用户UID");
        SdkHelper.setInputType(input, android.text.InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle("屏蔽用户弹幕")
                .setView(input)
                .setPositiveButton("屏蔽", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        long uid;
                        try {
                            uid = Long.parseLong(input.getText().toString().trim());
                        } catch (Exception e) {
                            Toast.makeText(BiliPlayerActivity.this, "UID 无效", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        final long blockUid = uid;
                        tv.biliclassic.util.UserBlockHelper.block(blockUid, true,
                                new tv.biliclassic.util.UserBlockHelper.Callback() {
                                    @Override
                                    public void onResult(boolean success) {
                                        if (isFinishing()) return;
                                        Toast.makeText(BiliPlayerActivity.this,
                                                success ? "已屏蔽该用户，重新加载弹幕后生效" : "屏蔽失败",
                                                Toast.LENGTH_SHORT).show();
                                    }
                                });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showMediaInfoDialog() {
        String decoder;
        if (decoderType == DECODER_SYSTEM) {
            decoder = "系统硬解";
        } else if (decoderType == DECODER_IJK_HARD) {
            decoder = "IJK V3硬解";
        } else {
            decoder = "软件解码器";
        }
        String renderer = (mRendererType == RENDERER_TEXTUREVIEW) ? "TextureView" : "SurfaceView";
        String resolution = videoWidth + " x " + videoHeight;
        String duration = "";
        if (mediaPlayer != null && isPrepared) {
            long dur = mediaPlayer.getDuration();
            if (dur > 0) {
                duration = formatTime((int) dur);
            }
        }
        String fps = "N/A";
        if (isPrepared && mediaPlayer instanceof IjkMediaPlayer) {
            try {
                float f = ((IjkMediaPlayer) mediaPlayer).getVideoOutputFramesPerSecond();
                if (f > 0) {
                    fps = String.format("%.1f", f);
                }
            } catch (Exception e) {}
        }

        StringBuilder msg = new StringBuilder();
        msg.append("分辨率: ").append(resolution).append("\n");
        msg.append("渲染方式: ").append(renderer).append("\n");
        if (decoderType != DECODER_SYSTEM) {
            msg.append("帧数: ").append(fps).append("\n");
        }
        msg.append("解码器: ").append(decoder).append("\n");
        msg.append("弹幕引擎: ")
                .append(DanmakuManager.isSimpleEngineEnabled() ? "BT-5" : "烈焰弹幕使")
                .append("\n");
        if (duration.length() > 0) {
            msg.append("时长: ").append(duration);
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.video_info))
                .setMessage(msg.toString())
                .setPositiveButton("确定", null)
                .show();
    }

    private void ensureLockOverlay() {
        if (lockOverlay == null && lockOverlayStub != null) {
            lockOverlay = lockOverlayStub.inflate();
            if (lockOverlay != null) {
                lockUnlockLeft = lockOverlay.findViewById(R.id.unlock_left);
                lockUnlockRight = lockOverlay.findViewById(R.id.unlock_right);
                lockOverlay.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (lockIconsVisible) {
                            hideLockIcons();
                        } else {
                            showLockIcons();
                        }
                    }
                });
                View.OnClickListener unlockListener = new View.OnClickListener() {
                    public void onClick(View v) {
                        unlock();
                    }
                };
                if (lockUnlockLeft != null) {
                    lockUnlockLeft.setOnClickListener(unlockListener);
                }
                if (lockUnlockRight != null) {
                    lockUnlockRight.setOnClickListener(unlockListener);
                }
            }
        }
    }

    private void showLockIcons() {
        lockIconsVisible = true;
        if (lockUnlockLeft != null) lockUnlockLeft.setVisibility(View.VISIBLE);
        if (lockUnlockRight != null) lockUnlockRight.setVisibility(View.VISIBLE);
        if (lockIconsHideRunnable != null) {
            handler.removeCallbacks(lockIconsHideRunnable);
        }
        lockIconsHideRunnable = new Runnable() {
            public void run() {
                hideLockIcons();
            }
        };
        handler.postDelayed(lockIconsHideRunnable, 5000);
    }

    private void hideLockIcons() {
        lockIconsVisible = false;
        if (lockIconsHideRunnable != null) {
            handler.removeCallbacks(lockIconsHideRunnable);
        }
        if (lockUnlockLeft != null) lockUnlockLeft.setVisibility(View.GONE);
        if (lockUnlockRight != null) lockUnlockRight.setVisibility(View.GONE);
    }

    private void unlock() {
        playerLocked = false;
        hideLockIcons();
        if (lockOverlay != null) {
            lockOverlay.setVisibility(View.GONE);
        }
        showControlsWithAutoHide();
    }

    private void requestUserSeek(long position) {
        if (mediaPlayer == null || !isPrepared || mDuration <= 0) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (position == mLastUserSeekPosition && now - mLastUserSeekAt < 500L) {
            return;
        }
        mLastUserSeekPosition = position;
        mLastUserSeekAt = now;

        if (!isPlaying) mPausedSeekTarget = position;
        if (seekVideo(position) && tvCurrentTime != null) {
            tvCurrentTime.setText(formatTime((int) position));
        }
    }

    private boolean seekVideo(long position) {
        // DASH-TS proxy: MediaPlayer.seekTo cannot work -- MPEG2TSExtractor
        // has no duration/byte map, so NuPlayer never issues HTTP Range and
        // instead scan-drops through the live stream (20+s on long videos).
        // Instead: tell the proxy the target time, reset the player, and
        // reconnect; the proxy restarts the mux at the target segment with
        // PTS rebased to real media time, so no seekTo is needed at all.
        if (mDashTsProxy != null && mDashTsProxy.isStarted() && position > 0) {
            try {
                int maxPos = mDuration > 0 ? mDuration : Integer.MAX_VALUE;
                if (position < maxPos) {
                    if (mDashTsSeekThread != null && mDashTsSeekThread.isAlive()) {
                        // A reconnect is already in flight: queue behind it
                        // (the prepared callback will pick this target up).
                        mQueuedSeekTarget = position;
                        return true;
                    }
                    mSeekPending = true;
                    mSeekTarget = position;
                    mDashTsSeekTargetMs = position;
                    mWasPlayingBeforeDashTsSeek = isPlaying;
                    syncDanmakuPlaybackState();
                    holdSubtitleForSeek();
                    showBuffering(true);
                    handler.removeCallbacks(mSeekTimeout);
                    handler.postDelayed(mSeekTimeout, 12000L);
                    mDashTsSeekThread = new Thread(new Runnable() {
                        public void run() {
                            performDashTsSeek();
                        }
                    }, "DashTsSeek");
                    mDashTsSeekThread.start();
                    return true;
                }
            } catch (Throwable t) {
                Log.w("BiliPlayer", "DashTs seek path failed, falling back", t);
                // fall through to the legacy seekTo path
            }
        }
        if (mSeekPending) {
            // MediaPlayer callbacks have no request ID. Keep one seek in flight.
            mQueuedSeekTarget = position;
            return true;
        }
        mSeekPending = true;
        mSeekTarget = position;
        syncDanmakuPlaybackState();
        holdSubtitleForSeek();
        handler.postDelayed(mSeekTimeout, 8000L);
        try {
            mediaPlayer.seekTo(position);
            return true;
        } catch (Throwable e) {
            Log.w("BiliPlayer", "Seek failed at " + position, e);
            handler.removeCallbacks(mSeekTimeout);
            mSeekPending = false;
            mSubtitleSeekUntil = 0;
            syncDanmakuPlaybackState();
            refreshSubtitleSchedule();
            return false;
        }
    }

    private void performDashTsSeek() {
        final long target = mDashTsSeekTargetMs;
        tv.biliclassic.util.DashTsProxy proxy = mDashTsProxy;
        IMediaPlayer mp = mediaPlayer;
        if (proxy == null || mp == null || !proxy.isStarted()) {
            handler.post(new Runnable() {
                public void run() { finishVideoSeek(mediaPlayer); }
            });
            return;
        }
        try {
            // Tell the proxy where to restart the mux; prefetch happens here
            // (off the extractor sniff clock, network cost is invisible).
            proxy.requestSeek(target);
            // Reset + reconnect: onPrepared sees the stream already rebased to
            // the target time (PTS offset = segment start), so no seekTo.
            mp.reset();
            // AndroidMediaPlayer.reset() wipes every listener (resetListeners).
            // Re-register or MEDIA_PREPARED is never delivered and the seek
            // timeout fires while the player sits prepared but idle.
            mp.setOnPreparedListener(this);
            mp.setOnCompletionListener(this);
            mp.setOnSeekCompleteListener(this);
            mp.setOnErrorListener(this);
            mp.setOnInfoListener(this);
            mp.setOnBufferingUpdateListener(this);
            mp.setOnVideoSizeChangedListener(videoSizeListener);
            mp.setDataSource(proxy.getLocalUrl() + "?b=" + target);
            setDisplayOnPlayer();
            mp.prepareAsync();
            android.util.Log.i("BiliPlayer", "DashTs seek: reset+reconnect at "
                    + target + "ms");
        } catch (Throwable t) {
            android.util.Log.w("BiliProxy", "DashTs seek reconnect failed", t);
            handler.post(new Runnable() {
                public void run() { finishVideoSeek(mediaPlayer); }
            });
        }
    }

    private void syncDanmakuPlaybackState() {
        if (mDanmakuManager == null) return;
        if (isPlaying && !mSubtitleBuffering && !mRebuffering && !mIsDragging
                && !mSeekPending && !mStartAfterSeek && !mInitialSeekHold && mOpeningPlayback == null) {
            mDanmakuManager.onVideoStarted();
            mDanmakuManager.resume();
        } else {
            mDanmakuManager.pause();
        }
    }

    private void togglePlayPause() {
        if (mediaPlayer == null || (mOpeningPlayback != null && !mOpeningPlayback.started)) return;

        if (isPlaying) {
            mediaPlayer.pause();
            pauseSplitAudio();
            isPlaying = false;
            if (mDanmakuManager != null) mDanmakuManager.pause();
        } else {
            if (mRebuffering) {
                mRebuffering = false;
                if (!mSubtitleBuffering) showBuffering(false);
                syncDanmakuPlaybackState();
                return;
            }
            if (!isPrepared) {
                try {
                    mediaPlayer.seekTo(0);
                } catch (Exception e) {}
            } else if (mPlaybackCompleted) {
                mPlaybackCompleted = false;
                seekVideo(0L);
                seekSplitAudio(0);
            }
            isPrepared = true;
            long pausedSeekTarget = mPausedSeekTarget;
            mPausedSeekTarget = -1L;
            mediaPlayer.start();
            isPlaying = true;
            // Some old players do not apply a paused seek until start().
            if (pausedSeekTarget >= 0 && !mSeekPending) seekVideo(pausedSeekTarget);
            startSplitAudioIfReady();
            syncDanmakuPlaybackState();
        }
        updatePlayPauseButton();

        restartProgressUpdates();
    }

    private int getPlayerStatusBarHeight() {
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private void hideSystemUI() {
        // SYSTEM_UI_FLAG_* 是编译期内联常量，可直接参与运算；
        // setSystemUiVisibility 是 API 11+ 方法，经 PlayerCompat 反射调用
        PlayerCompat.setSystemUiVisibility(getWindow().getDecorView(),
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void updatePlayPauseButton() {
        if (btnPlayPause != null) {
            btnPlayPause.setImageLevel(isPlaying ? 1 : 0);
        }
        updateKeepScreenOn();
        if (mediaSessionHelper != null) {
            mediaSessionHelper.setPlaying(isPlaying);
        }
        refreshSubtitleSchedule();
    }

    /**
     * 功耗优化：屏幕常亮按播放状态管理。播放与缓冲（含起播加载）保持常亮；
     * 用户暂停、播完菜单、失去窗口焦点时释放，让系统按用户熄屏超时熄屏。
     * 挂在 updatePlayPauseButton()（覆盖所有播放状态切换点）、showBuffering()
     * （原生 BUFFERING_START/END）、缓冲看门狗（maybeRebuffer）与焦点变化
     * （onWindowFocusChanged）上。
     */
    private void updateKeepScreenOn() {
        boolean buffering = mRebuffering || mSubtitleBuffering || mLoadingOverlay != null;
        boolean keep = (isPlaying || buffering) && !mPlaybackCompleted
                && hasWindowFocus();
        try {
            if (keep) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else if ((getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showResumeTipForPosition(final int position) {
        if (position <= 0 || mGestureController == null
                || mRendererType != RENDERER_SURFACEVIEW) return;
        mGestureController.showResumeTip(
                getString(R.string.player_resume_tip_fmt, formatTime(position)),
                getString(R.string.player_resume_from_start),
                new Runnable() {
                    public void run() {
                        cancelAutoResume();
                    }
                });
    }

    private void restartProgressUpdates() {
        handler.removeMessages(MSG_UPDATE_PROGRESS);
        if (mediaPlayer != null && isPrepared && isPlaying && !isLiveStream) {
            handler.sendEmptyMessage(MSG_UPDATE_PROGRESS);
        }
    }

    private void updateProgress() {
        if (mediaPlayer != null && isPrepared && isPlaying && !isLiveStream) {
            long now = android.os.SystemClock.uptimeMillis();
            if (mediaPlayer instanceof IjkMediaPlayer && (isPlaybackBenchmark() || DeviceUtils.isArmv6WithVfp())
                    && now - mLastPlaybackStatsTime >= 2000) {
                mLastPlaybackStatsTime = now;
                IjkMediaPlayer ijk = (IjkMediaPlayer) mediaPlayer;
                android.util.Log.d("BiliPlaybackStats", "decodeFps=" + ijk.getVideoDecodeFramesPerSecond()
                        + " outputFps=" + ijk.getVideoOutputFramesPerSecond()
                        + " videoMinusAudioSeconds=" + ijk.getVideoAudioClockDifferenceSeconds()
                        + " dropRate=" + ijk.getDropFrameRate()
                        + " videoCacheMs=" + ijk.getVideoCachedDuration());
            }
            updateTimeDisplay();
            syncSplitAudio();
            if (completionAction == COMPLETION_ACTION_LOOP
                    && localProxy != null && mDuration > 8000) {
                try {
                    long position = mediaPlayer.getCurrentPosition();
                    if (position > mDuration - 5000) {
                        localProxy.preloadLoopStart();
                    }
                } catch (Throwable ignored) {
                }
            }
            handler.sendEmptyMessageDelayed(MSG_UPDATE_PROGRESS, PROGRESS_UPDATE_INTERVAL);
        }
    }

    private void reportHistory(final int progress) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)) return;
        if (mAid == 0 || mCid == 0) return;
        if (mLastReportProgress == progress) return;
        mLastReportProgress = progress;
        reportHistoryStatic(this, mAid, mCid, progress);
    }

    private boolean deferPlaybackHistory() {
        return decoderType == DECODER_IJK_SOFT && !isLiveStream && DeviceUtils.isArmv6WithVfp();
    }

    private void flushLegacyPlaybackHistory() {
        if (!deferPlaybackHistory() || !isPrepared || mediaPlayer == null) return;
        long position = mLastKnownPosition;
        try {
            long current = mediaPlayer.getCurrentPosition();
            if (current > 0) position = current;
        } catch (Exception ignored) {
        }
        if (position > 0 && position <= Integer.MAX_VALUE) {
            reportHistory((int) position);
        }
    }

    public static void reportHistoryStatic(final Context context, final long aid, final long cid, final int progressMs) {
        tv.biliclassic.api.HistoryApi.report(aid, cid, progressMs);
    }

    private void initSubtitleView() {
        mSubtitleView = (TextView) findViewById(R.id.subtitle_view);
        String saved = SharedPreferencesUtil.getString("player_subtitle_lan", "auto");
        mSubtitleLan = saved == null ? "auto" : saved;
    }

    private void loadSubtitles() {
        if (mSubtitleView == null || mOfflineMode || isLiveStream || mCid <= 0) {
            return;
        }
        if (mSubtitleLan.length() == 0 && !mPendingSubtitleMenu) return;
        if (mSubtitleLoading || mSubtitleCid == mCid) {
            return;
        }
        mSubtitleLoading = true;
        final int request = ++mSubtitleRequest;
        final long aid = mAid;
        final long cid = mCid;
        final String lan = mSubtitleLan;
        final JSONArray cachedList = mSubtitleList;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final JSONArray list = cachedList != null ? cachedList : SubtitleApi.getSubtitleList(aid, cid);
                final ArrayList<SubtitleTimeline.Cue> cues = new ArrayList<SubtitleTimeline.Cue>();
                if (list != null && lan.length() != 0) {
                    int index = chooseSubtitle(list, lan);
                    if (index >= 0) {
                        JSONObject item = list.optJSONObject(index);
                        String url = item == null ? "" : item.optString("subtitle_url", "");
                        if (url.length() == 0 && item != null) {
                            url = item.optString("subtitle_url_v2", "");
                        }
                        JSONArray body = SubtitleApi.getSubtitleBody(url);
                        if (body != null) {
                            for (int i = 0; i < body.length(); i++) {
                                JSONObject line = body.optJSONObject(i);
                                if (line == null) continue;
                                String text = line.optString("content", "");
                                if (text == null || text.trim().length() == 0) continue;
                                long from = (long) (line.optDouble("from", 0) * 1000.0d);
                                long to = (long) (line.optDouble("to", 0) * 1000.0d);
                                if (to > from) cues.add(new SubtitleTimeline.Cue(from, to, text.trim()));
                            }
                        }
                    }
                }
                Collections.sort(cues, new Comparator<SubtitleTimeline.Cue>() {
                    @Override
                    public int compare(SubtitleTimeline.Cue a, SubtitleTimeline.Cue b) {
                        return a.from < b.from ? -1 : (a.from > b.from ? 1 : 0);
                    }
                });
                final SubtitleTimeline timeline = new SubtitleTimeline(cues);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (request != mSubtitleRequest || cid != mCid || !lan.equals(mSubtitleLan)
                                || mExitCleanupDone || isFinishing()) return;
                        mSubtitleLoading = false;
                        mSubtitleList = list;
                        mSubtitleCid = cid;
                        mSubtitleTimeline = timeline;
                        mSubtitleCursor = -1;
                        refreshSubtitleSchedule();
                        if (mPendingSubtitleMenu) {
                            mPendingSubtitleMenu = false;
                            if (list != null && list.length() > 0) {
                                showSubtitleMenu();
                            } else {
                                Toast.makeText(BiliPlayerActivity.this,
                                        getString(R.string.player_subtitle_none),
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private int chooseSubtitle(JSONArray list, String lan) {
        if (list == null || list.length() == 0) return -1;
        if (lan != null && lan.length() > 0 && !"auto".equals(lan)) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item != null && lan.equals(item.optString("lan", ""))) {
                    return i;
                }
            }
        }
        int first = -1;
        int chinese = -1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null || item.optInt("type", 0) == 1) continue;
            if (first < 0) first = i;
            String code = item.optString("lan", "").toLowerCase(Locale.US);
            if (chinese < 0 && code.contains("zh")) {
                chinese = i;
            }
        }
        return chinese >= 0 ? chinese : first;
    }

    private void showSubtitleMenu() {
        if (mSubtitleView == null || mOfflineMode || isLiveStream || mCid <= 0) {
            Toast.makeText(this, getString(R.string.player_subtitle_none), Toast.LENGTH_SHORT).show();
            return;
        }
        if (mSubtitleList == null) {
            if (mSubtitleLoading) {
                mPendingSubtitleMenu = true;
                return;
            }
            if (mSubtitleCid != mCid) {
                mPendingSubtitleMenu = true;
                mSubtitleCid = -1;
                loadSubtitles();
                return;
            }
            Toast.makeText(this, getString(R.string.player_subtitle_none), Toast.LENGTH_SHORT).show();
            return;
        }
        int count = mSubtitleList.length();
        String[] values = new String[count + 2];
        String[] labels = new String[count + 2];
        values[0] = "";
        labels[0] = getString(R.string.common_close);
        values[1] = "auto";
        labels[1] = getString(R.string.common_auto);
        int selected = mSubtitleLan == null || mSubtitleLan.length() == 0 ? 0 : 1;
        for (int i = 0; i < count; i++) {
            JSONObject item = mSubtitleList.optJSONObject(i);
            String code = item == null ? "" : item.optString("lan", "");
            String label = item == null ? code : item.optString("lan_doc", code);
            if (item != null && item.optInt("type", 0) == 1) {
                label = label + "（AI）";
            }
            values[i + 2] = code;
            labels[i + 2] = label;
            if (code.equals(mSubtitleLan)) {
                selected = i + 2;
            }
        }
        final String[] choiceValues = values;
        new AlertDialog.Builder(SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.player_subtitle_menu))
                .setSingleChoiceItems(labels, selected, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (choiceValues[which].equals(mSubtitleLan)) return;
                        mSubtitleLan = choiceValues[which];
                        SharedPreferencesUtil.putString("player_subtitle_lan", mSubtitleLan);
                        resetSubtitleTrack(false);
                        loadSubtitles();
                    }
                })
                .show();
    }

    private void resetSubtitleTrack(boolean discardList) {
        ++mSubtitleRequest;
        mSubtitleLoading = false;
        mPendingSubtitleMenu = false;
        mSubtitleCid = -1;
        if (discardList) mSubtitleList = null;
        mSubtitleTimeline = null;
        mSubtitleCursor = -1;
        handler.removeMessages(MSG_UPDATE_SUBTITLE);
        showSubtitleCue(-1);
    }

    private void holdSubtitleForSeek() {
        mSubtitleCursor = -1;
        mSubtitleSeekUntil = android.os.SystemClock.uptimeMillis() + 2500L;
        showSubtitleCue(-1);
        refreshSubtitleSchedule();
    }

    private void refreshSubtitleSchedule() {
        handler.removeMessages(MSG_UPDATE_SUBTITLE);
        if (mSubtitleForeground && mSubtitleTimeline != null && mSubtitleTimeline.size() != 0
                && mediaPlayer != null && isPrepared && !mExitCleanupDone && !isFinishing()) {
            handler.sendEmptyMessage(MSG_UPDATE_SUBTITLE);
        }
    }

    private void updateSubtitle() {
        SubtitleTimeline timeline = mSubtitleTimeline;
        IMediaPlayer player = mediaPlayer;
        if (!mSubtitleForeground || timeline == null || player == null || !isPrepared
                || mExitCleanupDone || isFinishing()) return;
        if (mPlaybackCompleted) {
            showSubtitleCue(-1);
            return;
        }

        long remaining = mSubtitleSeekUntil - android.os.SystemClock.uptimeMillis();
        if (remaining > 0) {
            handler.sendEmptyMessageDelayed(MSG_UPDATE_SUBTITLE, remaining);
            return;
        }
        if (mSubtitleBuffering) {
            // Some old/system players omit BUFFERING_END. Keep checking the player
            // clock so CC cannot get stranded hidden after a brief rebuffer.
            if (isPlaying) handler.sendEmptyMessageDelayed(MSG_UPDATE_SUBTITLE, 250L);
            return;
        }
        if (mInitialSeekHold || mStartAfterSeek) return;

        long position;
        try {
            // Use the player's media clock, not progress-bar seek previews or BT-5's video PTS.
            position = getPlaybackPositionMs(player);
        } catch (RuntimeException e) {
            if (isPlaying) handler.sendEmptyMessageDelayed(MSG_UPDATE_SUBTITLE, 250);
            return;
        }
        mSubtitleCursor = timeline.find(position, mSubtitleCursor);
        SubtitleTimeline.Cue cue = mSubtitleCursor < timeline.size() ? timeline.get(mSubtitleCursor) : null;
        boolean active = cue != null && cue.from <= position;
        showSubtitleCue(active ? mSubtitleCursor : -1);
        if (isPlaying && cue != null) {
            float speed = 1f;
            if (player instanceof IjkMediaPlayer) {
                try { speed = ((IjkMediaPlayer) player).getSpeed(1f); }
                catch (RuntimeException ignored) {}
            }
            long delay = SubtitleTimeline.nextDelay(position, active ? cue.to : cue.from, speed);
            handler.sendEmptyMessageDelayed(MSG_UPDATE_SUBTITLE, delay);
        }
    }

    private void showSubtitleCue(int index) {
        if (mSubtitleView == null) return;
        if (index == mSubtitleCueIndex) return;
        mSubtitleCueIndex = index;
        if (index >= 0) {
            mSubtitleView.setText(mSubtitleTimeline.get(index).text);
            mSubtitleView.setVisibility(View.VISIBLE);
        } else {
            mSubtitleView.setVisibility(View.GONE);
        }
    }

    private void applyCompactControllerIfNeeded(View controllerView) {
        if (controllerView == null) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float density = dm.density <= 0 ? 1f : dm.density;
        float minDp = Math.min(dm.widthPixels, dm.heightPixels) / density;
        if (minDp > 360f) return;

        View group = controllerView.findViewById(R.id.bottom_controllers_group);
        if (group != null && group.getLayoutParams() != null) {
            group.getLayoutParams().height = tv.biliclassic.util.DeviceUtil.dpToPx(44);
            group.requestLayout();
        }
        float widthDp = dm.widthPixels / density;
        int gapDp = 2;
        int timeReserveDp = 84;
        int buttonDp = (int) ((widthDp - gapDp * 5 - timeReserveDp) / 5f);
        if (buttonDp < 40) buttonDp = 40;
        if (buttonDp > 64) buttonDp = 64;
        int shortW = tv.biliclassic.util.DeviceUtil.dpToPx(buttonDp);
        int normalW = shortW;
        int iconDp = buttonDp < 44 ? 16 : 18;
        int iconHeight = tv.biliclassic.util.DeviceUtil.dpToPx(iconDp);
        int gap = tv.biliclassic.util.DeviceUtil.dpToPx(gapDp);
        int[] normalIds = {R.id.toggle_aspect_ratio_button,
                R.id.toggle_danmaku_button, R.id.send_danmaku};
        int[] shortIds = {R.id.play_pause, R.id.lock_player};
        for (int id : normalIds) {
            View v = controllerView.findViewById(id);
            if (v == null) continue;
            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                lp.width = normalW;
                if (lp instanceof android.widget.LinearLayout.LayoutParams) {
                    ((android.widget.LinearLayout.LayoutParams) lp).rightMargin = gap;
                }
                v.setLayoutParams(lp);
            }
            v.requestLayout();
            if (v instanceof TextView) {
                compactTextButton((TextView) v, iconHeight);
            }
        }
        for (int id : shortIds) {
            View v = controllerView.findViewById(id);
            if (v == null) continue;
            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                lp.width = shortW;
                if (lp instanceof android.widget.LinearLayout.LayoutParams) {
                    ((android.widget.LinearLayout.LayoutParams) lp).rightMargin = gap;
                }
                v.setLayoutParams(lp);
            }
            v.requestLayout();
            if (v instanceof TextView) {
                compactTextButton((TextView) v, iconHeight);
            }
        }
        View playMode = controllerView.findViewById(R.id.play_mode);
        if (playMode != null) {
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) playMode.getLayoutParams();
            lp.leftMargin = tv.biliclassic.util.DeviceUtil.dpToPx(8);
            playMode.setLayoutParams(lp);
        }
        if (tvCurrentTime != null) {
            tvCurrentTime.setSingleLine(true);
            tvCurrentTime.setTextSize(12);
        }
        if (tvTotalTime != null) {
            tvTotalTime.setSingleLine(true);
            tvTotalTime.setTextSize(12);
        }
        View splitView = controllerView.findViewById(R.id.split_view);
        if (splitView instanceof TextView) {
            ((TextView) splitView).setTextSize(12);
        }
        if (seekBar != null) {
            int pad = tv.biliclassic.util.DeviceUtil.dpToPx(16);
            int vpad = tv.biliclassic.util.DeviceUtil.dpToPx(4);
            seekBar.setPadding(pad, vpad, pad, vpad);
        }
    }

    private void compactTextButton(TextView v, int iconHeight) {
        if (v == null) return;
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0) density = 1f;
        float textSp = Math.max(7f, iconHeight / density * 0.5f);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSp);
        v.setGravity(android.view.Gravity.CENTER);
        v.setPadding(0, tv.biliclassic.util.DeviceUtil.dpToPx(1), 0, 0);
        v.setCompoundDrawablePadding(tv.biliclassic.util.DeviceUtil.dpToPx(1));
        v.setMinWidth(0);
        v.setMinimumWidth(0);
        v.setMinHeight(0);
        v.setMinimumHeight(0);
        android.graphics.drawable.Drawable[] ds = v.getCompoundDrawables();
        if (ds != null && ds.length >= 4) {
            if (ds[1] != null) {
                int intrinsicW = ds[1].getIntrinsicWidth();
                int intrinsicH = ds[1].getIntrinsicHeight();
                int drawableW = iconHeight;
                int drawableH = iconHeight;
                if (intrinsicW > 0 && intrinsicH > 0) {
                    drawableW = Math.max(1, Math.round(
                            iconHeight * (float) intrinsicW / intrinsicH));
                }
                ds[1].setBounds(0, 0, drawableW, drawableH);
            }
            v.setCompoundDrawables(ds[0], ds[1], ds[2], ds[3]);
        }
    }

    /** Return the media timeline position, restoring the seek-restart base. */
    private long getPlaybackPositionMs(IMediaPlayer player) {
        long position = player.getCurrentPosition();
        if (mDashTsProxy != null && mDashTsPositionBaseMs > 0) {
            position += mDashTsPositionBaseMs;
        }
        return Math.max(0L, position);
    }

    private void updateTimeDisplay() {
        if (mediaPlayer == null || !isPrepared) return;
        if (mIsDragging || (mGestureController != null && mGestureController.isGestureSeeking())) return;

        try {
            long current;
            if (mSeekPending) {
                current = mSeekTarget;
            } else {
                current = mStartAfterSeek ? mLastKnownPosition : getPlaybackPositionMs(mediaPlayer);
                if (mSeekDisplayTarget > 0 && !mSeekPending) {
                    if (current > 1000L) {
                        mSeekDisplayTarget = 0;
                    } else if (mSeekDisplayHoldUntil > android.os.SystemClock.elapsedRealtime()) {
                        current = mSeekDisplayTarget;
                    }
                }
            }
            long duration = mDuration > 0 ? mDuration : mediaPlayer.getDuration();
            if (current > 0) {
                mLastKnownPosition = (int) current;
                if (mLastPrematureCompletionPosition >= 0
                        && current > mLastPrematureCompletionPosition + 60000) {
                    mLastPrematureCompletionPosition = -1;
                    mPrematureCompletionRetries = 0;
                }
            }
            // Keep the displayed position and the next swipe's starting point
            // in sync even while the controls are hidden.
            if (seekBar != null && duration > 0) {
                int progress = (int) (1000L * current / duration);
                if (progress < 0) progress = 0;
                if (progress > 1000) progress = 1000;
                if (seekBar.getProgress() != progress) seekBar.setProgress(progress);
            }
            if (tvCurrentTime != null) {
                String time = formatTime((int) current);
                if (!time.contentEquals(tvCurrentTime.getText())) tvCurrentTime.setText(time);
            }

            if (mediaSessionHelper != null) {
                mediaSessionHelper.updatePlaybackPosition(current, duration);
            }

            int progressMs = (int) current;
            // Legacy single-core decoding shares its CPU with history encryption
            // and HTTPS. Save on pause, part change, exit or completion instead.
            if (!deferPlaybackHistory() && progressMs >= 0 && progressMs % 5000 < 250) {
                reportHistory(progressMs);
            }
        } catch (Exception e) {}
    }

    private void updateDateTime() {
        if (tvDateTime != null) {
            GregorianCalendar calendar = new GregorianCalendar();
            String dateString = String.format(Locale.US, "%02d:%02d",
                    calendar.get(GregorianCalendar.HOUR_OF_DAY),
                    calendar.get(GregorianCalendar.MINUTE));
            tvDateTime.setText(dateString);
        }
        handler.sendEmptyMessageDelayed(MSG_UPDATE_TIME, TIME_UPDATE_INTERVAL);
    }

    private void updateNetworkStatus() {
        if (tvNetworkStatus == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) {
                tvNetworkStatus.setVisibility(View.GONE);
                return;
            }
            NetworkInfo info = cm.getActiveNetworkInfo();
            if (info == null || !info.isConnected()) {
                tvNetworkStatus.setVisibility(View.GONE);
                return;
            }
            String name;
            String typeName = info.getTypeName();
            if ("WIFI".equalsIgnoreCase(typeName)) {
                name = "WIFI";
            } else {
                name = info.getExtraInfo();
                if (name == null || name.length() == 0) {
                    name = typeName;
                }
            }
            if (name == null || name.length() == 0) {
                tvNetworkStatus.setVisibility(View.GONE);
                return;
            }
            tvNetworkStatus.setText(name.toUpperCase(Locale.US));
            tvNetworkStatus.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            tvNetworkStatus.setVisibility(View.GONE);
        }
    }

    /** 流式播放缓冲水位看门狗：低水位暂停攒数据，高水位续播 */
    private void maybeRebuffer() {
        try {
            if (!isPrepared || isLiveStream || mediaPlayer == null || localProxy == null) return;
            long ahead = localProxy.getBufferedAhead();
            if (ahead < 0) return; // 非预取模式（DASH 等）
            boolean eof = localProxy.isPfEof();
            if (mRebuffering) {
                if (eof || ahead >= PF_RESUME_AHEAD_BYTES) {
                    mRebuffering = false;
                    try { mediaPlayer.start(); } catch (Exception e) { return; }
                    isPlaying = true;
                    if (!mSubtitleBuffering) showBuffering(false);
                    updatePlayPauseButton();
                    syncDanmakuPlaybackState();
                    restartProgressUpdates();
                } else {
                    // 缓冲等待期间保持常亮，状态可能已变化，重新评估
                    updateKeepScreenOn();
                }
                return;
            }
            if (isPlaying && !eof && ahead <= PF_PAUSE_AHEAD_BYTES) {
                mRebuffering = true;
                syncDanmakuPlaybackState();
                showBuffering(true);
                try { mediaPlayer.pause(); } catch (Exception e) {}
                isPlaying = false;
                updatePlayPauseButton();
            }
        } catch (Throwable t) {
        }
    }

    private void showBuffering(boolean show) {
        if (bufferingGroup != null) {
            bufferingGroup.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (bufferingView != null) {
            bufferingView.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (show) {
            captureBufferingFrame();
        } else {
            hideBufferingFrame();
        }
        updateKeepScreenOn();
    }

    private void ensureBufferingSnapshot(FrameLayout container) {
        if (container == null) return;
        if (mRendererType != RENDERER_TEXTUREVIEW
                || tv.biliclassic.util.SdkHelper.getSdkInt() < 14) {
            return;
        }
        if (mBufferingSnapshot != null && mBufferingSnapshot.getParent() == container) {
            return;
        }
        mBufferingSnapshot = new android.widget.ImageView(this);
        mBufferingSnapshot.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        mBufferingSnapshot.setBackgroundColor(0xFF000000);
        mBufferingSnapshot.setVisibility(View.GONE);
        container.addView(mBufferingSnapshot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void captureBufferingFrame() {
        if (mRendererType != RENDERER_TEXTUREVIEW || videoView == null
                || mBufferingSnapshot == null) {
            return;
        }
        int width = videoView.getWidth();
        int height = videoView.getHeight();
        if (width <= 0 || height <= 0) return;
        try {
            Object value = videoView.getClass()
                    .getMethod("getBitmap", int.class, int.class)
                    .invoke(videoView, Integer.valueOf(width), Integer.valueOf(height));
            if (!(value instanceof android.graphics.Bitmap)) return;
            android.graphics.Bitmap bitmap = (android.graphics.Bitmap) value;
            if (bitmap == null) return;
            if (mBufferingSnapshotBitmap != null
                    && mBufferingSnapshotBitmap != bitmap) {
                mBufferingSnapshotBitmap.recycle();
            }
            mBufferingSnapshotBitmap = bitmap;
            mBufferingSnapshot.setImageBitmap(bitmap);
            mBufferingSnapshot.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {
        }
    }

    private void hideBufferingFrame() {
        if (mBufferingSnapshot != null) {
            mBufferingSnapshot.setVisibility(View.GONE);
            mBufferingSnapshot.setImageDrawable(null);
        }
        if (mBufferingSnapshotBitmap != null) {
            mBufferingSnapshotBitmap.recycle();
            mBufferingSnapshotBitmap = null;
        }
    }

    private void showControls() {
        if (mHideControls) {
            hideControls();
            return;
        }
        if (!controlsVisible) {
            if (!isLiveStream && !mPlaybackCompleted) updateTimeDisplay();
            if (topBar != null) topBar.setVisibility(View.VISIBLE);
            if (bottomBar != null) bottomBar.setVisibility(View.VISIBLE);
            if (btnBack != null) btnBack.setVisibility(View.VISIBLE);
            updateNetworkStatus();
        }
        controlsVisible = true;
        handler.removeMessages(MSG_HIDE_CONTROLS);
        handler.sendEmptyMessageDelayed(MSG_HIDE_CONTROLS, CONTROL_HIDE_DELAY);
    }

    private void hideControls() {
        int hidden = usesLegacyGles2Surface() ? View.INVISIBLE : View.GONE;
        if (topBar != null) topBar.setVisibility(hidden);
        if (bottomBar != null) bottomBar.setVisibility(hidden);
        if (btnBack != null) btnBack.setVisibility(hidden);
        hideOptionsMenu();
        if (mQualityManager != null) mQualityManager.hideQualityList();
        controlsVisible = false;
        handler.removeMessages(MSG_HIDE_CONTROLS);
    }

    private void showControlsWithAutoHide() {
        showControls();
    }

    private void toggleControls() {
        if (playerLocked || mHideControls) return;
        if (controlsVisible) {
            hideControls();
        } else {
            showControlsWithAutoHide();
        }
    }

    private String formatTime(int ms) {
        return PlayerTimeUtil.format(ms);
    }

    private Bitmap loadCoverBitmap(String urlStr) {
        if (urlStr == null || urlStr.length() == 0) return null;
        File file = ImageLoader.downloadVerifiedFile(urlStr, getCacheDir(), 8000, 8 * 1024 * 1024);
        if (file == null) return null;
        try {
            // Preserve sampling for the small notification artwork on legacy devices.
            String path = file.getAbsolutePath();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = computeCoverInSampleSize(opts, 256);
            opts.inPreferredConfig = Bitmap.Config.RGB_565;

            while (true) {
                try {
                    return BitmapFactory.decodeFile(path, opts);
                } catch (OutOfMemoryError e) {
                    if (opts.inSampleSize >= 32) return null;
                    opts.inSampleSize *= 2;
                }
            }
        } catch (Throwable t) {
            return null;
        } finally {
            file.delete();
        }
    }

    /** 计算封面采样率：缩到最长边约等于 target 后不再加档 */
    private static int computeCoverInSampleSize(BitmapFactory.Options opts, int target) {
        int w = opts.outWidth;
        int h = opts.outHeight;
        if (w <= 0 || h <= 0) return 1;
        int sample = 1;
        int longest = Math.max(w, h);
        while (longest / (sample * 2) >= target) {
            sample *= 2;
        }
        return sample;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (commentSwipeEnabled
                && commentOverlay != null && commentOverlay.getVisibility() != View.VISIBLE) {
            int edgeThreshold = (int) (getResources().getDisplayMetrics().density * 30);
            int screenWidth = getWindow().getWindowManager().getDefaultDisplay().getWidth();

            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    if (ev.getX() >= screenWidth - edgeThreshold) {
                        touchStartX = ev.getX();
                        touchStartY = ev.getY();
                        if (mGestureController != null) {
                            mGestureController.setEnableGesture(false);
                        }
                        return super.dispatchTouchEvent(ev);
                    }
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (touchStartX > 0) {
                        float dx = touchStartX - ev.getX();
                        float dy = Math.abs(touchStartY - ev.getY());

                        // 水平滑动超过阈值，打开评论
                        if (dx > getResources().getDisplayMetrics().density * 40 && dy < getResources().getDisplayMetrics().density * 100) {
                            touchStartX = 0;
                            touchStartY = 0;
                            showCommentOverlay();
                            return true;
                        }

                        // 如果垂直偏移太大，取消评论滑动，恢复手势
                        if (dy > getResources().getDisplayMetrics().density * 50) {
                            touchStartX = 0;
                            touchStartY = 0;
                            if (mGestureController != null) {
                                mGestureController.setEnableGesture(true);
                            }
                        }
                    }
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (touchStartX > 0) {
                        touchStartX = 0;
                        touchStartY = 0;
                        if (mGestureController != null) {
                            mGestureController.setEnableGesture(true);
                        }
                    }
                    break;
            }
        }

        // 评论覆盖层可见时，所有事件交给评论处理，完全禁用手势
        if (commentOverlay != null && commentOverlay.getVisibility() == View.VISIBLE) {
            if (mGestureController != null) {
                mGestureController.setEnableGesture(false);
            }
            return super.dispatchTouchEvent(ev);
        }

        if (isPrepared && !isLiveStream && mGestureController != null) {
            if (PlayerCompat.getPointerCount(ev) >= 2) {
                int[] location = new int[2];
                videoView.getLocationOnScreen(location);
                float touchX = PlayerCompat.getRawX(ev);
                float touchY = PlayerCompat.getRawY(ev);
                if (touchX >= location[0] && touchX <= location[0] + videoView.getWidth() &&
                        touchY >= location[1] && touchY <= location[1] + videoView.getHeight()) {
                    mGestureController.onTouchEvent(ev);
                    return super.dispatchTouchEvent(ev);
                }
            }
        }

        // 单指手势交给 GestureController（只在非评论滑动时）
        // 未准备完成（加载动画/缓冲中）禁用手势，避免小电视动画期间左右滑动进退。
        if (mGestureController != null && isPrepared && PlayerCompat.getPointerCount(ev) == 1 && touchStartX == 0) {
            // 如果用户启用手势，恢复因边缘滑动暂时禁用的状态
            if (enableGesture && !mGestureController.isGestureEnabled()) {
                mGestureController.setEnableGesture(true);
            }
            mGestureController.onTouchEvent(ev);
        }

        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LIANGWAN_PROGRESS) {
            // 凉腕返回播放进度：读取 progress（毫秒）并上报 B 站历史记录
            int progressMs = 0;
            if (data != null) {
                progressMs = data.getIntExtra("progress", 0);
            }
            if (progressMs < 0) progressMs = 0;
            if (mAid > 0 && mCid > 0) {
                reportHistory(progressMs);
            }
            finish();
        }
    }

    private void setupNfcSync() {
        if (tv.biliclassic.util.SdkHelper.getSdkInt() < 9) return;
        int transport = tv.biliclassic.SettingsActivity.getNfcTransportMode();
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 34) transport = 1;
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 19 && transport == 1) {
            tv.biliclassic.nfc.NfcSyncCompat.setHceEnabled(this, false);
            if (tv.biliclassic.SettingsActivity.isNfcSyncEnabled()) {
                tv.biliclassic.nfc.NfcSyncCompat.attachReader(this);
            } else {
                tv.biliclassic.nfc.NfcSyncCompat.detachReader(this);
            }
            return;
        }
        if (!tv.biliclassic.SettingsActivity.isNfcSyncEnabled()) {
            tv.biliclassic.nfc.NfcSyncHelper.detach(this);
            return;
        }
        tv.biliclassic.nfc.NfcSyncHelper.attach(this,
                new tv.biliclassic.nfc.NfcSyncHelper.PayloadProvider() {
                    public String getPayload() {
                        if (mAid <= 0) return null;
                        long position = 0;
                        try {
                            if (mediaPlayer != null && isPrepared) {
                                position = mediaPlayer.getCurrentPosition();
                            }
                        } catch (Throwable ignored) {
                        }
                        int part = mCurrentPartIndex + 1;
                        return tv.biliclassic.nfc.NfcSyncPayload.player(
                                mAid, mCid, part, position);
                    }
                },
                new tv.biliclassic.nfc.NfcSyncHelper.BeamListener() {
                    public void onBeamStarted() {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                if (isPlaying) togglePlayPause();
                            }
                        });
                    }
                });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 设置/选项等对话框、PopupWindow 会抢走窗口焦点，系统随之恢复导航栏；
        // 焦点回到播放器后立即重新隐藏（部分 ROM 不会自动恢复沉浸模式）。
        if (hasFocus && SdkHelper.getSdkInt() >= 19 && !isFinishing()) {
            handler.removeCallbacks(mRehideNavRunnable);
            hideSystemUI();
        }
        // 焦点变化时重新评估屏幕常亮（面板/对话框停留期间允许熄屏）
        updateKeepScreenOn();
    }

    @Override
    protected void onPause() {
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 19) {
            tv.biliclassic.nfc.NfcSyncCompat.detachReader(this);
        }
        super.onPause();
        boolean multiWindow = isInMultiWindowModeCompat();
        if (!multiWindow) {
            mSubtitleForeground = false;
            handler.removeMessages(MSG_UPDATE_SUBTITLE);
        }
        if (multiWindow || keepBackground) {
            return;
        }
        if (mediaPlayer != null && (isPlaying || mPlaybackCompleted)) {
            // 完成态也要 pause：IJK EOF 后可能还在重启 AudioTrack。
            try {
                mediaPlayer.pause();
            } catch (Throwable ignored) {
            }
            pauseSplitAudio();
            isPlaying = false;
            updatePlayPauseButton();
        }
        if (mDanmakuManager != null) mDanmakuManager.pause();
        flushLegacyPlaybackHistory();
    }

    private boolean isInMultiWindowModeCompat() {
        if (tv.biliclassic.util.SdkHelper.getSdkInt() < 24) {
            return false;
        }
        try {
            Object value = android.app.Activity.class
                    .getMethod("isInMultiWindowMode")
                    .invoke(this);
            return value instanceof Boolean && ((Boolean) value).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mSubtitleForeground = true;
        if (mOpeningPlayback != null) mOpeningPlayback.startIfReady();
        refreshSubtitleSchedule();
        setupNfcSync();
        final View vv = videoView;
        if (vv == null || mRendererType != RENDERER_SURFACEVIEW || !isPrepared
                || videoWidth <= 0 || videoHeight <= 0) {
            return;
        }
        vv.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) return;
                if (mGestureController != null) {
                    applyVideoScale(mGestureController.getCurrentScale(),
                            mGestureController.getTranslateX(),
                            mGestureController.getTranslateY());
                } else {
                    applyVideoScale(1.0f, 0, 0);
                }
            }
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        mSubtitleForeground = false;
        handler.removeMessages(MSG_UPDATE_SUBTITLE);
        if (!isFinishing() && mediaPlayer != null && isPrepared) {
            try {
                sPendingSeekPosition = (int) mediaPlayer.getCurrentPosition();
            } catch (Exception e) {
                sPendingSeekPosition = 0;
            }
        }
        if (isFinishing()) {
            releasePlaybackForExit();
            return;
        }
        if (mRendererType == RENDERER_SURFACEVIEW) {
            if (mDanmakuManager != null) {
                mDanmakuManager.pause();
                mDanmakuManager.release();
                mDanmakuManager = null;
            }
            releasePlayer();
            isPrepared = false;
            isPlaying = false;
            mSeekWhenPrepared = sPendingSeekPosition;
            if (!backgroundRestoreEnabled) finish();
        }
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (mediaPlayer != null && isPrepared) {
            return;
        }
        if (mRendererType == RENDERER_SURFACEVIEW && backgroundRestoreEnabled) {
            if (mDanmakuManager != null) {
                mDanmakuManager.pause();
                mDanmakuManager.release();
                mDanmakuManager = null;
            }
            if (mSeekWhenPrepared <= 0) mSeekWhenPrepared = sPendingSeekPosition;
            sPendingSeekPosition = 0;
            initPlayer();
            if (mDanmakuContainer != null) {
                mDanmakuManager = createDanmakuManager();
                mDanmakuManager.init();
            }
            return;
        }
        int maxMemoryMB = (int)(Runtime.getRuntime().maxMemory() / (1024 * 1024));
        if (maxMemoryMB >= 48) {
            if (mDanmakuManager != null) {
                mDanmakuManager.pause();
                mDanmakuManager.release();
                mDanmakuManager = null;
            }
            mSeekWhenPrepared = sPendingSeekPosition;
            sPendingSeekPosition = 0;
            initPlayer();
            if (mDanmakuContainer != null) {
                mDanmakuManager = createDanmakuManager();
                mDanmakuManager.init();
            }
        } else {
            Intent intent = getIntent();
            finish();
            startActivity(intent);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if ((key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN)
                && isPlaying && mGestureController != null && usesLegacyGles2Surface()) {
            // Keep the volume indicator in the existing player window.
            if (event.getAction() == KeyEvent.ACTION_DOWN)
                mGestureController.adjustVolumeBySteps(key == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_DOWN) {
            // 评论覆盖层可见时，先关闭评论
            if (commentOverlay != null && commentOverlay.getVisibility() == View.VISIBLE) {
                hideCommentOverlay();
                return true;
            }
            // 画质列表可见时，先关闭画质列表
            if (mQualityManager != null && mQualityManager.isQualityListVisible()) {
                mQualityManager.hideQualityList();
                return true;
            }
            // 弹幕输入框可见时，先关闭弹幕输入
            if (mDanmakuManager != null && mDanmakuManager.isInputVisible()) {
                mDanmakuManager.hideInputPanel(mPlayControl);
                return true;
            }
            // 弹窗面板可见时，先关闭弹窗
            if ((mPlayerOptionsPannel != null && mPlayerOptionsPannel.isShowing())
                    || (mDanmakuManager != null && mDanmakuManager.isOptionsPanelShowing())) {
                dismissAllPanels();
                return true;
            }

            long currentTime = System.currentTimeMillis();
            if (currentTime - mLastBackPressTime < BACK_PRESS_INTERVAL) {
                mLastBackPressTime = 0;
                finish();
                return true;
            } else {
                mLastBackPressTime = currentTime;
                Toast.makeText(this, this.getString(R.string.PreloadingView_press_back_to_exit), Toast.LENGTH_SHORT).show();
                return true;
            }
        }

        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (mHideControls || !isPrepared) {
                return true;
            }
            if (!controlsVisible) {
                showControlsWithAutoHide();
            }
            if (optionsMenuBtn != null) {
                optionsMenuBtn.performClick();
            }
            return true;
        }

        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!isPrepared) return true;
            // 控制栏有聚焦按钮时，确认键触发该按钮（高亮项点击有效），否则切换播放/暂停
            View focused = getCurrentFocus();
            if (focused != null && focused.isFocusable()
                    && focused.isShown() && hasClickListenersCompat(focused)) {
                focused.performClick();
                return true;
            }
            if (mOkHandler.hasMessages(0)) {
                mOkHandler.removeMessages(0);
                togglePlayPause();
            } else {
                mOkHandler.postDelayed(mOkSingleClick, OK_DOUBLE_CLICK_INTERVAL);
            }
            return true;
        }

        return super.dispatchKeyEvent(event);
    }

    /**
     * View.hasOnClickListeners 是 API 15+ 方法，直接引用会在老平台被 verifier
     * 补丁成运行时异常，统一走反射；API 15 以下返回 false。
     */
    private static boolean hasClickListenersCompat(View v) {
        try {
            java.lang.reflect.Method m = View.class.getMethod("hasOnClickListeners");
            return ((Boolean) m.invoke(v)).booleanValue();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void finish() {
        if (!mExitCleanupDone) {
            mExitCleanupDone = true;
            prepareForExit();
        }
        super.finish();
    }

    private void prepareForExit() {
        flushLegacyPlaybackHistory();
        if (!mKeepPendingSeekForNextActivity) {
            sPendingSeekPosition = 0;
        }
        cancelOpeningPlayback();
        pendingPrepare = false;
        if (mRendererType == RENDERER_TEXTUREVIEW && mVideoSurface != null && mediaPlayer != null
                && isPrepared && mLoadingOverlay == null) {
            // Both views are part of the same window. Retain their last buffers for
            // the exit transition and disconnect the producers only in onStop().
            if (mDanmakuManager != null) mDanmakuManager.pause();
            if (isPlaying || mPlaybackCompleted) {
                try { mediaPlayer.pause(); } catch (Exception ignored) {}
            }
            pauseSplitAudio();
            isPlaying = false;
            if (isPlaybackBenchmark()) Log.i("BiliBench", "player exit retaining composed frame");
            return;
        }
        releasePlaybackForExit();
    }

    private void releasePlaybackForExit() {
        if (isPlaybackBenchmark() && (mediaPlayer != null || mDanmakuManager != null)) {
            Log.i("BiliBench", "player exit releasing playback");
        }
        try {
            if (mediaPlayer != null) {
                if (mRendererType == RENDERER_TEXTUREVIEW && mVideoSurface != null) {
                    mediaPlayer.setSurface(null);
                } else {
                    mediaPlayer.setDisplay(null);
                }
            }
        } catch (Throwable ignored) {
        }
        if (mDanmakuManager != null) {
            try { mDanmakuManager.pause(); } catch (Throwable ignored) {}
            try { mDanmakuManager.release(); } catch (Throwable ignored) {}
            mDanmakuManager = null;
        }
        releasePlayer();
        surfaceReady = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        resetSubtitleTrack(true);
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 9) {
            tv.biliclassic.nfc.NfcSyncHelper.detach(this);
        }
        stopLoadingAnimation();
        handler.removeCallbacks(mRebufferWatchdog);
        if (localProxy != null) {
            localProxy.stop();
            localProxy = null;
        }
if (mDashTsProxy != null) {
    mDashTsProxy.stop();
    mDashTsProxy = null;
}
mDashTsSeekTargetMs = 0L;
mWasPlayingBeforeDashTsSeek = false;
mDashTsSeekThread = null;
        if (mLiveTsProxy != null) {
            mLiveTsProxy.stop();
            mLiveTsProxy = null;
        }
        dismissAllPanels();
        if (mDanmakuManager != null) {
            mDanmakuManager.release();
            mDanmakuManager = null;
        }
        if (batteryView != null) {
            batteryView.release();
            batteryView = null;
        }
        if (mGestureController != null) {
            mGestureController.release();
            mGestureController = null;
        }
        if (mediaSessionHelper != null) {
            mediaSessionHelper.release();
            mediaSessionHelper = null;
        }
        handler.removeCallbacksAndMessages(null);
        if (mQualityManager != null) {
            mQualityManager.release();
            mQualityManager = null;
        }
        releasePlayer();
    }

    private Map<String, String> getProxyHeaders() {
        return PlayerNetworkHeaders.build();
    }

    private void releasePlayer() {
        releasePlayer(true);
    }

    private void releasePlayer(boolean clearState) {
        cancelOpeningPlayback();
        mStartWithOpeningDanmaku = false;
        if (mFileInputStream != null) {
            try {
                mFileInputStream.close();
            } catch (Exception e) {}
            mFileInputStream = null;
        }

        mStartAfterSeek = false;
        mSeekPending = false;
        mQueuedSeekTarget = -1L;
        handler.removeCallbacks(mSeekTimeout);
        handler.removeCallbacks(mInitialSeekTimeout);
        mInitialSeekHold = false;
        mIsDragging = false;
        mRebuffering = false;
        mPausedSeekTarget = -1L;
        mInitialSeekTarget = 0;
        releaseSplitAudio();
        splitAudioEnabled = false;

        if (localProxy != null) {
            localProxy.stop();
            localProxy = null;
        }
if (mDashTsProxy != null) {
    mDashTsProxy.stop();
    mDashTsProxy = null;
}
mDashTsSeekTargetMs = 0L;
mWasPlayingBeforeDashTsSeek = false;
mDashTsSeekThread = null;
        if (mLiveTsProxy != null) {
            mLiveTsProxy.stop();
            mLiveTsProxy = null;
        }

        handler.removeMessages(MSG_UPDATE_PROGRESS);
        handler.removeMessages(MSG_HIDE_CONTROLS);
        handler.removeMessages(MSG_UPDATE_TIME);
        handler.removeMessages(MSG_UPDATE_SUBTITLE);
        mSubtitleSeekUntil = 0;
        mSubtitleCursor = -1;
        mSubtitleBuffering = false;
        showSubtitleCue(-1);

        if (mediaPlayer != null) {
            try {
                if (mRendererType == RENDERER_TEXTUREVIEW && mVideoSurface != null) {
                    mediaPlayer.setSurface(null);
                } else {
                    mediaPlayer.setDisplay(null);
                }
            } catch (Exception e) {}
            // 先 stop 再 reset/release：崩溃/出错后原生解码线程可能还在向 OpenSLES/AudioTrack
            // 喂音频，只调 reset/release（且抛异常被吞掉时）音频会一直放不出去。
            try {
                mediaPlayer.pause();
            } catch (Exception e) {}
            try {
                mediaPlayer.stop();
            } catch (Exception e) {}
            try {
                mediaPlayer.reset();
            } catch (Exception e) {}
            try {
                mediaPlayer.release();
            } catch (Exception e) {}
            mediaPlayer = null;
        }
        if (clearState) {
            isPrepared = false;
            isPlaying = false;
            if (mGestureController != null) mGestureController.setPrepared(false);
        }
    }

    private void cancelOpeningPlayback() {
        OpeningPlayback opening = mOpeningPlayback;
        if (opening == null) return;
        mOpeningPlayback = null;
        handler.removeCallbacks(opening);
        opening.danmaku.cancelOpeningFrame();
    }

    private void updateTopBarForOrientation() {
        boolean portrait = isPortraitLayout();
        if (tvDateTime != null) tvDateTime.setVisibility(portrait ? View.GONE : View.VISIBLE);
        if (tvNetworkStatus != null) tvNetworkStatus.setVisibility(portrait ? View.GONE : View.VISIBLE);
        if (mBatteryView != null) mBatteryView.setVisibility(portrait ? View.GONE : View.VISIBLE);
        if (btnLock != null) {btnLock.setVisibility(portrait ? View.GONE : View.VISIBLE);
        }

        // 竖屏时自动解锁
        if (portrait && playerLocked) {
            unlock();
        }
    }

    private boolean isPortraitLayout() {
        if (getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            return true;
        }
        return autoRotation && portraitRotation
                && getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 旋转后延迟重新应用挖孔模式（等系统完成旋转再设置）
        if (SdkHelper.getSdkInt() >= 28) {
            new android.os.Handler().post(new Runnable() {
                public void run() {
                    try {
                        android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
                        java.lang.reflect.Field f = android.view.WindowManager.LayoutParams.class.getField("layoutInDisplayCutoutMode");
                        f.setInt(attrs, 1);
                        getWindow().setAttributes(attrs);
                    } catch (Exception e) {
                    }
                }
            });
        }
        if (isPrepared) {
            if (mGestureController != null) {
                mGestureController.onOrientationChanged();
            }
            if (mGestureController != null) {
                updateResetScaleButtonVisibility(mGestureController.getCurrentScale());
            }
            if (btnAspectRatio != null) {
                if (isPortraitLayout()) {
                    btnAspectRatio.setVisibility(View.GONE);
                } else {
                    btnAspectRatio.setVisibility(View.VISIBLE);
                }
            }
            updateTopBarForOrientation();
            restartProgressUpdates();
            refreshVideoLayout();
        }
    }
    @Override
    public void startActivity(android.content.Intent intent) {
        try {
            super.startActivity(tv.biliclassic.util.OrientationAlias.wrap(this, intent));
        } catch (android.content.ActivityNotFoundException e) {
            super.startActivity(intent);
        }
    }

    @Override
    public void startActivityForResult(android.content.Intent intent, int requestCode) {
        try {
            super.startActivityForResult(
                    tv.biliclassic.util.OrientationAlias.wrap(this, intent), requestCode);
        } catch (android.content.ActivityNotFoundException e) {
            super.startActivityForResult(intent, requestCode);
        }
    }

}
