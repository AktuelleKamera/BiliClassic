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
    public partial class MineListPage : PhoneApplicationPage
    {
        private enum Mode
        {
            Following,
            History,
            Folders,
            FolderVideos,
            Bangumi
        }

        private readonly ObservableCollection<VideoItem> _videos =
            new ObservableCollection<VideoItem>();
        private readonly ObservableCollection<UserItem> _users =
            new ObservableCollection<UserItem>();

        private Mode _mode = Mode.Following;
        private long _mid;
        private long _fid;
        private int _page = 1;
        private bool _hasMore;
        private bool _loading;
        private bool _loaded;

        public MineListPage()
        {
            InitializeComponent();
            ThemeHelper.ApplyPage(this);

            BottomAutoLoader.Attach(ResultList, delegate
            {
                MoreButton_Click(null, null);
            });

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

            if (_loaded)
            {
                return;
            }
            _loaded = true;

            string value;
            if (NavigationContext.QueryString.TryGetValue("mode", out value))
            {
                _mode = ParseMode(value);
            }
            if (NavigationContext.QueryString.TryGetValue("fid", out value))
            {
                long.TryParse(value, out _fid);
            }
            string folderTitle = "";
            if (NavigationContext.QueryString.TryGetValue("title", out value))
            {
                folderTitle = value;
            }

            PageTitle.Text = folderTitle.Length > 0 ? folderTitle : TitleFor(_mode);

            if (_mode == Mode.Following)
            {
                ResultList.ItemsSource = _users;
                ResultList.ItemTemplate = Resources["UserCard"] as DataTemplate;
            }
            else
            {
                ResultList.ItemsSource = _videos;
                ResultList.ItemTemplate = Resources[_mode == Mode.Bangumi ? "BangumiCard" : "VideoCard"] as DataTemplate;
            }

            _mid = ParseLong(BiliSession.Mid);
            if (_mid > 0)
            {
                LoadPage(1);
                return;
            }

            //ShowStatus("正在确认登录信息…");
            ShowStatus("正在确认登录信息…", 0, true);
            BiliSession.Verify(delegate(bool ok)
            {
                Dispatcher.BeginInvoke(new Action(delegate
                {
                    _mid = ParseLong(BiliSession.Mid);
                    LoadPage(1);
                }));
            });
        }

        private static Mode ParseMode(string value)
        {
            if (value == "history")
            {
                return Mode.History;
            }
            if (value == "fav")
            {
                return Mode.Folders;
            }
            if (value == "favvideos")
            {
                return Mode.FolderVideos;
            }
            if (value == "bangumi")
            {
                return Mode.Bangumi;
            }
            return Mode.Following;
        }

        private static string TitleFor(Mode mode)
        {
            switch (mode)
            {
                case Mode.History:
                    return "播放历史";
                case Mode.Folders:
                    return "我的收藏";
                case Mode.FolderVideos:
                    return "收藏夹";
                case Mode.Bangumi:
                    return "我的追番";
                default:
                    return "关注的人";
            }
        }

        private int CurrentCount
        {
            get { return _mode == Mode.Following ? _users.Count : _videos.Count; }
        }

        private void LoadPage(int page)
        {
            if (_loading)
            {
                return;
            }
            _loading = true;
            _page = page;

            if (page <= 1)
            {
                _videos.Clear();
                _users.Clear();
            }

            if (CurrentCount == 0)
            {
                //ShowStatus("正在加载…");
                ShowStatus("正在加载…", 0, true);
            }

            switch (_mode)
            {
                case Mode.History:
                    MineService.FetchHistory(page, OnVideosLoaded);
                    break;

                case Mode.Folders:
                    MineService.FetchFavoriteFolders(_mid, OnFoldersLoaded);
                    break;

                case Mode.FolderVideos:
                    MineService.FetchFolderVideos(_mid, _fid, page, OnVideosLoaded);
                    break;

                case Mode.Bangumi:
                    BangumiService.FetchFollowing(_mid, page, OnVideosLoaded);
                    break;

                default:
                    MineService.FetchFollowing(_mid, page, OnUsersLoaded);
                    break;
            }
        }

        private void MoreButton_Click(object sender, RoutedEventArgs e)
        {
            if (_loading || !_hasMore)
            {
                return;
            }
            LoadPage(_page + 1);
        }

        private void OnVideosLoaded(List<VideoItem> items, bool hasMore, string error)
        {
            Dispatcher.BeginInvoke(new Action(delegate
            {
                _loading = false;

                int added = 0;
                if (items != null)
                {
                    for (int i = 0; i < items.Count; i++)
                    {
                        _videos.Add(items[i]);
                        CoverLoader.Request(items[i]);
                        added++;
                    }
                }

                _hasMore = hasMore && added > 0;
                Finish(error);
            }));
        }

        private void OnUsersLoaded(List<UserItem> users, bool hasMore, string error)
        {
            Dispatcher.BeginInvoke(new Action(delegate
            {
                _loading = false;

                int added = 0;
                if (users != null)
                {
                    for (int i = 0; i < users.Count; i++)
                    {
                        _users.Add(users[i]);
                        AvatarLoader.Request(users[i]);
                        added++;
                    }
                }

                _hasMore = hasMore && added > 0;
                Finish(error);
            }));
        }

        private void OnFoldersLoaded(List<FavFolder> folders, string error)
        {
            Dispatcher.BeginInvoke(new Action(delegate
            {
                _loading = false;

                if (folders != null)
                {
                    for (int i = 0; i < folders.Count; i++)
                    {
                        FavFolder folder = folders[i];

                        VideoItem item = new VideoItem();
                        item.Fid = folder.Fid;
                        item.Title = folder.Title;
                        item.Pic = folder.Cover;
                        item.Subtitle = folder.Count + " 个视频";
                        item.Badge = folder.IsPrivate ? "私密" : "";
                        _videos.Add(item);

                        if (!string.IsNullOrEmpty(item.CoverUrl))
                        {
                            CoverLoader.Request(item);
                        }
                    }
                }

                _hasMore = false;
                Finish(error);
            }));
        }

        private void Finish(string error)
        {
            if (!string.IsNullOrEmpty(error))
            {
                //ShowStatus(error);
                ShowStatus(error, 0, false);
            }
            else if (CurrentCount == 0)
            {
                //ShowStatus("这里还没有内容");
                ShowStatus("这里还没有内容", 0, false);
            }
            else
            {
                //StatusText.Visibility = Visibility.Collapsed;
                _progressIndicator.IsVisible = false;
            }

            MoreButton.Visibility = Visibility.Collapsed;
        }

        private void ResultList_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (_mode == Mode.Following)
            {
                ResultList.SelectedIndex = -1;
                return;
            }

            VideoItem item = ResultList.SelectedItem as VideoItem;
            if (item == null)
            {
                return;
            }
            ResultList.SelectedIndex = -1;

            if (_mode == Mode.Folders)
            {
                if (item.Fid <= 0)
                {
                    return;
                }
                NavigationService.Navigate(new Uri(
                    "/MineListPage.xaml?mode=favvideos&fid=" + item.Fid
                    + "&title=" + Uri.EscapeDataString(item.Title), UriKind.Relative));
                return;
            }

            if (_mode == Mode.Bangumi)
            {
                if (item.SeasonId <= 0)
                {
                    return;
                }
                NavigationService.Navigate(new Uri(
                    "/BangumiDetailPage.xaml?season=" + item.SeasonId, UriKind.Relative));
                return;
            }

            if (item.IsBangumi && item.Epid > 0)
            {
                NavigationService.Navigate(new Uri(
                    "/BangumiDetailPage.xaml?ep=" + item.Epid, UriKind.Relative));
                return;
            }

            if (string.IsNullOrEmpty(item.Bvid))
            {
                return;
            }

            NavigationService.Navigate(new Uri(
                "/VideoDetailPage.xaml?bvid=" + item.Bvid, UriKind.Relative));
        }

        private void DeleteItem_Click(object sender, RoutedEventArgs e)
        {
            Microsoft.Phone.Controls.MenuItem menu =
                sender as Microsoft.Phone.Controls.MenuItem;
            VideoItem item = menu == null ? null : menu.DataContext as VideoItem;
            if (item == null)
            {
                return;
            }

            if (_mode == Mode.History)
            {
                if (MessageBox.Show("删除这条播放历史？", "删除",
                        MessageBoxButton.OKCancel) != MessageBoxResult.OK)
                {
                    return;
                }
                InteractionService.DeleteHistory(ItemAid(item),
                    delegate(bool ok, string error) { OnDeleted(ok, error, item); });
            }
            else if (_mode == Mode.Folders)
            {
                if (MessageBox.Show("删除收藏夹「" + item.Title + "」？", "删除",
                        MessageBoxButton.OKCancel) != MessageBoxResult.OK)
                {
                    return;
                }
                InteractionService.DeleteFolder(item.Fid.ToString(),
                    delegate(bool ok, string error) { OnDeleted(ok, error, item); });
            }
            else if (_mode == Mode.FolderVideos)
            {
                if (MessageBox.Show("取消收藏这个视频？", "删除",
                        MessageBoxButton.OKCancel) != MessageBoxResult.OK)
                {
                    return;
                }
                InteractionService.DeleteFavorite(ItemAid(item), item.Bvid,
                    _fid.ToString(),
                    delegate(bool ok, string error) { OnDeleted(ok, error, item); });
            }
        }

        private static string ItemAid(VideoItem item)
        {
            if (!string.IsNullOrEmpty(item.Aid))
            {
                return item.Aid;
            }
            if (!string.IsNullOrEmpty(item.Bvid))
            {
                return BiliId.BvidToAid(item.Bvid).ToString();
            }
            return "";
        }

        private void OnDeleted(bool ok, string error, VideoItem item)
        {
            Dispatcher.BeginInvoke(new Action(delegate
            {
                if (ok)
                {
                    _videos.Remove(item);
                    //ShowStatus("已删除");
                    ShowStatus("已删除", 0, false);
                }
                else
                {
                    //ShowStatus(error);
                    ShowStatus(error, 0, false);
                }
            }));
        }

        private static long ParseLong(string value)
        {
            long result;
            return long.TryParse(value, out result) ? result : 0;
        }

        private void ShowStatus(string message)
        {
            //StatusText.Text = message;
            //StatusText.Visibility = Visibility.Visible;
        }
    }
}
