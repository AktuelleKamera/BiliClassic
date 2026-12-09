-keepattributes *Annotation*

# Android 1.0 IJK compatibility shells. These intentionally share framework
# package names; keep them from being renamed or removed on release builds.
-keep class android.media.AudioTrack { *; }
-keep class android.media.PlaybackParams { *; }
-ignorewarnings
-dontwarn android.media.MediaPlayer
-dontwarn android.media.PlaybackParams

# Player (IjkPlayer): JNI native methods
-keep class tv.danmaku.ijk.media.player.IjkMediaPlayer {
    native <methods>;
}
-keepclassmembers class tv.danmaku.ijk.media.player.IjkMediaPlayer {
    @tv.danmaku.ijk.media.player.annotations.AccessedByNative <fields>;
    @tv.danmaku.ijk.media.player.annotations.CalledByNative <methods>;
}
-keep class tv.danmaku.ijk.media.player.ffmpeg.FFmpegApi {
    native <methods>;
}
-keep @interface tv.danmaku.ijk.media.player.annotations.*

# Player: public API
-keep class tv.danmaku.ijk.media.player.** { public protected *; }

# Danmaku: JNI utilities
-keep class tv.cjump.jni.** { *; }

# WolfSSL: JNI entry points are resolved by their Java class/method names.
-keep class tv.biliclassic.util.WolfTls { native <methods>; }

# Danmaku: public API
-keep class master.flame.danmaku.** { public protected *; }

# GestureController 通过 Class.forName 反射加载进度提示 ViewHolder，
# ProGuard 混淆会重命名/删除仅被字符串引用的类，导致手势 seek 的进度提示静默消失，必须 keep
-keep class util.PlayerToastMessageViewHolder {
    <fields>;
    <methods>;
    public <init>(boolean);
}
-keep class tv.biliclassic.util.PlayerToastMessageViewHolder { *; }

# Preserve the Metro XML and fragment restoration entry points.
-include proguard-metro-size.pro

# Reflective entry points using tv.biliclassic.* class names.
-keep class tv.biliclassic.util.MediaSessionCallbackImpl { *; }
-keep class tv.biliclassic.nfc.NfcSyncReader { *; }
-keep class tv.biliclassic.nfc.NfcSyncHceService { *; }
-keep class tv.biliclassic.player.danmaku.SimpleDanmakuTimelineGlesRenderer { *; }
-keep class tv.biliclassic.player.danmaku.DanmakuGlesViewFactory {
    public static master.flame.danmaku.controller.IDanmakuView create(android.content.Context,int,boolean);
    public static master.flame.danmaku.controller.IDanmakuView createTexture(android.content.Context,int,boolean);
}
-keep class tv.biliclassic.player.danmaku.SimpleDanmakuSharedRenderer {
    public <init>(tv.biliclassic.player.danmaku.SimpleDanmakuEngine);
    public boolean drawFrame(long,int,int,int);
}

# Keep API 12-only crown-scroll implementation behind an SDK guard.
-keep class tv.biliclassic.util.CrownScrollHelper { *; }
-keep class tv.biliclassic.util.CrownScrollHelper$Api12Impl { *; }
