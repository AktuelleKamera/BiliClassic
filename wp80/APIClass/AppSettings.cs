

namespace APIClass
{
    public static class AppSettings
    {
        private const string OfflinePlaybackKey = "offline_playback";
        private const string DanmakuEnabledKey = "danmaku_enabled";
        private const string AutoCheckUpdateKey = "auto_check_update";
        private const string PlayQualityKey = "play_quality";
        private const string DashPlaybackKey = "dash_playback";
        private const string WhiteThemeKey = "white_theme";
        //这几个是我加的——WinVistaSP
        private const string XiNaoEnabledKey = "xinao_enabled";//洗脑循环
        private const string ZiDongEnabledKey = "zidong_enabled";//自动播放
        private const string NfcSyncEnabledKey = "nfc_sync_enabled";
        private const string YinLiangValueKey = "yinliang_value";//音量
        private const string LockCiTieValueKey = "lockcitie_value";
        private const string HideCiTieValueKey = "hidecitie_value";
        private const string CiTieTypeValueKey = "citietype_value";
        private const string ShowBackgroundKey = "showbackground_value";
        private const string ShowToastKey = "showtoast_value";
        //Very Cool——毛子球


        public static int PlayQuality
        {
            get
            {
                int value;
                return int.TryParse(LocalStore.Get(PlayQualityKey), out value) && value > 0 && value != 6
                    ? value
                    : 32;
            }
            set { LocalStore.Set(PlayQualityKey, value.ToString()); }
        }


        public static int CiTieTypeValue
        {
            get
            {
                int value;
                return int.TryParse(LocalStore.Get(CiTieTypeValueKey), out value) && value >= 0
                    ? value
                    : 0;
            }
            set { LocalStore.Set(CiTieTypeValueKey, value.ToString()); }
        }

        public static bool AutoCheckUpdate
        {
            get { return LocalStore.Get(AutoCheckUpdateKey) != "0"; }
            set { LocalStore.Set(AutoCheckUpdateKey, value ? "1" : "0"); }
        }

        public static bool OfflinePlayback
        {
            get { return LocalStore.Get(OfflinePlaybackKey) == "1"; }
            set { LocalStore.Set(OfflinePlaybackKey, value ? "1" : "0"); }
        }

        public static bool ShowToastEnabled
        {
            get { return LocalStore.Get(ShowToastKey) == "1"; }
            set { LocalStore.Set(ShowToastKey, value ? "1" : "0"); }
        }

        public static bool NfcSyncEnabled
        {
            get { return LocalStore.Get(NfcSyncEnabledKey) == "1"; }
            set { LocalStore.Set(NfcSyncEnabledKey, value ? "1" : "0"); }
        }

        public static bool DashPlayback
        {
            get { return LocalStore.Get(DashPlaybackKey) == "1"; }
            set { LocalStore.Set(DashPlaybackKey, value ? "1" : "0"); }
        }

        public static bool WhiteTheme
        {
            get { return LocalStore.Get(WhiteThemeKey) == "1"; }
            set { LocalStore.Set(WhiteThemeKey, value ? "1" : "0"); }
        }

        public static bool DanmakuEnabled
        {
            get { return LocalStore.Get(DanmakuEnabledKey) != "0"; }
            set { LocalStore.Set(DanmakuEnabledKey, value ? "1" : "0"); }
        }

        public static bool LockCiTieEnabled
        {
            get { return LocalStore.Get(LockCiTieValueKey) == "1"; }
            set { LocalStore.Set(LockCiTieValueKey, value ? "1" : "0"); }
        }

        public static bool HideCiTieEnabled
        {
            get { return LocalStore.Get(HideCiTieValueKey) == "1"; }
            set { LocalStore.Set(HideCiTieValueKey, value ? "1" : "0"); }
        }

        public static bool ShowBackgroundEnabled
        {
            get { return LocalStore.Get(ShowBackgroundKey) == "1"; }
            set { LocalStore.Set(ShowBackgroundKey, value ? "1" : "0"); }
        }

        public static bool XiNaoEnabled
        {
            get { return LocalStore.Get(XiNaoEnabledKey) != "0"; }
            set { LocalStore.Set(XiNaoEnabledKey, value ? "1" : "0"); }
        }

        public static bool ZiDongEnabled
        {
            get { return LocalStore.Get(ZiDongEnabledKey) != "0"; }
            set { LocalStore.Set(ZiDongEnabledKey, value ? "1" : "0"); }
        }

        public static double YinLiangValue
        {
            get
            {
                double value;
                if (!double.TryParse(LocalStore.Get(YinLiangValueKey), out value)
                    || value < 0 || value > 1)
                {
                    return 1.0;
                }
                return value;
            }
            set { LocalStore.Set(YinLiangValueKey, value.ToString()); }
        }
    }
}
