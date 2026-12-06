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
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.IO;
using System.IO.IsolatedStorage;
using System.ComponentModel;

namespace APIClass
{
    public class DynamicsMessegeUpdater
    {
        public static void Update(bool _is_dy, DynamicsMessegeTemp _temp)
        {
            bool DYIsLoaded = false;
            bool MSIsLoaded = false;
            DynamicService.FetchFeed("", delegate(List<DynamicItem> items, string nextOffset, string error)
            {
                if (!_is_dy)
                {
                    if (!(!string.IsNullOrEmpty(error) || items.Count == 0))
                    {
                        string newest = items[0].DynamicId;
                        if (_temp.DYI != newest)
                        {
                            int dyn_temp = 0;
                            for (int i = 0; i < items.Count; i++)
                            {
                                dyn_temp++;
                                if (_temp.DYI == items[i].DynamicId)
                                {
                                    break;
                                }
                            }
                            if (dyn_temp > _temp.DYN)
                            {
                                _temp.Is_DY_Toasted = false;
                            }
                            _temp.DYN = dyn_temp;
                            _temp.DYI = newest;
                        }
                    }
                }
                else
                {
                    _temp.DYN = 0;
                }
                if (MSIsLoaded)
                {
                    CiTieToastUpdater.Update(_temp);
                }
                DYIsLoaded = true;
            });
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
                            msi_temp = sessions[i].User.Name + ":" + sessions[i].Preview;
                        }
                        //System.Diagnostics.Debug.WriteLine("FetchSessions " + sessions[i].Unread + " " + sessions[i].Preview + " " + msn_temp);
                    }
                    if (msn_temp > _temp.MSN)
                    {
                        _temp.Is_MS_Toasted = false;
                    }
                    _temp.MSN = msn_temp;
                    _temp.MSI = msi_temp;
                }
                if (DYIsLoaded)
                {
                    CiTieToastUpdater.Update(_temp);
                }
                MSIsLoaded = true;
            });
        }
    }

    public class DynamicsMessegeTemp : INotifyPropertyChanged
    {
        public const string dyiPath = "dyitemp.txt";
        public const string dynPath = "dyntemp.txt";
        public const string msiPath = "msitemp.txt";
        public const string msnPath = "msntemp.txt";
        private static string dyi = "";
        private static string msi = "";
        private static int dyn = -1;
        private static int msn = -1;
        public bool Is_DY_Toasted = true;//是否已提醒
        public bool Is_MS_Toasted = true;//是否已提醒
        public string DYI
        {
            get
            {
                if (dyi == "")
                {
                    dyi = TXT_File.Txt_File_Reader(dyiPath);
                }
                return dyi;
            }
            set
            {
                dyi = value;
                TXT_File.Txt_File_Writer(dyi, dyiPath);
                OnPropertyChanged("DYNInf");
                OnPropertyChanged("DYNImg");
            }
        }
        public int DYN
        {
            get
            {
                try
                {
                    if (dyn == -1)
                    {
                        dyn = int.Parse(TXT_File.Txt_File_Reader(dynPath));
                    }
                }
                catch
                {
                    dyn = 0;
                    TXT_File.Txt_File_Writer(0 + "", dynPath);
                }
                return dyn;
            }
            set
            {
                dyn = value;
                TXT_File.Txt_File_Writer(dyn + "", dynPath);
                OnPropertyChanged("DYNInf");
                OnPropertyChanged("DYNImg");
            }
        }
        //私信
        public string MSI
        {
            get
            {
                if (msi == "")
                {
                    msi = TXT_File.Txt_File_Reader(msiPath);
                }
                return msi;
            }
            set
            {
                msi = value;
                TXT_File.Txt_File_Writer(msi, msiPath);
                OnPropertyChanged("MSNInf");
                OnPropertyChanged("MSNImg");
            }
        }
        public int MSN
        {
            get
            {
                try
                {
                    if (msn == -1)
                    {
                        msn = int.Parse(TXT_File.Txt_File_Reader(msnPath));
                    }
                }
                catch
                {
                    msn = 0;
                    TXT_File.Txt_File_Writer(0 + "", msnPath);
                }
                return msn;
            }
            set
            {
                msn = value;
                TXT_File.Txt_File_Writer(msn + "", msnPath);
                //CiTieAndToast.Update();
                OnPropertyChanged("MSNInf");
                OnPropertyChanged("MSNImg");
            }
        }

        public string DYNInf
        {
            get
            {
                if (DYN != 0 && BiliSession.IsLoggedIn)
                {
                    return "关注动态(" + DYN + ")";
                }
                else
                {
                    return "关注动态";
                }
            }
        }
        public BitmapImage DYNImg
        {
            get
            {
                if (!AppSettings.HideCiTieEnabled)
                {
                    if (DYN != 0 && BiliSession.IsLoggedIn)
                    {
                        return new BitmapImage(new Uri("/BiliClassic;component/Res/Tile/dongtain.png", UriKind.Relative));
                    }
                    else
                    {
                        return new BitmapImage(new Uri("/BiliClassic;component/Res/Tile/dongtai.png", UriKind.Relative));
                    }
                }
                else
                {
                    return null;
                }
            }
        }
        public string MSNInf
        {
            get
            {
                if (MSN != 0 && BiliSession.IsLoggedIn)
                {
                    return "消息通知(" + MSN + ")";
                }
                else
                {
                    return "消息通知";
                }
            }
        }
        public BitmapImage MSNImg
        {
            get
            {
                if (!AppSettings.HideCiTieEnabled)
                {
                    if (MSN != 0 && BiliSession.IsLoggedIn)
                    {
                        return new BitmapImage(new Uri("/BiliClassic;component/Res/Tile/xiaoxin.png", UriKind.Relative));

                    }
                    else
                    {
                        return new BitmapImage(new Uri("/BiliClassic;component/Res/Tile/xiaoxi.png", UriKind.Relative));
                    }
                }
                else
                {
                    return null;
                }
            }
        }

        public void Update()
        {
            Deployment.Current.Dispatcher.BeginInvoke(() =>
            {
                OnPropertyChanged("MSNInf");
                OnPropertyChanged("MSNImg");
                OnPropertyChanged("DYNInf");
                OnPropertyChanged("DYNImg");
            });
        }

        public event PropertyChangedEventHandler PropertyChanged;
        protected void OnPropertyChanged(string name)
        {
            Deployment.Current.Dispatcher.BeginInvoke(() =>
            {
                var handler = PropertyChanged;
                if (handler != null)
                    handler(this, new PropertyChangedEventArgs(name));
            });
        }
    }
}
