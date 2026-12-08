package tv.biliclassic.subsettings;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import tv.biliclassic.BaseActivity;
import tv.biliclassic.R;
import tv.biliclassic.util.DialogUtil;
import tv.biliclassic.util.SharedPreferencesUtil;

public class DecoderSettingsActivity extends BaseActivity {

    private static final String KEY_PICTQ_SIZE = "player_pictq_size";
    private static final String KEY_MAX_FPS = "player_max_fps";
    private static final String KEY_FRAMEDROP = "player_framedrop";
    private static final String KEY_SKIP_LOOP_FILTER = "codec_skip_loop_filter";
    private static final String KEY_SKIP_FRAME = "codec_skip_frame";
    private static final String KEY_AAC_FIXED = "codec_aac_fixed";
    private static final String KEY_VIDEO_DISABLED = "player_vn";
    private static final String KEY_AUDIO_DISABLED = "player_an";
    private static final String KEY_OPENSLES = "aout_opensles";
    private static final String KEY_OPENSLES_BUFFER = "aout_opensles_buffer";
    private static final String KEY_AUDIOTRACK_BUFFER = "aout_audiotrack_buffer";
    private static final String KEY_OVERLAY_FORMAT = "player_overlay_format";
    private static final String KEY_SPLIT_AUDIO = "player_split_audio";

    // ---- UI ----
    private TextView textPictqSize;
    private TextView textMaxFps;
    private TextView textFramedrop;
    private TextView textOpenSLESBuffer;
    private TextView textAudioTrackBuffer;
    private TextView textSkipLoopFilter;
    private TextView textSkipFrame;
    private TextView textOverlayFormat;
    private CheckBox checkboxVideoDisabled;
    private CheckBox checkboxAudioDisabled;
    private CheckBox checkboxOpenSLES;
    private CheckBox checkboxSplitAudio;
    private CheckBox checkboxAacFixed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_decoder_settings);
        initRoundTitleBar();

        ImageView btnBack = (ImageView) findViewById(R.id.btn_back);
        if (btnBack != null) {
            btnBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }

        initListItems();
        initCheckBoxItems();
        updateVisibilityByDecoder();
        updateAllDisplays();
        tv.biliclassic.util.UiSkin.applyDecoderSettings(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        tv.biliclassic.util.UiSkin.applyDecoderSettings(this);
    }

    // 按当前解码方式动态显示/隐藏设置项：
    //   - 软解(2, IJK软解/cmplayer): 全部显示
    //   - IJK硬解(1): 隐藏"软件解码"分类(avcodec 层的 pictq/skip_* 仅软解有效)；
    //     framedrop/max-fps 是 player 层选项，硬解同样生效，归入"播放控制"始终显示
    //   - 系统解码器(0): 隐藏"软件解码"与"音频输出"分类，但保留"播放控制"分类，
    //     避免整个设置页空白（禁用视频/音频对系统解码器同样适用）
    private void updateVisibilityByDecoder() {
        int decoderType = tv.biliclassic.SettingsActivity.getDecoderType();
        boolean showSwDecode = (decoderType == 2);
        boolean showPlayCtl = true; // 全解码器保留：framedrop/max-fps/禁用视频/音频通用
        boolean showAudio = (decoderType == 1 || decoderType == 2);

        setVisible(R.id.category_sw_decode, showSwDecode);
        setVisible(R.id.item_pictq_size, showSwDecode);
        setVisible(R.id.item_skip_loop_filter, showSwDecode);
        setVisible(R.id.item_skip_frame, showSwDecode);
        setVisible(R.id.item_aac_fixed, showSwDecode && tv.biliclassic.util.DeviceUtils.isArmeabi());
        setVisible(R.id.item_overlay_format, showPlayCtl);

        setVisible(R.id.divider_playctl, showSwDecode && showPlayCtl);
        setVisible(R.id.category_playctl, showPlayCtl);
        setVisible(R.id.item_video_disabled, showPlayCtl);
        setVisible(R.id.item_audio_disabled, showPlayCtl);

        setVisible(R.id.divider_audio, showAudio);
        setVisible(R.id.category_audio, showAudio);
        setVisible(R.id.item_split_audio, showSwDecode);
        setVisible(R.id.item_opensles, showAudio);
        setVisible(R.id.item_opensles_buffer, showAudio);
        setVisible(R.id.item_audiotrack_buffer, showAudio);
    }

    private void setVisible(int id, boolean visible) {
        View v = findViewById(id);
        if (v != null) {
            v.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void initListItems() {
        textPictqSize = (TextView) findViewById(R.id.text_pictq_size);
        textMaxFps = (TextView) findViewById(R.id.text_maxfps);
        textFramedrop = (TextView) findViewById(R.id.text_framedrop);
        textOpenSLESBuffer = (TextView) findViewById(R.id.text_opensles_buffer);
        textAudioTrackBuffer = (TextView) findViewById(R.id.text_audiotrack_buffer);
        textSkipLoopFilter = (TextView) findViewById(R.id.text_skip_loop_filter);
        textSkipFrame = (TextView) findViewById(R.id.text_skip_frame);
        textOverlayFormat = (TextView) findViewById(R.id.text_overlay_format);

        setupListClick(R.id.item_pictq_size, KEY_PICTQ_SIZE,
                R.array.decoder_pictq_size_entries, R.array.decoder_pictq_size_values, "3", textPictqSize, "画面队列大小");
        setupListClick(R.id.item_maxfps, KEY_MAX_FPS,
                R.array.decoder_maxfps_entries, R.array.decoder_maxfps_values, defaultMaxFps(), textMaxFps, "最大帧率");
        setupListClick(R.id.item_framedrop, KEY_FRAMEDROP,
                R.array.decoder_framedrop_entries, R.array.decoder_framedrop_values, "0", textFramedrop, "丢帧策略");
        setupListClick(R.id.item_opensles_buffer, KEY_OPENSLES_BUFFER,
                R.array.decoder_opensles_buffer_entries, R.array.decoder_opensles_buffer_values,
                "-1", textOpenSLESBuffer, "OpenSL ??");
        setupListClick(R.id.item_audiotrack_buffer, KEY_AUDIOTRACK_BUFFER,
                R.array.decoder_audiotrack_buffer_entries, R.array.decoder_audiotrack_buffer_values,
                defaultAudioTrackBuffer(), textAudioTrackBuffer, "AudioTrack缓冲大小");
        setupListClick(R.id.item_skip_loop_filter, KEY_SKIP_LOOP_FILTER,
                R.array.decoder_skip_loop_filter_entries, R.array.decoder_skip_loop_filter_values, defaultSkipLoopFilter(), textSkipLoopFilter, "跳过循环滤波");
        setupListClick(R.id.item_skip_frame, KEY_SKIP_FRAME,
                R.array.decoder_skip_frame_entries, R.array.decoder_skip_frame_values, defaultSkipFrame(), textSkipFrame, "跳过非参考帧");
        setupListClick(R.id.item_overlay_format, KEY_OVERLAY_FORMAT,
                R.array.decoder_overlay_format_entries, R.array.decoder_overlay_format_values,
                "auto", textOverlayFormat, "渲染格式");
    }

    private void initCheckBoxItems() {
        checkboxVideoDisabled = (CheckBox) findViewById(R.id.checkbox_video_disabled);
        checkboxAudioDisabled = (CheckBox) findViewById(R.id.checkbox_audio_disabled);
        checkboxOpenSLES = (CheckBox) findViewById(R.id.checkbox_opensles);
        checkboxSplitAudio = (CheckBox) findViewById(R.id.checkbox_split_audio);
        checkboxAacFixed = (CheckBox) findViewById(R.id.checkbox_aac_fixed);

        setupCheckBoxClick(R.id.item_video_disabled, checkboxVideoDisabled, KEY_VIDEO_DISABLED, false);
        setupCheckBoxClick(R.id.item_audio_disabled, checkboxAudioDisabled, KEY_AUDIO_DISABLED, false);
        setupCheckBoxClick(R.id.item_opensles, checkboxOpenSLES, KEY_OPENSLES, false);
        setupCheckBoxClick(R.id.item_split_audio, checkboxSplitAudio, KEY_SPLIT_AUDIO,
                tv.biliclassic.util.SdkHelper.getSdkInt() < 3);
        setupCheckBoxClick(R.id.item_aac_fixed, checkboxAacFixed, KEY_AAC_FIXED, false);
    }

    // ---- list处理 ----

    private void setupListClick(int itemId, final String key,
                                final int entriesResId, final int valuesResId,
                                final String defaultValue, final TextView valueView, final String title) {
        LinearLayout item = (LinearLayout) findViewById(itemId);
        if (item == null) return;
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showListDialog(key, entriesResId, valuesResId, defaultValue, valueView, title);
            }
        });
    }

    private void showListDialog(final String key, int entriesResId, final int valuesResId,
                                final String defaultValue, final TextView valueView, String title) {
        final String[] entries = getResources().getStringArray(entriesResId);
        final String[] values = getResources().getStringArray(valuesResId);
        String currentVal = SharedPreferencesUtil.getString(key, defaultValue);
        if (currentVal == null || currentVal.length() == 0) {
            currentVal = defaultValue;
        }

        int checkedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(currentVal)) {
                checkedIndex = i;
                break;
            }
        }

        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(this)))
                .setTitle(title)
                .setSingleChoiceItems(entries, checkedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String newVal = values[which];
                        SharedPreferencesUtil.putString(key, newVal);
                        updateListDisplay(valueView, entries, values, newVal);
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateListDisplay(TextView view, String[] entries, String[] values, String currentVal) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(currentVal)) {
                view.setText(entries[i]);
                return;
            }
        }
        view.setText(currentVal);
    }

    // ---- checkbox ----

    private void setupCheckBoxClick(int itemId, final CheckBox checkbox, final String key, final boolean defaultValue) {
        boolean checked = SharedPreferencesUtil.getBoolean(key, defaultValue);
        checkbox.setChecked(checked);

        LinearLayout item = (LinearLayout) findViewById(itemId);
        if (item == null) return;
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkbox.toggle();
                SharedPreferencesUtil.putBoolean(key, checkbox.isChecked());
            }
        });
    }

    // ---- 显示更新 ----

    private void updateAllDisplays() {
        updateOneList(KEY_PICTQ_SIZE, "3",
                R.array.decoder_pictq_size_entries, R.array.decoder_pictq_size_values, textPictqSize);
        updateOneList(KEY_MAX_FPS, defaultMaxFps(),
                R.array.decoder_maxfps_entries, R.array.decoder_maxfps_values, textMaxFps);
        updateOneList(KEY_FRAMEDROP, "0",
                R.array.decoder_framedrop_entries, R.array.decoder_framedrop_values, textFramedrop);
        updateOneList(KEY_OPENSLES_BUFFER, "-1",
                R.array.decoder_opensles_buffer_entries, R.array.decoder_opensles_buffer_values,
                textOpenSLESBuffer);
        updateOneList(KEY_AUDIOTRACK_BUFFER, defaultAudioTrackBuffer(),
                R.array.decoder_audiotrack_buffer_entries, R.array.decoder_audiotrack_buffer_values,
                textAudioTrackBuffer);
        updateOneList(KEY_SKIP_LOOP_FILTER, defaultSkipLoopFilter(),
                R.array.decoder_skip_loop_filter_entries, R.array.decoder_skip_loop_filter_values, textSkipLoopFilter);
        updateOneList(KEY_SKIP_FRAME, defaultSkipFrame(),
                R.array.decoder_skip_frame_entries, R.array.decoder_skip_frame_values, textSkipFrame);
        updateOneList(KEY_OVERLAY_FORMAT, "auto",
                R.array.decoder_overlay_format_entries, R.array.decoder_overlay_format_values, textOverlayFormat);
    }

    private void updateOneList(String key, String defaultValue,
                               int entriesResId, int valuesResId, TextView view) {
        String val = SharedPreferencesUtil.getString(key, defaultValue);
        if (val == null || val.length() == 0) {
            val = defaultValue;
        }
        String[] entries = getResources().getStringArray(entriesResId);
        String[] values = getResources().getStringArray(valuesResId);
        updateListDisplay(view, entries, values, val);
    }

    // ---- 播放器 Static helpers ----

    private static String defaultAudioTrackBuffer() {
        // 老 armeabi 设备（ARMv6/ARMv5）音频线程容易被解码抢占。
        // 8KB 约 46ms 仍容易 underrun，12KB 约 70ms 更稳且延迟可接受。
        return tv.biliclassic.util.CpuAbi.isLegacyArm() ? "12288" : "4096";
    }

    private static String defaultMaxFps() {
        return tv.biliclassic.util.DeviceUtils.isModernCpu() ? "-1" : "30";
    }

    private static String defaultSkipLoopFilter() {
        return tv.biliclassic.util.DeviceUtils.isModernCpu() ? "-16" : "48";
    }

    private static String defaultSkipFrame() {
        return tv.biliclassic.util.DeviceUtils.isMultiCoreCpu() ? "-16" : "8";
    }

    public static int getSkipLoopFilter() {
        String def = defaultSkipLoopFilter();
        return parseInt(SharedPreferencesUtil.getString(KEY_SKIP_LOOP_FILTER, def), parseInt(def, -16));
    }

    public static int getSkipFrame() {
        String def = defaultSkipFrame();
        return parseInt(SharedPreferencesUtil.getString(KEY_SKIP_FRAME, def), parseInt(def, -16));
    }

    public static int getOpenSLESBufferMs() {
        int configured = parseInt(SharedPreferencesUtil.getString(KEY_OPENSLES_BUFFER, "-1"), -1);
        // 老 armeabi 的自动档给音频线程留出更多调度余量；手动档按原值使用。
        if (configured < 5 && tv.biliclassic.util.CpuAbi.isLegacyArm()) {
            return 40;
        }
        return configured;
    }

    public static int getAudioTrackBufferSize() {
        String def = defaultAudioTrackBuffer();
        return parseInt(SharedPreferencesUtil.getString(KEY_AUDIOTRACK_BUFFER, def), parseInt(def, 4096));
    }

    public static boolean isOpenSLESEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_OPENSLES, false);
    }

    public static int getFramedrop() {
        return parseInt(SharedPreferencesUtil.getString(KEY_FRAMEDROP, "0"), 0);
    }

    public static int getMaxFps() {
        String def = defaultMaxFps();
        return parseInt(SharedPreferencesUtil.getString(KEY_MAX_FPS, def), parseInt(def, 30));
    }

    public static int getVideoPictqSize() {
        return parseInt(SharedPreferencesUtil.getString(KEY_PICTQ_SIZE, "3"), 3);
    }

    public static String getOverlayFormat() {
        return SharedPreferencesUtil.getString(KEY_OVERLAY_FORMAT, "auto");
    }

    public static boolean isVideoDisabled() {
        return SharedPreferencesUtil.getBoolean(KEY_VIDEO_DISABLED, false);
    }

    public static boolean isAudioDisabled() {
        return SharedPreferencesUtil.getBoolean(KEY_AUDIO_DISABLED, false);
    }

    public static boolean isSplitAudioEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_SPLIT_AUDIO,
                tv.biliclassic.util.SdkHelper.getSdkInt() < 3);
    }

    public static boolean isAacFixedEnabled() {
        return tv.biliclassic.util.DeviceUtils.isArmeabi()
                && SharedPreferencesUtil.getBoolean(KEY_AAC_FIXED, false);
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
