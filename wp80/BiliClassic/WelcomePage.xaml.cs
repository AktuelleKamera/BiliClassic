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
using System.IO;
using System.IO.IsolatedStorage;
using System.Windows.Media.Imaging;
using System.Windows.Navigation;
using System.Windows.Threading;
using BiliClassic.Api;
using Microsoft.Devices;
using Microsoft.Phone.Controls;
using Microsoft.Phone.Shell;
using Microsoft.Phone.Tasks;
using System.Windows.Shapes;
using Microsoft.Xna.Framework.GamerServices;
using APIClass;

namespace BiliClassic
{
    public partial class WelcomePage : PhoneApplicationPage
    {
        public WelcomePage()
        {
            InitializeComponent();
            ThemeHelper.ApplyPage(this);
            // 黑主题下把粉色实心按钮还原成无填色
            ThemeHelper.ApplyAccentButtons(this);
        }

        protected override void OnNavigatedTo(NavigationEventArgs e)
        {
            base.OnNavigatedTo(e);

            V1.Text = "当前版本：" + UpdateService.VersionNumber;
            CheckUpdate();

            AgreementPageG.Visibility = Visibility.Visible;
            WelcomePageG.Visibility = Visibility.Visible;
            FinishPageG.Visibility = Visibility.Visible;

            G1.Visibility = Visibility.Visible;
            G2.Visibility = Visibility.Visible;
            G3.Visibility = Visibility.Visible;
            //G4.Visibility = Visibility.Collapsed;
            //G5.Visibility = Visibility.Collapsed;

            AgreementHide.Begin();
            WelcomeHide.Begin();
            FinishHide.Begin();
            G1Hide.Begin();
            G2Hide.Begin();
            G3Hide.Begin();

            object savedValue;
            if (PhoneApplicationService.Current.State.TryGetValue("PageIndex", out savedValue))
            {
                PageIndex = (int)savedValue;
                //System.Diagnostics.Debug.WriteLine(PageIndex);
            }



            if (PageIndex != 0)
            {
                //SwitchPage(PageIndex);
                int i_temp = PageIndex;
                for (int i = 0; i < i_temp + 1; i++)
                {
                    SwitchPage(i);
                    System.Diagnostics.Debug.WriteLine(PageIndex);
                }
            }
            else
            {
                DoDongHua(0, false);
            }

            //DanmakuCheck.IsChecked = AppSettings.DanmakuEnabled;
            XiNaoCheckT.IsChecked = AppSettings.XiNaoEnabled;
            ZiDongCheckT.IsChecked = AppSettings.ZiDongEnabled;
            AutoCheckUpdateCheckT.IsChecked = AppSettings.AutoCheckUpdate;
            LockCiTieCheckT.IsChecked = AppSettings.LockCiTieEnabled;
            HideCiTieCheckT.IsChecked = AppSettings.HideCiTieEnabled;
            ShowBackgroundCheckT.IsChecked = AppSettings.ShowBackgroundEnabled;
            LoadBackgroundImage();
            //LoadQuality(AppSettings.PlayQuality);
            LoadCiTieType(AppSettings.CiTieTypeValue);

            if ((Visibility)Application.Current.Resources["PhoneLightThemeVisibility"] == System.Windows.Visibility.Visible)
            {//浅色
                BcgImage.Visibility = Visibility.Visible;
            }
            else
            {//深色
                BcgImage.Visibility = Visibility.Collapsed;
            }

        }


        protected override void OnNavigatedFrom(NavigationEventArgs e)
        {
            base.OnNavigatedFrom(e);

            //System.Diagnostics.Debug.WriteLine(PageIndex);
            PhoneApplicationService.Current.State["PageIndex"] = PageIndex;

        }

        private int PageIndex = 0;
        private string UpdateUrl = "";
        private bool IsCheckingUpdate = false;
        private bool CanBack = false;

        private void CheckUpdate()
        {
            V2.Text = "最新版本：检查中...";
            NewInfoLabel.Visibility = Visibility.Collapsed;
            scrollViewer3.Visibility = Visibility.Collapsed;
            button6.Visibility = Visibility.Collapsed;
            button7.IsEnabled = false;
            IsCheckingUpdate = true;


            UpdateService.Check(delegate(UpdateInfo info)
            {
                Deployment.Current.Dispatcher.BeginInvoke(delegate
                {
                    try
                    {
                        if (info.HasUpdate)
                        {
                            V2.Text = "最新版本：" + info.Latest;
                            UpdateUrl = info.DownloadUrl;
                            if (info.Changelog.Length > 0)
                            {
                                NewInfo.Text = info.Changelog;
                                NewInfoLabel.Visibility = Visibility.Visible;
                                scrollViewer3.Visibility = Visibility.Visible;
                            }
                            button6.Visibility = Visibility.Visible;
                        }
                        else
                        {
                            V2.Text = "最新版本：" + info.Latest;
                        }
                    }
                    catch
                    {
                        V2.Text = "最新版本：NAN";
                    }
                    finally
                    {
                        IsCheckingUpdate = false;
                        button7.IsEnabled = true;
                        if (PageIndex == 2)
                        {
                            CanBack = true;
                            button3.IsEnabled = true;
                        }
                    }
                });
            });
        }

        private void SwitchPage(int newIndex)
        {
            DoDongHua(PageIndex, true);
            DoDongHua(newIndex, false);
            PageIndex = newIndex; 
        }

        private void DoDongHua(int index,bool IsHide)
        {
            switch (index)
            {
                case 0:
                    if (!IsHide)
                    {
                        //进入页面动画
                        PageTitle.Text = "用户协议";

                        AgreementShow.Begin();
                        //AgreementPageG.Visibility = Visibility.Visible;
                    }
                    else
                    {
                        //离开页面动画
                        //G1.Visibility = Visibility.Collapsed;
                        //G2.Visibility = Visibility.Collapsed;
                        //G3.Visibility = Visibility.Collapsed;
                        AgreementHide.Begin();
                        WelcomeShow.Begin();
                        //G1.Visibility = Visibility.Visible;
                        //G2.Visibility = Visibility.Visible;
                        //G3.Visibility = Visibility.Visible;
                        //AgreementPageG.Visibility = Visibility.Collapsed;
                        //WelcomePageG.Visibility = Visibility.Visible;
                    }
                    break;

                case 1:
                    if (!IsHide)
                    {
                        //进入页面动画
                        PageTitle.Text = "初次见面";
                        CanBack = false;
                        button3.IsEnabled = true;
                        G1Show.Begin();
                        //G1.Visibility = Visibility.Visible;
                        //WelcomePageG.Visibility = Visibility.Visible;
                    }
                    else
                    {
                        //离开页面动画
                        G1Hide.Begin();
                        //G1.Visibility = Visibility.Collapsed;
                        //WelcomePageG.Visibility = Visibility.Collapsed;
                    }
                    break;


                case 2:
                    if (!IsHide)
                    {
                        //进入页面动画
                        PageTitle.Text = "检查更新";
                        if (IsCheckingUpdate)
                        {
                            CanBack = false;
                            button3.IsEnabled = false;
                        }
                        else
                        {
                            CanBack = true;
                            button3.IsEnabled = true;
                        }
                        G2Show.Begin();
                        //G2.Visibility = Visibility.Visible;
                        //WelcomePageG.Visibility = Visibility.Visible;
                    }
                    else
                    {
                        //离开页面动画
                        G2Hide.Begin();
                        //G2.Visibility = Visibility.Collapsed;
                        //WelcomePageG.Visibility = Visibility.Collapsed;
                    }
                    break;


                case 3:
                    if (!IsHide)
                    {
                        //进入页面动画
                        PageTitle.Text = "设置";
                        CanBack = true;
                        button3.IsEnabled = true;
                        G3Show.Begin();
                        //G3.Visibility = Visibility.Visible;
                        //WelcomePageG.Visibility = Visibility.Visible;
                    }
                    else
                    {
                        //离开页面动画
                        G3Hide.Begin();
                        //G3.Visibility = Visibility.Collapsed;
                        //WelcomePageG.Visibility = Visibility.Collapsed;
                    }
                    break;


                /*
            case 4:
                if (!IsHide)
                {
                    //进入页面动画
                    CanBack = true;
                    button3.IsEnabled = true;
                    G4.Visibility = Visibility.Visible;
                    //WelcomePageG.Visibility = Visibility.Visible;
                }
                else
                {
                    //离开页面动画
                    G4.Visibility = Visibility.Collapsed;
                    //WelcomePageG.Visibility = Visibility.Collapsed;
                }
                break;

            case 5:
                if (!IsHide)
                {
                    //进入页面动画
                    CanBack = true;
                    button3.IsEnabled = true;
                    G5.Visibility = Visibility.Visible;
                    //WelcomePageG.Visibility = Visibility.Visible;
                }
                else
                {
                    //离开页面动画
                    G5.Visibility = Visibility.Collapsed;
                    //WelcomePageG.Visibility = Visibility.Collapsed;
                }
                break;
                */
                default:
                    if (!IsHide)
                    {
                        //进入页面动画
                        PageTitle.Text = "完成"; 
                        WelcomeHide.Begin();
                        FinishShow.Begin();
                        //WelcomePageG.Visibility = Visibility.Collapsed;
                        //FinishPageG.Visibility = Visibility.Visible;
                    }
                    else
                    {
                        //离开页面动画
                        FinishHide.Begin();
                        WelcomeShow.Begin();
                        //WelcomePageG.Visibility = Visibility.Visible;
                        //FinishPageG.Visibility = Visibility.Collapsed;
                    }
                    break;
            }
        }

        //不同意
        private void button1_Click(object sender, RoutedEventArgs e)
        {
            throw new Exception();//WP7.0原生不支持清除导航栈
        }
        //同意
        private void button2_Click(object sender, RoutedEventArgs e)
        {
            SwitchPage(1);
        }
        //上一步
        private void button4_Click(object sender, RoutedEventArgs e)
        {
            SwitchPage(PageIndex - 1);
        }



        protected override void OnBackKeyPress(System.ComponentModel.CancelEventArgs e)
        {
            if (PageIndex - 1 < 0||PageIndex == 1)
            {
                if (MessageBox.Show("退出后将会直接回到主页", "确认退出欢迎页面？", MessageBoxButton.OKCancel) == MessageBoxResult.OK)
                {
                    NavigationService.Navigate(new Uri("/MainPage.xaml", UriKind.Relative));
                }
            }
            else if (CanBack)
            {
                SwitchPage(PageIndex - 1);
            }
            e.Cancel = true;
        }
        //下一步
        private void button3_Click(object sender, RoutedEventArgs e)
        {
            SwitchPage(PageIndex + 1);
        }
        //完成
        private void button5_Click(object sender, RoutedEventArgs e)
        {
            IsFirstLoad.IsLoaded = true;
            NavigationService.Navigate(new Uri("/MainPage.xaml", UriKind.Relative));
        }




        private void AutoCheckUpdate_Changed(object sender, RoutedEventArgs e)
        {
            AppSettings.AutoCheckUpdate = AutoCheckUpdateCheckT.IsChecked == true;
        }
        /*
        private void LoadQuality(int quality)
        {
            switch (quality)
            {
                case 16:
                    Quality16.IsChecked = true;
                    break;
                case 64:
                    Quality64.IsChecked = true;
                    break;
                case 80:
                    Quality80.IsChecked = true;
                    break;
                default:
                    Quality32.IsChecked = true;
                    break;
            }
        }
        */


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

        private void LoadCiTieType(int type)
        {/*
            switch (type)
            {
                case 0:
                    CiTieType0.IsChecked = true;
                    break;
                case 1:
                    CiTieType1.IsChecked = true;
                    break;
                case 2:
                    CiTieType2.IsChecked = true;
                    break;
                case 3:
                    CiTieType3.IsChecked = true;
                    break;
                default:
                    CiTieType2.IsChecked = true;
                    break;
            }*/
        }

        private void Quality_Changed(object sender, RoutedEventArgs e)
        {

            RadioButton button = sender as RadioButton;
            if (button == null)
            {
                return;
            }

            int quality;
            if (int.TryParse(button.Tag as string, out quality))
            {
                AppSettings.PlayQuality = quality;
            }
        }

        private void CiTieType_Checked(object sender, RoutedEventArgs e)
        {

            RadioButton button = sender as RadioButton;
            if (button == null)
            {
                return;
            }

            int type;
            if (int.TryParse(button.Tag as string, out type))
            {
                AppSettings.CiTieTypeValue = type;
                //StatusText.Text = "清晰度已改为 " + button.Content;
            }
        }

        private void ZiDongCheck_Changed(object sender, RoutedEventArgs e)
        {
            AppSettings.ZiDongEnabled = ZiDongCheckT.IsChecked == true;
        }

        private void XiNaoCheck_Changed(object sender, RoutedEventArgs e)
        {
            AppSettings.XiNaoEnabled = XiNaoCheckT.IsChecked == true;
        }

        private void LockCiTieCheck_Changed(object sender, RoutedEventArgs e)
        {
            AppSettings.LockCiTieEnabled = LockCiTieCheckT.IsChecked == true;
        }

        private void HideCiTieCheck_Changed(object sender, RoutedEventArgs e)
        {
            AppSettings.HideCiTieEnabled = HideCiTieCheckT.IsChecked == true;
        }

        private void Danmaku_Changed(object sender, RoutedEventArgs e)
        {
            //AppSettings.DanmakuEnabled = DanmakuCheck.IsChecked == true;
        }

        //立即更新
        private void button6_Click(object sender, RoutedEventArgs e)
        {
            WebBrowserTask task = new WebBrowserTask();
#if WP8
            task.Uri = new Uri(UpdateUrl);
#else
            task.URL = UpdateUrl;
#endif
            task.Show();
        }

        private void button7_Click(object sender, RoutedEventArgs e)
        {
            CheckUpdate();
        }



        private void ShowBackgroundCheck_Checked(object sender, RoutedEventArgs e)
        {
            AppSettings.ShowBackgroundEnabled = ShowBackgroundCheckT.IsChecked == true;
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
    }
}