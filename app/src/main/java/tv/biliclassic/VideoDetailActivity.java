package tv.biliclassic;

import tv.biliclassic.util.Quality;

import tv.biliclassic.util.DeviceUtil;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.support.v4.app.Fragment;
import android.support.v4.app.FragmentManager;
import android.support.v4.app.FragmentPagerAdapter;
import android.support.v4.view.PagerTabStrip;
import android.support.v4.view.ViewPager;
import android.view.View;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.Window;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import tv.biliclassic.api.BangumiApi;
import tv.biliclassic.api.FavoriteApi;
import tv.biliclassic.api.InteractionApi;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.ReplyHelper;
import tv.biliclassic.api.ReplyApi;
import tv.biliclassic.api.VideoInfoApi;
import tv.biliclassic.download.VideoDownloadService;
import tv.biliclassic.download.DownloadPathUtil;
import tv.biliclassic.download.VideoDownloadEnvironment;
import tv.biliclassic.util.BroadcastConstants;
import tv.biliclassic.model.FavoriteFolder;
import tv.biliclassic.model.VideoInfo;
import tv.biliclassic.util.PermissionUtil;
import tv.biliclassic.util.DialogUtil;
import tv.biliclassic.util.LocalFavoriteStore;
import tv.biliclassic.util.KeyBindingUtil;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.biliclassic.util.UiSkin;

public class VideoDetailActivity extends BaseActivity {

    private ViewPager viewPager;
    private long aid;
    private String bvid;
    private VideoDetailFragment videoDetailFragment;
    private boolean fragmentReady = false;
    private boolean mDestroyed = false;
    private long mResolvedAidFromBvid = 0L;
    private TextView tvAvid;
    private Handler cleanupHandler = new Handler();
    private boolean isCleaned = false;
    private int currentPagePosition = 0;

    // 番剧相关
    private boolean isBangumi = false;
    private long epid = -1;
    private long mBangumiMediaId = 0;
    private boolean fromBangumi = false;
    private boolean mOfflineMode;
    private int mStartPart = 0;
    private boolean mAutoPlay = false;
    private boolean mBenchmarkPreroll = false;
    private int mNfcResumePosition = 0;
    private BangumiPagerAdapter mBangumiAdapter;

    // 下载对话框数据
    private List<VideoDetailFragment.VideoPage> mPages;
    private boolean[] mPageChecked;
    private int mSelectedQuality = Quality.Q720P;
    private String mSelectedQualityName = "";
    private Dialog mDownloadDialog;

    // 收藏相关
    private boolean mIsFavorited = false;
    private ImageView btnFavorite;
    private boolean mIsFavoriteLoading = false;
    private boolean mIsFavoriteUpdating = false;
    private boolean mIsDeleteDialogShowing = false;
    private boolean mIsPausingForTransient = false;

    public void setPausingForTransient(boolean pausing) {
        mIsPausingForTransient = pausing;
    }

    // 评论相关
    private ImageView btnComment;
    private ArrayList<String> pendingImageDataList = new ArrayList<String>();
    private static final int MAX_COMMENT_IMAGES = 9;
    private TextView dialogImageBtn = null;
    private static final int REQUEST_PICK_COMMENT_IMAGE = 2001;

    // ===== 焦点光标系统 =====
    // 视频详情页按键交互模型（Nokia 功能机范式）：
    //   方向键循环：返回 → 播放 → UP主 → 标签 → 分P（内容区操作）；
    //   菜单键：呼出"操作菜单"（下载/评论/收藏/分享/三连）；
    //   返回键：返回（finish）；
    //   确认键：触发当前焦点项（标签→列表对话框；分P→进入分P浏览模式）；
    // 通过 dispatchKeyEvent 在事件分发给 ViewPager/View 树之前处理。
    private final java.util.List<View> mFocusableViews = new java.util.ArrayList<View>();
    private final java.util.HashMap<View, Drawable> mOriginalBackgrounds =
            new java.util.HashMap<View, Drawable>();
    private int mFocusIndex = -1;
    private boolean mPartBrowsing = false; // 分P浏览模式
    // 是否已用遥控器按键导航过（触屏用户未按键时不高亮任何焦点项，避免按钮外观被改写）
    private boolean mKeyNavActive = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mDestroyed = false;
        setContentView(R.layout.activity_video_detail);
        initRoundTitleBar();

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        // bilibili 图标：点击返回（与搜索页/个人空间一致的粉色点击特效）
        View logoContainer = findViewById(R.id.logo_container);
        if (logoContainer != null) {
            logoContainer.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }

        mOfflineMode = getIntent().getBooleanExtra("offline_mode", false);
        fromBangumi = getIntent().getBooleanExtra("from_bangumi", false);
        mStartPart = getIntent().getIntExtra("p", 0);
        mAutoPlay = getIntent().getBooleanExtra("autoplay", false);
        mBenchmarkPreroll = getIntent().getBooleanExtra("bili_bench_preroll", false);
        mNfcResumePosition = getIntent().getIntExtra("resume_position", 0);

        PagerTabStrip tabStrip = (PagerTabStrip) findViewById(R.id.pager_tab_strip);
        if (tabStrip != null) {
            tabStrip.setTabIndicatorColor(0xFFFF9FC5);
            tabStrip.setBackgroundResource(R.drawable.tab_background);
            tabStrip.setTextColor(0xFFFFFFFF);
            applyTabTextSize(tabStrip);
        }

        Intent intent = getIntent();
        Uri data = intent.getData();

        aid = 0L;
        bvid = null;

        if (data != null) {
            parseExternalUri(data);
        } else {
            aid = intent.getLongExtra("aid", 0L);
            bvid = intent.getStringExtra("bvid");
        }

        // 搜索番剧结果：直接用 season_id 打开番剧 Fragment（无需 aid）
        long bangumiSeasonId = intent.getLongExtra("bangumi_season_id", 0);

        if (aid == 0L && (bvid == null || bvid.length() == 0) && bangumiSeasonId <= 0) {
            Toast.makeText(this, this.getString(R.string.invalid_video_args), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (aid == 0L && bvid != null && bvid.length() > 0) {
            final String fBvid = bvid;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final long resolved = FavoriteApi.getAidByBvid(fBvid);
                        if (resolved != 0L) {
                            mResolvedAidFromBvid = resolved;
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }).start();
        }

        tvAvid = (TextView) findViewById(R.id.tv_avid);
        updateAvidDisplay();

        tvAvid.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                copyAvidToClipboard();
                return true;
            }
        });

        // 搜索番剧结果进入：直接显示番剧详情 Fragment + 评论（两个 Tab）
        if (bangumiSeasonId > 0) {
            isBangumi = true;
            mBangumiMediaId = bangumiSeasonId;
            String bangumiTitle = intent.getStringExtra("bangumi_title");
            if (bangumiTitle != null && bangumiTitle.length() > 0) {
                tvAvid.setText(bangumiTitle);
            } else {
                tvAvid.setText(getString(R.string.bangumi_detail));
            }
            initBottomButtons();
            initBangumiView();
            return;
        }

        // 从番剧分集点击进入（两个 Tab：视频详情 + 评论，显示 AV 号）
        long bangumiMediaId = intent.getLongExtra("bangumi_media_id", 0);
        if (bangumiMediaId > 0) {
            isBangumi = false;
            mBangumiMediaId = bangumiMediaId;

            viewPager = (ViewPager) findViewById(R.id.viewpager);
            safeSetAdapter(new TwoTabPagerAdapter(getSupportFragmentManager()));
            viewPager.setOffscreenPageLimit(1);
            viewPager.setOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
                @Override
                public void onPageSelected(int position) {
                    currentPagePosition = position;
                }
            });

            // 初始化底部按钮
            initBottomButtons();

            return;
        }

        // 外部点击番剧进入（番剧详情页 + 评论，显示番剧名称）
        if (!mOfflineMode && (aid != 0 || (bvid != null && bvid.length() > 0))) {
            if (fromBangumi) {
                isBangumi = true;

                // 已知是番剧：直接出番剧布局（mediaId 暂缺，先显示空壳），
                // 拿到真实 mediaId 后由 fetchBangumiInfoFromAid 补载，避免先闪一下普通视频占位。
                String bangumiTitle = intent.getStringExtra("bangumi_title");
                if (bangumiTitle != null && bangumiTitle.length() > 0) {
                    tvAvid.setText(bangumiTitle);
                } else {
                    tvAvid.setText(getString(R.string.bangumi_detail));
                }
                initBottomButtons();
                initBangumiView();
                fetchBangumiInfoFromAid(aid);
                return;
            }
            // 无法预知是否为番剧：先出普通布局（占位封面），checkAndSetup 完成后按结果切换适配器
            updateAvidDisplay();
            initBottomButtons();
            initNormalVideo();
            checkAndSetup();
            return;
        }

        // 普通视频（离线模式）
        updateAvidDisplay();
        initNormalVideo();
        initBottomButtons();
    }

    private void fetchBangumiInfoFromAid(final long aid) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    VideoInfo info = VideoInfoApi.getVideoInfo(aid);
                    if (info != null && info.epid > 0) {
                        epid = info.epid;
                        BangumiApi.SeasonInfo seasonInfo = BangumiApi.getSeasonInfoFromEpid(epid);
                        Log.d("Bangumi", "aid=" + aid + ", epid=" + epid +
                                ", seasonId=" + (seasonInfo != null ? seasonInfo.seasonId : 0) +
                                ", mediaId=" + (seasonInfo != null ? seasonInfo.mediaId : 0));

                        if (seasonInfo != null && seasonInfo.seasonId > 0) {
                            mBangumiMediaId = seasonInfo.seasonId;
                            final tv.biliclassic.model.Bangumi bangumi = BangumiApi.getBangumi(seasonInfo.seasonId);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (bangumi != null && bangumi.info != null) {
                                        tvAvid.setText(bangumi.info.title);
                                        // 若已是番剧布局（from_bangumi 先建的占位），只补载；否则切换适配器
                                        if (mBangumiAdapter != null && mBangumiAdapter.mFragment != null
                                                && viewPager != null
                                                && viewPager.getAdapter() == mBangumiAdapter) {
                                            mBangumiAdapter.mFragment.setMediaIdAndLoad(mBangumiMediaId);
                                        } else {
                                            initBangumiView();
                                        }
                                        return;
                                    }
                                    isBangumi = false;
                                    updateAvidDisplay();
                                    initNormalVideo();
                                }
                            });
                        } else {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    isBangumi = false;
                                    updateAvidDisplay();
                                    initNormalVideo();
                                }
                            });
                        }
                    } else {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                isBangumi = false;
                                updateAvidDisplay();
                                initNormalVideo();
                            }
                        });
                    }
                } catch (final Exception e) {
                    e.printStackTrace();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            isBangumi = false;
                            updateAvidDisplay();
                            initNormalVideo();
                        }
                    });
                }
            }
        }).start();
    }

    private void checkAndSetup() {
        final long finalAid = aid;
        final String finalBvid = bvid;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    VideoInfo info;
                    if (finalAid != 0) {
                        info = VideoInfoApi.getVideoInfo(finalAid);
                    } else {
                        info = VideoInfoApi.getVideoInfo(finalBvid);
                    }

                    if (info == null) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                isBangumi = false;
                                updateAvidDisplay();
                                initNormalVideo();
                            }
                        });
                        return;
                    }

                    final VideoInfo finalInfo = info;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (finalInfo.epid > 0) {
                                isBangumi = true;
                                tvAvid.setText(finalInfo.title != null ? finalInfo.title : getString(R.string.videodetail_tab_bangumi));
                                fetchBangumiInfoFromAid(finalInfo.aid);
                            } else {
                                isBangumi = false;
                                updateAvidDisplay();
                                initNormalVideo();
                            }
                        }
                    });

                } catch (final Exception e) {
                    e.printStackTrace();
                }
            }
        }).start();
    }

    // 番剧视图（只有两个 Tab：番剧详情 + 评论）
    private void initBangumiView() {
        if (isDead()) return;
        PagerTabStrip tabStrip = (PagerTabStrip) findViewById(R.id.pager_tab_strip);
        if (tabStrip != null) {
            tabStrip.setTabIndicatorColor(0xFFFF9FC5);
            tabStrip.setBackgroundResource(R.drawable.tab_background);
            tabStrip.setTextColor(0xFFFFFFFF);
            applyTabTextSize(tabStrip);
        }

        viewPager = (ViewPager) findViewById(R.id.viewpager);
        // 幂等：番剧布局已在位时复用（onCreate 占位 → fetchBangumiInfoFromAid
        // 补载），避免二次 setAdapter 销毁重建 Fragment 导致闪烁
        if (viewPager.getAdapter() instanceof BangumiPagerAdapter) {
            return;
        }
        mBangumiAdapter = new BangumiPagerAdapter(getSupportFragmentManager());
        safeSetAdapter(mBangumiAdapter);
        viewPager.setOffscreenPageLimit(1);

        viewPager.setOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                currentPagePosition = position;
            }
        });

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    /**
     * 手表（小屏）适配：固定 PagerTabStrip 高度 + 缩小 padding，让背景随文字变小；
     * 手机上保持原生 wrap_content 行为。
     */
    private void applyTabTextSize(PagerTabStrip tabStrip) {
        float screenWidthDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        if (screenWidthDp > 200) {
            return;
        }
        try {
            android.widget.FrameLayout.LayoutParams lp =
                    (android.widget.FrameLayout.LayoutParams) tabStrip.getLayoutParams();
            lp.height = (int) getResources().getDimension(R.dimen.main_tab_bar_height);
            tabStrip.setLayoutParams(lp);
            // 文字垂直居中，固定高度 TAB 栏内上下空隙均匀
            tabStrip.setGravity(android.view.Gravity.CENTER_VERTICAL);
            try {
                java.lang.reflect.Field minPadField =
                        android.support.v4.view.PagerTabStrip.class.getDeclaredField("mMinPaddingBottom");
                minPadField.setAccessible(true);
                int minPad = (int) (getResources().getDisplayMetrics().density * 2.0f + 0.5f);
                minPadField.setInt(tabStrip, minPad);
            } catch (Throwable t) {
            }
            tabStrip.setPadding(0, 0, 0, 0);
            tabStrip.requestLayout();
            tabStrip.invalidate();
        } catch (Throwable t) {
        }
    }

    // 普通视频视图（三个 Tab）
    private void initNormalVideo() {
        if (isDead()) return;
        viewPager = (ViewPager) findViewById(R.id.viewpager);
        // 幂等：普通布局已在位时直接复用，不重建 adapter。
        // onCreate 先建普通布局再 checkAndSetup，若结果仍是普通视频，
        // 第二次调用若再 setAdapter 会销毁全部 Fragment 重建（闪烁根因）
        if (viewPager.getAdapter() instanceof VideoDetailPagerAdapter) {
            return;
        }
        safeSetAdapter(new VideoDetailPagerAdapter(getSupportFragmentManager()));
        viewPager.setOffscreenPageLimit(mOfflineMode ? 1 : 1);

        viewPager.setOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                currentPagePosition = position;
            }
        });

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    /**
     * 安全地给 ViewPager 设置 adapter：
     * 1. 设置前先释放全局图片缓存，为 inflate fragment 布局腾出外部堆空间（Android 2.x 上 bitmap 常驻外部堆）；
     * 2. inflate 时若 OOM（InflateException/OOM），释放缓存后重试一次。
     */
    /** 页面是否已结束/销毁（异步回调里避免在已结束的页面上建 fragment/adapter 而崩溃） */
    private boolean isDead() {
        if (mDestroyed || isFinishing()) return true;
        // isDestroyed() 是 API 17+，直接引用会让 Android 1.5 的校验器拒载整类（VerifyError），
        // 必须走反射：低版本抛 NoSuchMethodException 时按"未销毁"处理
        try {
            Object r = android.app.Activity.class.getMethod("isDestroyed").invoke(this);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
        }
        return false;
    }

    private void safeSetAdapter(final android.support.v4.view.PagerAdapter adapter) {
        if (viewPager == null) return;
        // 「点开视频后马上退出」时后台线程可能仍在回调里设置 adapter；页面已结束时跳过，
        // 否则 commit fragment 会抛 IllegalStateException(after onSaveInstanceState) 而崩溃
        if (isDead()) return;
        try {
            // 仅在内存紧张时才释放全局图片缓存；
            // 平时保留，让从推荐/搜索/相关视频/收藏等页面进入时封面直接命中内存，不再重新下载。
            if (tv.biliclassic.util.GlobalImageCache.isMemoryLow()) {
                tv.biliclassic.util.GlobalImageCache.getInstance().releaseMemory();
            }
        } catch (Throwable t) {
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                viewPager.setAdapter(adapter);
                return;
            } catch (OutOfMemoryError e) {
                tv.biliclassic.util.GlobalImageCache.getInstance().releaseMemory();
                System.gc();
            } catch (android.view.InflateException e) {
                tv.biliclassic.util.GlobalImageCache.getInstance().releaseMemory();
                System.gc();
            } catch (Throwable e) {
                android.util.Log.e("VideoDetail", "设置ViewPager adapter失败: " + e.getMessage());
                if (attempt == 1) return;
                tv.biliclassic.util.GlobalImageCache.getInstance().releaseMemory();
                System.gc();
            }
        }
    }

    // 初始化底部四个shit按钮
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showInteractionMenu();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void addFocusable(View v) {
        if (v == null) {
            return;
        }
        v.setFocusable(true);
        // 触屏用户不设置可触摸焦点：焦点系统是自绘光标（mFocusIndex+高亮），不依赖真实焦点；
        // 若按钮 focusableInTouchMode，在 ScrollView 内第一次点击会被焦点获取吞掉、第二次才触发 onClick
        if (mKeyNavActive) {
            v.setFocusableInTouchMode(true);
        }
        mFocusableViews.add(v);
    }

    public void rebuildFocusableViews() {
        mFocusableViews.clear();
        mOriginalBackgrounds.clear();

        // 焦点列表：播放 → UP主 → 标签 → 分P
        // 返回由 BACK / 返回键，不占用焦点项

        // 1. 播放按钮（fragment 中的核心操作）
        View btnPlay = findViewById(R.id.btn_play);
        addFocusable(btnPlay);

        // 2. UP主（有文本才可聚焦，点击跳 UP 主页）
        TextView upName = (TextView) findViewById(R.id.tv_up_name_new);
        if (upName != null && upName.getText() != null
                && upName.getText().length() > 0) {
            addFocusable(upName);
        }

        // 3. 标签区（有标签才可聚焦，确认键弹标签列表）
        View tags = findViewById(R.id.tags_container);
        if (videoDetailFragment != null
                && videoDetailFragment.getValidTags() != null
                && videoDetailFragment.getValidTags().size() > 0) {
            addFocusable(tags);
        }

        // 4. 分P列表（有分P才可聚焦，确认键进入分P浏览）
        View parts = findViewById(R.id.lv_parts);
        if (videoDetailFragment != null
                && videoDetailFragment.getPartCount() > 0) {
            addFocusable(parts);
        }

        // 默认焦点：优先定位到播放按钮（最重要），否则第一个
        int target = -1;
        if (btnPlay != null) {
            target = mFocusableViews.indexOf(btnPlay);
        }
        if (target < 0 && !mFocusableViews.isEmpty()) {
            target = 0;
        }
        mFocusIndex = target;
        applyFocusHighlight();
        // 仅按键导航激活时才滚动到焦点视图；触屏用户不滚动，避免数据加载后自动平滑滚动
        if (mKeyNavActive) {
            ensureFocusVisible(getCurrentFocusView());
        }
    }

    private View getCurrentFocusView() {
        if (mFocusIndex >= 0 && mFocusIndex < mFocusableViews.size()) {
            return mFocusableViews.get(mFocusIndex);
        }
        return null;
    }

    private void moveFocus(int delta) {
        int n = mFocusableViews.size();
        if (n == 0) {
            return;
        }
        int cur = mFocusIndex < 0 ? 0 : mFocusIndex;
        int next = cur + delta;
        if (next < 0) {
            // 顶部边界：不循环到底部，而是滚动到 ScrollView 顶部（封面标题可见），
            // 焦点保持当前（播放按钮），让用户可以"回到顶部"看到封面。
            scrollToTop();
            return;
        }
        if (next >= n) {
            // 底部边界：滚动到 ScrollView 底部，焦点保持当前
            scrollToBottom();
            return;
        }
        if (next == cur) {
            return;
        }
        mFocusIndex = next;
        applyFocusHighlight();
        ensureFocusVisible(getCurrentFocusView());
        vibrateFeedback();
    }

    private void scrollToTop() {
        ScrollView sv = videoDetailFragment != null
                ? videoDetailFragment.getScrollView() : null;
        if (sv != null) {
            sv.smoothScrollTo(0, 0);
        }
    }

    private void scrollToBottom() {
        ScrollView sv = videoDetailFragment != null
                ? videoDetailFragment.getScrollView() : null;
        if (sv != null && sv.getChildCount() > 0) {
            View content = sv.getChildAt(0);
            int bottom = content.getHeight() - sv.getHeight();
            if (bottom < 0) {
                bottom = 0;
            }
            sv.smoothScrollTo(0, bottom);
        }
    }

    /**
     * 让焦点 view 在 ScrollView 内可见：焦点移动时联动滚动画面，
     * 避免光标跑到屏幕外看不见。
     */
    private void ensureFocusVisible(View v) {
        if (v == null) {
            return;
        }
        ScrollView sv = null;
        if (videoDetailFragment != null) {
            sv = videoDetailFragment.getScrollView();
        }
        if (sv == null) {
            return;
        }
        // 累加父级 getTop 得到 v 相对 ScrollView 内容顶部的 y
        int top = 0;
        View cur = v;
        while (cur != null && cur != sv) {
            top += cur.getTop();
            cur = (View) cur.getParent();
        }
        if (cur == null) {
            // 不在 ScrollView 内（如顶栏元素），无需滚动
            return;
        }
        int bottom = top + v.getHeight();
        int scrollY = sv.getScrollY();
        int height = sv.getHeight();
        int target = scrollY;
        if (top < scrollY) {
            // 焦点在可视区上方：向上滚
            target = Math.max(0, top - 20);
        } else if (bottom > scrollY + height) {
            // 焦点在可视区下方：向下滚
            target = bottom - height + 20;
        }
        if (target != scrollY) {
            sv.smoothScrollTo(0, target);
        }
    }

    // 焦点高亮颜色：深红（与播放按钮浅粉色 #D86DA5 对比强烈，选中状态一目了然）
    private static final int FOCUS_COLOR = 0xFF8A1E48;

    private void applyFocusHighlight() {
        // 触屏用户未按键时不做任何样式修改，避免默认高亮第一项/改写按钮外观
        if (!mKeyNavActive) {
            return;
        }
        int n = mFocusableViews.size();
        for (int i = 0; i < n; i++) {
            View v = mFocusableViews.get(i);
            if (v == null) {
                continue;
            }
            if (i == mFocusIndex) {
                // 保存原 background（仅保存一次）
                if (!mOriginalBackgrounds.containsKey(v)) {
                    mOriginalBackgrounds.put(v, v.getBackground());
                }
                // 选中效果：
                // 播放按钮本身是粉色 #D86DA5，选中时保持粉色不变，
                // 仅加粗文字 + 白色光晕表示选中（不再替换为深红高亮色）。
                // 其他焦点项叠加深红色粗边框（同圆角）作为选中标识。
                int corner = DeviceUtil.dpToPx(2);
                Drawable bg = v.getBackground();
                if (v.getId() == R.id.btn_play) {
                    try {
                        Button b = (Button) v;
                        b.setTypeface(null, android.graphics.Typeface.BOLD);
                        b.getPaint().setShadowLayer(8, 0, 0, 0xFFFFFFFF);
                        b.invalidate();
                    } catch (Exception e) {
                        // 忽略样式异常
                    }
                    v.setBackgroundDrawable(bg);
                } else {
                    // 叠加深红色粗边框（与播放按钮同圆角）
                    GradientDrawable border = new GradientDrawable();
                    border.setShape(GradientDrawable.RECTANGLE);
                    border.setCornerRadius(corner);
                    border.setStroke(DeviceUtil.dpToPx(5), FOCUS_COLOR);
                    border.setColor(0x00000000);
                    v.setBackgroundDrawable(border);
                }
            } else {
                // 恢复播放按钮文字样式（常规字重、无阴影）
                if (v.getId() == R.id.btn_play) {
                    try {
                        Button b = (Button) v;
                        b.setTypeface(null, android.graphics.Typeface.NORMAL);
                        b.getPaint().setShadowLayer(0, 0, 0, 0);
                        b.invalidate();
                    } catch (Exception e) {
                        // 忽略样式异常
                    }
                }
                // 恢复原 background（仅恢复被高亮覆盖过的；从未选中的项保持初始背景）
                if (mOriginalBackgrounds.containsKey(v)) {
                    v.setBackgroundDrawable(mOriginalBackgrounds.get(v));
                }
            }
        }
    }

    // 焦点移动 / 确认时的短震动反馈，让按键手机有"到选中"手感。
    // 统一走 HapticFeedback（受"触感反馈"开关控制）。
    private void vibrateFeedback() {
        tv.biliclassic.util.HapticFeedback.vibrateLight(this);
    }

    /**
     * 确认键触发当前焦点项：标签→弹标签列表；分P→进入分P浏览；其余→performClick。
     */
    private void triggerFocus() {
        if (mFocusIndex < 0 || mFocusIndex >= mFocusableViews.size()) {
            return;
        }
        View v = mFocusableViews.get(mFocusIndex);
        if (v == null) {
            return;
        }
        vibrateFeedback();
        int id = v.getId();
        if (id == R.id.tags_container) {
            showTagChoiceDialog();
        } else if (id == R.id.lv_parts) {
            enterPartBrowsing();
        } else {
            v.performClick();
        }
    }

    /**
     * 菜单键：呼出操作菜单（下载/评论/收藏/分享/三连）。
     * 由 AlertDialog.setItems，Android 系统原生支持方向键/确认键导航。
     */
    private void showLocalFavoriteDialog() {
        final long finalAid = getCorrectAid();
        if (finalAid <= 0L) {
            Toast.makeText(this, getString(R.string.load_video_info_failed),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final List<FavoriteFolder> folders = LocalFavoriteStore.getFolders();
        String[] items = new String[folders.size() + 1];
        for (int i = 0; i < folders.size(); i++) {
            items[i] = folders.get(i).name;
        }
        items[folders.size()] = getString(R.string.fav_create_folder);

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(
                DialogUtil.wrap(this)))
                .setTitle(getString(R.string.local_favorite_title))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == folders.size()) {
                            showCreateLocalFolderDialog();
                            return;
                        }
                        addLocalFavoriteToFolder(finalAid, folders.get(which).fid);
                    }
                })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    private void showCreateLocalFolderDialog() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint(R.string.common_favorite_folder_name);
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(
                DialogUtil.wrap(this)))
                .setTitle(R.string.fav_create_folder)
                .setView(input)
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                String name = input.getText().toString().trim();
                                if (name.length() == 0) return;
                                long folder = LocalFavoriteStore.createFolder(name);
                                addLocalFavoriteToFolder(getCorrectAid(), folder);
                            }
                        })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    private void addLocalFavoriteToFolder(final long aid, final long folder) {
        final long cid = getCurrentCid();
        String title = getCurrentTitle();
        String cover = getCurrentCover();
        String up = getCurrentUp();
        if (title.length() > 0 && cover.length() > 0) {
            saveLocalFavorite(aid, cid, title, cover, up, folder);
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                String title = getCurrentTitle();
                String cover = getCurrentCover();
                String up = getCurrentUp();
                try {
                    VideoInfo info = VideoInfoApi.getVideoInfo(aid);
                    if (info != null) {
                        if (info.title != null && info.title.length() > 0) title = info.title;
                        if (info.cover != null && info.cover.length() > 0) cover = info.cover;
                        if (info.staff != null && info.staff.size() > 0
                                && info.staff.get(0).name != null) {
                            up = info.staff.get(0).name;
                        }
                    }
                } catch (Throwable ignored) {
                }
                final String finalTitle = title;
                final String finalCover = cover;
                final String finalUp = up;
                runOnUiThread(new Runnable() {
                    public void run() {
                        saveLocalFavorite(aid, cid, finalTitle, finalCover,
                                finalUp, folder);
                    }
                });
            }
        }, "LocalFavoriteInfo").start();
    }

    private void saveLocalFavorite(long aid, long cid, String title, String cover,
                                   String up, long folder) {
        boolean added = LocalFavoriteStore.toggleInFolder(
                aid, cid, title, cover, up, folder);
        Toast.makeText(this, added ? R.string.local_favorite_added
                : R.string.local_favorite_removed, Toast.LENGTH_SHORT).show();
        sendBroadcast(new Intent(BroadcastConstants.ACTION_FAVORITE_CHANGED));
    }

    private long getCurrentCid() {
        VideoInfo info = videoDetailFragment == null ? null : videoDetailFragment.videoInfo;
        if (info == null || info.cids == null || videoDetailFragment == null) {
            return 0;
        }
        int part = videoDetailFragment.getCurrentPartIndex();
        return part >= 0 && part < info.cids.size() ? info.cids.get(part) : 0;
    }

    private String getCurrentTitle() {
        VideoInfo info = videoDetailFragment == null ? null : videoDetailFragment.videoInfo;
        return info == null || info.title == null ? "" : info.title;
    }

    private String getCurrentCover() {
        VideoInfo info = videoDetailFragment == null ? null : videoDetailFragment.videoInfo;
        return info == null || info.cover == null ? "" : info.cover;
    }

    private String getCurrentUp() {
        VideoInfo info = videoDetailFragment == null ? null : videoDetailFragment.videoInfo;
        if (info == null || info.staff == null || info.staff.size() == 0) return "";
        return info.staff.get(0).name == null ? "" : info.staff.get(0).name;
    }

    private void showActionMenu() {
        View anchor = findViewById(R.id.btn_title_more);
        if (anchor != null) {
            showOverflowMenu(anchor);
            return;
        }
        final String[] items = {
                getString(R.string.videodetail_download),
                getString(R.string.videodetail_tab_comment),
                getString(R.string.videodetail_favorite),
                getString(R.string.videodetail_share),
                getString(R.string.videodetail_triple),
                getString(R.string.videodetail_copy_title),
                getString(R.string.videodetail_view_cover)
        };
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.videodetail_action_menu))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showDownloadChoiceDialog();
                        } else if (which == 1) {
                            showSendCommentDialog();
                        } else if (which == 2) {
                            showFavoriteDialog();
                        } else if (which == 3) {
                            shareVideo();
                        } else if (which == 4) {
                            showInteractionMenu();
                        } else if (which == 5) {
                            copyCurrentTitleToClipboard();
                        } else if (which == 6) {
                            openCurrentCover();
                        }
                    }
                })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    /**
     * 在右上「更多」菜单的「播放历史」下面，单独插入「稍后再看」。
     */
    @Override
    protected boolean includeDefaultOverflowMenu() {
        return false;
    }

    @Override
    protected int onAppendOverflowItems(int[] ids, String[] titles, int n) {
        if (ids == null || titles == null || ids.length - n < 6) return n;
        ids[n] = R.id.menu_login_logout;
        titles[n++] = "登录/注销";
        ids[n] = R.id.menu_favorite_list;
        titles[n++] = "我的收藏";
        ids[n] = R.id.menu_video_history_list;
        titles[n++] = "播放历史";
        ids[n] = R.id.menu_watch_later;
        titles[n++] = getString(R.string.fav_tab_watch_later);
        ids[n] = R.id.menu_listen_audio;
        titles[n++] = getString(R.string.player_listen_audio);
        ids[n] = R.id.menu_preferences;
        titles[n++] = "设置";
        return n;
    }

    @Override
    protected int onInsertOverflowItems(int[] ids, String[] titles, int n) {
        for (int i = 0; i < n; i++) {
            if (ids[i] == R.id.menu_video_history_list && n < ids.length) {
                for (int j = n; j > i + 1; j--) {
                    ids[j] = ids[j - 1];
                    titles[j] = titles[j - 1];
                }
                ids[i + 1] = R.id.menu_watch_later;
                titles[i + 1] = getString(R.string.fav_tab_watch_later);
                n++;
                break;
            }
        }
        return n;
    }

    @Override
    protected void onMenuAction(int id) {
        if (id == R.id.menu_watch_later) {
            toggleWatchLater();
            return;
        }
        if (id == R.id.menu_listen_audio) {
            listenVideo();
            return;
        }
        super.onMenuAction(id);
    }

    private void listenVideo() {
        final VideoDetailFragment fragment = videoDetailFragment;
        if (fragment == null || fragment.videoInfo == null) {
            Toast.makeText(this, getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        final VideoInfo info = fragment.videoInfo;
        final int part = fragment.getCurrentPartIndex();
        final long cid = getCurrentCid();
        if (cid <= 0) {
            Toast.makeText(this, getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        String title = getCurrentTitle();
        List<VideoDetailFragment.VideoPage> pages = fragment.getVideoPages();
        if (pages != null && part >= 0 && part < pages.size()
                && pages.get(part).title != null && pages.get(part).title.length() > 0) {
            title = pages.get(part).title;
        }
        final String audioTitle = title;
        if (mOfflineMode) {
            java.io.File file = new VideoDownloadEnvironment(getDownloadDir(), info.aid, part + 1)
                    .getVideoFile();
            if (file != null && file.exists() && file.length() > 0) {
                launchAudio(Uri.fromFile(file).toString(), null, 0, audioTitle, 0);
            } else {
                Toast.makeText(this, getString(R.string.cached_file_missing), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                tv.biliclassic.model.PlayerData data = info.toPlayerData(part);
                data.aid = getCorrectAid();
                data.cid = cid;
                data.bvid = info.bvid;
                data.type = tv.biliclassic.model.PlayerData.TYPE_VIDEO;
                data.qn = mSelectedQuality;
                String result = null;
                int start = 0;
                try {
                    tv.biliclassic.api.PlayerApi.getVideo(data, false, true);
                    result = data.audioUrl;
                    if (data.cidHistory == cid && data.progress > 0) start = data.progress;
                } catch (Throwable ignored) {
                }
                final String url = result;
                final String dataVideo = data.videoUrl;
                final long dataDuration = data.durationMs;
                final int position = start;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (url != null && url.length() > 0) {
                            launchAudio(url, dataVideo, dataDuration, audioTitle, position);
                        } else {
                            Toast.makeText(VideoDetailActivity.this,
                                    "无法获取音频", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void launchAudio(String url, String videoUrl, long durationMs, String title, int position) {
        Intent intent = new Intent(this, tv.biliclassic.player.AudioPlayerActivity.class);
        intent.putExtra("audio_url", url);
        if (videoUrl != null && videoUrl.length() > 0) {
            intent.putExtra("video_url", videoUrl);
            intent.putExtra("duration_ms", durationMs);
        }
        intent.putExtra("title", title);
        intent.putExtra("agent", tv.biliclassic.util.NetWorkUtil.USER_AGENT_WEB);
        intent.putExtra("referer", "https://www.bilibili.com/");
        String cookie = tv.biliclassic.util.CookieGenerator.getCookieString(true);
        if (cookie != null && cookie.length() > 0) intent.putExtra("cookie", cookie);
        intent.putExtra("start_position", position);
        startActivity(intent);
    }

    /** 稍后再看：不在列表里就加入，已在列表里就移除。 */
    private void toggleWatchLater() {
        final String targetBvid = bvid;
        final long targetAid = aid != 0 ? aid : mResolvedAidFromBvid;
        if (targetAid == 0 && (targetBvid == null || targetBvid.length() == 0)) {
            Toast.makeText(this, getString(R.string.invalid_video_args), Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean removed;
                try {
                    long a = targetAid;
                    if (a == 0 && targetBvid != null && targetBvid.length() > 0) {
                        a = tv.biliclassic.api.FavoriteApi.getAidByBvid(targetBvid);
                    }
                    if (a == 0) {
                        toastWatchLater(getString(R.string.invalid_video_args));
                        return;
                    }
                    java.util.List<tv.biliclassic.model.VideoCard> list =
                            new java.util.ArrayList<tv.biliclassic.model.VideoCard>();
                    tv.biliclassic.api.WatchLaterApi.getWatchLaterList(list);
                    boolean exists = false;
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).aid == a) {
                            exists = true;
                            break;
                        }
                    }
                    if (exists) {
                        tv.biliclassic.api.WatchLaterApi.delete(a);
                        removed = true;
                    } else {
                        tv.biliclassic.api.WatchLaterApi.add(a);
                        removed = false;
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    toastWatchLater(getString(R.string.load_video_info_failed));
                    return;
                }
                toastWatchLater(getString(removed
                        ? R.string.watch_later_removed
                        : R.string.watch_later_added));
            }
        }).start();
    }

    private void toastWatchLater(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(VideoDetailActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    /**
     * 标签焦点项确认：弹标签列表对话框（系统原生按键导航）。
     */
    private void showTagChoiceDialog() {
        if (videoDetailFragment == null) {
            return;
        }
        java.util.ArrayList<String> tags = videoDetailFragment.getValidTags();
        if (tags == null || tags.size() == 0) {
            Toast.makeText(this, getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] arr = new String[tags.size()];
        for (int i = 0; i < tags.size(); i++) {
            arr[i] = tags.get(i);
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.videodetail_tag_choice))
                .setItems(arr, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (videoDetailFragment != null) {
                            videoDetailFragment.searchTag(arr[which]);
                        }
                    }
                })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    // ===== 分P浏览模式 =====
    // 焦点在"分P列表"上按确认键进入：上下方向键翻分P（选中高亮），
    // 确认键播放当前分P，菜单/返回键或 BACK 退出浏览回到内容区焦点。
    private void enterPartBrowsing() {
        if (videoDetailFragment == null || videoDetailFragment.getPartCount() <= 0) {
            return;
        }
        mPartBrowsing = true;
        // 高亮分P列表容器
        View parts = findViewById(R.id.lv_parts);
        if (parts != null) {
            if (!mOriginalBackgrounds.containsKey(parts)) {
                mOriginalBackgrounds.put(parts, parts.getBackground());
            }
            parts.setBackgroundResource(R.drawable.focus_overlay);
            if (parts instanceof android.widget.ListView) {
                ((android.widget.ListView) parts).setSelector(
                        tv.biliclassic.metro.MetroTheme.isNight()
                                ? R.drawable.focus_outline_transparent
                                : R.drawable.focus_solid_pink);
                ((android.widget.ListView) parts).setDrawSelectorOnTop(true);
            }
        }
        videoDetailFragment.selectPart(videoDetailFragment.getCurrentPartIndex());
    }

    private void movePart(int delta) {
        if (videoDetailFragment == null) {
            return;
        }
        int total = videoDetailFragment.getPartCount();
        if (total <= 0) {
            return;
        }
        int cur = videoDetailFragment.getCurrentPartIndex();
        int next = cur + delta;
        // 分P浏览：到两端停在原地（不循环）
        if (next < 0) {
            next = 0;
        } else if (next >= total) {
            next = total - 1;
        }
        if (next == cur) {
            return;
        }
        videoDetailFragment.selectPart(next);
    }

    private void playCurrentPart() {
        if (videoDetailFragment != null) {
            int position = videoDetailFragment.getCurrentPartIndex();
            videoDetailFragment.playPart(position);
            exitPartBrowsing();
        }
    }

    private void exitPartBrowsing() {
        if (!mPartBrowsing) {
            return;
        }
        mPartBrowsing = false;
        View parts = findViewById(R.id.lv_parts);
        if (parts != null) {
            if (mOriginalBackgrounds.containsKey(parts)) {
                parts.setBackgroundDrawable(mOriginalBackgrounds.remove(parts));
            }
            if (parts instanceof android.widget.ListView) {
                ((android.widget.ListView) parts).setSelector(android.R.color.transparent);
            }
        }
        if (videoDetailFragment != null) {
            videoDetailFragment.clearPartSelection();
        }
        rebuildFocusableViews();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int action = KeyBindingUtil.classify(event.getKeyCode());
            // 首次按下才执行动作；长按 repeat 事件一律消费，
            // 防止 ListView/ScrollView 的内置"长按持续滚动"干扰光标系统
            boolean firstPress = (event.getRepeatCount() == 0);

            // 分P浏览模式：方向键翻分P、确认播放、菜单/返回键或 BACK 退出
            if (mPartBrowsing) {
                if (firstPress) {
                    if (action == KeyBindingUtil.ACTION_UP) {
                        if (videoDetailFragment != null
                                && videoDetailFragment.getCurrentPartIndex() <= 0) {
                            exitPartBrowsing();
                        } else {
                            movePart(-1);
                        }
                    } else if (action == KeyBindingUtil.ACTION_DOWN) {
                        movePart(1);
                    } else if (action == KeyBindingUtil.ACTION_CONFIRM) {
                        playCurrentPart();
                    } else if (action == KeyBindingUtil.ACTION_MENU
                            || action == KeyBindingUtil.ACTION_RETURN) {
                        exitPartBrowsing();
                    } else if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                        exitPartBrowsing();
                    }
                }
                // 分P浏览中所有 DOWN（含 repeat）一律消费，避免误操作
                return true;
            }

            // 左右方向键切换 ViewPager Tab（与 MainActivity 一致）
            if (firstPress) {
                if (action == KeyBindingUtil.ACTION_LEFT) {
                    if (viewPager != null && viewPager.getCurrentItem() > 0) {
                        viewPager.setCurrentItem(viewPager.getCurrentItem() - 1);
                    }
                    return true;
                }
                if (action == KeyBindingUtil.ACTION_RIGHT) {
                    if (viewPager != null && viewPager.getAdapter() != null) {
                        int cur = viewPager.getCurrentItem();
                        int total = viewPager.getAdapter().getCount();
                        if (cur < total - 1) {
                            viewPager.setCurrentItem(cur + 1);
                        }
                    }
                    return true;
                }

                // 菜单键：呼出操作菜单
                if (action == KeyBindingUtil.ACTION_MENU) {
                    showActionMenu();
                    return true;
                }
                // 返回键：返回
                if (action == KeyBindingUtil.ACTION_RETURN) {
                    finish();
                    return true;
                }
            }

            // 按当前 Tab 分发方向键/确认键（所有 DOWN 都消费，含长按 repeat）：
            //   视频详情 → Activity 焦点系统；相关视频 → 列表光标；评论 → 评论光标
            int current = viewPager != null ? viewPager.getCurrentItem() : 0;
            Fragment f = getFragmentByPosition(current);
            if (f instanceof RelatedVideosFragment) {
                if (((RelatedVideosFragment) f).handleRemoteKey(event)) {
                    return true;
                }
            } else if (f instanceof CommentFragment) {
                if (((CommentFragment) f).handleRemoteKey(event)) {
                    return true;
                }
            } else if (f instanceof VideoDetailFragment) {
                // ��Ƶ���� Tab��Activity �㽹��ϵͳ
                if (handleDetailKey(event)) {
                    return true;
                }
            } else if (f instanceof BangumiDetailFragment) {
                if (((BangumiDetailFragment) f).handleRemoteKey(event)) {
                    return true;
                }
            } else {
                // 其他（番剧详情等）：只消费方向键/确认键，数字翻页键不消费（不在列表页时无意义）
                if (action == KeyBindingUtil.ACTION_UP
                        || action == KeyBindingUtil.ACTION_DOWN
                        || action == KeyBindingUtil.ACTION_LEFT
                        || action == KeyBindingUtil.ACTION_RIGHT
                        || action == KeyBindingUtil.ACTION_CONFIRM) {
                    return true;
                }
            }

            // 左右方向键：不切 Tab
            if (action == KeyBindingUtil.ACTION_LEFT
                    || action == KeyBindingUtil.ACTION_RIGHT) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * 视频详情 Tab 的方向键/确认键处理（Activity 层焦点光标系统）。
     * 所有 DOWN（含长按 repeat）都消费，防止 ScrollView 内置长按滚动；动作仅在首次按下时执行。
     */
    private boolean handleDetailKey(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        int action = KeyBindingUtil.classify(event.getKeyCode());
        if (mFocusableViews.isEmpty() && videoDetailFragment != null) {
            rebuildFocusableViews();
        }
        if (mFocusableViews.isEmpty()) {
            return false;
        }
        if (action == KeyBindingUtil.ACTION_UP
                || action == KeyBindingUtil.ACTION_DOWN
                || action == KeyBindingUtil.ACTION_LEFT
                || action == KeyBindingUtil.ACTION_RIGHT
                || action == KeyBindingUtil.ACTION_CONFIRM) {
            // 真实遥控器按键：启用光标高亮（首次按键立即显示当前位置）
            if (!mKeyNavActive) {
                mKeyNavActive = true;
                applyFocusHighlight();
            }
            if (event.getRepeatCount() == 0) {
                if (action == KeyBindingUtil.ACTION_UP) {
                    moveFocus(-1);
                } else if (action == KeyBindingUtil.ACTION_DOWN) {
                    moveFocus(1);
                } else if (action == KeyBindingUtil.ACTION_CONFIRM) {
                    triggerFocus();
                }
            }
            // 所有方向/确认 DOWN 都消费（含长按 repeat），避免 ScrollView 内置滚动
            return true;
        }
        return false;
    }

    /**
     * 根据 ViewPager 位置获取对应 Fragment 实例（通过 FragmentManager tag）。
     */
    private Fragment getFragmentByPosition(int position) {
        try {
            if (viewPager == null || viewPager.getAdapter() == null) {
                return null;
            }
            long itemId = position;
            if (viewPager.getAdapter() instanceof android.support.v4.app.FragmentPagerAdapter) {
                itemId = ((android.support.v4.app.FragmentPagerAdapter) viewPager.getAdapter())
                        .getItemId(position);
            }
            Fragment fragment = getSupportFragmentManager().findFragmentByTag(
                    "android:switcher:" + R.id.viewpager + ":" + itemId);
            if (fragment == null) {
                fragment = getSupportFragmentManager().findFragmentByTag(
                        "android:switcher:" + R.id.viewpager + ":" + position);
            }
            return fragment;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 标签/分P 内容加载完成后通知 Activity 重建焦点列表。
     */
    public void notifyTagsUpdated() {
        if (!fragmentReady || videoDetailFragment == null) return;
        View fragmentView = videoDetailFragment.getView();
        if (fragmentView == null) return;
        fragmentView.post(new Runnable() {
            @Override
            public void run() {
                rebuildFocusableViews();
            }
        });
    }

    private void initBottomButtons() {
        // 分享按钮
        ImageView btnShare = (ImageView) findViewById(R.id.btn_share);
        if (btnShare != null) {
            btnShare.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareVideo();
                }
            });
        }

        // 收藏按钮
        btnFavorite = (ImageView) findViewById(R.id.btn_favorite);
        if (btnFavorite != null) {
            btnFavorite.setImageResource(R.drawable.ic_action_rating_important);
            if (mOfflineMode) {
                btnFavorite.setVisibility(View.GONE);
            } else {
                btnFavorite.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (mIsFavoriteLoading || mIsFavoriteUpdating) {
                            return;
                        }
                        final long finalAid = getCorrectAid();
                        if (finalAid == 0L) {
                            Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        long mid = SharedPreferencesUtil.getLong("mid", 0);
                        String cookies = SharedPreferencesUtil.getString("cookies", "");
                        if (mid == 0 || cookies == null || cookies.length() == 0) {
                            showLocalFavoriteDialog();
                            return;
                        }
                        showFavoriteDialog();
                    }
                });
                btnFavorite.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        showInteractionMenu();
                        return true;
                    }
                });
                // 收藏状态初次加载与返回刷新统一由 onResume() 发起，避免此处与 onResume 重复请求
            }
        }

        // 评论按钮
        btnComment = (ImageView) findViewById(R.id.btn_comment);
        if (btnComment != null) {
            if (mOfflineMode) {
                btnComment.setVisibility(View.GONE);
            } else {
                btnComment.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        long mid = SharedPreferencesUtil.getLong("mid", 0);
                        String cookies = SharedPreferencesUtil.getString("cookies", "");
                        if (mid == 0 || cookies == null || cookies.length() == 0) {
                            Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.please_login_first), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        showSendCommentDialog();
                    }
                });
            }
        }

        // 下载/删除按钮
        ImageView btnDownload = (ImageView) findViewById(R.id.btn_download);
        if (btnDownload != null) {
            if (mOfflineMode) {
                btnDownload.setImageResource(R.drawable.ic_action_delete);
                btnDownload.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (mIsDeleteDialogShowing) return;
                        showDeleteConfirmDialog();
                    }
                });
            } else {
                btnDownload.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showDownloadChoiceDialog();
                    }
                });
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (viewPager != null) {
            currentPagePosition = viewPager.getCurrentItem();
        }
        if (mIsPausingForTransient) {
            mIsPausingForTransient = false;
            return;
        }
        isCleaned = false;
        cleanupHandler.removeCallbacksAndMessages(null);
        // ?? onPause ????? adapter??????? Activity ??????
        // ???????? Activity ????? ViewPager ??????????
    }

    @Override
    protected void onResume() {
        super.onResume();
        mIsPausingForTransient = false;
        cleanupHandler.removeCallbacksAndMessages(null);
        isCleaned = false;
        if (viewPager != null && viewPager.getAdapter() == null && !isFinishing() && !mDestroyed) {
            final int restorePos = currentPagePosition;
            viewPager.post(new Runnable() {
                @Override
                public void run() {
                    if (mDestroyed || viewPager == null || isFinishing() || viewPager.getAdapter() != null) return;
                    if (isBangumi) {
                        safeSetAdapter(new BangumiPagerAdapter(getSupportFragmentManager()));
                    } else {
                        if (mBangumiMediaId > 0) {
                            safeSetAdapter(new TwoTabPagerAdapter(getSupportFragmentManager()));
                        } else {
                            safeSetAdapter(new VideoDetailPagerAdapter(getSupportFragmentManager()));
                        }
                    }
                    viewPager.setCurrentItem(restorePos, false);
                }
            });
        }
        if (!mOfflineMode && btnFavorite != null) {
            checkFavoriteState();
        }
        mIsDeleteDialogShowing = false;
        setupNfcSync();
    }

    @Override
    protected void onDestroy() {
        mDestroyed = true;
        super.onDestroy();
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 9) {
            tv.biliclassic.nfc.NfcSyncHelper.detach(this);
        }
        cleanupHandler.removeCallbacksAndMessages(null);
        videoDetailFragment = null;
        fragmentReady = false;
        if (mDownloadDialog != null && mDownloadDialog.isShowing()) {
            mDownloadDialog.dismiss();
            mDownloadDialog = null;
        }
    }

    private void updateAvidDisplay() {
        if (aid != 0L) {
            tvAvid.setText("av" + aid);
        } else if (bvid != null && bvid.length() > 0) {
            tvAvid.setText(bvid);
        } else {
            tvAvid.setText(getString(R.string.args_error));
        }
    }

    private void copyAvidToClipboard() {
        String copyText = "";
        if (aid != 0L) {
            copyText = "av" + aid;
        } else if (bvid != null && bvid.length() > 0) {
            copyText = bvid;
        }
        if (copyText == null || copyText.length() == 0) {
            Toast.makeText(this, this.getString(R.string.cannot_copy), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.text.ClipboardManager clipboard = (android.text.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setText(copyText);
                Toast.makeText(this, getString(R.string.videodetail_toast_copied, copyText), Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, this.getString(R.string.copy_failed), Toast.LENGTH_SHORT).show();
        }
    }

    private void shareVideo() {
        String shareText = "";
        String shareUrl = "";
        if (aid != 0L) {
            shareText = "av" + aid;
            shareUrl = "https://www.bilibili.com/video/av" + aid;
        } else if (bvid != null && bvid.length() > 0) {
            shareText = bvid;
            shareUrl = "https://www.bilibili.com/video/" + bvid;
        } else {
            Toast.makeText(this, this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        final String finalShareText = shareText;
        final String finalShareUrl = shareUrl;
        final String[] shareOptions = {
                getString(R.string.videodetail_copy_link),
                getString(R.string.videodetail_share_to),
                getString(R.string.videodetail_cancel)
        };
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.share_video))
                .setItems(shareOptions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            copyToClipboard(finalShareUrl);
                            Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.link_copied), Toast.LENGTH_SHORT).show();
                        } else if (which == 1) {
                            Intent shareIntent = new Intent(Intent.ACTION_SEND);
                            shareIntent.setType("text/plain");
                            shareIntent.putExtra(Intent.EXTRA_TEXT, finalShareText + "\n" + finalShareUrl);
                            startActivity(Intent.createChooser(shareIntent, getString(R.string.videodetail_share_title)));
                        }
                    }
                })
                .show();
    }

    private void copyCurrentTitleToClipboard() {
        String title = getCurrentTitle();
        if (title == null || title.length() == 0) {
            Toast.makeText(this, this.getString(R.string.cannot_copy), Toast.LENGTH_SHORT).show();
            return;
        }
        copyToClipboard(title);
        Toast.makeText(this, getString(R.string.videodetail_toast_copied, title),
                Toast.LENGTH_SHORT).show();
    }

    private void openCurrentCover() {
        String cover = getCurrentCover();
        if (cover == null || cover.length() == 0) {
            Toast.makeText(this, this.getString(R.string.load_video_info_failed),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        ArrayList<String> images = new ArrayList<String>();
        images.add(cover);
        Intent intent = new Intent(this, ImageViewerActivity.class);
        intent.putStringArrayListExtra("imageList", images);
        intent.putExtra("index", 0);
        startActivity(intent);
    }

    private void copyToClipboard(String text) {
        try {
            android.text.ClipboardManager clipboard = (android.text.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setText(text);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void showSendCommentDialog() {
        final LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        final EditText input = new EditText(this);
        input.setHint(getString(R.string.comment_input_hint));
        input.setLines(3);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1000)});
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 14) {
            android.graphics.drawable.GradientDrawable inputBg = new android.graphics.drawable.GradientDrawable();
            inputBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            inputBg.setStroke(DeviceUtil.dpToPx(2), 0xFFD0D0D0);
            inputBg.setColor(0xFFFFFFFF);
            input.setBackgroundDrawable(inputBg);
        }

        // 顶部按钮行：图片 + 表情
        final LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, 0, 0, DeviceUtil.dpToPx(6));

        final TextView imageBtn = new TextView(this);
        imageBtn.setText(getString(R.string.add_image));
        imageBtn.setTextSize(13);
        imageBtn.setTextColor(0xFFD86DA5);
        imageBtn.setPadding(0, 0, DeviceUtil.dpToPx(12), 0);
        imageBtn.setBackgroundDrawable(getResources().getDrawable(R.drawable.item_click_effect));
        imageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pendingImageDataList.size() >= MAX_COMMENT_IMAGES) {
                    Toast.makeText(VideoDetailActivity.this, getString(R.string.videodetail_toast_max_images, MAX_COMMENT_IMAGES), Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent pickIntent = new Intent(Intent.ACTION_GET_CONTENT);
                pickIntent.setType("image/*");
                startActivityForResult(pickIntent, REQUEST_PICK_COMMENT_IMAGE);
            }
        });
        btnRow.addView(imageBtn);
        dialogImageBtn = imageBtn;
        if (pendingImageDataList.size() > 0) {
            imageBtn.setText("图片(" + pendingImageDataList.size() + ")");
        }

        final TextView emojiBtn = new TextView(this);
        emojiBtn.setText(getString(R.string.emoji));
        emojiBtn.setTextSize(13);
        emojiBtn.setTextColor(0xFFD86DA5);
        emojiBtn.setBackgroundDrawable(getResources().getDrawable(R.drawable.item_click_effect));
        emojiBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEmojiPicker(input);
            }
        });
        btnRow.addView(emojiBtn);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        layout.addView(btnRow, lp);
        layout.addView(input, lp);

        final TextView clearText = new TextView(this);
        clearText.setText(getString(R.string.common_clear));
        clearText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        clearText.setPadding(0, 8, 0, 0);
        clearText.setTextSize(14);
        clearText.setTextColor(0xFF666666);
        clearText.setBackgroundDrawable(getResources().getDrawable(R.drawable.item_click_effect));
        clearText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                input.setText("");
                input.requestFocus();
                tv.biliclassic.util.SdkHelper.showSoftInput(input, 1);
            }
        });
        layout.addView(clearText, lp);

        final AlertDialog dialog = new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.send_comment))
                .setView(layout)
                .setPositiveButton(getString(R.string.dynamicfragment_btn_ok), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                    }
                })
                .setNegativeButton(getString(R.string.videodetail_cancel), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        pendingImageDataList.clear();
                        d.dismiss();
                    }
                })
                .create();

        dialog.show();
        android.view.Window dialogWindow = dialog.getWindow();
        if (dialogWindow != null) {
            dialogWindow.setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.9),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
        android.widget.Button positiveBtn = tv.biliclassic.util.SdkHelper.getDialogButton(dialog, AlertDialog.BUTTON_POSITIVE);
        if (positiveBtn != null) positiveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = input.getText().toString().trim();
                if (text == null || text.length() == 0) {
                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.comment_empty), Toast.LENGTH_SHORT).show();
                    return;
                }
                dialog.dismiss();
                if (pendingImageDataList.size() > 0) {
                    String picturesJson = buildPicturesJson();
                    pendingImageDataList.clear();
                    sendCommentWithPicture(text, picturesJson);
                } else {
                    sendComment(text);
                }
            }
        });
    }

    private void sendComment(final String text) {
        Toast.makeText(this, this.getString(R.string.sending_comment), Toast.LENGTH_SHORT).show();

        final long finalAid = getCorrectAid();

        ReplyHelper.sendReply(this, finalAid, 0, 0, text, new ReplyHelper.ReplyCallback() {
            @Override
            public void onSuccess(String responseJson) {
                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.comment_sent), Toast.LENGTH_SHORT).show();
                CommentFragment.CommentItem newItem = CommentFragment.parseCommentFromResponse(responseJson);
                Fragment fragment = getFragmentByPosition(isBangumi ? 1 : 2);
                if (fragment instanceof CommentFragment) {
                    ((CommentFragment) fragment).insertNewComment(newItem);
                } else {
                    refreshComments();
                }
            }

            @Override
            public void onFailed(String error) {
                // 错误已在 ReplyHelper 中 Toast 显示
            }
        });
    }

    private void sendCommentWithPicture(final String text, final String picturesJson) {
        Toast.makeText(this, this.getString(R.string.sending_comment), Toast.LENGTH_SHORT).show();
        final long finalAid = getCorrectAid();
        ReplyHelper.sendReplyWithPictures(this, finalAid, 0, 0, text, picturesJson,
                new ReplyHelper.ReplyCallback() {
            @Override
            public void onSuccess(String responseJson) {
                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.comment_sent), Toast.LENGTH_SHORT).show();
                CommentFragment.CommentItem newItem = CommentFragment.parseCommentFromResponse(responseJson);
                Fragment fragment = getFragmentByPosition(isBangumi ? 1 : 2);
                if (fragment instanceof CommentFragment) {
                    ((CommentFragment) fragment).insertNewComment(newItem);
                } else {
                    refreshComments();
                }
            }

            @Override
            public void onFailed(String error) {}
        });
    }

    private long getCorrectAid() {
        if (aid != 0L) {
            return aid;
        }
        if (videoDetailFragment != null && videoDetailFragment.videoInfo != null) {
            return videoDetailFragment.videoInfo.aid;
        }
        if (mResolvedAidFromBvid != 0L) {
            return mResolvedAidFromBvid;
        }
        return 0L;
    }

    private static final String[] EMOJIS = {
        "( ゜- ゜)つロ", "_(:з」∠)_", "（⌒▽⌒）", "（￣▽￣）", "⌓‿⌓",
        "(=・ω・=)", "(*°▽°*)", "八(*°▽°*)♪", "✿ヽ(°▽°)ノ✿", "(¦3【▓▓】",
        "눈_눈", "(ಡωಡ)", "_(≧∇≦」∠)_", "━━━∑(ﾟ□ﾟ*川", "━(｀・ω・´)",
        "(￣3￣)", "✧(≖ ◡ ≖✿)", "(･∀･)", "(〜￣△￣)〜", "→_→",
        "(°∀°)ﾉ", "╮(￣▽￣)╭", "( ´_ゝ｀)", "←_←", "(;¬_¬)",
        "(ﾟДﾟ≡ﾟдﾟ)!?", "( ´･･)ﾉ", "(._.`)", "Σ(ﾟдﾟ;)", "Σ( ￣□￣||)",
        "<(´；ω；`)", "（/TДT)/", "(^・ω・^)", "(｡･ω･｡)", "(●￣(ｴ)￣●)",
        "ε=ε=(ノ≧∇≦)ノ", "(´･_･`)", "(-_-#)", "（￣へ￣）", "(￣ε(#￣)",
        "Σ(╯°口°)╯(┴—┴", "ヽ(`Д´)ﾉ", "(\"▔□▔)/", "(º﹃º )", "(๑>؂<๑）",
        "｡ﾟ(ﾟ´Д｀)ﾟ｡", "(∂ω∂)", "(┯_┯)", "(・ω< )★", "( ๑ˊ•̥▵•)੭₎₎",
        "¥ㄟ(´･ᴗ･`)ノ¥", "Σ_(꒪ཀ꒪」∠)_", "٩(๛ ˘ ³˘)۶❤", "(๑‾᷅^‾᷅๑)"
    };

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (requestCode == REQUEST_PICK_COMMENT_IMAGE && resultCode == RESULT_OK && data != null) {
            final android.net.Uri imageUri = data.getData();
            if (imageUri != null) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            java.io.InputStream is = getContentResolver().openInputStream(imageUri);
                            if (is == null) return;
                            byte[] imageBytes = NetWorkUtil.readStream(is);
                            is.close();

                            // 原图直传：不做尺寸缩放与质量压缩，保留原始图片数据
                            String mimeType = getContentResolver().getType(imageUri);
                            String ext = "jpg";
                            if (mimeType != null) {
                                if (mimeType.contains("png")) {
                                    ext = "png";
                                } else if (mimeType.contains("gif")) {
                                    ext = "gif";
                                } else if (mimeType.contains("webp")) {
                                    ext = "webp";
                                }
                            }

                            final long finalAid = getCorrectAid();
                            final String fileName = "comment_" + System.currentTimeMillis() + "." + ext;
                            final String resultJson = ReplyApi.uploadReplyImage(finalAid, imageBytes, fileName);

                            if (resultJson != null && pendingImageDataList.size() < MAX_COMMENT_IMAGES) {
                                pendingImageDataList.add(resultJson);
                                final int imgCount = pendingImageDataList.size();
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (dialogImageBtn != null) {
                                            dialogImageBtn.setText("图片(" + imgCount + ")");
                                        }
                                        Toast.makeText(VideoDetailActivity.this, "图片已上传 (" + imgCount + ")", Toast.LENGTH_SHORT).show();
                                    }
                                });
                            } else {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.image_upload_failed), Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        } catch (final Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.videodetail_toast_image_fail, e.getMessage()), Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    }
                }).start();
            }
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void showEmojiPicker(final EditText input) {
        final AlertDialog.Builder builder = new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)));
        builder.setTitle(getString(R.string.select_emoji));

        final android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, DeviceUtil.dpToPx(8), 0, DeviceUtil.dpToPx(8));

        for (int i = 0; i < EMOJIS.length; i++) {
            final String emoji = EMOJIS[i];
            final TextView tv = new TextView(this);
            tv.setText(emoji);
            tv.setTextSize(16);
            tv.setTextColor(0xFF333333);
            tv.setPadding(DeviceUtil.dpToPx(16), DeviceUtil.dpToPx(8), DeviceUtil.dpToPx(16), DeviceUtil.dpToPx(8));
            tv.setClickable(true);
            android.graphics.drawable.GradientDrawable emojiNormal = new android.graphics.drawable.GradientDrawable();
            emojiNormal.setColor(0xFFF0F0F0);
            android.graphics.drawable.GradientDrawable emojiPressed = new android.graphics.drawable.GradientDrawable();
            emojiPressed.setColor(0x40D86DA5);
            android.graphics.drawable.StateListDrawable emojiBg = new android.graphics.drawable.StateListDrawable();
            emojiBg.addState(new int[]{android.R.attr.state_pressed}, emojiPressed);
            emojiBg.addState(new int[]{}, emojiNormal);
            tv.setBackgroundDrawable(emojiBg);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int remaining = 1000 - input.length();
                    if (remaining <= 0) return;
                    String toInsert = emoji.length() <= remaining ? emoji : emoji.substring(0, remaining);
                    int pos = input.getSelectionStart();
                    if (pos < 0) pos = input.length();
                    input.getText().insert(pos, toInsert);
                }
            });
            list.addView(tv);

            if (i < EMOJIS.length - 1) {
                View divider = new View(this);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
                divider.setBackgroundColor(0xFFDDDDDD);
                list.addView(divider);
            }
        }

        scroll.addView(list, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        builder.setView(scroll);
        builder.setPositiveButton(getString(R.string.common_close), null);
        builder.show();
    }

    private String buildPicturesJson() {
        try {
            JSONArray pics = new JSONArray();
            for (int i = 0; i < pendingImageDataList.size(); i++) {
                JSONObject imgData = new JSONObject(pendingImageDataList.get(i));
                JSONObject pic = new JSONObject();
                pic.put("img_src", imgData.optString("image_url", ""));
                pic.put("img_width", imgData.optInt("image_width", 0));
                pic.put("img_height", imgData.optInt("image_height", 0));
                pic.put("img_size", imgData.optDouble("img_size", 0));
                pics.put(pic);
            }
            return pics.toString();
        } catch (Exception e) {
            return "[]";
        }
    }



    private void refreshComments() {
        if (viewPager != null) {
            int commentPosition = isBangumi ? 1 : 2;
            viewPager.setCurrentItem(commentPosition);
        }
        Fragment fragment = getFragmentByPosition(isBangumi ? 1 : 2);
        if (fragment instanceof CommentFragment) {
            ((CommentFragment) fragment).refreshComments();
        }
    }

    private void checkFavoriteState() {
        final long finalAid = getCorrectAid();
        if (finalAid == 0L) return;
        long mid = SharedPreferencesUtil.getLong("mid", 0);
        if (mid == 0) return;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ArrayList folderList = new ArrayList();
                    ArrayList fidList = new ArrayList();
                    ArrayList stateList = new ArrayList();

                    FavoriteApi.getFavoriteState(finalAid, folderList, fidList, stateList);

                    boolean favorited = false;
                    for (int i = 0; i < stateList.size(); i++) {
                        Boolean state = (Boolean) stateList.get(i);
                        if (state != null && state.booleanValue()) {
                            favorited = true;
                            break;
                        }
                    }

                    final boolean finalFavorited = favorited;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            mIsFavorited = finalFavorited;
                        }
                    });

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }).start();
    }

    private void showInteractionMenu() {
        final long finalAid = getCorrectAid();
        if (finalAid == 0L) {
            Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        long mid = SharedPreferencesUtil.getLong("mid", 0);
        String cookies = SharedPreferencesUtil.getString("cookies", "");
        if (mid == 0 || cookies == null || cookies.length() == 0) {
            Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.please_login_first), Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] items = {
                getString(R.string.videodetail_like),
                getString(R.string.videodetail_coin),
                getString(R.string.videodetail_favorite),
                getString(R.string.videodetail_triple)
        };
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(VideoDetailActivity.this)))
                .setTitle(getString(R.string.interactive_actions))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        final int code = InteractionApi.like(finalAid, 1);
                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (code == 0) {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.videodetailactivity_toast_70b9_1), Toast.LENGTH_SHORT).show();
                                                } else if (code == 65006) {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.duplicate_like), Toast.LENGTH_SHORT).show();
                                                } else {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.like_failed), Toast.LENGTH_SHORT).show();
                                                }
                                            }
                                        });
                                    } catch (final Exception e) {
                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                Toast.makeText(VideoDetailActivity.this, "点赞失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                                            }
                                        });
                                    }
                                }
                            }).start();
                        } else if (which == 1) {
                            final String[] coinItems = {"1枚硬币", "2枚硬币"};
                            new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(VideoDetailActivity.this)))
                                    .setTitle(getString(R.string.videodetail_coin))
                                    .setItems(coinItems, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface coinDialog, int coinWhich) {
                                            final int multiply = coinWhich == 1 ? 2 : 1;
                                            new Thread(new Runnable() {
                                                @Override
                                                public void run() {
                                                    try {
                                                        final int code = InteractionApi.coin(finalAid, multiply);
                                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                if (code == 0) {
                                                                    Toast.makeText(VideoDetailActivity.this, "投币" + multiply + "枚成功", Toast.LENGTH_SHORT).show();
                                                                } else if (code == -401) {
                                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.captcha_for_coin_web), Toast.LENGTH_SHORT).show();
                                                                } else {
                                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.coin_failed), Toast.LENGTH_SHORT).show();
                                                                }
                                                            }
                                                        });
                                                    } catch (final Exception e) {
                                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                Toast.makeText(VideoDetailActivity.this, getString(R.string.videodetail_toast_coin_fail, e.getMessage()), Toast.LENGTH_SHORT).show();
                                                            }
                                                        });
                                                    }
                                                }
                                            }).start();
                                        }
                                    })
                                    .setNegativeButton(getString(R.string.videodetail_cancel), null)
                                    .show();
                        } else if (which == 2) {
                            showFavoriteDialog();
                        } else if (which == 3) {
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        final int code = InteractionApi.triple(finalAid);
                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (code == 0) {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.videodetailactivity_toast_4e09_1), Toast.LENGTH_SHORT).show();
                                                } else if (code == -401) {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.captcha_for_coin_web), Toast.LENGTH_SHORT).show();
                                                } else {
                                                    Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.triple_action_failed), Toast.LENGTH_SHORT).show();
                                                }
                                            }
                                        });
                                    } catch (final Exception e) {
                                        VideoDetailActivity.this.runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                Toast.makeText(VideoDetailActivity.this, getString(R.string.videodetail_toast_triple_fail, e.getMessage()), Toast.LENGTH_SHORT).show();
                                            }
                                        });
                                    }
                                }
                            }).start();
                        }
                    }
                })
                                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    private void showFavoriteDialog() {
        if (mIsFavoriteUpdating) {
            return;
        }

        final long finalAid = getCorrectAid();
        if (finalAid == 0L) {
            if (!isFinishing()) {
                Toast.makeText(this, this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            }
            return;
        }

        final long mid = SharedPreferencesUtil.getLong("mid", 0);
        if (mid == 0) {
            if (!isFinishing()) {
                Toast.makeText(this, this.getString(R.string.videodetailactivity_toast_8bf7_1), Toast.LENGTH_SHORT).show();
            }
            return;
        }

        mIsFavoriteLoading = true;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final ArrayList folders = FavoriteApi.getFavoriteFoldersFast(mid);

                    final ArrayList stateNames = new ArrayList();
                    final ArrayList stateFids = new ArrayList();
                    final ArrayList stateList = new ArrayList();
                    FavoriteApi.getFavoriteState(finalAid, stateNames, stateFids, stateList);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteLoading = false;
                            if (folders == null || folders.size() == 0) {
                                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.no_folder_create_web), Toast.LENGTH_LONG).show();
                                return;
                            }

                            final String[] folderNames = new String[folders.size()];
                            final long[] folderIds = new long[folders.size()];
                            final boolean[] favStates = new boolean[folders.size()];
                            for (int i = 0; i < folders.size(); i++) {
                                FavoriteFolder folder = (FavoriteFolder) folders.get(i);
                                folderNames[i] = folder.name + " (" + folder.videoCount + "个视频)";
                                folderIds[i] = folder.fid;
                                favStates[i] = false;
                                for (int j = 0; j < stateFids.size(); j++) {
                                    if (((Long) stateFids.get(j)).longValue() == folder.fid) {
                                        favStates[i] = ((Boolean) stateList.get(j)).booleanValue();
                                        break;
                                    }
                                }
                            }

                            ArrayAdapter adapter = new ArrayAdapter<String>(
                                    VideoDetailActivity.this,
                                    android.R.layout.simple_list_item_1,
                                    folderNames) {
                                @Override
                                public View getView(int position, View convertView, ViewGroup parent) {
                                    View view = super.getView(position, convertView, parent);
                                    if (view instanceof TextView) {
                                        TextView tv = (TextView) view;
                                        if (favStates[position]) {
                                            tv.setTextColor(0xFFD86DA5);
                                        } else {
                                            // 夜间模式弹窗为深色背景，写死黑色会黑底黑字
                                            tv.setTextColor(UiSkin.isNight() ? 0xFFE6E6E6 : 0xFF000000);
                                        }
                                    }
                                    return view;
                                }
                            };

                            new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(VideoDetailActivity.this)))
                                    .setTitle(getString(R.string.select_folder))
                                    .setAdapter(adapter, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            final long fid = folderIds[which];
                                            if (favStates[which]) {
                                                new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(VideoDetailActivity.this)))
                                                        .setTitle(getString(R.string.remove_favorite))
                                                        .setMessage(getString(R.string.remove_from_folder_ask))
                                                        .setPositiveButton(getString(R.string.common_delete), new DialogInterface.OnClickListener() {
                                                            @Override
                                                            public void onClick(DialogInterface delDialog, int delWhich) {
                                                                removeFromFolder(finalAid, fid);
                                                            }
                                                        })
                                                        .setNegativeButton(getString(R.string.videodetail_cancel), null)
                                                        .show();
                                            } else {
                                                addToFavorite(finalAid, fid);
                                            }
                                        }
                                    })
                                    .setNegativeButton(getString(R.string.videodetail_cancel), null)
                                    .show();
                        }
                    });

                } catch (final Exception e) {
                    e.printStackTrace();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteLoading = false;
                            Toast.makeText(VideoDetailActivity.this, "加载收藏夹失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void addToFavorite(final long finalAid, final long fid) {
        if (finalAid == 0L || mIsFavoriteUpdating) return;

        mIsFavoriteUpdating = true;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final int code = FavoriteApi.addFavorite(finalAid, bvid, fid);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteUpdating = false;
                            if (code == 0) {
                                mIsFavorited = true;
                                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.favorited_ok), Toast.LENGTH_SHORT).show();
                                sendBroadcast(new Intent(BroadcastConstants.ACTION_FAVORITE_CHANGED));
                            } else if (code == 11201) {
                                mIsFavorited = true;
                                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.already_favorited), Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(VideoDetailActivity.this, "收藏失败喵: " + code, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });

                } catch (final Exception e) {
                    e.printStackTrace();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteUpdating = false;
                            Toast.makeText(VideoDetailActivity.this, "收藏失败喵: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void removeFromFolder(final long targetAid, final long targetFid) {
        if (targetAid == 0L || mIsFavoriteUpdating) return;

        mIsFavoriteUpdating = true;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final int code = FavoriteApi.deleteFavorite(targetAid, bvid, targetFid);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteUpdating = false;
                            if (code == 0) {
                                mIsFavorited = false;
                                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.removed_from_folder), Toast.LENGTH_SHORT).show();
                                sendBroadcast(new Intent(BroadcastConstants.ACTION_FAVORITE_CHANGED));
                            } else {
                                Toast.makeText(VideoDetailActivity.this, VideoDetailActivity.this.getString(R.string.videodetailactivity_toast_5220_1), Toast.LENGTH_SHORT).show();
                            }
                        }
                    });

                } catch (final Exception e) {
                    e.printStackTrace();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            mIsFavoriteUpdating = false;
                            Toast.makeText(VideoDetailActivity.this, "删除收藏失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void showDeleteConfirmDialog() {
        mIsDeleteDialogShowing = true;
        String title = "";
        if (videoDetailFragment != null && videoDetailFragment.videoInfo != null) {
            title = videoDetailFragment.videoInfo.title;
        }
        if (title == null || title.length() == 0) {
            if (aid != 0L) {
                title = "av" + aid;
            } else if (bvid != null && bvid.length() > 0) {
                title = bvid;
            } else {
                title = getString(R.string.videodetail_this_video);
            }
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.videodetailactivity_settitle_5220_1))
                .setMessage(getString(R.string.videodetail_confirm_delete_cache, title))
                .setPositiveButton(getString(R.string.common_delete), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        deleteOfflineVideo();
                        mIsDeleteDialogShowing = false;
                    }
                })
                .setNegativeButton(getString(R.string.videodetail_cancel), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mIsDeleteDialogShowing = false;
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        mIsDeleteDialogShowing = false;
                    }
                })
                .show();
    }

    private void deleteOfflineVideo() {
        final long finalAid = getCorrectAid();
        if (finalAid == 0L) {
            Toast.makeText(this, this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }

        File downloadDir = getDownloadDir();
        File avidDir = new File(downloadDir, String.valueOf(finalAid));

        if (avidDir.exists() && avidDir.isDirectory()) {
            boolean deleted = deleteRecursive(avidDir);
            if (deleted) {
                Toast.makeText(this, this.getString(R.string.videodetailactivity_toast_5df2_1), Toast.LENGTH_SHORT).show();
                finish();
            } else {
                Toast.makeText(this, this.getString(R.string.delete_failed), Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, this.getString(R.string.offline_cache_missing), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return false;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (int i = 0; i < children.length; i++) {
                    deleteRecursive(children[i]);
                }
            }
        }
        return file.delete();
    }

    private void showDownloadChoiceDialog() {
        if (isBangumi) {
            Toast.makeText(this, this.getString(R.string.bangumi_no_offline), Toast.LENGTH_SHORT).show();
            return;
        }

        if (!fragmentReady || videoDetailFragment == null) {
            Toast.makeText(this, this.getString(R.string.videodetailactivity_toast_8bf7_1), Toast.LENGTH_SHORT).show();
            return;
        }

        mPages = videoDetailFragment.getVideoPages();
        if (mPages == null || mPages.size() == 0) {
            Toast.makeText(this, this.getString(R.string.load_video_info_failed), Toast.LENGTH_SHORT).show();
            return;
        }

        mPageChecked = new boolean[mPages.size()];
        mPageChecked[0] = true;

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_download_choice, null);
        ListView listView = (ListView) dialogView.findViewById(R.id.list_view);
        final RadioGroup qualityGroup = (RadioGroup) dialogView.findViewById(R.id.quality_group);

        boolean dashMode = SettingsActivity.getPlayStreamFormat() == 16
                && !tv.biliclassic.util.ConvertPlayUtil.isConvertEnabled();
        View quality1080Plus = dialogView.findViewById(R.id.quality_1080_plus);
        View quality4k = dialogView.findViewById(R.id.quality_4k);
        if (!dashMode) {
            if (quality1080Plus != null) quality1080Plus.setVisibility(View.GONE);
            if (quality4k != null) quality4k.setVisibility(View.GONE);
        }

        int defaultQuality = SettingsActivity.getVideoQuality();
        if (defaultQuality == Quality.Q360P) {
            qualityGroup.check(R.id.quality_360);
        } else if (defaultQuality == Quality.Q480P) {
            qualityGroup.check(R.id.quality_480);
        } else if (defaultQuality == Quality.Q1080P) {
            qualityGroup.check(R.id.quality_1080);
        } else if (dashMode && defaultQuality == Quality.Q1080P_PLUS) {
            qualityGroup.check(R.id.quality_1080_plus);
        } else if (dashMode && defaultQuality == Quality.Q4K) {
            qualityGroup.check(R.id.quality_4k);
        } else {
            qualityGroup.check(R.id.quality_720);
        }

        final PageListAdapter adapter = new PageListAdapter();
        listView.setAdapter(adapter);

        final Dialog dialog = new Dialog(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)));
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(dialogView);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialogInterface) {
                mDownloadDialog = null;
            }
        });

        dialogView.findViewById(R.id.btn_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        dialogView.findViewById(R.id.btn_download).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int checkedId = qualityGroup.getCheckedRadioButtonId();
                if (checkedId == R.id.quality_360) {
                    mSelectedQuality = Quality.Q360P;
                    mSelectedQualityName = getString(R.string.quality_360p);
                } else if (checkedId == R.id.quality_480) {
                    mSelectedQuality = Quality.Q480P;
                    mSelectedQualityName = getString(R.string.videodetail_q_480p);
                } else if (checkedId == R.id.quality_720) {
                    mSelectedQuality = Quality.Q720P;
                    mSelectedQualityName = getString(R.string.quality_720p);
                } else if (checkedId == R.id.quality_1080) {
                    mSelectedQuality = Quality.Q1080P;
                    mSelectedQualityName = getString(R.string.quality_1080p);
                } else if (checkedId == R.id.quality_1080_plus) {
                    mSelectedQuality = Quality.Q1080P_PLUS;
                    mSelectedQualityName = getString(R.string.quality_1080p_plus);
                } else {
                    mSelectedQuality = Quality.Q4K;
                    mSelectedQualityName = getString(R.string.quality_4k);
                }

                for (int i = 0; i < mPages.size(); i++) {
                    if (mPageChecked[i]) {
                        videoDetailFragment.prepareDownload(mPages.get(i), mSelectedQuality, mSelectedQualityName);
                    }
                }
                dialog.dismiss();
            }
        });

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        mDownloadDialog = dialog;
    }

    private class PageListAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mPages.size();
        }

        @Override
        public Object getItem(int position) {
            return mPages.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = getLayoutInflater().inflate(R.layout.item_download_page, parent, false);
                holder = new ViewHolder();
                holder.checkBox = (CheckBox) convertView.findViewById(R.id.checkbox);
                holder.title = (TextView) convertView.findViewById(R.id.title);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            VideoDetailFragment.VideoPage page = mPages.get(position);
            String title = page.title;
            if (title == null || title.length() == 0) {
                title = "P" + (position + 1);
            }
            holder.title.setText((position + 1) + ". " + title);
            holder.checkBox.setChecked(mPageChecked[position]);
            holder.checkBox.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mPageChecked[position] = ((CheckBox) v).isChecked();
                }
            });

            convertView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mPageChecked[position] = !mPageChecked[position];
                    notifyDataSetChanged();
                }
            });

            return convertView;
        }
    }

    static class ViewHolder {
        CheckBox checkBox;
        TextView title;
    }

    // 下载权限待参数（权限请求成功后重试用）
    private String mPendingVideoUrl;
    private String mPendingTitle;
    private String mPendingPageTitle;
    private long mPendingAid;
    private long mPendingCid;
    private int mPendingPage;
    private int mPendingQuality;
    private String mPendingQualityName;
    private String mPendingCoverUrl;
    private String mPendingUpName;
    private String mPendingBvid;
    private String mPendingDescription;
    private String mPendingTags;

    public void startDownloadDirect(String videoUrl, String title, String pageTitle,
                                    long aid, long cid, int page,
                                    int quality, String qualityName,
                                    String coverUrl, String upName, String bvid,
                                    String description, String tags) {
        if (!PermissionUtil.hasWriteStorage(this)) {
            mPendingVideoUrl = videoUrl;
            mPendingTitle = title;
            mPendingPageTitle = pageTitle;
            mPendingAid = aid;
            mPendingCid = cid;
            mPendingPage = page;
            mPendingQuality = quality;
            mPendingQualityName = qualityName;
            mPendingCoverUrl = coverUrl;
            mPendingUpName = upName;
            mPendingBvid = bvid;
            mPendingDescription = description;
            mPendingTags = tags;
            setPausingForTransient(true);
            runWithStoragePermission(new Runnable() {
                @Override
                public void run() {
                    startDownloadDirect(mPendingVideoUrl, mPendingTitle, mPendingPageTitle,
                            mPendingAid, mPendingCid, mPendingPage,
                            mPendingQuality, mPendingQualityName,
                            mPendingCoverUrl, mPendingUpName, mPendingBvid,
                            mPendingDescription, mPendingTags);
                }
            });
            return;
        }
        VideoDownloadEnvironment env = new VideoDownloadEnvironment(
                getDownloadDir(), aid, page);
        if (env.getVideoFile().exists()) {
            Toast.makeText(this, getString(R.string.videodetail_toast_exists, pageTitle), Toast.LENGTH_SHORT).show();
            return;
        }

        VideoDownloadService.startDownload(
                this, aid, bvid, title, pageTitle, cid, page,
                quality, qualityName, coverUrl, upName, videoUrl,
                description, tags);
        Toast.makeText(this, getString(R.string.videodetail_toast_queued, pageTitle), Toast.LENGTH_SHORT).show();
    }

    private File getDownloadDir() {
        return DownloadPathUtil.getDownloadDir(this);
    }

    public void setVideoDetailFragment(Fragment fragment) {
        this.videoDetailFragment = (VideoDetailFragment) fragment;
        this.fragmentReady = true;
        setupNfcSync();
        // 等 fragment 的 view 布局完成后重建焦点列表（此时标签/分P 可能尚未加载，
        // 后续内容就绪时 updateTags → notifyTagsUpdated 会再次重建）
        if (fragment != null && fragment.getView() != null) {
            fragment.getView().post(new Runnable() {
                @Override
                public void run() {
                    rebuildFocusableViews();
                }
            });
        }
    }

    @Override
    protected boolean supportsLoginNfcSync() {
        return false;
    }

    private void setupNfcSync() {
        if (mOfflineMode || tv.biliclassic.util.SdkHelper.getSdkInt() < 9) return;
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 19
                && SettingsActivity.getNfcTransportMode() == 1) {
            tv.biliclassic.nfc.NfcSyncHelper.detach(this);
            return;
        }
        if (!SettingsActivity.isNfcSyncEnabled()) {
            tv.biliclassic.nfc.NfcSyncHelper.detach(this);
            return;
        }
        tv.biliclassic.nfc.NfcSyncHelper.attach(this,
                new tv.biliclassic.nfc.NfcSyncHelper.PayloadProvider() {
                    public String getPayload() {
                        long shareAid = getCorrectAid();
                        if (shareAid <= 0) return null;
                        int part = 1;
                        if (videoDetailFragment != null) {
                            part = videoDetailFragment.getCurrentPartIndex() + 1;
                        }
                        return tv.biliclassic.nfc.NfcSyncPayload.detail(shareAid, part);
                    }
                }, null);
    }

    private void parseExternalUri(Uri data) {
        String scheme = data.getScheme();
        String host = data.getHost();
        String path = data.getPath();

        if ("bilibili".equals(scheme) && "video".equals(host)) {
            List segments = data.getPathSegments();
            if (segments != null && segments.size() > 0) {
                String videoId = (String) segments.get(0);
                if (videoId.startsWith("BV")) {
                    bvid = videoId;
                } else if (videoId.startsWith("av")) {
                    try {
                        aid = Long.parseLong(videoId.substring(2));
                    } catch (NumberFormatException e) {
                        e.printStackTrace();
                    }
                }
            }
        }

        if ("https".equals(scheme) && "www.bilibili.com".equals(host) && path != null && path.startsWith("/video/")) {
            String videoId = path.substring(7);
            if (videoId.startsWith("BV")) {
                bvid = videoId;
            }
        }

        if ("https".equals(scheme) && "b23.tv".equals(host) && path != null) {
            String videoId = path.substring(1);
            if (videoId.startsWith("BV")) {
                bvid = videoId;
            }
        }
    }

    // 两个 Tab 的适配器（视频详情 + 评论）
    private class TwoTabPagerAdapter extends FragmentPagerAdapter {
        public TwoTabPagerAdapter(FragmentManager fm) {
            super(fm);
        }

        @Override
        public Fragment getItem(int position) {
            if (position == 0) {
                VideoDetailFragment fragment = new VideoDetailFragment();
                Bundle args = new Bundle();
                args.putLong("aid", aid);
                if (bvid != null) {
                    args.putString("bvid", bvid);
                }
                args.putInt("start_part", mStartPart);
                args.putBoolean("autoplay", mAutoPlay);
                args.putBoolean("bili_bench_preroll", mBenchmarkPreroll);
                if (mNfcResumePosition > 0) {
                    args.putInt("resume_position", mNfcResumePosition);
                }
                fragment.setArguments(args);
                return fragment;
            } else {
                CommentFragment fragment = new CommentFragment();
                Bundle args = new Bundle();
                args.putLong("aid", aid);
                if (bvid != null) {
                    args.putString("bvid", bvid);
                }
                fragment.setArguments(args);
                return fragment;
            }
        }

        @Override
        public int getCount() {
            return 2;
        }

        // 用不同 id 段：普通/番剧/两页适配器切换时 fragment tag 不冲突（否则会复用错的 fragment）
        @Override
        public long getItemId(int position) {
            return 1000 + position;
        }

        @Override
        public CharSequence getPageTitle(int position) {
            if (position == 0) return getString(R.string.videodetail_tab_videodetail);
            return getString(R.string.videodetail_tab_comment);
        }
    }

    // 普通视频 ViewPager 适配器（三个 Tab）
    private class VideoDetailPagerAdapter extends FragmentPagerAdapter {
        public VideoDetailPagerAdapter(FragmentManager fm) {
            super(fm);
        }

        @Override
        public Fragment getItem(int position) {
            if (position == 0) {
                VideoDetailFragment fragment = new VideoDetailFragment();
                Bundle fragmentArgs = new Bundle();
                fragmentArgs.putLong("aid", aid);
                if (bvid != null) {
                    fragmentArgs.putString("bvid", bvid);
                }
                if (mOfflineMode) {
                    fragmentArgs.putBoolean("offline_mode", true);
                }
                fragmentArgs.putInt("start_part", mStartPart);
                fragmentArgs.putBoolean("autoplay", mAutoPlay);
                fragmentArgs.putBoolean("bili_bench_preroll", mBenchmarkPreroll);
                if (mNfcResumePosition > 0) {
                    fragmentArgs.putInt("resume_position", mNfcResumePosition);
                }
                fragment.setArguments(fragmentArgs);
                return fragment;
            } else if (position == 1) {
                RelatedVideosFragment fragment = new RelatedVideosFragment();
                Bundle relatedArgs = new Bundle();
                relatedArgs.putLong("aid", aid);
                if (bvid != null) {
                    relatedArgs.putString("bvid", bvid);
                }
                fragment.setArguments(relatedArgs);
                return fragment;
            } else {
                CommentFragment fragment = new CommentFragment();
                Bundle commentArgs = new Bundle();
                commentArgs.putLong("aid", aid);
                if (bvid != null) {
                    commentArgs.putString("bvid", bvid);
                }
                fragment.setArguments(commentArgs);
                return fragment;
            }
        }

        @Override
        public int getCount() {
            return mOfflineMode ? 1 : 3;
        }

        @Override
        public long getItemId(int position) {
            return 2000 + position;
        }

        @Override
        public CharSequence getPageTitle(int position) {
            if (position == 0) return getString(R.string.videodetail_tab_videodetail);
            if (position == 1) return getString(R.string.videodetail_tab_related);
            return getString(R.string.videodetail_tab_comment);
        }
    }

    // 番剧 ViewPager 适配器（只有两个 Tab）
    private class BangumiPagerAdapter extends FragmentPagerAdapter {
        // 占位时（mediaId 未知）先建，拿到真实 mediaId 后补载
        BangumiDetailFragment mFragment;

        public BangumiPagerAdapter(FragmentManager fm) {
            super(fm);
        }

        @Override
        public Fragment getItem(int position) {
            if (position == 0) {
                mFragment = BangumiDetailFragment.newInstance(mBangumiMediaId);
                return mFragment;
            } else {
                CommentFragment fragment = new CommentFragment();
                Bundle commentArgs = new Bundle();
                commentArgs.putLong("aid", aid);
                if (bvid != null) {
                    commentArgs.putString("bvid", bvid);
                }
                fragment.setArguments(commentArgs);
                return fragment;
            }
        }

        @Override
        public int getCount() {
            return 2;
        }

        @Override
        public long getItemId(int position) {
            return 3000 + position;
        }

        @Override
        public CharSequence getPageTitle(int position) {
            if (position == 0) return getString(R.string.videodetail_tab_bangumi);
            return getString(R.string.videodetail_tab_comment);
        }
    }
}
