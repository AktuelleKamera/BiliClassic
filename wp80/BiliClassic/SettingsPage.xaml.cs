using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Navigation;
using System.Windows.Threading;
using Microsoft.Phone.Shell;
using BiliClassic.Api;
using Microsoft.Devices;
using Microsoft.Phone.Controls;
using Microsoft.Phone.Tasks;
using System.Windows.Shapes;
using Microsoft.Xna.Framework.GamerServices;
using System.ComponentModel;
using System.Threading;
//using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Audio;
using System.Windows.Resources;
using System.IO;
using System.IO.IsolatedStorage;
using APIClass;

namespace BiliClassic
{
    public partial class SettingsPage : PhoneApplicationPage
    {
        private bool _loading;

        public SettingsPage()
        {
            InitializeComponent();
            ThemeHelper.ApplyPage(this);
#if WP81
            InitNfcUi();
#endif

            // 初始化顶栏进度指示器
            _progressIndicator = new ProgressIndicator();
            _progressIndicator.IsVisible = false; // 默认隐藏

            SystemTray.SetProgressIndicator(this, _progressIndicator);
        }
        private ProgressIndicator _progressIndicator;
        App app = Application.Current as App;

        private void ShowStatus(string message, double value, bool donghua)
        {
            System.Threading.ThreadPool.QueueUserWorkItem((state) =>
            {
                //StatusText.Text = message;
                //StatusText.Visibility = Visibility.Visible;
                System.Diagnostics.Debug.WriteLine(value);
                Deployment.Current.Dispatcher.BeginInvoke(() =>
                {
                    _progressIndicator.IsIndeterminate = donghua;
                    _progressIndicator.Value = value;
                    _progressIndicator.Text = message;
                    _progressIndicator.IsVisible = true;
                });
                if (!donghua && value == 0)
                {
                    Thread.Sleep(3000);
                    Deployment.Current.Dispatcher.BeginInvoke(() =>
                    {
                        if (_progressIndicator.Text == message)
                        {
                            _progressIndicator.IsVisible = false;
                        }
                    });
                }
            });
        }

        private void SettingsPage_Loaded(object sender, RoutedEventArgs e)
        {
            // 可视化树这时才建好，黑色主题下把粉色实心按钮还原成空心
            ThemeHelper.ApplyAccentButtons(this);
        }

        protected override void OnNavigatedTo(NavigationEventArgs e)
        {
            base.OnNavigatedTo(e);

            _loading = true;
            OfflinePlaybackCheckT.IsChecked = AppSettings.OfflinePlayback;
            DashPlaybackCheckT.IsChecked = AppSettings.DashPlayback;
            DanmakuCheckT.IsChecked = AppSettings.DanmakuEnabled;
            XiNaoCheckT.IsChecked = AppSettings.XiNaoEnabled;
            ZiDongCheckT.IsChecked = AppSettings.ZiDongEnabled;
            AutoCheckUpdateCheckT.IsChecked = AppSettings.AutoCheckUpdate;
            LockCiTieCheckT.IsChecked = AppSettings.LockCiTieEnabled;
            HideCiTieCheckT.IsChecked = AppSettings.HideCiTieEnabled;
            ShowBackgroundCheckT.IsChecked = AppSettings.ShowBackgroundEnabled;
            ShowToastCheckT.IsChecked = AppSettings.ShowToastEnabled;
            LoadQuality(AppSettings.PlayQuality);
            LoadCiTieType(AppSettings.CiTieTypeValue);
            LoadBackgroundImage();
#if WP81
            NfcSyncCheck.IsChecked = AppSettings.NfcSyncEnabled;
#endif
            _loading = false;
        }

        private void LoadQuality(int quality)
        {
            switch (quality)
            {
                case 16:
                    QualityPicker.SelectedIndex = 0;
                    //Quality16.IsChecked = true;
                    break;
                case 64:
                    QualityPicker.SelectedIndex = 2;
                    //Quality64.IsChecked = true;
                    break;
                case 80:
                    QualityPicker.SelectedIndex = 3;
                    //Quality80.IsChecked = true;
                    break;
                default:
                    QualityPicker.SelectedIndex = 1;
                    //Quality32.IsChecked = true;
                    break;
            }
        }

        private void LoadCiTieType(int type)
        {
            switch (type)
            {
                case 0:
                    CiTieTypePicker.SelectedIndex = 0;
                    break;
                case 1:
                    CiTieTypePicker.SelectedIndex = 1;
                    break;
                default:
                    CiTieTypePicker.SelectedIndex = 2;
                    break;
            }
        }

        private void LoadBackgroundImage()
        {
            using (IsolatedStorageFile isoStore = IsolatedStorageFile.GetUserStoreForApplication())
            {
                if (isoStore.FileExists("BCG.jpg"))
                {
                    using (IsolatedStorageFileStream fileStream = isoStore.OpenFile("BCG.jpg", FileMode.Open, FileAccess.Read))
                    {
                        BitmapImage bitmap = new BitmapImage();
                        bitmap.SetSource(fileStream);
                        BackgroundImage.Source = bitmap;
                    }
                }
                else
                {
                    BitmapImage bitmap = new BitmapImage(new Uri("NormalBcg.png", UriKind.Relative));
                    BackgroundImage.Source = bitmap;
                }
            }
        }

        private void CiTieType_Checked(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            RadioButton button = sender as RadioButton;
            if (button == null)
            {
                return;
            }

            int type;
            if (int.TryParse(button.Tag as string, out type))
            {
                AppSettings.CiTieTypeValue = type;
            }
        }

        private void Quality_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            RadioButton button = sender as RadioButton;
            if (button == null)
            {
                return;
            }

            int quality;
            if (int.TryParse(button.Tag as string, out quality))
            {
                AppSettings.PlayQuality = quality;
                //StatusText.Text = "清晰度已改为 " + button.Content;
                ShowStatus("清晰度已改为 " + button.Content, 0, false);
            }
        }

        private void DashPlayback_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.DashPlayback = DashPlaybackCheckT.IsChecked == true;
        }

        private void Danmaku_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.DanmakuEnabled = DanmakuCheckT.IsChecked == true;
        }

        private void XiNaoCheck_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.XiNaoEnabled = XiNaoCheckT.IsChecked == true;
        }

        private void ZiDongCheck_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.ZiDongEnabled = ZiDongCheckT.IsChecked == true;
        }


        private void ShowBackgroundCheck_Checked(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.ShowBackgroundEnabled = ShowBackgroundCheckT.IsChecked == true;
        }


        private void LockCiTieCheck_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.LockCiTieEnabled = LockCiTieCheckT.IsChecked == true;
        }

        private void HideCiTieCheck_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.HideCiTieEnabled = HideCiTieCheckT.IsChecked == true;
        }

        private void AutoCheckUpdate_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.AutoCheckUpdate = AutoCheckUpdateCheckT.IsChecked == true;
        }

        private void CheckUpdate_Click(object sender, RoutedEventArgs e)
        {
            CheckUpdateButton.IsEnabled = false;
            //StatusText.Text = "正在检查更新";
            ShowStatus("正在检查更新", 0, true);

            UpdateChecker.Check(false, delegate
            {
                CheckUpdateButton.IsEnabled = true;
                //StatusText.Text = "";
                ShowStatus("", 0, false);
            });
        }

        private void OfflinePlayback_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.OfflinePlayback = OfflinePlaybackCheckT.IsChecked == true;

            ShowStatus(AppSettings.OfflinePlayback
                ? "已打开离线播放：播放时会先下载到本机。"
                : "已关闭离线播放：播放时直接在线播放。", 0, false);
            /*StatusText.Text = AppSettings.OfflinePlayback
                ? "已打开离线播放：播放时会先下载到本机。"
                : "已关闭离线播放：播放时直接在线播放。";*/
        }

        private void NfcSync_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }
#if WP81
            AppSettings.NfcSyncEnabled = NfcSyncCheckT.IsChecked == true;
            if (AppSettings.NfcSyncEnabled)
            {
                StartNfc();
            }
            else
            {
                StopNfc();
            }
#endif
        }

        private void NfcSend_Click(object sender, RoutedEventArgs e)
        {
#if WP81
            /*StatusText.Text = NfcSync.SendLogin()
                    ? "NFC正在发送登录信息"
                    : "没有可发送的登录信息或NFC不可用";*/
            ShowStatus(NfcSync.SendLogin()
                    ? "NFC正在发送登录信息"
                    : "没有可发送的登录信息或NFC不可用", 0, false);
#endif
        }

#if WP81
        private void InitNfcUi()
        {
            NfcSyncCheckT.Visibility = Visibility.Visible;
            if (!NfcSync.Available)
            {
                NfcSyncCheckT.IsEnabled = false;
                NfcSendButton.Visibility = Visibility.Collapsed;
                NfcUnsupportedText.Visibility = Visibility.Visible;
            }
            else
            {
                NfcSendButton.Visibility = Visibility.Visible;
                NfcUnsupportedText.Visibility = Visibility.Collapsed;
            }
        }

        private void StartNfc()
        {
            if (NfcSync.StartWithPrompt())
            {
                //StatusText.Text = "NFC已开启，等待另一台设备碰一碰";
            ShowStatus("NFC已开启，等待另一台设备碰一碰", 0, false);
            }
        }

        private void StopNfc()
        {
            NfcSync.Stop();
        }
#endif

        private void ClearCache_Click(object sender, RoutedEventArgs e)
        {
            long freed = MediaCache.Clear();

            ShowStatus(freed > 0
                ? "已清除离线缓存，释放 " + MediaCache.FormatSize(freed)
                : "没有可清除的离线缓存。", 0, false);
            /*StatusText.Text = freed > 0
                ? "已清除离线缓存，释放 " + MediaCache.FormatSize(freed)
                : "没有可清除的离线缓存。";*/
        }

        private void BackgroundButton_Click(object sender, RoutedEventArgs e)
        {
            PhotoChooserTask photoChooserTask = new PhotoChooserTask();
            photoChooserTask.PixelWidth = 480;
            photoChooserTask.PixelHeight = 800;
            //photoChooserTask.Completed += new EventHandler<PhotoResult>(photoChooserTask_Completed);
            photoChooserTask.Completed += photoChooserTask_Completed;
            photoChooserTask.Show();
        }

        void photoChooserTask_Completed(object sender, PhotoResult e)
        {
            if (e.TaskResult == TaskResult.OK)
            {
                BitmapImage bitmap = new BitmapImage();
                bitmap.SetSource(e.ChosenPhoto);
                WriteableBitmap wb = new WriteableBitmap(bitmap);

                using (IsolatedStorageFile isoStore = IsolatedStorageFile.GetUserStoreForApplication())
                {
                    string fileName = "BCG.jpg";
                    using (IsolatedStorageFileStream fileStream = isoStore.CreateFile(fileName))
                    {
                        wb.SaveJpeg(fileStream, wb.PixelWidth, wb.PixelHeight, 0, 100);
                    }
                }

                LoadBackgroundImage();
            }
        }

        private void QualityPicker_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            int quality;
            try
            {
                ListPickerItem item = QualityPicker.SelectedItem as ListPickerItem;
                if (int.TryParse(item.Tag as string, out quality))
                {
                    AppSettings.PlayQuality = quality;
                    //StatusText.Text = "清晰度已改为 " + item.Content;
                    ShowStatus("清晰度已改为 " + item.Content, 0, false);
                }
            }
            catch
            {
            }
        }

        private void ShowToastCheckT_Changed(object sender, RoutedEventArgs e)
        {
            if (_loading)
            {
                return;
            }

            AppSettings.ShowToastEnabled = ShowToastCheckT.IsChecked == true;
        }

        private void CiTieTypePicker_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            int type;
            try
            {
                ListPickerItem item = CiTieTypePicker.SelectedItem as ListPickerItem;
                if (int.TryParse(item.Tag as string, out type))
                {
                    AppSettings.CiTieTypeValue = type;
                    CiTie.Update(app._Mes_Dyn_temp);
                }
            }
            catch
            {
            }
        }
    }
}
