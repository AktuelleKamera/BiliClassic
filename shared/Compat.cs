#if WP70
using System;
using Microsoft.Phone.Controls;

namespace Microsoft.Phone.Scheduler
{
    // WP7.0 没有后台任务：这里给个空实现，让共用源码能编过
    public class ScheduledAction
    {
        public string Name { get; set; }
        public string Description { get; set; }
        public DateTime BeginDate { get; set; }
        public DateTime ExpirationTime { get; set; }
    }

    public sealed class PeriodicTask : ScheduledAction
    {
        public PeriodicTask(string name)
        {
            Name = name;
        }
    }

    public static class ScheduledActionService
    {
        public static ScheduledAction Find(string name)
        {
            return null;
        }

        public static void Remove(string name)
        {
        }

        public static void Add(ScheduledAction action)
        {
        }
    }
}

namespace BiliClassic
{
    // WP7.0 没有顶部进度指示器，用空实现占位
    public sealed class ProgressIndicator
    {
        public bool IsVisible { get; set; }
        public bool IsIndeterminate { get; set; }
        public string Text { get; set; }
        public double Value { get; set; }
    }

    public static class ShellCompat
    {
        public static void SetProgressIndicator(PhoneApplicationPage page, ProgressIndicator indicator)
        {
        }
    }

    // WP7.0 没有剪贴板 / 系统栏颜色 / RemoveBackEntry，全部空实现
    public static class PhoneCompat
    {
        public static void SetClipboard(string text)
        {
        }

        public static void SetTrayOpacity(PhoneApplicationPage page, double opacity)
        {
        }

        public static void SetTrayForeground(PhoneApplicationPage page, System.Windows.Media.Color color)
        {
        }

        public static void RemoveBackEntry(System.Windows.Navigation.NavigationService navigation)
        {
        }
    }
}
#else
using Microsoft.Phone.Controls;

namespace BiliClassic
{
    public static class ShellCompat
    {
        public static void SetProgressIndicator(PhoneApplicationPage page,
            Microsoft.Phone.Shell.ProgressIndicator indicator)
        {
            Microsoft.Phone.Shell.SystemTray.SetProgressIndicator(page, indicator);
        }
    }

    public static class PhoneCompat
    {
        public static void SetClipboard(string text)
        {
            System.Windows.Clipboard.SetText(text);
        }

        public static void SetTrayOpacity(PhoneApplicationPage page, double opacity)
        {
            Microsoft.Phone.Shell.SystemTray.SetOpacity(page, opacity);
        }

        public static void SetTrayForeground(PhoneApplicationPage page, System.Windows.Media.Color color)
        {
            Microsoft.Phone.Shell.SystemTray.SetForegroundColor(page, color);
        }

        public static void RemoveBackEntry(System.Windows.Navigation.NavigationService navigation)
        {
            navigation.RemoveBackEntry();
        }
    }
}
#endif
