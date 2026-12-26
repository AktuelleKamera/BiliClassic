using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using BiliClassic.Api;

namespace BiliClassic.Danmaku
{
    public static class DanmakuLoader
    {
        private const string SegmentBase = "https://api.bilibili.com/x/v2/dm/web/";
        private const int MaxSegments = 200;
        private const int MaxResponseBytes = 8 * 1024 * 1024;

        public static string UrlFor(string cid)
        {
            return "https://comment.bilibili.com/" + cid + ".xml";
        }

        public static void Fetch(string aid, string cid, Action<List<DanmakuItem>> onBatch, Action<string> onDone)
        {
            long cidNumber;
            if (!long.TryParse(cid, out cidNumber) || cidNumber <= 0)
            {
                onDone("缺少有效的CID");
                return;
            }

            cid = cidNumber.ToString(CultureInfo.InvariantCulture);
            string query = "?type=1&oid=" + cid;
            long aidNumber;
            string viewUrl = SegmentBase + "view" + query;
            if (long.TryParse(aid, out aidNumber) && aidNumber > 0)
            {
                viewUrl += "&pid=" + aidNumber.ToString(CultureInfo.InvariantCulture);
            }

            Action fallback = delegate
            {
                FetchXml(cid, delegate(List<DanmakuItem> items, string error)
                {
                    if (items != null && items.Count > 0)
                    {
                        onBatch(items);
                    }
                    onDone(error);
                });
            };
            Http.GetBytes(viewUrl, Http.Referer, MaxResponseBytes, delegate(byte[] data, string error)
            {
                ulong count = 0;
                try
                {
                    if (data != null)
                    {
                        count = DanmakuSegmentParser.ReadSegmentCount(data);
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine("弹幕分段信息解析失败：" + ex.Message);
                }

                if (count == 0 || count > MaxSegments)
                {
                    fallback();
                    return;
                }
                FetchSegment(query, 1, (int)count, onBatch, onDone, fallback);
            });
        }

        private static void FetchSegment(string query, int index, int total,
            Action<List<DanmakuItem>> onBatch, Action<string> onDone, Action fallback)
        {
            string url = SegmentBase + "seg.so" + query + "&segment_index="
                + index.ToString(CultureInfo.InvariantCulture);
            Http.GetBytes(url, Http.Referer, MaxResponseBytes, delegate(byte[] data, string error)
            {
                if (data == null)
                {
                    fallback();
                    return;
                }
                List<DanmakuItem> items = new List<DanmakuItem>();
                try
                {
                    DanmakuSegmentParser.AppendSegment(data, items);
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine("弹幕分段解析失败：" + ex.Message);
                    fallback();
                    return;
                }

                if (items.Count > 0)
                {
                    items.Sort(delegate(DanmakuItem a, DanmakuItem b) { return a.TimeMs.CompareTo(b.TimeMs); });
                    onBatch(items);
                }
                if (index < total)
                {
                    FetchSegment(query, index + 1, total, onBatch, onDone, fallback);
                }
                else
                {
                    onDone("");
                }
            });
        }

        private static void FetchXml(string cid, Action<List<DanmakuItem>, string> onDone)
        {
            Http.GetBytes(UrlFor(cid), Http.Referer, MaxResponseBytes, delegate(byte[] data, string error)
            {
                if (data == null || data.Length == 0)
                {
                    onDone(null, string.IsNullOrEmpty(error)
                        ? "弹幕接口没有返回内容"
                        : "弹幕请求失败: " + error);
                    return;
                }

                string xml;
                if (!TryDecodeXml(data, out xml))
                {
                    onDone(null, "弹幕响应彻底失败了喵！: "
                        + DescribeHead(data, 60));
                    return;
                }

                try
                {
                    List<DanmakuItem> items = DanmakuParser.Parse(xml);

                    if (items.Count == 0)
                    {
                        onDone(items, "没有解析到弹幕条目，响应开头: "
                            + JsonText.Head(xml, 140));
                        return;
                    }

                    onDone(items, "");
                }
                catch (Exception ex)
                {
                    onDone(null, "解析弹幕失败: " + ex.Message);
                }
            });
        }

        private static bool TryDecodeXml(byte[] data, out string xml)
        {
            string plain = DecodeUtf8(data, 0, data.Length);
            if (LooksLikeXml(plain))
            {
                xml = plain;
                return true;
            }

            byte[] raw;
            try
            {
                raw = Inflate.Decompress(data);
            }
            catch (Exception)
            {
                xml = null;
                return false;
            }

            string text = DecodeUtf8(raw, 0, raw.Length);
            if (!LooksLikeXml(text))
            {
                xml = null;
                return false;
            }

            xml = text;
            return true;
        }

        private static bool LooksLikeXml(string text)
        {
            return !string.IsNullOrEmpty(text)
                && text.IndexOf("<chatserver>", StringComparison.Ordinal) >= 0;
        }

        private static string DecodeUtf8(byte[] data, int offset, int count)
        {
            try
            {
                return Encoding.UTF8.GetString(data, offset, count);
            }
            catch (Exception)
            {
                return "";
            }
        }

        private static string DescribeHead(byte[] data, int max)
        {
            StringBuilder sb = new StringBuilder();
            int count = data.Length < max ? data.Length : max;
            for (int i = 0; i < count; i++)
            {
                if (i > 0)
                {
                    sb.Append(' ');
                }
                sb.Append(data[i].ToString("X2"));
            }
            return sb.ToString();
        }
    }
}
