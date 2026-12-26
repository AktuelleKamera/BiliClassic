using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media.Imaging;
using System.Windows.Navigation;
using BiliClassic.Api;
using Microsoft.Phone.Controls;

namespace BiliClassic
{
    public partial class SecPingLunPage : PhoneApplicationPage
    {
        public SecPingLunPage()
        {
            InitializeComponent();
            ThemeHelper.ApplyPage(this);
            CommentList.ItemsSource = _comments;

            BottomAutoLoader.AttachPrefetch(CommentList, delegate
            {
                return _active && _root != null && !_loading && _hasMore && !_retry;
            }, Load);
        }

        App app = Application.Current as App;
        private bool _loading = false;
        private bool _loaded = false;
        private bool _hasMore;
        private bool _active;
        private CommentItem _root;
        private bool _retry;
        private int _commentPage = 1;
        private readonly ObservableCollection<CommentItem> _comments =
            new ObservableCollection<CommentItem>();
        private readonly Dictionary<string, bool> _seen = new Dictionary<string, bool>();

        public static void Open(NavigationService navigation, CommentItem item)
        {
            if (item == null || !item.HaveMore)
            {
                return;
            }
            ((App)Application.Current)._sec_comment_temp = item;
            navigation.Navigate(new Uri("/SecPingLunPage.xaml?oid=" + Uri.EscapeDataString(item.Oid)
                + "&root=" + Uri.EscapeDataString(item.Rpid) + "&type=" + item.ReplyType, UriKind.Relative));
        }

        protected override void OnNavigatedTo(NavigationEventArgs e)
        {
            base.OnNavigatedTo(e);
            _active = true;

            if (!_loaded)
            {
                _loaded = true;
                string oid;
                string rpid;
                string rawType;
                int replyType;
                if (!NavigationContext.QueryString.TryGetValue("oid", out oid)
                    || !NavigationContext.QueryString.TryGetValue("root", out rpid)
                    || !NavigationContext.QueryString.TryGetValue("type", out rawType)
                    || !int.TryParse(rawType, out replyType))
                {
                    CommentStatus.Text = "缺少原评论信息，请返回重试";
                    return;
                }
                CommentItem saved = app._sec_comment_temp;
                if (saved != null && saved.Oid == oid && saved.Rpid == rpid && saved.ReplyType == replyType)
                {
                    PingLunGrid.DataContext = saved;
                    _root = saved;
                }
                else
                {
                    PingLunGrid.Visibility = Visibility.Collapsed;
                    _root = new CommentItem { Oid = oid, Rpid = rpid, ReplyType = replyType };
                }
                Load();
            }
        }

        protected override void OnNavigatedFrom(NavigationEventArgs e)
        {
            _active = false;
            base.OnNavigatedFrom(e);
        }

        private void Load()
        {
            _loading = true;
            CommentStatus.Text = "正在加载回复…";
            RetryCommentButton.Visibility = Visibility.Collapsed;
            CommentService.FetchThread(_root.Oid, _root.Rpid, _root.ReplyType, _commentPage,
                delegate(List<CommentItem> items, bool hasMore, string error)
                {
                    Dispatcher.BeginInvoke(new Action(delegate
                    {
                        ApplyComments(items, hasMore, error);
                        _loading = false;
                    }));
                });
             
        }

        private void ApplyComments(List<CommentItem> items, bool hasMore, string error)
        {
            if (!string.IsNullOrEmpty(error))
            {
                _retry = !IsClosed(error);
                _hasMore = false;
                CommentStatus.Text = _retry ? error : "评论区已关闭";
                RetryCommentButton.Visibility = _retry ? Visibility.Visible : Visibility.Collapsed;
                return;
            }

            int added = 0;
            for (int i = 0; i < items.Count; i++)
            {
                CommentItem item = items[i];
                if (_seen.ContainsKey(item.Rpid))
                {
                    continue;
                }
                _seen.Add(item.Rpid, true);
                _comments.Add(item);
                AvatarLoader.Request(item.Author);
                for (int p = 0; p < item.Thumbs.Count; p++)
                {
                    PictureItem picture = item.Thumbs[p];
                    ImageLoader.Load(VideoItem.BuildThumbUrl(picture.Url, 240, 240),
                        delegate(BitmapImage bitmap) { picture.Image = bitmap; });
                }
                added++;
            }

            _retry = false;
            _commentPage++;
            _hasMore = hasMore && added > 0;
            CommentStatus.Text = _comments.Count == 0 ? "暂无回复" : "";
        }

        private static bool IsClosed(string error)
        {
            return error.IndexOf("评论区不可用", StringComparison.Ordinal) >= 0;
        }


        private void CommentAvatar_Tap(object sender, MouseButtonEventArgs e)
        {
            FrameworkElement element = sender as FrameworkElement;
            if (element == null)
            {
                return;
            }

            CommentItem item = element.DataContext as CommentItem;
            if (item != null && item.Author != null)
            {
                GoUser(item.Author.Mid);
            }
        }

        private void CommentPicture_Click(object sender, RoutedEventArgs e)
        {
            FrameworkElement element = sender as FrameworkElement;
            PictureItem picture = element == null ? null : element.DataContext as PictureItem;
            if (picture == null || picture.Group == null || picture.Group.Count == 0)
            {
                return;
            }
            ImageViewerPage.Show(picture.Group, picture.Group.IndexOf(picture));
        }

        private void GoUser(string mid)
        {
            if (string.IsNullOrEmpty(mid))
            {
                return;
            }
            NavigationService.Navigate(new Uri("/UserProfilePage.xaml?mid=" + mid, UriKind.Relative));
        }

        private void RetryCommentButton_Click(object sender, RoutedEventArgs e)
        {
            if (_active && _root != null && !_loading && _retry)
            {
                Load();
            }
        }

        private void Border_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
        {
            FrameworkElement element = sender as FrameworkElement;
            if (element == null)
            {
                return;
            }

            CommentItem item = element.DataContext as CommentItem;
            if (item != null && item.Author != null)
            {
                GoUser(item.Author.Mid);
            }
        }
    }
}
