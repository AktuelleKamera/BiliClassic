using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;
using Microsoft.Phone.Controls;
using System.Windows.Navigation;
using System.Collections.ObjectModel;
using Microsoft.Phone.Shell;
using Microsoft.Phone.Info;
using BiliClassic.Api;

namespace BiliClassic
{
    public partial class SendEcho : PhoneApplicationPage
    {
        private string _postType = "echo";

        public SendEcho()
        {
            InitializeComponent();
            ThemeHelper.ApplyPage(this);
            // 黑主题下把粉色实心按钮还原成无填色
            ThemeHelper.ApplyAccentButtons(this);
        }


        protected override void OnNavigatedTo(NavigationEventArgs e)
        {
            base.OnNavigatedTo(e);
            object DeviceObj;
            DeviceExtendedProperties.TryGetValue("DeviceName", out DeviceObj);
            PhoneNTextBox.Text = DeviceObj as string;
            DateTextBox.Text = DateTime.Now.ToString("yyyy年M月d日");
        }

        private int ContentLimit
        {
            get { return _postType == "feedback" ? 6000 : 300; }
        }

        private void PostType_Checked(object sender, RoutedEventArgs e)
        {
            RadioButton option = (RadioButton)sender;
            _postType = (string)option.Tag;
            if (ContextTextBox != null && ContentLimitText != null)
            {
                ContextTextBox.MaxLength = ContentLimit;
                ContentLimitText.Text = "最多 " + ContentLimit + " 字";
            }
        }

        private void SendButton_Click(object sender, RoutedEventArgs e)
        {
            string context = ContextTextBox.Text;
            if (context.Trim().Length == 0)
            {
                ShowPostResult("内容不能为空", "发布失败");
                return;
            }
            if (context.Length > ContentLimit)
            {
                ShowPostResult("当前类型最多 " + ContentLimit + " 字", "发布失败");
                return;
            }

            string name = NameTextBox.Text;
            string device = PhoneNTextBox.Text;
            string date = DateTextBox.Text;
            string type = _postType;
            SendButton.IsEnabled = false;
            System.Threading.ThreadPool.QueueUserWorkItem((state) =>
            {
                string response = EchoHoleService.SendEchoHole(type, context, name, device, date);
                Deployment.Current.Dispatcher.BeginInvoke(() =>
                {
                    SendButton.IsEnabled = true;
                    ShowPostResult(response.Substring(1), response.StartsWith("O") ? "发布成功" : "发布失败");
                });
            });
        }

        private static void ShowPostResult(string message, string title)
        {
#if WP70
            MessageBox.Show(message, title, MessageBoxButton.OK);
#else
            C4FToast.Show(message, title, delegate { });
#endif
        }

        
    }
}
