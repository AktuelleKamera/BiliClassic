using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Navigation;
using BiliClassic.Api;
using Microsoft.Phone.Controls;
using System.Threading;
using Microsoft.Phone.Shell;
using APIClass;

namespace BiliClassic
{
    public partial class PrivateMsgPage : PhoneApplicationPage
    {
        private readonly ObservableCollection<PrivateMsgSession> _sessions =
            new ObservableCollection<PrivateMsgSession>();

        private bool _loading;
        private bool _loaded;
        App app = Application.Current as App;

        public PrivateMsgPage()
        {
            InitializeComponent();
            SessionList.ItemsSource = _sessions;
            ThemeHelper.ApplyPage(this);

            // 初始化顶栏进度指示器
            _progressIndicator = new ProgressIndicator();
            _progressIndicator.IsVisible = false; // 默认隐藏

            SystemTray.SetProgressIndicator(this, _progressIndicator);
        }
        private ProgressIndicator _progressIndicator;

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

        protected override void OnNavigatedTo(NavigationEventArgs e)
        {
            base.OnNavigatedTo(e);

            app.Is_DY_Reading = true;
            PrivateMsgService.FetchSessions(delegate(List<PrivateMsgSession> sessions, string error)
            {
                if (!(!string.IsNullOrEmpty(error) || sessions.Count == 0))
                {
                    int msn_temp = 0;
                    string msi_temp = "";
                    for (int i = 0; i < sessions.Count; i++)
                    {
                        msn_temp += sessions[i].Unread;
                        if (sessions[i].Unread != 0 && msi_temp == "")
                        {
                            msi_temp = sessions[i].Preview;
                        }
                    }
                    app._Mes_Dyn_temp.MSN = msn_temp;
                    app._Mes_Dyn_temp.MSI = msi_temp;
                }
            });

            if (!_loaded)
            {
                _loaded = true;
                Load();
            }
        }

        protected override void OnNavigatedFrom(NavigationEventArgs e)
        {
            base.OnNavigatedFrom(e);
            _loaded = false;
        }

        private void Load()
        {
            if (_loading)
            {
                return;
            }
            if (!BiliSession.IsLoggedIn)
            {
                ShowEmpty("请先登录");
                return;
            }

            _loading = true;
            //ShowStatus("正在加载…");
            ShowStatus("正在加载…", 0, true);
            EmptyText.Visibility = Visibility.Collapsed;

            PrivateMsgService.FetchSessions(delegate(List<PrivateMsgSession> sessions, string error)
            {
                Dispatcher.BeginInvoke(new Action(delegate
                {
                    _loading = false;

                    _sessions.Clear();
                    for (int i = 0; i < sessions.Count; i++)
                    {
                        _sessions.Add(sessions[i]);
                        AvatarLoader.Request(sessions[i].User);
                    }

                    if (!string.IsNullOrEmpty(error))
                    {
                        //ShowStatus(error);
                        ShowStatus(error, 0, false);
                    }
                    else if (_sessions.Count == 0)
                    {
                        ShowEmpty("还没有私信");
                    }
                    else
                    {
                        //StatusText.Visibility = Visibility.Collapsed; 
                        _progressIndicator.IsVisible = false;
                    }
                }));
            });
        }

        private void SessionList_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            PrivateMsgSession session = SessionList.SelectedItem as PrivateMsgSession;
            if (session == null)
            {
                return;
            }
            SessionList.SelectedIndex = -1;

            if (session.TalkerUid <= 0)
            {
                return;
            }
            NavigationService.Navigate(new Uri(
                "/PrivateMsgChatPage.xaml?uid=" + session.TalkerUid, UriKind.Relative));
        }

        private void RefreshMenuItem_Click(object sender, EventArgs e)
        {
            Load();
        }

        private void ShowEmpty(string message)
        {
            StatusText.Text = "";
            StatusText.Visibility = Visibility.Collapsed; 
            _progressIndicator.IsVisible = false;
            EmptyText.Text = message;
            EmptyText.Visibility = Visibility.Visible;
        }

        private void ShowStatus(string message)
        {
            EmptyText.Visibility = Visibility.Collapsed;
            StatusText.Text = message;
            StatusText.Visibility = string.IsNullOrEmpty(message)
                ? Visibility.Collapsed
                : Visibility.Visible;
        }
    }
}
