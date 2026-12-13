#if !WP70
using System;
using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Ink;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;
using Microsoft.Phone.Controls;
using Microsoft.Phone.Shell;
using System.Linq;
using Coding4Fun.Phone.Controls;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Audio;
using System.Windows.Resources;
using System.IO;
using System.Windows.Navigation;

namespace BiliClassic.Api
{
    public class C4FToast
    {
        public static void Show(string mes, string title, Action onDone)
        {
        //App app = Application.Current as App;
            Deployment.Current.Dispatcher.BeginInvoke(() =>
            {
                //if(app.Is_PlayingVideo)
                var toast = new ToastPrompt
                {
                    Title = title,
                    Message = mes,
                    ImageSource = null
                    //ImageSource = new BitmapImage(new Uri("ApplicationIcon.png", UriKind.RelativeOrAbsolute))
                };
                toast.Tap += (s, e) =>
                {
                    if (onDone != null)
                        onDone();
                    toast.Hide();
                };


                // 播放声音
                try
                {
                    var uri = new Uri("/BiliClassic;component/Res/toast.wav", UriKind.Relative);
                    StreamResourceInfo streamInfo = Application.GetResourceStream(uri);

                    if (streamInfo == null || streamInfo.Stream == null)
                    {
                        System.Diagnostics.Debug.WriteLine("资源找不到，请检查路径和生成操作");
                        return;
                    }
                    SoundEffect effect = SoundEffect.FromStream(streamInfo.Stream);
                    Microsoft.Xna.Framework.FrameworkDispatcher.Update();
                    effect.Play();
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine(ex.Message);
                }
                toast.Show();
            });
        }
    }

    public class BCGToast
    {
        public static void Show(string mes, string title,string url)
        {
            if (AppSettings.ShowToastEnabled)
            {
                ShellToast toast = new ShellToast();
                toast.Title = title;
                toast.Content = mes;
                toast.NavigationUri = new Uri(url, UriKind.Relative);
                Deployment.Current.Dispatcher.BeginInvoke(() =>
                {
                    toast.Show();
                });
            }
        }
    }

    public class CiTieToastUpdater
    {
        public static void Update(DynamicsMessegeTemp _temp)
        {
            CiTie.Update(_temp);
            if ((_temp.MSN != 0 && _temp.DYN != 0) && (!_temp.Is_DY_Toasted ||! _temp.Is_MS_Toasted))
            {
                Toast(_temp.MSI, "有新的私信和动态", "/MainPage.xaml");
            }
            else if (_temp.MSN == 0 && _temp.DYN != 0 && !_temp.Is_DY_Toasted)
            {
                Toast(_temp.DYI, "有新的动态", "/FollowDynamicPage.xaml");
            }
            else if (_temp.MSN != 0 && _temp.DYN == 0 && !_temp.Is_MS_Toasted)
            {
                Toast(_temp.MSI, "有新的私信", "/PrivateMsgPage.xaml");
            }
            _temp.Is_DY_Toasted = true;
            _temp.Is_MS_Toasted = true;
            
        }

        public static void Toast(string mes, string title, string url)
        {
            C4FToast.Show(mes, title, delegate()
            {
                (Application.Current.RootVisual as PhoneApplicationFrame)
                    .Navigate(new Uri(url, UriKind.Relative));
            });
            BCGToast.Show(mes, title, url);
        }
    }

    public class CiTie
    {
        public static void Update(DynamicsMessegeTemp _temp)
        {
            System.Diagnostics.Debug.WriteLine(AppSettings.CiTieTypeValue);
            ShellTile appTile = ShellTile.ActiveTiles.First();

            if (AppSettings.CiTieTypeValue == 1)//私信
            {
                if (_temp.MSN == 0)
                {
                    StandardTileData newTileData = new StandardTileData
                    {

                        Title = "哔哩经典",
                        Count = _temp.MSN,

                        BackTitle = "0条新私信",
                        BackContent = "无未读私信",
                        BackBackgroundImage = new Uri("Background2.png", UriKind.Relative)
                    };
                    if (appTile != null)
                    {
                        appTile.Update(newTileData);
                    }
                }
                else
                {
                    StandardTileData newTileData = new StandardTileData
                    {

                        Title = "哔哩经典",
                        Count = _temp.MSN,

                        BackTitle = _temp.MSN + "条新私信",
                        BackContent = _temp.MSI,
                        BackBackgroundImage = new Uri("Background2.png", UriKind.Relative)
                    };
                    if (appTile != null)
                    {
                        appTile.Update(newTileData);
                    }
                }
            }
            else if (AppSettings.CiTieTypeValue == 2)//动态
            {
                if (_temp.DYN == 0)
                {
                    StandardTileData newTileData = new StandardTileData
                    {

                        Title = "哔哩经典",
                        Count = _temp.DYN,

                        BackTitle = "0个新动态",
                        BackContent = "无新动态",
                        BackBackgroundImage = new Uri("Background1.png", UriKind.Relative)
                    };
                    if (appTile != null)
                    {
                        appTile.Update(newTileData);
                    }
                }
                else
                {
                    StandardTileData newTileData = new StandardTileData
                    {

                        Title = "哔哩经典",
                        Count = _temp.DYN,

                        BackTitle = _temp.DYN + "个新动态",
                        BackContent = _temp.DYI,
                        BackBackgroundImage = new Uri("Background1.png", UriKind.Relative)
                    };
                    if (appTile != null)
                    {
                        appTile.Update(newTileData);
                    }
                }
            }
            else
            {

                StandardTileData newTileData = new StandardTileData
                {

                    Title = "哔哩经典",
                    Count = 0,
                };
                if (appTile != null)
                {
                    appTile.Update(newTileData);
                }
            }
        }
    }
}
#else
namespace BiliClassic.Api
{
    // WP7.0 娌℃湁 Coding4Fun 鍜屽纾佽创锛岀暀涓┖澹崇粰鍏辩敤浠ｇ爜寮曠敤
    public class CiTieAndToast
    {
    }

    public class C4FToast
    {
        public static void Show(string mes, string title, System.Action onDone)
        {
        }
    }

    public class CiTieToastUpdater
    {
        public static void Update(DynamicsMessegeTemp temp)
        {
        }
    }
}
#endif
