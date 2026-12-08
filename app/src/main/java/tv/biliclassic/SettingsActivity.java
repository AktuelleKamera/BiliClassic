package tv.biliclassic;

import tv.biliclassic.util.Quality;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.text.ClipboardManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;

import tv.biliclassic.download.DownloadPathUtil;
import tv.biliclassic.subsettings.DecoderSettingsActivity;
import tv.biliclassic.util.FolderPickerDialog;
import tv.biliclassic.util.KeyBindingUtil;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.LocaleHelper;
import tv.biliclassic.util.PermissionUtil;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.biliclassic.util.UpdateUtil;

import tv.biliclassic.util.SdkHelper;
import tv.biliclassic.util.DeviceUtils;
import tv.biliclassic.util.DeviceUtil;
import tv.biliclassic.util.DialogUtil;
public class SettingsActivity extends BaseActivity {

    // 播放器偏好
    private static final String KEY_PLAYER_PREFERENCE = "player_preference";
    private static final String KEY_AUTO_CHECK_UPDATE = "auto_check_update";
    private static final String KEY_DEFAULT_TAB = "default_tab";
    public static final String KEY_VIDEO_QUALITY = "video_quality";
    private static final String KEY_VIDEO_QUALITY_DASH = "video_quality_dash";
    private static final String KEY_MODERN_MODE = "modern_mode";
    private static final String KEY_PORTRAIT_MODE = "portrait_mode";
    private static final String KEY_NFC_SYNC = "nfc_sync_enabled";
    private static final String KEY_NFC_TRANSPORT = "nfc_transport_mode";
    private static final String KEY_DASH_CODEC = "dash_video_codec";
    public static final String KEY_DECODER_TYPE = "decoder_type";
    private static final String KEY_BUILTIN_PLAYER = "use_builtin_player";
    private static final String KEY_ONLINE_PLAY = "online_play";
    private static final String KEY_CONVERT_PLAY = "convert_play";

    // 转码播放服务（自定义域名）
    // 注意：必须用 http（非 https）——HTC G1 的 Android 1.6 证书库太老，
    // 无法校验现代 HTTPS 证书链，https 会报 "Not trusted server certificate"
    private static final String CONVERT_API_BASE = "http://convert.awmc233.cn";
    // 主服务器（新）失败时回退：110.42.99.9:9000（主要备用）→ convert.biliclassic.cn（旧）
    private static final String CONVERT_API_BASE_FALLBACK = "http://110.42.99.9:9000";
    private static final String CONVERT_API_BASE_FALLBACK2 = "http://convert.biliclassic.cn";
    private static final String CONVERT_BUCKET = "video-storage-biliclassic";
    private static final String CONVERT_REGION = "us-east-005";

    // 视频画质（B站 API 标准值）

    // 播放器偏好值
    private static final int PLAYER_AUTO = -1;
    private static final int PLAYER_MX_AD = 0;
    private static final int PLAYER_MX_PRO = 1;
    private static final int PLAYER_MOBO = 2;
    private static final int PLAYER_VLC = 3;
    private static final int PLAYER_VPLAYER = 4;
    private static final int PLAYER_ROCKPLAYER = 5;
    private static final int PLAYER_QQPLAYER = 6;
    private static final int PLAYER_SYSTEM = 7;
    private static final int PLAYER_BUILTIN = 8;
    private static final int PLAYER_LIANGWAN = 9;
    private static final int PLAYER_MOBO_PRO = 11;
    private static final int PLAYER_RETRO = 12;

    // 首页 Tab 索引
    private static final int TAB_PROFILE = 0;
    private static final int TAB_HOME = 1;
    private static final int TAB_NEW_ANIME = 2;
    private static final int TAB_TIMELINE = 3;
    private static final int TAB_RECOMMEND = 4;
    private static final int TAB_DYNAMIC = 5;
    private static final int TAB_ABOUT = 6;

    // 解码方式
    private static final int DECODER_SYSTEM = 0;
    private static final int DECODER_IJK_HARD = 1;
    private static final int DECODER_IJK_SOFT = 2;

    // 主题设置
    public static final String KEY_UI_THEME = "ui_theme";
    public static final int THEME_CLASSIC = 0;
    public static final int THEME_METRO = 1;
    /** 自定义背景图片（内部文件绝对路径，空=默认纹理/白底）。 */
    public static final String KEY_METRO_BG = "metro_bg_path";
    private static final int REQ_PICK_METRO_BG = 7001;
    private static final int REQ_CROP = 7002;

    // 内置播放器最低系统版本要求（已解除 Android 2.3 限制，所有版本均可选择；
    // 老设备上若 IJK native 库加载失败，BiliPlayerActivity 会自动回退系统解码器）
    private static final int MIN_SDK_FOR_BUILTIN = 1;
    // IJK 硬解最低系统版本要求 (Android 4.1 / API 16)
    private static final int MIN_SDK_FOR_IJK_HARDWARE = 16;

    private TextView cacheSizeText;
    private LinearLayout clearCacheItem;
    private TextView playCacheSizeText;
    private LinearLayout clearPlayCacheItem;
    private TextView downloadLocationText;
    private LinearLayout downloadLocationItem;
    private LinearLayout playerChoiceItem;
    private TextView playerChoiceText;
    private LinearLayout decoderChoiceItem;
    private TextView decoderChoiceText;
    private LinearLayout playStreamFormatItem;
    private TextView playStreamFormatText;
    private LinearLayout dashCodecItem;
    private TextView dashCodecText;
    private LinearLayout nfcTransportItem;
    private TextView nfcTransportText;
    private LinearLayout convertFormatItem;
    private TextView convertFormatText;
    private LinearLayout defaultTabItem;
    private TextView defaultTabText;
    private LinearLayout videoQualityItem;
    private TextView videoQualityText;

    private LinearLayout themeItem;
    private TextView themeText;
    private LinearLayout metroBgItem;
    private TextView metroBgText;

    private TextView echoHoleText;
    private LinearLayout echoHoleItem;
    private int mLastEchoIndex = -1;

    private TextView crashLogSizeText;
    private LinearLayout clearCrashLogItem;

    private LinearLayout checkUpdateItem;
    private TextView checkUpdateText;

    private CheckBox checkboxAutoUpdate;
    private LinearLayout autoCheckUpdateItem;

    // 现代模式开关
    private CheckBox checkboxModernMode;
    private LinearLayout modernModeItem;

    // 竖屏模式（推荐流）开关
    private CheckBox checkboxPortraitMode;
    private LinearLayout portraitModeItem;

    private CheckBox checkboxCast;
    private LinearLayout castItem;

    // 在线播放开关
    private LinearLayout onlinePlayItem;
    private TextView onlinePlayText;

    private CheckBox checkboxRoundScreenCenter;
    private CheckBox checkboxNightMode;

    private Handler mainHandler = new Handler();

    // 按键导航：设置页可交互条目（方向键上下移动光标，确认键触发点击）
    private java.util.List<View> mKeyNavItems = new java.util.ArrayList<View>();
    private int mKeyNavIndex = -1;

    // 是否已用遥控器按键导航过（触屏用户未按键时不高亮第一项）
    private boolean mKeyNavActive = false;

    private int currentVersionCode = -1;
    private String currentVersionName = "";

    // 原版设置页右上角无搜索与溢出按钮
    @Override
    protected boolean hasTitleActions() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        initRoundTitleBar();

        try {
            currentVersionCode = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            currentVersionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            currentVersionCode = 0;
            currentVersionName = "0.0.0";
        }

        ImageView btnBack = (ImageView) findViewById(R.id.btn_back);
        if (btnBack != null) {
            btnBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }

        // 按键绑定入口
        LinearLayout helpTutorialItem = (LinearLayout) findViewById(R.id.help_tutorial_item);
        if (helpTutorialItem != null) {
            helpTutorialItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(SettingsActivity.this, HelpListActivity.class));
                }
            });
        }

        LinearLayout keyBindingItem = (LinearLayout) findViewById(R.id.key_binding_item);
        if (keyBindingItem != null) {
            keyBindingItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent intent = new Intent(SettingsActivity.this, KeyBindingSetupActivity.class);
                    intent.putExtra("mode", "rebind");
                    startActivity(intent);
                }
            });
        }

        // 图片加载线程数设置
        LinearLayout threadItem = (LinearLayout) findViewById(R.id.image_thread_item);
        final TextView threadText = (TextView) findViewById(R.id.image_thread_text);
        updateImageThreadDisplay(threadText);

        if (threadItem != null) {
            threadItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showImageThreadDialog(threadText);
                }
            });
        }

        // 弹窗样式选择（2.3不支持，直接隐藏该项）
        LinearLayout dialogStyleItem = (LinearLayout) findViewById(R.id.dialog_style_item);
        if (tv.biliclassic.util.SdkHelper.getSdkInt() < 11) {
            if (dialogStyleItem != null) dialogStyleItem.setVisibility(View.GONE);
        } else {
            final TextView dialogStyleText = (TextView) findViewById(R.id.dialog_style_text);
            updateDialogStyleDisplay(dialogStyleText);
            if (dialogStyleItem != null) {
                dialogStyleItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showDialogStyleDialog(dialogStyleText);
                    }
                });
            }
        }

        // 横屏模式开关
        final CheckBox nfcSyncCheckbox = (CheckBox) findViewById(R.id.checkbox_nfc_sync);
        LinearLayout nfcSyncItem = (LinearLayout) findViewById(R.id.nfc_sync_item);
        if (nfcSyncCheckbox != null) {
            nfcSyncCheckbox.setChecked(isNfcSyncEnabled());
            nfcSyncCheckbox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(KEY_NFC_SYNC, isChecked);
                    if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 19
                            && getNfcTransportMode() == 1) {
                        if (isChecked) {
                            tv.biliclassic.nfc.NfcSyncCompat.attachReader(SettingsActivity.this);
                        } else {
                            tv.biliclassic.nfc.NfcSyncCompat.detachReader(SettingsActivity.this);
                        }
                    } else if (!isChecked
                            && tv.biliclassic.util.SdkHelper.getSdkInt() >= 9) {
                        tv.biliclassic.nfc.NfcSyncHelper.detach(SettingsActivity.this);
                    }
                }
            });
            if (nfcSyncItem != null) {
                nfcSyncItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        nfcSyncCheckbox.toggle();
                    }
                });
            }
        }

        LinearLayout nfcSendItem = (LinearLayout) findViewById(R.id.nfc_sync_send_item);
        if (nfcSendItem != null) {
            if (tv.biliclassic.util.SdkHelper.getSdkInt() < 29) {
                nfcSendItem.setVisibility(View.GONE);
            } else {
                nfcSendItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!isNfcSyncEnabled()) {
                            Toast.makeText(SettingsActivity.this,
                                    getString(R.string.nfc_sync_need_enable),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        tv.biliclassic.nfc.NfcSyncCompat.startSender(SettingsActivity.this);
                    }
                });
            }
        }

        nfcTransportItem = (LinearLayout) findViewById(R.id.nfc_transport_item);
        nfcTransportText = (TextView) findViewById(R.id.nfc_transport_text);
        if (nfcTransportItem != null && nfcTransportText != null) {
            if (tv.biliclassic.util.SdkHelper.getSdkInt() < 19
                    || tv.biliclassic.util.SdkHelper.getSdkInt() >= 34) {
                nfcTransportItem.setVisibility(View.GONE);
            } else {
                updateNfcTransportDisplay();
                nfcTransportItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showNfcTransportDialog();
                    }
                });
            }
        }

        final CheckBox landscapeCheckbox = (CheckBox) findViewById(R.id.checkbox_landscape);
        LinearLayout landscapeItem = (LinearLayout) findViewById(R.id.landscape_item);

        if (landscapeCheckbox != null) {
            // 识别的横屏老设备默认开启，用户仍可手动关闭
            boolean landscapeEnabled = SharedPreferencesUtil.getBoolean(
                    KEY_LANDSCAPE_ENABLED, isLandscapeDevice());
            landscapeCheckbox.setChecked(landscapeEnabled);

            landscapeCheckbox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(KEY_LANDSCAPE_ENABLED, isChecked);
                    tv.biliclassic.util.OrientationAlias.updateLauncher(
                            SettingsActivity.this, isChecked);

                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启横屏模式，正在重启..." : "已关闭横屏模式，正在重启...",
                            Toast.LENGTH_SHORT).show();

                    Intent intent = new Intent();
                    intent.setClassName(SettingsActivity.this,
                            isChecked ? "tv.biliclassic.MainActivityLandscape"
                                    : "tv.biliclassic.MainActivity");
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                }
            });

            if (landscapeItem != null) {
                landscapeItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        landscapeCheckbox.toggle();
                    }
                });
            }
        }

        // 现代模式开关
        checkboxModernMode = (CheckBox) findViewById(R.id.checkbox_modern_mode);
        modernModeItem = (LinearLayout) findViewById(R.id.modern_mode_item);

        if (checkboxModernMode != null) {
            boolean modernModeEnabled = SharedPreferencesUtil.getBoolean(KEY_MODERN_MODE, false);
            checkboxModernMode.setChecked(modernModeEnabled);

            checkboxModernMode.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(KEY_MODERN_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启现代模式，重启后生效" : "已关闭现代模式，重启后生效",
                            Toast.LENGTH_SHORT).show();
                }
            });

            if (modernModeItem != null) {
                modernModeItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxModernMode.toggle();
                    }
                });
            }
        }

        // 竖屏模式（推荐流）开关
        checkboxPortraitMode = (CheckBox) findViewById(R.id.checkbox_portrait_mode);
        portraitModeItem = (LinearLayout) findViewById(R.id.portrait_mode_item);
        if (checkboxPortraitMode != null) {
            boolean portraitEnabled = SharedPreferencesUtil.getBoolean(KEY_PORTRAIT_MODE, false);
            checkboxPortraitMode.setChecked(portraitEnabled);
            checkboxPortraitMode.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(KEY_PORTRAIT_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启竖屏模式，重启后生效" : "已关闭竖屏模式，重启后生效",
                            Toast.LENGTH_SHORT).show();
                }
            });
            if (portraitModeItem != null) {
                portraitModeItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxPortraitMode.toggle();
                    }
                });
            }
        }

        // 投屏（Miracast）开关：开启后点播放先跳系统投屏设置
        checkboxCast = (CheckBox) findViewById(R.id.checkbox_cast);
        castItem = (LinearLayout) findViewById(R.id.cast_item);
        if (checkboxCast != null) {
            checkboxCast.setChecked(tv.biliclassic.util.MiracastUtil.isCastEnabled());
            checkboxCast.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    tv.biliclassic.util.MiracastUtil.setCastEnabled(isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启投屏：点击播放将打开系统投屏设置"
                                      : "已关闭投屏",
                            Toast.LENGTH_SHORT).show();
                }
            });
            if (castItem != null) {
                castItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxCast.toggle();
                    }
                });
            }
        }

        // 在线播放：视频画质区，点击弹窗选择
        onlinePlayItem = (LinearLayout) findViewById(R.id.online_play_item);
        onlinePlayText = (TextView) findViewById(R.id.online_play_text);

        if (onlinePlayItem != null) {
            if (!SharedPreferencesUtil.contains(KEY_ONLINE_PLAY)) {
                SharedPreferencesUtil.putBoolean(KEY_ONLINE_PLAY, isBuiltinPlayerSupported());
            }
            updateOnlinePlayDisplay();

            onlinePlayItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showOnlinePlayDialog();
                }
            });
        }

        // 转码播放开关 - 安卓5.0及以上、或有NEON的设备隐藏（仅老旧无NEON低配置设备可用）
        LinearLayout convertPlayItem = (LinearLayout) findViewById(R.id.convert_play_item);
        if (convertPlayItem != null) {
            if (!DeviceUtils.isTranscodePlaySupported()) {
                convertPlayItem.setVisibility(View.GONE);
                SharedPreferencesUtil.putBoolean(KEY_CONVERT_PLAY, false);
            } else {
                final CheckBox checkboxConvertPlay = (CheckBox) findViewById(R.id.checkbox_convert_play);
                if (checkboxConvertPlay != null) {
                    checkboxConvertPlay.setChecked(isConvertPlayEnabled());
                    convertPlayItem.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            checkboxConvertPlay.toggle();
                        }
                    });
                    checkboxConvertPlay.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                            SharedPreferencesUtil.putBoolean(KEY_CONVERT_PLAY, isChecked);
                            Toast.makeText(SettingsActivity.this,
                                    isChecked ? getString(R.string.settingsactivity_toast_convert_play_on)
                                              : getString(R.string.settingsactivity_toast_convert_play_off),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }

        // 转码格式选择 - 与转码播放开关同条件显示（仅老旧无NEON低配置设备可用）
        convertFormatItem = (LinearLayout) findViewById(R.id.convert_format_item);
        convertFormatText = (TextView) findViewById(R.id.convert_format_text);
        if (convertFormatItem != null) {
            if (!DeviceUtils.isTranscodePlaySupported()) {
                convertFormatItem.setVisibility(View.GONE);
            } else {
                updateConvertFormatDisplay();
                convertFormatItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showConvertFormatDialog();
                    }
                });
            }
        }

        // 圆形屏幕居中开关（手动覆盖：系统镜像检测不到圆屏时手动开启）
        checkboxRoundScreenCenter = (CheckBox) findViewById(R.id.checkbox_round_screen_center);
        final LinearLayout roundScreenCenterItem = (LinearLayout) findViewById(R.id.round_screen_center_item);
        if (roundScreenCenterItem != null && checkboxRoundScreenCenter != null) {
            boolean roundCenter = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.ROUND_SCREEN_CENTER, false);
            checkboxRoundScreenCenter.setChecked(roundCenter);
            checkboxRoundScreenCenter.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.ROUND_SCREEN_CENTER, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启圆形屏幕居中" : "已关闭圆形屏幕居中",
                            Toast.LENGTH_SHORT).show();
                }
            });
            roundScreenCenterItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkboxRoundScreenCenter.toggle();
                }
            });
        }

        // 夜间模式开关
        checkboxNightMode = (CheckBox) findViewById(R.id.checkbox_night_mode);
        final LinearLayout nightModeItem = (LinearLayout) findViewById(R.id.night_mode_item);
        if (nightModeItem != null && checkboxNightMode != null) {
            boolean nightMode = tv.biliclassic.util.UiSkin.isNight();
            checkboxNightMode.setChecked(nightMode);
            checkboxNightMode.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.NIGHT_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启夜间模式" : "已关闭夜间模式",
                            Toast.LENGTH_SHORT).show();
                    // 立即应用：重算窗口背景（含自定义图的模糊/遮罩）并套用皮肤
                    tv.biliclassic.util.BgUtil.clearCache();
                    tv.biliclassic.util.BgUtil.applyWindowBackground(SettingsActivity.this);
                    tv.biliclassic.util.UiSkin.apply(SettingsActivity.this);
                }
            });
            nightModeItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkboxNightMode.toggle();
                }
            });
        }

        // 头像缓存管理
        cacheSizeText = (TextView) findViewById(R.id.cache_size);
        clearCacheItem = (LinearLayout) findViewById(R.id.clear_cache_item);

        updateCacheSize();

        clearCacheItem.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showClearCacheDialog();
            }
        });

        // 播放缓存管理
        playCacheSizeText = (TextView) findViewById(R.id.play_cache_size);
        clearPlayCacheItem = (LinearLayout) findViewById(R.id.clear_play_cache_item);

        updatePlayCacheSize();

        if (clearPlayCacheItem != null) {
            clearPlayCacheItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showClearPlayCacheDialog();
                }
            });
        }

        // 离线缓存位置
        downloadLocationItem = (LinearLayout) findViewById(R.id.download_location_item);
        downloadLocationText = (TextView) findViewById(R.id.download_location_text);
        if (downloadLocationItem != null && downloadLocationText != null) {
            updateDownloadLocationDisplay();
            downloadLocationItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDownloadLocationDialog();
                }
            });
        }

        // Cookie 导入导出
        LinearLayout cookieItem = (LinearLayout) findViewById(R.id.cookie_manage_item);
        if (cookieItem != null) {
            cookieItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showCookieDialog();
                }
            });
        }

        // 回声洞
        echoHoleText = (TextView) findViewById(R.id.echo_hole_text);
        echoHoleItem = (LinearLayout) findViewById(R.id.echo_hole_item);

        if (echoHoleItem != null) {
            echoHoleItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadEchoHole();
                }
            });
        }

        // 回声洞投稿
        LinearLayout echoSubmitItem = (LinearLayout) findViewById(R.id.echo_submit_item);
        if (echoSubmitItem != null) {
            echoSubmitItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        String model = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
                        // HTC Desire HD 这类机型 Build.MODEL 只有 "Desire HD"，补上厂商名更易认
                        String mfr = "";
                        try {
                            mfr = String.valueOf(android.os.Build.class
                                    .getField("MANUFACTURER").get(null));
                        } catch (Throwable t) {
                        }
                        if (mfr.length() > 0 && model.length() > 0
                                && !model.toLowerCase().startsWith(mfr.toLowerCase())) {
                            model = mfr + " " + model;
                        }
                        String url = "http://oldpods.cn/biliclassic_echo.php?model="
                                + java.net.URLEncoder.encode(model, "UTF-8");
                        Intent intent = new Intent(SettingsActivity.this, WebViewActivity.class);
                        intent.putExtra("url", url);
                        intent.putExtra("title", getString(R.string.echo_submit));
                        startActivity(intent);
                    } catch (Throwable t) {
                    }
                }
            });
        }

        // 播放器选择
        playerChoiceItem = (LinearLayout) findViewById(R.id.player_choice_item);
        playerChoiceText = (TextView) findViewById(R.id.player_choice_text);

        if (playerChoiceItem != null) {
            updatePlayerChoiceDisplay();
            playerChoiceItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPlayerChoiceDialog();
                }
            });
        }

        // 解码方式选择
        decoderChoiceItem = (LinearLayout) findViewById(R.id.decoder_choice_item);
        decoderChoiceText = (TextView) findViewById(R.id.decoder_choice_text);
        if (decoderChoiceItem != null) {
            updateDecoderChoiceDisplay();
            decoderChoiceItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDecoderChoiceDialog();
                }
            });
        }

        // 播放流格式选择
        playStreamFormatItem = (LinearLayout) findViewById(R.id.play_stream_format_item);
        playStreamFormatText = (TextView) findViewById(R.id.play_stream_format_text);

        if (playStreamFormatItem != null) {
            updatePlayStreamFormatDisplay();
            playStreamFormatItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPlayStreamFormatDialog();
                }
            });
        }

        dashCodecItem = (LinearLayout) findViewById(R.id.dash_codec_item);
        dashCodecText = (TextView) findViewById(R.id.dash_codec_text);
        if (dashCodecItem != null) {
            updateDashCodecDisplay();
            dashCodecItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDashCodecDialog();
                }
            });
        }

        // 解码设置入口
        LinearLayout decoderSettingsItem = (LinearLayout) findViewById(R.id.decoder_settings_item);
        if (decoderSettingsItem != null) {
            decoderSettingsItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(SettingsActivity.this, DecoderSettingsActivity.class));
                }
            });
        }

        // 视频渲染方式选择 - 仅 API 14+ 可用
        LinearLayout rendererTypeItem = (LinearLayout) findViewById(R.id.renderer_type_item);
        final TextView rendererTypeText = (TextView) findViewById(R.id.renderer_type_text);
        if (rendererTypeItem != null && rendererTypeText != null) {
            if (SdkHelper.getSdkInt() < 14) {
                rendererTypeItem.setVisibility(View.GONE);
            } else {
                updateRendererTypeDisplay(rendererTypeText);
                rendererTypeItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showRendererTypeDialog(rendererTypeText);
                    }
                });
            }
        }

        final CheckBox watchLayoutTest = (CheckBox) findViewById(R.id.checkbox_watch_layout_test);
        final LinearLayout watchLayoutTestItem = (LinearLayout) findViewById(R.id.watch_layout_test_item);
        if (watchLayoutTest != null && watchLayoutTestItem != null) {
            watchLayoutTest.setChecked(SharedPreferencesUtil.getBoolean(
                    DeviceUtil.KEY_WATCH_LAYOUT_TEST, false));
            watchLayoutTest.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(DeviceUtil.KEY_WATCH_LAYOUT_TEST, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            getString(isChecked ? R.string.watch_layout_test_enabled
                                    : R.string.watch_layout_test_disabled),
                            Toast.LENGTH_SHORT).show();
                }
            });
            watchLayoutTestItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    watchLayoutTest.toggle();
                }
            });
        }

        // 弹幕引擎选择
        LinearLayout danmakuEngineItem = (LinearLayout) findViewById(R.id.danmaku_engine_item);
        final TextView danmakuEngineText = (TextView) findViewById(R.id.danmaku_engine_text);
        if (danmakuEngineItem != null && danmakuEngineText != null) {
            updateDanmakuEngineDisplay(danmakuEngineText);
            danmakuEngineItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDanmakuEngineDialog(danmakuEngineText);
                }
            });
        }

        // 弹幕渲染方式
        LinearLayout danmakuRenderModeItem = (LinearLayout) findViewById(R.id.danmaku_render_mode_item);
        final TextView danmakuRenderModeText = (TextView) findViewById(R.id.danmaku_render_mode_text);
        if (danmakuRenderModeItem != null && danmakuRenderModeText != null) {
            updateDanmakuRenderModeDisplay(danmakuRenderModeText);
            danmakuRenderModeItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDanmakuRenderModeDialog(danmakuRenderModeText);
                }
            });
        }

        // 主题设置：Metro / Classic
        themeItem = (LinearLayout) findViewById(R.id.theme_item);
        themeText = (TextView) findViewById(R.id.theme_text);
        if (themeItem != null && themeText != null) {
            updateThemeDisplay(themeText);
            themeItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showThemeDialog(themeText);
                }
            });
        }

        // Metro 背景图片：自定义，自动拉伸铺满
        metroBgItem = (LinearLayout) findViewById(R.id.metro_bg_item);
        metroBgText = (TextView) findViewById(R.id.metro_bg_text);
        if (metroBgItem != null && metroBgText != null) {
            updateMetroBgDisplay(metroBgText);
            metroBgItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showMetroBgDialog(metroBgText);
                }
            });
        }

        // 默认首页选择
        defaultTabItem = (LinearLayout) findViewById(R.id.default_tab_item);
        defaultTabText = (TextView) findViewById(R.id.default_tab_text);

        if (defaultTabItem != null) {
            updateDefaultTabDisplay();
            defaultTabItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDefaultTabDialog();
                }
            });
        }

        // 语言选择
        LinearLayout recommendColumnsItem =
                (LinearLayout) findViewById(R.id.recommend_columns_item);
        final TextView recommendColumnsText =
                (TextView) findViewById(R.id.recommend_columns_text);
        if (recommendColumnsItem != null && recommendColumnsText != null) {
            updateRecommendColumnsDisplay(recommendColumnsText);
            recommendColumnsItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRecommendColumnsDialog(recommendColumnsText);
                }
            });
        }

        LinearLayout localeItem = (LinearLayout) findViewById(R.id.locale_item);
        final TextView localeText = (TextView) findViewById(R.id.locale_text);

        if (localeItem != null && localeText != null) {
            updateLocaleDisplay(localeText);
            localeItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showLocaleDialog(localeText);
                }
            });
        }

        // 视频画质选择
        videoQualityItem = (LinearLayout) findViewById(R.id.video_quality_item);
        videoQualityText = (TextView) findViewById(R.id.video_quality_text);

        if (videoQualityItem != null) {
            updateVideoQualityDisplay();
            videoQualityItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showVideoQualityDialog();
                }
            });
        }

        // 设备信息入口
        LinearLayout tls12Item = (LinearLayout) findViewById(R.id.tls12_item);
        TextView tls12Section = (TextView) findViewById(R.id.tls12_section);
        final CheckBox checkboxTls12 = (CheckBox) findViewById(R.id.checkbox_tls12);
        boolean tlsSupported = tv.biliclassic.util.WolfTls.isSupportedEnvironment();
        if (tls12Section != null) {
            tls12Section.setVisibility(tlsSupported ? View.VISIBLE : View.GONE);
        }
        if (tls12Item != null && checkboxTls12 != null) {
            tls12Item.setVisibility(tlsSupported ? View.VISIBLE : View.GONE);
            if (tlsSupported) {
                checkboxTls12.setChecked(SharedPreferencesUtil.getBoolean("tls12_wolfssl", false));
                checkboxTls12.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        SharedPreferencesUtil.putBoolean("tls12_wolfssl", isChecked);
                    }
                });
                tls12Item.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxTls12.toggle();
                    }
                });
            }
        }

        LinearLayout deviceInfoItem = (LinearLayout) findViewById(R.id.device_info_item);
        if (deviceInfoItem != null) {
            deviceInfoItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(SettingsActivity.this, DeviceInfoActivity.class));
                }
            });
        }

        // 崩溃日志管理
        crashLogSizeText = (TextView) findViewById(R.id.crash_log_size);
        clearCrashLogItem = (LinearLayout) findViewById(R.id.clear_crash_log_item);

        updateCrashLogSize();

        if (clearCrashLogItem != null) {
            clearCrashLogItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showClearCrashLogDialog();
                }
            });
        }

        // 检查更新
        checkUpdateItem = (LinearLayout) findViewById(R.id.check_update_item);
        checkUpdateText = (TextView) findViewById(R.id.check_update_text);

        if (checkUpdateItem != null) {
            checkUpdateItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkForUpdate();
                }
            });
        }

        // 自动检查更新开关
        checkboxAutoUpdate = (CheckBox) findViewById(R.id.checkbox_auto_update);
        autoCheckUpdateItem = (LinearLayout) findViewById(R.id.auto_check_update_item);

        boolean autoUpdateEnabled = SharedPreferencesUtil.getBoolean(KEY_AUTO_CHECK_UPDATE, true);
        if (checkboxAutoUpdate != null) {
            checkboxAutoUpdate.setChecked(autoUpdateEnabled);
        }

        if (autoCheckUpdateItem != null) {
            autoCheckUpdateItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkboxAutoUpdate.toggle();
                    boolean current = checkboxAutoUpdate.isChecked();
                    SharedPreferencesUtil.putBoolean(KEY_AUTO_CHECK_UPDATE, current);
                    Toast.makeText(SettingsActivity.this,
                            current ? "已开启自动检查更新" : "已关闭自动检查更新",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }

        final View webpItem = findViewById(R.id.webp_images_item);
        final CheckBox webpCheckbox = (CheckBox) findViewById(R.id.checkbox_webp_images);
        if (webpItem != null && webpCheckbox != null) {
            if (SdkHelper.getSdkInt() < 18) {
                webpItem.setVisibility(View.GONE);
            } else {
                webpCheckbox.setChecked(tv.biliclassic.util.ImageLoader.isWebpPreferred());
                webpCheckbox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PREFER_WEBP_IMAGES, isChecked);
                    }
                });
                webpItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        webpCheckbox.toggle();
                    }
                });
            }
        }

        // 无图模式开关
        final CheckBox checkboxNoImage = (CheckBox) findViewById(R.id.checkbox_no_image_mode);
        LinearLayout noImageItem = (LinearLayout) findViewById(R.id.no_image_mode_item);

        if (checkboxNoImage != null) {
            boolean noImageEnabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NO_IMAGE_MODE, false);
            checkboxNoImage.setChecked(noImageEnabled);

            checkboxNoImage.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.NO_IMAGE_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启无图模式，将不加载任何图片" : "已关闭无图模式",
                            Toast.LENGTH_SHORT).show();
                }
            });

            if (noImageItem != null) {
                noImageItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxNoImage.toggle();
                    }
                });
            }
        }

        // 隐私模式开关（不记录播放历史）
        // 平板模式：强制按平板或手机版式渲染
        final CheckBox checkboxTabletMode = (CheckBox) findViewById(R.id.checkbox_tablet_mode);
        LinearLayout tabletModeItem = (LinearLayout) findViewById(R.id.tablet_mode_item);

        if (checkboxTabletMode != null) {
            checkboxTabletMode.setChecked(tv.biliclassic.util.DeviceUtil.isTabletMode(getResources()));

            checkboxTabletMode.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    tv.biliclassic.util.DeviceUtil.setTabletMode(isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启：强制按平板版式显示，重启后完全生效"
                                      : "已关闭：强制按手机版式显示，重启后完全生效",
                            Toast.LENGTH_SHORT).show();
                }
            });

            if (tabletModeItem != null) {
                tabletModeItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxTabletMode.toggle();
                    }
                });
            }
        }

        final CheckBox checkboxPrivacy = (CheckBox) findViewById(R.id.checkbox_privacy_mode);
        LinearLayout privacyItem = (LinearLayout) findViewById(R.id.privacy_mode_item);

        if (checkboxPrivacy != null) {
            boolean privacyEnabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVACY_MODE, false);
            checkboxPrivacy.setChecked(privacyEnabled);

            checkboxPrivacy.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PRIVACY_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启隐私模式，不记录播放历史" : "已关闭隐私模式",
                            Toast.LENGTH_SHORT).show();
                }
            });

            if (privacyItem != null) {
                privacyItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxPrivacy.toggle();
                    }
                });
            }
        }

        // 无痕模式开关（不携带登录 Cookie）
        final CheckBox checkboxIncognito = (CheckBox) findViewById(R.id.checkbox_incognito_mode);
        LinearLayout incognitoItem = (LinearLayout) findViewById(R.id.incognito_mode_item);

        if (checkboxIncognito != null) {
            boolean incognitoEnabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.INCOGNITO_MODE, false);
            checkboxIncognito.setChecked(incognitoEnabled);

            checkboxIncognito.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.INCOGNITO_MODE, isChecked);
                    Toast.makeText(SettingsActivity.this,
                            isChecked ? "已开启无痕模式，不携带登录 Cookie" : "已关闭无痕模式",
                            Toast.LENGTH_SHORT).show();
                }
            });

            if (incognitoItem != null) {
                incognitoItem.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        checkboxIncognito.toggle();
                    }
                });
            }
        }

        initKeyNavigation();
    }

    /**
     * 收集设置页所有可交互条目（id 以 _item 结尾的 LinearLayout），
     * 供遥控器方向键/确认键导航。
     */
    private void initKeyNavigation() {
        mKeyNavItems.clear();
        ScrollView scrollView = (ScrollView) findViewById(R.id.settings_scroll);
        if (scrollView == null || scrollView.getChildCount() == 0) {
            return;
        }
        ViewGroup container = (ViewGroup) scrollView.getChildAt(0);
        if (container == null) {
            return;
        }
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child instanceof LinearLayout
                    && child.getVisibility() == View.VISIBLE
                    && child.getId() != View.NO_ID
                    && child.getBackground() instanceof android.graphics.drawable.StateListDrawable) {
                mKeyNavItems.add(child);
            }
        }
        if (mKeyNavItems.size() > 0) {
            mKeyNavIndex = 0;
            // 触屏用户未按键时不高亮第一项，等首次按键再显示
            applyKeyNavHighlight();
        }
    }

    /**
     * 刷新按键导航高亮：只有当前选中条目显示粉色边框背景，
     * 其余条目恢复白色背景。Android 2.x 无 getBackground 便捷处理，直接设色。
     * 触屏用户未按键时（mKeyNavActive=false）不做任何修改，避免误高亮第一项。
     */
    private void applyKeyNavHighlight() {
        if (!mKeyNavActive) {
            return;
        }
        for (int i = 0; i < mKeyNavItems.size(); i++) {
            View v = mKeyNavItems.get(i);
            v.setBackgroundColor(i == mKeyNavIndex ? 0x66D86DA5 : 0xFFFFFFFF);
        }
    }

    /**
     * 移动按键导航光标并滚动到可见。方向：-1 上，+1 下。
     */
    private void moveKeyNav(int direction) {
        if (mKeyNavItems.size() == 0) {
            return;
        }
        int next = mKeyNavIndex + direction;
        if (next < 0) {
            next = 0;
        } else if (next >= mKeyNavItems.size()) {
            next = mKeyNavItems.size() - 1;
        }
        if (next != mKeyNavIndex) {
            mKeyNavIndex = next;
            applyKeyNavHighlight();
            scrollKeyNavToVisible(mKeyNavItems.get(mKeyNavIndex));
        }
    }

    /** 滚动 ScrollView 让选中条目完整可见。 */
    private void scrollKeyNavToVisible(View item) {
        ScrollView scrollView = (ScrollView) findViewById(R.id.settings_scroll);
        if (scrollView == null || item == null) {
            return;
        }
        int top = item.getTop();
        int bottom = item.getBottom();
        int scrollY = scrollView.getScrollY();
        int height = scrollView.getHeight();
        if (top < scrollY) {
            scrollView.smoothScrollTo(0, Math.max(0, top));
        } else if (bottom > scrollY + height) {
            scrollView.smoothScrollTo(0, bottom - height);
        }
    }

    /**
     * 遥控器方向键：上下移动光标，确认键触发选中条目点击。
     * 仅在没有任何子 View 获得焦点（弹窗未打开）时生效。
     */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (mKeyNavItems.size() > 0
                && event.getAction() == android.view.KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            int action = KeyBindingUtil.classify(event.getKeyCode());
            if (action == KeyBindingUtil.ACTION_UP) {
                mKeyNavActive = true;
                moveKeyNav(-1);
                return true;
            } else if (action == KeyBindingUtil.ACTION_DOWN) {
                mKeyNavActive = true;
                moveKeyNav(1);
                return true;
            } else if (action == KeyBindingUtil.ACTION_CONFIRM) {
                if (mKeyNavIndex >= 0 && mKeyNavIndex < mKeyNavItems.size()) {
                    mKeyNavActive = true;
                    applyKeyNavHighlight();
                    mKeyNavItems.get(mKeyNavIndex).performClick();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }


    // 判断是否支持 IJK 硬解：
    // 仅 Android 4.1+ (API 16+) 支持（MediaCodec 此后才可用）。
    // 4.1 以下一律不支持：设置里隐藏"IJK 硬解"选项，
    // 已存储的硬解选择由 getDecoderType() 强制回退系统解码器。
    private static boolean isIjkHardwareSupported() {
        return SdkHelper.getSdkInt() >= MIN_SDK_FOR_IJK_HARDWARE;
    }

    // 获取在线播放状态
    public static boolean isOnlinePlayEnabled() {
        // 默认：所有版本均开启在线播放（老设备上内置播放器加载失败会自动回退系统解码器）
        boolean defaultEnabled = isBuiltinPlayerSupported();
        boolean online = SharedPreferencesUtil.getBoolean(KEY_ONLINE_PLAY, defaultEnabled);
        return online;
    }

    // 获取转码播放状态（转码播放服务地址）
    public static boolean isConvertPlayEnabled() {
        // 老设备（ARMv5 / 无 VFP 的 ARMv6）默认开转码，转成 240P 后能硬解
        return SharedPreferencesUtil.getBoolean(KEY_CONVERT_PLAY,
                DeviceUtils.needsTranscodeForHwDecode());
    }

    // 转码播放服务地址（SCF Web 函数 /transcode）
    public static String getConvertPlayApiBase() {
        return CONVERT_API_BASE;
    }

    public static String getConvertPlayApiBaseFallback() {
        return CONVERT_API_BASE_FALLBACK;
    }

    public static String getConvertPlayApiBaseFallback2() {
        return CONVERT_API_BASE_FALLBACK2;
    }

    public static String getConvertPlayApiUrl() {
        return CONVERT_API_BASE + "/transcode";
    }

    public static String getConvertPlayBucket() {
        return CONVERT_BUCKET;
    }

    public static String getConvertPlayRegion() {
        return CONVERT_REGION;
    }

    // 获取现代模式状态
    public static boolean isModernModeEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_MODERN_MODE, false);
    }

    public static boolean isPortraitModeEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_PORTRAIT_MODE, false);
    }

    public static boolean isNfcSyncEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_NFC_SYNC, false);
    }

    // 获取放送时间表 API URL
    public static String getTimelineApiUrl() {
        if (isModernModeEnabled()) {
            return "http://www.biliclassic.cn/api/schedulereal.json";
        } else {
            return "http://www.biliclassic.cn/api/schedule.json";
        }
    }

    // 获取新番专题 API URL
    public static String getNewAnimeApiUrl() {
        if (isModernModeEnabled()) {
            return "http://www.biliclassic.cn/api/newanimreal.json";
        } else {
            return "http://www.biliclassic.cn/api/newanim.json";
        }
    }

    // 判断设备是否支持内置播放器（IJK V3 需要 Android 2.3+）
    private static boolean isBuiltinPlayerSupported() {
        return SdkHelper.getSdkInt() >= MIN_SDK_FOR_BUILTIN;
    }

    public static int getDefaultPlayerPreference() {
        if (!isBuiltinPlayerSupported()) {
            return PLAYER_AUTO;
        }
        return PLAYER_BUILTIN;
    }

    // 获取当前播放器偏好（带版本适配）
    public static int getPlayerPreference() {
        int pref = SharedPreferencesUtil.getInt(KEY_PLAYER_PREFERENCE, getDefaultPlayerPreference());
        if (pref == 10) {
            SharedPreferencesUtil.putInt(KEY_PLAYER_PREFERENCE, PLAYER_BUILTIN);
            return PLAYER_BUILTIN;
        }
        if (pref == PLAYER_BUILTIN && !isBuiltinPlayerSupported()) {
            SharedPreferencesUtil.putInt(KEY_PLAYER_PREFERENCE, PLAYER_AUTO);
            return PLAYER_AUTO;
        }
        return pref;
    }

    // 获取播放器显示名称（带低版本提示）
    public static String getPlayerDisplayName() {
        int preference = getPlayerPreference();
        switch (preference) {
            case PLAYER_AUTO:
                return "自动检测";
            case PLAYER_MX_AD:
                return "MX Player (免费版)";
            case PLAYER_MX_PRO:
                return "MX Player (专业版)";
            case PLAYER_MOBO:
                return "MoboPlayer";
            case PLAYER_MOBO_PRO:
                return "MoboPlayer Pro";
            case PLAYER_VLC:
                return "VLC";
            case PLAYER_VPLAYER:
                return "VPlayer";
            case PLAYER_ROCKPLAYER:
                return "RockPlaye Liter";
            case PLAYER_QQPLAYER:
                return "QQ影音";
            case PLAYER_BUILTIN:
                return isBuiltinPlayerSupported() ? "内置播放器（IJK V3）" : "内置播放器（IJK V3）(不可用)";
            case PLAYER_LIANGWAN:
                return "凉腕播放器";
            case PLAYER_RETRO:
                return "Retro 视频播放器";
            default:
                return "系统播放器";
        }
    }

    // 获取播放器包名
    public static String getPlayerPackageName() {
        int preference = getPlayerPreference();
        switch (preference) {
            case PLAYER_MX_AD:
                return "com.mxtech.videoplayer.ad";
            case PLAYER_MX_PRO:
                return "com.mxtech.videoplayer.pro";
            case PLAYER_MOBO:
                return "com.clov4r.android.nil";
            case PLAYER_MOBO_PRO:
                return "com.clov4r.android.nil.noad";
            case PLAYER_VLC:
                return "org.videolan.vlc";
            case PLAYER_VPLAYER:
                return "me.abitno.vplayer.t";
            case PLAYER_ROCKPLAYER:
                return "com.redirectin.rockplayer.android.unified.lite";
            case PLAYER_QQPLAYER:
                return "com.tencent.research.drop";
            case PLAYER_LIANGWAN:
                return "com.aliangmaker.media";
            case PLAYER_RETRO:
                return "com.android.oldbili.retro.externalplayer";
            case PLAYER_AUTO:
            default:
                return null;
        }
    }

    // 获取解码方式
    public static int getDecoderType() {
        // 默认值：4.1 以上默认 IJK 硬解；4.1 以下带硬件解码 DSP 的老 SoC 默认系统解码（走 DSP 硬解），
        if (SdkHelper.getSdkInt() < 3) {
            int old = SharedPreferencesUtil.getInt(KEY_DECODER_TYPE, DECODER_SYSTEM);
            return old == DECODER_IJK_SOFT ? DECODER_IJK_SOFT : DECODER_SYSTEM;
        }
        // 其余无 VFP 老设备默认 IJK 软解
        int defaultDecoder;
        if (isIjkHardwareSupported()) {
            defaultDecoder = DECODER_IJK_HARD;
        } else if (DeviceUtils.hasHardwareVideoDsp()
                || isConvertPlayEnabled()) {
            defaultDecoder = DECODER_SYSTEM;
        } else {
            defaultDecoder = DECODER_IJK_SOFT;
        }
        int stored = SharedPreferencesUtil.getInt(KEY_DECODER_TYPE, defaultDecoder);
        // 4.1 以下不支持 IJK 硬解：即使之前存过硬解选择，也强制回退系统解码器
        if (stored == DECODER_IJK_HARD && !isIjkHardwareSupported()) {
            return DECODER_SYSTEM;
        }
        return stored;
    }

    public static boolean useBuiltinPlayer() {
        return SharedPreferencesUtil.getBoolean(KEY_BUILTIN_PLAYER, true);
    }

    // 视频画质选择
    private void showVideoQualityDialog() {
        final boolean dash = getPlayStreamFormat() == 16;
        final String[] allQualities = {
                getString(R.string.quality_360p),
                getString(R.string.videodetail_q_480p),
                getString(R.string.quality_720p),
                getString(R.string.quality_1080p),
                getString(R.string.quality_1080p_plus),
                getString(R.string.quality_1080p60),
                getString(R.string.quality_4k),
                getString(R.string.quality_8k)
        };
        final int[] allValues = {
                Quality.Q360P, Quality.Q480P, Quality.Q720P, Quality.Q1080P,
                Quality.Q1080P_PLUS, Quality.Q1080P60, Quality.Q4K, Quality.Q8K
        };
        int count = dash ? allQualities.length : 4;
        final String[] qualities = new String[count];
        final int[] qualityValues = new int[count];
        System.arraycopy(allQualities, 0, qualities, 0, count);
        System.arraycopy(allValues, 0, qualityValues, 0, count);
        int currentQuality = getVideoQuality();

        int checkedIndex = 0;
        for (int i = 0; i < qualityValues.length; i++) {
            if (qualityValues[i] == currentQuality) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_1))
                .setSingleChoiceItems(qualities, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int newQuality = qualityValues[which];
                        SharedPreferencesUtil.putInt(
                                dash ? KEY_VIDEO_QUALITY_DASH : KEY_VIDEO_QUALITY,
                                newQuality);
                        updateVideoQualityDisplay();
                        Toast.makeText(SettingsActivity.this,
                                "已切换为: " + qualities[which],
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateVideoQualityDisplay() {
        int quality = getVideoQuality();
        if (quality == Quality.Q8K) {
            videoQualityText.setText(getString(R.string.quality_8k));
        } else if (quality == Quality.Q4K) {
            videoQualityText.setText(getString(R.string.quality_4k));
        } else if (quality == Quality.Q1080P_PLUS) {
            videoQualityText.setText(getString(R.string.quality_1080p_plus));
        } else if (quality == Quality.Q1080P60) {
            videoQualityText.setText(getString(R.string.quality_1080p60));
        } else if (quality == Quality.Q1080P) {
            videoQualityText.setText(getString(R.string.quality_1080p));
        } else if (quality == Quality.Q720P) {
            videoQualityText.setText(getString(R.string.quality_720p));
        } else if (quality == Quality.Q480P) {
            videoQualityText.setText(getString(R.string.videodetail_q_480p));
        } else {
            videoQualityText.setText(getString(R.string.quality_360p));
        }
    }

    public static int getVideoQuality() {
        if (getPlayStreamFormat() == 16) {
            if (!SharedPreferencesUtil.contains(KEY_VIDEO_QUALITY_DASH)) {
                int old = SharedPreferencesUtil.getInt(KEY_VIDEO_QUALITY, Quality.Q480P);
                int dashDefault = old == Quality.Q1080P_PLUS || old == Quality.Q1080P60
                        || old == Quality.Q4K || old == Quality.Q8K
                        ? old : Quality.Q480P;
                SharedPreferencesUtil.putInt(KEY_VIDEO_QUALITY_DASH, dashDefault);
            }
            return SharedPreferencesUtil.getInt(KEY_VIDEO_QUALITY_DASH, Quality.Q480P);
        }
        int quality = SharedPreferencesUtil.getInt(KEY_VIDEO_QUALITY, Quality.Q360P);
        return quality > Quality.Q1080P ? Quality.Q1080P : quality;
    }

    // 获取渲染方式
    public static int getRendererType() {
        if (SdkHelper.getSdkInt() < 14) {
            return 0; // TextureView 需要 API 14+
        }
        return SharedPreferencesUtil.getInt(SharedPreferencesUtil.RENDERER_TYPE, 1);
    }

    // 渲染方式选择
    private void showRendererTypeDialog(final TextView textView) {
        final String[] modes = {"SurfaceView", "TextureView"};
        final int[] values = {0, 1};
        int current = getRendererType();

        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.video_render_method))
                .setSingleChoiceItems(modes, checkedIndex, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.RENDERER_TYPE, values[which]);
                        updateRendererTypeDisplay(textView);
                        syncDanmakuRenderModeToVideo();
                        Toast.makeText(SettingsActivity.this,
                                "已切换为: " + modes[which],
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Keep renderers that can follow the video into either host. */
    private void syncDanmakuRenderModeToVideo() {
        boolean texture = getRendererType() == 1;
        String mode = SharedPreferencesUtil.getString(KEY_DANMAKU_RENDER_MODE, "");
        if (!texture && "texture".equals(mode)) {
            SharedPreferencesUtil.putString(KEY_DANMAKU_RENDER_MODE, texture ? "view" : "surface");
        }
        TextView danmakuText = (TextView) findViewById(R.id.danmaku_render_mode_text);
        if (danmakuText != null) {
            updateDanmakuRenderModeDisplay(danmakuText);
        }
    }

    private void updateRendererTypeDisplay(TextView textView) {
        int type = getRendererType();
        textView.setText(type == 1 ? "TextureView" : "SurfaceView");
    }

    // 播放流格式选择 (1=MP4, 16=DASH)
    private void showPlayStreamFormatDialog() {
        final String[] modes = {"MP4 (fnval=1)", "DASH (fnval=4048)"};
        final int[] values = {1, 16};
        int current = getPlayStreamFormat();

        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_5))
                .setSingleChoiceItems(modes, checkedIndex, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.PLAY_STREAM_FORMAT, values[which]);
                        updatePlayStreamFormatDisplay();
                        Toast.makeText(SettingsActivity.this,
                                "已切换为: " + modes[which],
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updatePlayStreamFormatDisplay() {
        if (playStreamFormatText == null) return;
        int f = getPlayStreamFormat();
        playStreamFormatText.setText(f == 16 ? "DASH" : "MP4");
        updateDashCodecDisplay();
    }

    private void updateDashCodecDisplay() {
        if (dashCodecItem == null || dashCodecText == null) return;
        boolean dash = getPlayStreamFormat() == 16;
        dashCodecItem.setVisibility(dash ? View.VISIBLE : View.GONE);
        dashCodecText.setText(getDashCodec() == 1
                ? getString(R.string.dash_codec_h265)
                : getString(R.string.dash_codec_h264));
    }

    private void updateNfcTransportDisplay() {
        if (nfcTransportText == null) return;
        nfcTransportText.setText(getNfcTransportMode() == 1
                ? getString(R.string.nfc_transport_reader)
                : getString(R.string.nfc_transport_beam));
    }

    private void showNfcTransportDialog() {
        final String[] modes = {getString(R.string.nfc_transport_beam),
                getString(R.string.nfc_transport_reader)};
        final int[] values = {0, 1};
        final int current = getNfcTransportMode();
        int checked = current == 1 ? 1 : 0;
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.nfc_transport_title))
                .setSingleChoiceItems(modes, checked,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                SharedPreferencesUtil.putInt(KEY_NFC_TRANSPORT, values[which]);
                                updateNfcTransportDisplay();
                                if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 19) {
                                    tv.biliclassic.nfc.NfcSyncCompat.detachReader(SettingsActivity.this);
                                }
                                if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 9) {
                                    tv.biliclassic.nfc.NfcSyncHelper.detach(SettingsActivity.this);
                                }
                                Toast.makeText(SettingsActivity.this,
                                        R.string.nfc_transport_changed,
                                        Toast.LENGTH_SHORT).show();
                                dialog.dismiss();
                            }
                        })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    private void showDashCodecDialog() {
        final String[] modes = {getString(R.string.dash_codec_h264),
                getString(R.string.dash_codec_h265)};
        final int[] values = {0, 1};
        int checked = getDashCodec() == 1 ? 1 : 0;
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.dash_codec_title))
                .setSingleChoiceItems(modes, checked,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                SharedPreferencesUtil.putInt(KEY_DASH_CODEC, values[which]);
                                updateDashCodecDisplay();
                                dialog.dismiss();
                            }
                        })
                .setNegativeButton(getString(R.string.videodetail_cancel), null)
                .show();
    }

    public static int getDashCodec() {
        return SharedPreferencesUtil.getInt(KEY_DASH_CODEC, 0);
    }

    public static int getNfcTransportMode() {
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 34) return 1;
        int def = tv.biliclassic.util.SdkHelper.getSdkInt() >= 29 ? 1 : 0;
        return SharedPreferencesUtil.getInt(KEY_NFC_TRANSPORT, def);
    }

    public static int getPlayStreamFormat() {
        // 非内置播放器不支持 DASH（音视频分离），一律走 MP4
        if (getPlayerPreference() != PLAYER_BUILTIN) {
            return 1;
        }
        // 内置播放器时：默认解码器是 IJK 硬解（Android 4.1+）则默认 DASH，否则 MP4
        int def = isIjkHardwareSupported() ? 16 : 1;
        return SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAY_STREAM_FORMAT, def);
    }

    // 转码格式选择（对应服务端 /transcode 的 format 参数）
    private static final String[] CONVERT_FORMATS = {
            "h264", "mpeg4", "3gp"};
    private static final String[] CONVERT_FORMAT_LABELS = {
            "H.264 Baseline", "MPEG-4 SP", "3GP H.263"};

    private void showConvertFormatDialog() {
        String current = getConvertFormat();
        int checkedIndex = 0;
        for (int i = 0; i < CONVERT_FORMATS.length; i++) {
            if (CONVERT_FORMATS[i].equals(current)) {
                checkedIndex = i;
                break;
            }
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.activity_settings_convert_format))
                .setSingleChoiceItems(CONVERT_FORMAT_LABELS, checkedIndex, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        SharedPreferencesUtil.putString(SharedPreferencesUtil.CONVERT_FORMAT,
                                CONVERT_FORMATS[which]);
                        updateConvertFormatDisplay();
                        Toast.makeText(SettingsActivity.this,
                                getString(R.string.common_switched_to_fmt,
                                        CONVERT_FORMAT_LABELS[which]),
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateConvertFormatDisplay() {
        if (convertFormatText == null) return;
        String f = getConvertFormat();
        String label = CONVERT_FORMAT_LABELS[0];
        for (int i = 0; i < CONVERT_FORMATS.length; i++) {
            if (CONVERT_FORMATS[i].equals(f)) {
                label = CONVERT_FORMAT_LABELS[i];
                break;
            }
        }
        convertFormatText.setText(label);
    }

    private void showOnlinePlayDialog() {
        boolean online = SharedPreferencesUtil.getBoolean(KEY_ONLINE_PLAY, isBuiltinPlayerSupported());
        String[] items = {getString(R.string.offline_playback), getString(R.string.online_playback)};
        int checkedIndex = online ? 1 : 0;
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.online_playback))
                .setSingleChoiceItems(items, checkedIndex, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        applyOnlinePlayChoice(which == 1);
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyOnlinePlayChoice(final boolean enable) {
        if (enable) {
            SharedPreferencesUtil.putBoolean(KEY_ONLINE_PLAY, true);
            updateOnlinePlayDisplay();
            Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.settingsactivity_toast_5df2_4), Toast.LENGTH_SHORT).show();
        } else {
            SharedPreferencesUtil.putBoolean(KEY_ONLINE_PLAY, false);
            updateOnlinePlayDisplay();
            Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.online_play_disabled), Toast.LENGTH_SHORT).show();
        }
    }

    private void updateOnlinePlayDisplay() {
        if (onlinePlayText == null) return;
        boolean online = SharedPreferencesUtil.getBoolean(KEY_ONLINE_PLAY, isBuiltinPlayerSupported());
        onlinePlayText.setText(online ? R.string.online_playback : R.string.offline_playback);
    }

    // 转码播放输出格式（默认 h264，即 240P H.264 Baseline）
    public static String getConvertFormat() {
        return SharedPreferencesUtil.getString(SharedPreferencesUtil.CONVERT_FORMAT, "h264");
    }

    // 弹幕引擎选择
    private void showDanmakuEngineDialog(final TextView textView) {
        final String[] modes = {
                getString(R.string.danmaku_engine_full),
                getString(R.string.danmaku_engine_simple)
        };
        int current = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, 0);
        int checkedIndex = Math.min(current, 1);

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.danmaku_engine))
                .setSingleChoiceItems(modes, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.DANMAKU_ENGINE_MODE, which);
                        SharedPreferencesUtil.putBoolean(
                                tv.biliclassic.player.danmaku.DanmakuManager.KEY_ENGINE_MANUAL, true);
                        updateDanmakuEngineDisplay(textView);
                        Toast.makeText(SettingsActivity.this,
                                getString(R.string.common_switched_to_fmt, modes[which]),
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateDanmakuEngineDisplay(TextView textView) {
        boolean simple = tv.biliclassic.player.danmaku.DanmakuManager.isSimpleEngineEnabled();
        textView.setText(simple
                ? R.string.danmaku_engine_simple
                : R.string.danmaku_engine_full);
    }

    // 弹幕渲染方式
    private static final String KEY_DANMAKU_RENDER_MODE = "danmaku_render_mode";
    private static final String DANMAKU_GLES_AUTO = "gles-auto";
    private static final String DANMAKU_GLES2 = "gles2";
    private static final String DANMAKU_GLES3 = "gles3";

    private void showDanmakuRenderModeDialog(final TextView textView) {
        final int sdk = SdkHelper.getSdkInt();
        final boolean videoTexture = sdk >= 14 && getRendererType() == 1;
        final boolean simple = tv.biliclassic.player.danmaku.DanmakuManager.isSimpleEngineEnabled();
        final String[] labels;
        final String[] values;
        if (videoTexture) {
            labels = sdk >= 18
                    ? new String[]{"View [Canvas]", "TextureView [Canvas]",
                            "OpenGL ES（自动）", "OpenGL ES 2", "OpenGL ES 3"}
                    : new String[]{"View [Canvas]", "TextureView [Canvas]",
                            "OpenGL ES（自动）", "OpenGL ES 2"};
            values = sdk >= 18
                    ? new String[]{"view", "texture", DANMAKU_GLES_AUTO, DANMAKU_GLES2, DANMAKU_GLES3}
                    : new String[]{"view", "texture", DANMAKU_GLES_AUTO, DANMAKU_GLES2};
        } else if (sdk >= (simple ? 8 : 12)) {
            labels = sdk >= 18
                    ? new String[]{"SurfaceView [Canvas]", "View [Canvas]",
                            "OpenGL ES（自动）", "OpenGL ES 2", "OpenGL ES 3"}
                    : new String[]{"SurfaceView [Canvas]", "View [Canvas]",
                            "OpenGL ES（自动）", "OpenGL ES 2"};
            values = sdk >= 18
                    ? new String[]{"surface", "view", DANMAKU_GLES_AUTO, DANMAKU_GLES2, DANMAKU_GLES3}
                    : new String[]{"surface", "view", DANMAKU_GLES_AUTO, DANMAKU_GLES2};
        } else {
            labels = new String[]{"SurfaceView [Canvas]", "View [Canvas]"};
            values = new String[]{"surface", "view"};
        }
        String def = videoTexture || tv.biliclassic.util.SdkHelper.getSdkInt() < 5
                ? "view" : "surface";
        String current = normalizeDanmakuGlesMode(
                SharedPreferencesUtil.getString(KEY_DANMAKU_RENDER_MODE, def));
        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checkedIndex = i;
                break;
            }
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.danmaku_render_method))
                .setSingleChoiceItems(labels, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(final DialogInterface dialog, final int which) {
                        if ("surface".equals(values[which])
                                && tv.biliclassic.util.SdkHelper.getSdkInt() < 5) {
                            dialog.dismiss();
                            new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(SettingsActivity.this)))
                                    .setTitle(R.string.danmaku_surface_warning_title)
                                    .setMessage(R.string.danmaku_surface_warning_message)
                                    .setPositiveButton(R.string.danmaku_surface_warning_confirm, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            SharedPreferencesUtil.putString(KEY_DANMAKU_RENDER_MODE, "surface");
                                            updateDanmakuRenderModeDisplay(textView);
                                            Toast.makeText(SettingsActivity.this,
                                                    getString(R.string.common_switched_to_fmt, labels[which]),
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    })
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .show();
                            return;
                        }
                        SharedPreferencesUtil.putString(KEY_DANMAKU_RENDER_MODE, values[which]);
                        updateDanmakuRenderModeDisplay(textView);
                        Toast.makeText(SettingsActivity.this,
                                getString(R.string.common_switched_to_fmt, labels[which]),
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateDanmakuRenderModeDisplay(TextView textView) {
        boolean videoTexture =
                tv.biliclassic.util.SdkHelper.getSdkInt() >= 14 && getRendererType() == 1;
        String mode = SharedPreferencesUtil.getString(KEY_DANMAKU_RENDER_MODE,
                videoTexture || tv.biliclassic.util.SdkHelper.getSdkInt() < 5
                        ? "view" : "surface");
        String label;
        mode = normalizeDanmakuGlesMode(mode);
        if ("surface".equals(mode)) {
            label = videoTexture ? "View [Canvas]" : "SurfaceView [Canvas]";
        } else if (DANMAKU_GLES_AUTO.equals(mode)) {
            label = "OpenGL ES（自动）";
        } else if (DANMAKU_GLES2.equals(mode)) {
            label = "OpenGL ES 2";
        } else if (DANMAKU_GLES3.equals(mode)) {
            label = "OpenGL ES 3";
        } else if ("texture".equals(mode)) {
            label = "TextureView [Canvas]";
        } else {
            label = "View [Canvas]";
        }
        textView.setText(label);
    }

    private static String normalizeDanmakuGlesMode(String mode) {
        if ("surface-es2".equals(mode) || "dfm-gles2".equals(mode)) return DANMAKU_GLES2;
        if ("surface-es3".equals(mode) || "dfm-gles3".equals(mode)) return DANMAKU_GLES3;
        return mode;
    }

    // 获取当前主题（Metro / Classic），默认 Classic
    public static int getUiTheme() {
        return SharedPreferencesUtil.getInt(KEY_UI_THEME, THEME_CLASSIC);
    }

    // 主题显示
    private void updateThemeDisplay(TextView textView) {
        textView.setText(getUiTheme() == THEME_METRO ? "PMC" : "Classic");
    }

    // 主题选择对话框
    private void showThemeDialog(final TextView textView) {
        final String[] themes = {"Classic", "PMC"};
        final int[] values = {THEME_CLASSIC, THEME_METRO};
        int current = getUiTheme();
        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checkedIndex = i;
                break;
            }
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle("主题设置")
                .setSingleChoiceItems(themes, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SharedPreferencesUtil.putInt(KEY_UI_THEME, values[which]);
                        updateThemeDisplay(textView);
                        Toast.makeText(SettingsActivity.this,
                                "已切换为 " + themes[which] + "，重启后生效",
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public static String getMetroBgPath() {
        return SharedPreferencesUtil.getString(KEY_METRO_BG, "");
    }

    public static void setMetroBgPath(String path) {
        SharedPreferencesUtil.putString(KEY_METRO_BG, path == null ? "" : path);
    }

    private void updateMetroBgDisplay(TextView textView) {
        String p = getMetroBgPath();
        textView.setText(p == null || p.length() == 0 ? "默认" : "已设置");
    }

    private void showMetroBgDialog(final TextView textView) {
        final String[] items = {"选择图片", "恢复默认"};
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle("图片背景")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                            pick.setType("image/*");
                            try {
                                startActivityForResult(pick, REQ_PICK_METRO_BG);
                            } catch (Exception e) {
                                Toast.makeText(SettingsActivity.this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
                            }
                        } else {
                            setMetroBgPath("");
                            tv.biliclassic.util.BgUtil.clearCache();
                            updateMetroBgDisplay(textView);
                            tv.biliclassic.util.BgUtil.applyWindowBackground(SettingsActivity.this);
                            Toast.makeText(SettingsActivity.this, "已恢复默认背景", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PICK_METRO_BG && resultCode == RESULT_OK && data != null) {
            final android.net.Uri uri = data.getData();
            if (uri != null) {
                launchMetroBgCrop(uri);
            }
        } else if (requestCode == REQ_CROP && resultCode == RESULT_OK) {
            String path = data == null ? null : data.getStringExtra(CropActivity.EXTRA_OUTPUT);
            if (path == null || path.length() == 0) {
                path = new java.io.File(getFilesDir(), "metro_bg.jpg").getAbsolutePath();
            }
            setMetroBgPath(path);
            tv.biliclassic.util.BgUtil.clearCache();
            if (metroBgText != null) updateMetroBgDisplay(metroBgText);
            tv.biliclassic.util.BgUtil.applyWindowBackground(SettingsActivity.this);
            Toast.makeText(SettingsActivity.this, "背景图片已设置", Toast.LENGTH_SHORT).show();
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void launchMetroBgCrop(android.net.Uri uri) {
        Intent crop = new Intent(this, CropActivity.class);
        crop.putExtra(CropActivity.EXTRA_INPUT, uri.toString());
        crop.putExtra(CropActivity.EXTRA_OUTPUT,
                new java.io.File(getFilesDir(), "metro_bg.jpg").getAbsolutePath());
        try {
            startActivityForResult(crop, REQ_CROP);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开裁剪页", Toast.LENGTH_SHORT).show();
        }
    }

    // 默认首页选择
    public static int getDefaultTab() {        return SharedPreferencesUtil.getInt(KEY_DEFAULT_TAB, TAB_HOME);
    }

    private void updateDefaultTabDisplay() {
        String[] tabNames = {"个人中心", "分区导航", "新番专题", "放送时间表", "推荐视频", "动态", "关于我们"};
        int index = getDefaultTab();
        if (index >= 0 && index < tabNames.length) {
            defaultTabText.setText(tabNames[index]);
        } else {
            defaultTabText.setText(getString(R.string.mainactivity_tab_newanime));
        }
    }

    private void showDefaultTabDialog() {
        final String[] tabNames = {"个人中心", "分区导航", "新番专题", "放送时间表", "推荐视频", "动态", "关于我们"};
        final int[] tabValues = {TAB_PROFILE, TAB_HOME, TAB_NEW_ANIME, TAB_TIMELINE, TAB_RECOMMEND, TAB_DYNAMIC, TAB_ABOUT};
        int currentIndex = getDefaultTab();

        int checkedIndex = 0;
        for (int i = 0; i < tabValues.length; i++) {
            if (tabValues[i] == currentIndex) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_4))
                .setSingleChoiceItems(tabNames, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int newIndex = tabValues[which];
                        SharedPreferencesUtil.putInt(KEY_DEFAULT_TAB, newIndex);
                        updateDefaultTabDisplay();
                        Toast.makeText(SettingsActivity.this,
                                "已切换为: " + tabNames[which] + "，重启后生效",
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // 播放器选择对话框
    private void updateRecommendColumnsDisplay(TextView textView) {
        int value = SharedPreferencesUtil.getInt(SharedPreferencesUtil.RECOMMEND_COLUMNS, 0);
        if (value >= 1 && value <= 5) {
            textView.setText(getString(R.string.recommend_columns_value, value));
        } else {
            textView.setText(getString(R.string.common_auto));
        }
    }

    private void showRecommendColumnsDialog(final TextView textView) {
        final int current = SharedPreferencesUtil.getInt(SharedPreferencesUtil.RECOMMEND_COLUMNS, 0);
        final Context ctx = SdkHelper.dialogContext(DialogUtil.wrap(this));
        final String auto = getString(R.string.common_auto);
        if (SdkHelper.getSdkInt() >= 11) {
            try {
                final Class<?> pickerClass = Class.forName("android.widget.NumberPicker");
                final Object picker = pickerClass.getConstructor(Context.class).newInstance(ctx);
                pickerClass.getMethod("setMinValue", int.class).invoke(picker, 0);
                pickerClass.getMethod("setMaxValue", int.class).invoke(picker, 5);
                pickerClass.getMethod("setDisplayedValues", String[].class).invoke(picker,
                        (Object) new String[]{auto, "1", "2", "3", "4", "5"});
                pickerClass.getMethod("setWrapSelectorWheel", boolean.class).invoke(picker, false);
                pickerClass.getMethod("setValue", int.class).invoke(picker,
                        current >= 0 && current <= 5 ? current : 0);
                new AlertDialog.Builder(ctx)
                        .setTitle(getString(R.string.recommend_columns_title))
                        .setView((View) picker)
                        .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                int value = 0;
                                try {
                                    value = ((Integer) pickerClass.getMethod("getValue")
                                            .invoke(picker)).intValue();
                                } catch (Throwable t) {
                                }
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.RECOMMEND_COLUMNS, value);
                                updateRecommendColumnsDisplay(textView);
                            }
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return;
            } catch (Throwable t) {
            }
        }
        final String[] labels = {auto, "1", "2", "3", "4", "5"};
        new AlertDialog.Builder(ctx)
                .setTitle(getString(R.string.recommend_columns_title))
                .setSingleChoiceItems(labels, current >= 0 && current <= 5 ? current : 0,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.RECOMMEND_COLUMNS, which);
                                updateRecommendColumnsDisplay(textView);
                                dialog.dismiss();
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showPlayerChoiceDialog() {
        final String[] allPlayers = {"内置播放器（IJK V3）", "Retro 视频播放器", "自动检测", "MX Player (免费版)", "MX Player (专业版)", "MoboPlayer", "MoboPlayer Pro", "VLC", "VPlayer", "RockPlaye Liter", "QQ影音", "凉腕播放器", "系统播放器"};
        final int[] allValues = {PLAYER_BUILTIN, PLAYER_RETRO, PLAYER_AUTO, PLAYER_MX_AD, PLAYER_MX_PRO, PLAYER_MOBO, PLAYER_MOBO_PRO, PLAYER_VLC, PLAYER_VPLAYER, PLAYER_ROCKPLAYER, PLAYER_QQPLAYER, PLAYER_LIANGWAN, PLAYER_SYSTEM};

        // 低版本过滤掉内置播放器
        ArrayList filteredPlayers = new ArrayList();
        ArrayList filteredValues = new ArrayList();

        for (int i = 0; i < allPlayers.length; i++) {
            if (allValues[i] == PLAYER_BUILTIN && !isBuiltinPlayerSupported()) {
                continue;
            }
            filteredPlayers.add(allPlayers[i]);
            filteredValues.add(Integer.valueOf(allValues[i]));
        }

        final String[] players = (String[]) filteredPlayers.toArray(new String[filteredPlayers.size()]);
        final int[] playerValues = new int[filteredValues.size()];
        for (int i = 0; i < filteredValues.size(); i++) {
            playerValues[i] = ((Integer) filteredValues.get(i)).intValue();
        }

        int currentPreference = getPlayerPreference();

        int checkedIndex = 0;
        for (int i = 0; i < playerValues.length; i++) {
            if (playerValues[i] == currentPreference) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_6))
                .setSingleChoiceItems(players, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int newPreference = playerValues[which];
                        SharedPreferencesUtil.putInt(KEY_PLAYER_PREFERENCE, newPreference);
                        updatePlayerChoiceDisplay();

                        String tip = "已切换为 " + players[which];
                        if (newPreference == PLAYER_BUILTIN) {
                            tip += "，使用内置播放器";
                        } else if (newPreference == PLAYER_SYSTEM) {
                            tip += "，低版本系统可能无法播放";
                        } else if (newPreference == PLAYER_AUTO) {
                            tip += "，将自动选择可用播放器";
                        }
                        Toast.makeText(SettingsActivity.this, tip, Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updatePlayerChoiceDisplay() {
        String displayName = getPlayerDisplayName();
        playerChoiceText.setText(displayName);
    }

    // 解码方式显示
    private void updateDecoderChoiceDisplay() {
        int decoder = getDecoderType();
        switch (decoder) {
            case DECODER_SYSTEM:
                decoderChoiceText.setText(getString(R.string.decoder_system));
                break;
            case DECODER_IJK_HARD:
            default:
                decoderChoiceText.setText(getString(R.string.decoder_ijk_hw));
                break;
            case DECODER_IJK_SOFT:
                decoderChoiceText.setText(getString(R.string.decoder_software));
                break;
        }
    }

    // 解码方式选择对话框
    private void showDecoderChoiceDialog() {
        // IJK 硬解仅在 Android 4.1+ (API 16+) 显示；
        // 4.1 以下隐藏该选项（MediaCodec 不可用），已存储的硬解选择强制回退系统解码器
        ArrayList filtered = new ArrayList();
        ArrayList filteredValues = new ArrayList();
        filtered.add("系统解码器");
        filteredValues.add(Integer.valueOf(DECODER_SYSTEM));
        if (isIjkHardwareSupported()) {
            filtered.add("IJK V3硬解");
            filteredValues.add(Integer.valueOf(DECODER_IJK_HARD));
        }
        filtered.add("软件解码器");
        filteredValues.add(Integer.valueOf(DECODER_IJK_SOFT));

        final String[] decoders = (String[]) filtered.toArray(new String[filtered.size()]);
        final int[] decoderValues = new int[filteredValues.size()];
        for (int i = 0; i < filteredValues.size(); i++) {
            decoderValues[i] = ((Integer) filteredValues.get(i)).intValue();
        }

        int currentDecoder = getDecoderType();

        int checkedIndex = 0;
        for (int i = 0; i < decoderValues.length; i++) {
            if (decoderValues[i] == currentDecoder) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_2))
                .setSingleChoiceItems(decoders, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int newDecoder = decoderValues[which];
                        SharedPreferencesUtil.putInt(KEY_DECODER_TYPE, newDecoder);
                        updateDecoderChoiceDisplay();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // 图片加载线程
    private void updateImageThreadDisplay(TextView textView) {
        if (textView == null) return;
        int threads = SharedPreferencesUtil.getInt(SharedPreferencesUtil.IMAGE_LOAD_THREADS, 8);
        textView.setText(threads + "线程");
    }

    private void showImageThreadDialog(final TextView textView) {
        final String[] items = {"单线程", "四线程", "八线程", "自定义线程"};
        final int[] values = {1, 4, 8, -1};
        int current = SharedPreferencesUtil.getInt(SharedPreferencesUtil.IMAGE_LOAD_THREADS, 8);

        int checkedIndex = 3;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) { checkedIndex = i; break; }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.image_load_threads))
                .setSingleChoiceItems(items, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 3) {
                            showCustomThreadDialog(textView);
                        } else {
                            SharedPreferencesUtil.putInt(SharedPreferencesUtil.IMAGE_LOAD_THREADS, values[which]);
                            updateImageThreadDisplay(textView);
                            tv.biliclassic.util.ImageLoader.reloadExecutor();
                            Toast.makeText(SettingsActivity.this, "已生效", Toast.LENGTH_SHORT).show();
                        }
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCustomThreadDialog(final TextView textView) {
        final android.widget.EditText input = new android.widget.EditText(this);
        tv.biliclassic.util.SdkHelper.setInputType(input, android.text.InputType.TYPE_CLASS_NUMBER);
        int current = SharedPreferencesUtil.getInt(SharedPreferencesUtil.IMAGE_LOAD_THREADS, 8);
        input.setText(String.valueOf(current == -1 ? 8 : current));

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.custom_thread_count))
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String s = input.getText().toString().trim();
                        if (s.length() == 0) return;
                        try {
                            final int val = Integer.parseInt(s);
                            if (val < 1 || val > 20) {
                                Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.settingsactivity_toast_8bf7_1), Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (val > 15) {
                                new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(SettingsActivity.this)))
                                        .setTitle(getString(R.string.thread_count_warning))
                                        .setMessage("当前设置 " + val + " 个线程，超过安全建议值（15）。部分手机可能出现频繁卡顿甚至闪退的问题。若遇到此类问题，建议回到此处重新调低。\n\n确定继续吗？")
                                        .setPositiveButton("仍然设置", new DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(DialogInterface d, int w) {
                                                saveThreadValue(val, textView);
                                            }
                                        })
.setNegativeButton(getString(R.string.videodetail_cancel), null)
                                        .show();
                            } else {
                                saveThreadValue(val, textView);
                            }
                        } catch (NumberFormatException e) {
                            Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.settingsactivity_toast_8bf7_2), Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveThreadValue(int val, TextView textView) {
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.IMAGE_LOAD_THREADS, val);
        updateImageThreadDisplay(textView);
        tv.biliclassic.util.ImageLoader.reloadExecutor();
        Toast.makeText(SettingsActivity.this, "已生效", Toast.LENGTH_SHORT).show();
    }

    private void showDialogStyleDialog(final TextView textView) {
        int sdkInt = tv.biliclassic.util.SdkHelper.getSdkInt();
        if (sdkInt < 11) return; // 2.3 不支持样式选择
        final String[] items;
        final int[] values;
        if (sdkInt >= 21) {
            items = new String[]{"自动适配", "经典样式", "Holo", "Material"};
            values = new int[]{0, 1, 2, 3};
        } else {
            items = new String[]{"自动适配", "经典样式", "Holo"};
            values = new int[]{0, 1, 2};
        }
        int current = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DIALOG_STYLE, 0);
        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checkedIndex = i;
                break;
            }
        }
        new android.app.AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(tv.biliclassic.util.DialogUtil.wrap(this)))
                .setTitle(getString(R.string.select_dialog_style))
                .setSingleChoiceItems(items, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int val = values[which];
                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.DIALOG_STYLE, val);
                        updateDialogStyleDisplay(textView);
                        Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.settingsactivity_toast_5df2_1), Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateDialogStyleDisplay(TextView textView) {
        int val = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DIALOG_STYLE, 0);
        if (val == 0) textView.setText(getString(R.string.auto_adapt));
        else if (val == 1) textView.setText(getString(R.string.classic_style));
        else if (val == 2) textView.setText("Holo");
        else if (val == 3) textView.setText("Material");
    }

    // 语言选择
    private void showLocaleDialog(final TextView textView) {
        final String[] items = {"简体中文", "繁體中文"};
        final String[] values = {"zh_CN", "zh_TW"};
        String current = LocaleHelper.getCurrentLocale();
        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checkedIndex = i;
                break;
            }
        }
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.settingsactivity_settitle_9009_3))
                .setSingleChoiceItems(items, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        LocaleHelper.setCurrentLocale(values[which]);
                        dialog.dismiss();
                        Intent intent = new Intent(SettingsActivity.this, MainActivity.class);
                        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(intent);
                        finish();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateLocaleDisplay(TextView textView) {
        String current = LocaleHelper.getCurrentLocale();
        if ("zh_TW".equals(current)) {
            textView.setText(getString(R.string.lang_traditional_chinese));
        } else {
            textView.setText(getString(R.string.lang_simplified_chinese));
        }
    }

    // 缓存管理
    private File getAvatarCacheFile() {
        if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())
                && PermissionUtil.hasWriteStorage(this)) {
            try {
                File externalCache = new File(Environment.getExternalStorageDirectory(), "BiliClassic/avatar_cache");
                if (!externalCache.exists()) {
                    externalCache.mkdirs();
                }
                return new File(externalCache, "avatar_cache.jpg");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return new File(getCacheDir(), "avatar_cache.jpg");
    }

    private long getAvatarCacheSize() {
        File avatarFile = getAvatarCacheFile();
        if (avatarFile.exists()) {
            return avatarFile.length();
        }
        return 0;
    }

    private long getAnimeCacheSize() {
        try {
            File animeCacheDir = new File(getCacheDir(), "anime_cache");
            if (!animeCacheDir.exists()) {
                return 0;
            }
            return getFolderSize(animeCacheDir);
        } catch (Exception e) {
            return 0;
        }
    }

    private long getFolderSize(File dir) {
        if (dir == null || !dir.exists()) {
            return 0;
        }
        long size = 0;
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                size += getFolderSize(file);
            } else {
                size += file.length();
            }
        }
        return size;
    }

    private long getTotalCacheSize() {
        return getAvatarCacheSize() + getAnimeCacheSize();
    }

    private void updateCacheSize() {
        long totalSize = getTotalCacheSize();
        if (totalSize > 0) {
            cacheSizeText.setText(formatFileSize(totalSize));
        } else {
            cacheSizeText.setText(getString(R.string.settingsactivity_settext_65e0_2));
        }
    }

    private void showClearCacheDialog() {
        long totalSize = getTotalCacheSize();
        String sizeText = formatFileSize(totalSize);
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.clear_image_cache))
                .setMessage("将清除以下缓存：\n\n• 头像缓存\n• 番剧封面缓存\n\n共 " + sizeText + "，清除后下次启动会自动重新下载。")
                .setPositiveButton("清除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        clearAllCache();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearAllCache() {
        try {
            long freedSize = 0;
            int deletedCount = 0;

            File avatarFile = getAvatarCacheFile();
            if (avatarFile.exists()) {
                freedSize += avatarFile.length();
                if (avatarFile.delete()) {
                    deletedCount++;
                }
            }

            File animeCacheDir = new File(getCacheDir(), "anime_cache");
            if (animeCacheDir.exists()) {
                long size = getFolderSize(animeCacheDir);
                freedSize += size;
                deleteRecursive(animeCacheDir);
                deletedCount++;
            }

            Toast.makeText(this, "已清除 " + deletedCount + " 项缓存，释放 " + formatFileSize(freedSize), Toast.LENGTH_SHORT).show();
            updateCacheSize();

        } catch (Exception e) {
            Toast.makeText(this, "清除失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        file.delete();
    }

    private File getPlayCacheDir() {
        if (isSDCardAvailable() && PermissionUtil.hasWriteStorage(this)) {
            File sdCacheDir = new File(Environment.getExternalStorageDirectory(), "BiliClassic/cache");
            if (!sdCacheDir.exists()) {
                sdCacheDir.mkdirs();
            }
            return sdCacheDir;
        }
        return getCacheDir();
    }

    private boolean isSDCardAvailable() {
        return Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState());
    }

    private File[] getPlayCacheFiles() {
        File cacheDir = getPlayCacheDir();
        if (cacheDir == null || !cacheDir.exists()) {
            return new File[0];
        }

        File[] allFiles = cacheDir.listFiles();
        if (allFiles == null || allFiles.length == 0) {
            return new File[0];
        }

        java.util.ArrayList<File> mp4Files = new java.util.ArrayList<File>();
        for (File file : allFiles) {
            if (file.isFile() && file.getName().endsWith(".mp4")) {
                mp4Files.add(file);
            }
        }

        return mp4Files.toArray(new File[mp4Files.size()]);
    }

    private long getPlayCacheTotalSize() {
        File[] cacheFiles = getPlayCacheFiles();
        long totalSize = 0;
        for (File file : cacheFiles) {
            totalSize += file.length();
        }
        return totalSize;
    }

    private int getPlayCacheFileCount() {
        return getPlayCacheFiles().length;
    }

    private void updatePlayCacheSize() {
        long totalSize = getPlayCacheTotalSize();
        int fileCount = getPlayCacheFileCount();

        if (totalSize > 0 && fileCount > 0) {
            String sizeText = formatFileSize(totalSize);
            playCacheSizeText.setText(sizeText + " (" + fileCount + "个视频)");
        } else {
            playCacheSizeText.setText(getString(R.string.no_playback_cache));
        }
    }

    private String formatFileSize(long size) {
        if (size < 1024) {
            return size + " B";
        } else if (size < 1024 * 1024) {
            return (size / 1024) + " KB";
        } else if (size < 1024 * 1024 * 1024) {
            return (size / 1024 / 1024) + " MB";
        } else {
            return (size / 1024 / 1024 / 1024) + " GB";
        }
    }

    private void showClearPlayCacheDialog() {
        int fileCount = getPlayCacheFileCount();
        if (fileCount == 0) {
            Toast.makeText(this, this.getString(R.string.settingsactivity_toast_6ca1_2), Toast.LENGTH_SHORT).show();
            return;
        }

        String totalSize = formatFileSize(getPlayCacheTotalSize());
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.clear_playback_cache))
                .setMessage("确定要清除所有播放缓存吗？\n" +
                        "共 " + fileCount + " 个视频文件，总计 " + totalSize + "\n" +
                        "清除后可释放存储空间。")
                .setPositiveButton("清除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        clearPlayCache();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateDownloadLocationDisplay() {
        if (downloadLocationText == null) {
            return;
        }
        downloadLocationText.setText(DownloadPathUtil.getDownloadDirDisplay(this));
    }

    private void showDownloadLocationDialog() {
        final String[] options = new String[]{
                getString(R.string.download_location_internal),
                getString(R.string.download_location_external),
                getString(R.string.download_location_custom)
        };
        final int currentIndex = DownloadPathUtil.isCustomChosen(this) ? 2
                : (DownloadPathUtil.isExternalChosen(this) ? 1 : 0);
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(R.string.download_location)
                .setSingleChoiceItems(options, currentIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 1 && !DownloadPathUtil.hasExternalSd(SettingsActivity.this)) {
                            Toast.makeText(SettingsActivity.this,
                                    R.string.settings_no_external_sd, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (which == 2) {
                            // 自定义：先选目录，选完才切换生效
                            dialog.dismiss();
                            String start = DownloadPathUtil.getCustomPath(SettingsActivity.this);
                            FolderPickerDialog.show(SettingsActivity.this, start,
                                    R.string.download_location_custom,
                                    new FolderPickerDialog.Callback() {
                                        @Override
                                        public void onPicked(String path) {
                                            boolean writable = DownloadPathUtil.isPathWritable(path);
                                            DownloadPathUtil.setCustomPath(SettingsActivity.this, path);
                                            DownloadPathUtil.setChoice(SettingsActivity.this,
                                                    DownloadPathUtil.PATH_CUSTOM);
                                            updateDownloadLocationDisplay();
                                            if (writable) {
                                                Toast.makeText(SettingsActivity.this, path, Toast.LENGTH_SHORT).show();
                                            } else {
                                                Toast.makeText(SettingsActivity.this,
                                                        R.string.settings_custom_path_unwritable, Toast.LENGTH_LONG).show();
                                            }
                                        }
                                    });
                            return;
                        }
                        DownloadPathUtil.setChoice(SettingsActivity.this,
                                which == 1 ? DownloadPathUtil.PATH_EXTERNAL : DownloadPathUtil.PATH_INTERNAL);
                        updateDownloadLocationDisplay();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearPlayCache() {
        try {
            File[] cacheFiles = getPlayCacheFiles();
            int deletedCount = 0;
            long freedSpace = 0;

            for (File file : cacheFiles) {
                if (file.exists()) {
                    freedSpace += file.length();
                    if (file.delete()) {
                        deletedCount++;
                    }
                }
            }

            if (deletedCount > 0) {
                Toast.makeText(this, "已清除 " + deletedCount + " 个缓存文件，释放 " + formatFileSize(freedSpace), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, this.getString(R.string.settingsactivity_toast_6ca1_1), Toast.LENGTH_SHORT).show();
            }

            updatePlayCacheSize();

        } catch (Exception e) {
            Toast.makeText(this, "清除失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isLoggedIn() {
        String cookies = SharedPreferencesUtil.getString("cookies", "");
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        return mid != 0 && cookies != null && cookies.length() > 0;
    }

    private void showCookieDialog() {
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.cookie_manager))
                .setItems(new String[]{"保存到本地", "复制到剪切板", "从本地导入", "从剪切板导入"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        switch (which) {
                            case 0:
                                if (!checkLogin()) return;
                                exportCookieToFile();
                                break;
                            case 1:
                                if (!checkLogin()) return;
                                exportCookieToClipboard();
                                break;
                            case 2: importCookieFromFile(); break;
                            case 3: importCookieFromClipboard(); break;
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean checkLogin() {
        if (!isLoggedIn()) {
            Toast.makeText(this, this.getString(R.string.please_login_first), Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private String getCookieJson() {
        JSONObject json = new JSONObject();
        try {
            String cookies = SharedPreferencesUtil.getString("cookies", "");
            String refreshToken = SharedPreferencesUtil.getString(SharedPreferencesUtil.refresh_token, "");
            json.put("cookies", cookies);
            json.put("refresh_token", refreshToken);
        } catch (JSONException e) {
            e.printStackTrace();
        }
        return json.toString();
    }

    private File getCookieSaveFile() {
        File dir;
        if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())
                && PermissionUtil.hasWriteStorage(this)) {
            dir = new File(Environment.getExternalStorageDirectory(), "BiliClassic");
        } else {
            dir = getFilesDir();
        }
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, "cookie_backup.json");
    }

    private void exportCookieToFile() {
        if (!PermissionUtil.hasWriteStorage(this)) {
            runWithStoragePermission(new Runnable() {
                @Override
                public void run() {
                    exportCookieToFile();
                }
            });
            return;
        }
        try {
            File file = getCookieSaveFile();
            tv.biliclassic.util.LocalJsonCrypto.writeText(file, getCookieJson());
            Toast.makeText(this, "已保存到: " + file.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void exportCookieToClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setText(getCookieJson());
            Toast.makeText(this, this.getString(R.string.settingsactivity_toast_5df2_3), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, this.getString(R.string.copy_failed), Toast.LENGTH_SHORT).show();
        }
    }

    private void importCookieFromFile() {
        File file = getCookieSaveFile();
        if (!file.exists()) {
            Toast.makeText(this, "未找到备份文件: " + file.getAbsolutePath(), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            String json = tv.biliclassic.util.LocalJsonCrypto.readText(file);
            if (json == null) {
                Toast.makeText(this, "读取失败", Toast.LENGTH_SHORT).show();
                return;
            }
            applyCookieJson(json);
        } catch (Exception e) {
            Toast.makeText(this, "读取失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importCookieFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        final String clipText = cm.getText() != null ? cm.getText().toString() : "";
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setText(clipText);
        input.setMinLines(3);

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.paste_cookie))
                .setView(input)
                .setPositiveButton("导入", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        applyCookieJson(input.getText().toString().trim());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyCookieJson(String jsonStr) {
        if (jsonStr == null || jsonStr.length() == 0) {
            Toast.makeText(this, this.getString(R.string.content_is_empty), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONObject json = new JSONObject(jsonStr);
            String cookies = NetWorkUtil.boundCookie(json.optString("cookies", ""));
            if (cookies == null || cookies.length() == 0) {
                Toast.makeText(this, this.getString(R.string.invalid_cookie_data), Toast.LENGTH_SHORT).show();
                return;
            }
            SharedPreferencesUtil.putString("cookies", cookies);
            String refreshToken = json.optString("refresh_token", "");
            if (refreshToken != null && refreshToken.length() > 0) {
                SharedPreferencesUtil.putString(SharedPreferencesUtil.refresh_token, refreshToken);
            }
            String mid = NetWorkUtil.getInfoFromCookie("DedeUserID", cookies);
            if (mid != null && mid.length() > 0) {
                try {
                    SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, Long.parseLong(mid));
                } catch (NumberFormatException e) {
                }
            }
            String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", cookies);
            if (csrf != null && csrf.length() > 0) {
                SharedPreferencesUtil.putString(SharedPreferencesUtil.csrf, csrf);
            }
            NetWorkUtil.refreshHeaders();

            if (isLoggedIn()) {
                Toast.makeText(this, this.getString(R.string.settingsactivity_toast_5bfc_1), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, this.getString(R.string.import_cookie_status_warning), Toast.LENGTH_LONG).show();
            }
        } catch (JSONException e) {
            Toast.makeText(this, this.getString(R.string.format_error_check), Toast.LENGTH_SHORT).show();
        }
    }


    private File getCrashLogDir() {
        return new File(getFilesDir().getParentFile(), "crashlog");
    }

    private File[] getCrashLogFiles() {
        File crashDir = getCrashLogDir();
        if (crashDir == null || !crashDir.exists()) {
            return new File[0];
        }
        File[] files = crashDir.listFiles();
        return files == null ? new File[0] : files;
    }

    private long getCrashLogTotalSize() {
        File[] files = getCrashLogFiles();
        long total = 0;
        for (File f : files) {
            total += f.length();
        }
        return total;
    }

    private int getCrashLogFileCount() {
        return getCrashLogFiles().length;
    }

    private void updateCrashLogSize() {
        int count = getCrashLogFileCount();
        long size = getCrashLogTotalSize();
        if (count == 0) {
            crashLogSizeText.setText(getString(R.string.no_log));
        } else {
            crashLogSizeText.setText(count + "个, " + formatFileSize(size));
        }
    }

    private void showClearCrashLogDialog() {
        int count = getCrashLogFileCount();
        if (count == 0) {
            Toast.makeText(this, this.getString(R.string.no_crash_logs), Toast.LENGTH_SHORT).show();
            return;
        }

        String sizeText = formatFileSize(getCrashLogTotalSize());
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(getString(R.string.delete_crash_logs))
                .setMessage("确定要删除所有崩溃日志吗？\n共 " + count + " 个文件，总计 " + sizeText)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        clearCrashLog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearCrashLog() {
        try {
            File[] files = getCrashLogFiles();
            int deleted = 0;
            for (File f : files) {
                if (f.delete()) {
                    deleted++;
                }
            }
            Toast.makeText(this, "已删除 " + deleted + " 个崩溃日志", Toast.LENGTH_SHORT).show();
            updateCrashLogSize();

            if (getCrashLogFileCount() == 0) {
                getSharedPreferences("crash", MODE_PRIVATE)
                        .edit()
                        .putBoolean("has_crash", false)
                        .commit();
            }
        } catch (Exception e) {
            Toast.makeText(this, "删除失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // 回声洞
    private void loadEchoHole() {
        echoHoleText.setText(getString(R.string.login_working_hard));
        echoHoleItem.setEnabled(false);
        new Thread(new Runnable() {
            public void run() {
                try {
                    // 多源镜像 + 本地缓存（1 天 TTL）：主源挂了自动切镜像，
                    // TTL 内点开直接抽缓存条目零流量；条件请求（ETag）下
                    // 内容未变时只有 304 空体。
                    final String jsonStr = tv.biliclassic.util.MirrorFetcher.fetchJson(
                            SettingsActivity.this, "api/echo.json",
                            tv.biliclassic.util.MirrorFetcher.DAY_TTL_MS, false);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            echoHoleText.setText(getString(R.string.random_one));
                            echoHoleItem.setEnabled(true);
                            if (isFinishing()) return;
                            try {
                                JSONArray arr = new JSONArray(NetWorkUtil.sanitizeJson(jsonStr));
                                if (arr.length() > 0) {
                                    int idx = (int) (Math.random() * arr.length());
                                    if (arr.length() > 1) {
                                        while (idx == mLastEchoIndex) {
                                            idx = (int) (Math.random() * arr.length());
                                        }
                                    }
                                    mLastEchoIndex = idx;
                                    JSONObject item = arr.getJSONObject(idx);
                                    String text = item.optString("text", "");
                                    String author = item.optString("author", "匿名");
                                    String device = item.optString("device", null);
                                    String time = item.optString("time", "未知");
                                    String msg = text + "\n\n" + author;
                                    if (device != null && device.length() > 0) {
                                        msg += "\n来自 " + device;
                                    }
                                    msg += "\n" + time;
                                    new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(SettingsActivity.this)))
                                            .setTitle(getString(R.string.echo_cave))
                                            .setMessage(msg)
                                            .setPositiveButton("关闭", null)
                                            .show();
                                } else {
                                    Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.echo_cave_empty), Toast.LENGTH_SHORT).show();
                                }
                            } catch (JSONException e) {
                                Toast.makeText(SettingsActivity.this, SettingsActivity.this.getString(R.string.parse_failed), Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            echoHoleText.setText(getString(R.string.random_one));
                            echoHoleItem.setEnabled(true);
                            Toast.makeText(SettingsActivity.this, "网络错误: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    // 检查更新（使用 UpdateUtil）
    private void checkForUpdate() {
        checkUpdateText.setText(getString(R.string.checking));
        checkUpdateItem.setEnabled(false);

        UpdateUtil.checkUpdate(this, currentVersionCode, currentVersionName,
                new UpdateUtil.UpdateCallback() {
                    @Override
                    public void onCheckStart() {
                        // UI 已经在调用前设置了
                    }

                    @Override
                    public void onCheckComplete(boolean hasUpdate, String message) {
                        checkUpdateText.setText(getString(R.string.check_done));
                        checkUpdateItem.setEnabled(true);
                        if (!hasUpdate) {
                            Toast.makeText(SettingsActivity.this, message, Toast.LENGTH_SHORT).show();
                        }
                    }

                    @Override
                    public void onCheckFailed(String error) {
                        checkUpdateText.setText(getString(R.string.check_done));
                        checkUpdateItem.setEnabled(true);
                        Toast.makeText(SettingsActivity.this, error, Toast.LENGTH_SHORT).show();
                    }
                });
    }
    @Override
    public void onDestroy() {
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        super.onDestroy();
    }


}
