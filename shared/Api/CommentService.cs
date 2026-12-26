using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows;

namespace BiliClassic.Api
{
    public sealed class CommentItem
    {
        public UserItem Author { get; set; }

        public string Rpid { get; set; }

        public string Oid { get; set; }

        public int ReplyType { get; set; }

        public string Message { get; set; }

        public string InfoLine { get; set; }

        public bool HaveMore { get; set; }

        public List<PictureItem> Pictures { get; set; }

        public List<PictureItem> Thumbs { get; set; }

        public Visibility ThumbsVisibility
        {
            get { return Thumbs.Count == 0 ? Visibility.Collapsed : Visibility.Visible; }
        }

        public Visibility MoreReplyVisibility
        {
            get { return HaveMore ? Visibility.Visible : Visibility.Collapsed; }
        }

        public CommentItem()
        {
            Author = new UserItem();
            Rpid = "";
            Message = "";
            InfoLine = "";
            Pictures = new List<PictureItem>();
            Thumbs = new List<PictureItem>();
        }
    }

    public static class CommentService
    {
        //原来的先不动了
        private const string WbiUrl = "https://api.bilibili.com/x/v2/reply/wbi/main";
        private const string LegacyUrl = "https://api.bilibili.com/x/v2/reply";



        public const int PageSize = 20;

        private const string SortMode = "3";

        private sealed class PagingState
        {
            public string Offset = "";
            public bool Ended;
        }

        private static readonly Dictionary<string, PagingState> States =
            new Dictionary<string, PagingState>();

        private static PagingState GetState(string key)
        {
            PagingState state;
            if (!States.TryGetValue(key, out state))
            {
                state = new PagingState();
                States[key] = state;
            }
            return state;
        }

        public static void Fetch(string oid, int page,
                                 Action<List<CommentItem>, bool, string> onDone)
        {
            Fetch(oid, page, 1, onDone);
        }

        public static void Fetch(string oid, int page, int replyType,
                                 Action<List<CommentItem>, bool, string> onDone)
        {
            if (string.IsNullOrEmpty(oid))
            {
                onDone(new List<CommentItem>(), false, "缺少oid，取不了评论");
                return;
            }

            if (replyType <= 0)
            {
                replyType = 1;
            }

            PagingState state = GetState(replyType + ":" + oid);

            if (page <= 1)
            {
                state.Offset = "";
                state.Ended = false;
            }

            if (state.Ended)
            {
                onDone(new List<CommentItem>(), false, "");
                return;
            }

            WbiSigner.EnsureReady(delegate(string keyError)
            {
                if (!string.IsNullOrEmpty(keyError))
                {
                    FetchLegacy(oid, page, replyType,
                        delegate(List<CommentItem> legacy, bool more, string legacyError)
                        {
                            if (legacy.Count == 0 && legacyError.Length == 0)
                            {
                                onDone(legacy, false, keyError);
                                return;
                            }
                            onDone(legacy, more, legacyError);
                        });
                    return;
                }
                FetchWbi(oid, page, state, replyType, onDone);
            });
        }

        public static void FetchThread(string oid, string rpid, int replyType, int page,
                                       Action<List<CommentItem>, bool, string> onDone)
        {
            if (!IsPositiveId(oid) || !IsPositiveId(rpid) || replyType <= 0)
            {
                onDone(new List<CommentItem>(), false, "缺少有效的评论信息");
                return;
            }

            string url = LegacyUrl + "/reply?oid=" + Uri.EscapeDataString(oid)
                + "&type=" + replyType + "&root=" + Uri.EscapeDataString(rpid)
                + "&pn=" + page + "&ps=" + PageSize;
            Http.GetText(url, Http.Referer, delegate(HttpResult http)
            {
                List<CommentItem> items = new List<CommentItem>();
                bool hasMore;
                string error = Parse(http, items, out hasMore, null, oid, replyType, page);
                onDone(items, hasMore, error);
            });
        }

        private static void FetchWbi(string oid, int page, PagingState state, int replyType,
                                     Action<List<CommentItem>, bool, string> onDone)
        {
            Dictionary<string, string> parameters = new Dictionary<string, string>();
            parameters["type"] = replyType.ToString();
            parameters["oid"] = oid;
            parameters["plat"] = "1";
            parameters["web_location"] = "1315875";
            parameters["mode"] = SortMode;
            parameters["pagination_str"] = "{\"offset\":" + JsonQuote(state.Offset) + "}";

            string query = WbiSigner.Shared.SignQuery(parameters);
            if (query.Length == 0)
            {
                FetchLegacy(oid, page, replyType, onDone);
                return;
            }

            Http.GetText(WbiUrl + "?" + query, Http.Referer, delegate(HttpResult http)
            {
                List<CommentItem> items = new List<CommentItem>();
                bool hasMore = false;
                string error = Parse(http, items, out hasMore, state, oid, replyType, page);

                if (items.Count == 0 && !string.IsNullOrEmpty(error))
                {
                    string wbiError = error;
                    FetchLegacy(oid, page, replyType,
                        delegate(List<CommentItem> legacy, bool more, string legacyError)
                    {
                        if (legacy.Count == 0 && legacyError.Length == 0)
                        {
                            onDone(legacy, false, wbiError);
                            return;
                        }
                        onDone(legacy, more, legacyError);
                    });
                    return;
                }

                onDone(items, hasMore, error);
            });
        }

        private static void FetchLegacy(string oid, int page, int replyType,
                                        Action<List<CommentItem>, bool, string> onDone)
        {
            string url = LegacyUrl + "?type=" + replyType + "&oid=" + oid
                + "&pn=" + page + "&ps=" + PageSize + "&sort=2";

            Http.GetText(url, Http.Referer, delegate(HttpResult http)
            {
                List<CommentItem> items = new List<CommentItem>();
                bool hasMore = false;
                string error = Parse(http, items, out hasMore, null, oid, replyType, page);
                onDone(items, hasMore, error);
            });
        }

        private const string AddUrl = "https://api.bilibili.com/x/v2/reply/add";

        public static void Add(string aid, string message, Action<bool, string> onDone)
        {
            if (string.IsNullOrEmpty(aid))
            {
                onDone(false, "缺少aid");
                return;
            }
            if (!BiliSession.IsLoggedIn)
            {
                onDone(false, "请先登录");
                return;
            }
            if (string.IsNullOrEmpty(message))
            {
                onDone(false, "评论不能为空");
                return;
            }
            if (message.Length > 1000)
            {
                onDone(false, "评论不能超过1000字");
                return;
            }

            string form = "oid=" + aid + "&type=1&root=0&parent=0&message="
                + UrlEncode(message) + "&jsonp=jsonp&csrf=" + BiliSession.Csrf;

            Http.PostForm(AddUrl, form, Http.Referer, delegate(HttpResult http)
            {
                if (http == null || string.IsNullOrEmpty(http.Body))
                {
                    onDone(false, string.IsNullOrEmpty(http.Error) ? "发送失败" : http.Error);
                    return;
                }

                Match code = Regex.Match(JsonText.Head(http.Body, 200), @"""code"":\s*(-?\d+)");
                if (code.Success && code.Groups[1].Value == "0")
                {
                    onDone(true, "");
                    return;
                }

                string value = code.Success ? code.Groups[1].Value : "";
                string friendly = FriendlyCode(value);
                string message2 = JsonText.ReadString(http.Body, "message");
                onDone(false, "发送失败 code=" + (value.Length > 0 ? value : "?")
                    + (friendly.Length > 0 ? "（" + friendly + "）" : "")
                    + (message2.Length > 0 && message2 != "0" ? " " + message2 : ""));
            });
        }

        private static string UrlEncode(string value)
        {
            StringBuilder sb = new StringBuilder();
            byte[] bytes = Encoding.UTF8.GetBytes(value);
            for (int i = 0; i < bytes.Length; i++)
            {
                char c = (char)bytes[i];
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~')
                {
                    sb.Append(c);
                }
                else
                {
                    sb.Append('%').Append(bytes[i].ToString("X2"));
                }
            }
            return sb.ToString();
        }

        private static string Parse(HttpResult http, List<CommentItem> items, out bool hasMore,
                                    PagingState state, string oid, int replyType, int page)
        {
            hasMore = false;
            if (http == null || string.IsNullOrEmpty(http.Body))
            {
                return http == null || string.IsNullOrEmpty(http.Error) ? "没有返回内容" : http.Error;
            }

            JsonValue root = JsonValue.Parse(http.Body.TrimStart('\uFEFF'));
            string code = root["code"].AsString();
            if (code != "0")
            {
                if (code.Length == 0)
                {
                    return "评论响应格式无效";
                }
                string friendly = FriendlyCode(code);
                string message = root["message"].AsString();
                return "接口返回code=" + code + (friendly.Length == 0 ? "" : "（" + friendly + "）")
                    + (message.Length == 0 ? "" : "：" + message);
            }

            JsonValue data = root["data"];
            if (!data.IsObject)
            {
                return "评论响应缺少数据";
            }
            JsonValue replies = data["replies"];
            if (!replies.IsArray && !replies.IsNull)
            {
                return "评论列表格式无效";
            }

            Dictionary<string, bool> seen = new Dictionary<string, bool>();
            for (int i = 0; i < replies.Count; i++)
            {
                CommentItem item = ParseReply(replies[i], oid, replyType);
                if (item != null && !seen.ContainsKey(item.Rpid))
                {
                    seen.Add(item.Rpid, true);
                    items.Add(item);
                }
            }
            if (replies.Count > 0 && items.Count == 0)
            {
                return "未能解析评论条目";
            }

            if (state != null)
            {
                JsonValue cursor = data["cursor"];
                string next = cursor["pagination_reply"]["next_offset"].AsString();
                if (next.Length == 0)
                {
                    next = cursor["next_offset"].AsString();
                }
                state.Ended = cursor["is_end"].AsBool() || next.Length == 0 || next == state.Offset;
                state.Offset = next;
                hasMore = !state.Ended;
            }
            else if (replies.Count > 0)
            {
                JsonValue paging = data["page"];
                long size = paging["size"].AsLong();
                long total = paging["count"].AsLong();
                hasMore = size > 0 && total > 0
                    ? page < (total - 1) / size + 1
                    : replies.Count >= PageSize;
            }
            return "";
        }

        private static CommentItem ParseReply(JsonValue reply, string oid, int replyType)
        {
            string rpid = reply["rpid_str"].AsString();
            if (!IsPositiveId(rpid))
            {
                rpid = reply["rpid"].AsString();
            }
            if (!IsPositiveId(rpid))
            {
                return null;
            }

            CommentItem item = new CommentItem();
            item.Rpid = rpid;
            item.Oid = oid;
            item.ReplyType = replyType;
            JsonValue member = reply["member"];
            item.Author.Name = member["uname"].AsString();
            item.Author.Mid = member["mid"].AsString();
            item.Author.AvatarUrl = Normalize(member["avatar"].AsString());
            JsonValue content = reply["content"];
            item.Message = content["message"].AsString();

            JsonValue pictures = content["pictures"];
            for (int i = 0; i < pictures.Count; i++)
            {
                string url = Normalize(pictures[i]["img_src"].AsString());
                if (url.Length == 0)
                {
                    continue;
                }
                PictureItem picture = new PictureItem();
                picture.Url = url;
                picture.Group = item.Pictures;
                item.Pictures.Add(picture);
                if (item.Thumbs.Count < 3)
                {
                    item.Thumbs.Add(picture);
                }
            }

            item.HaveMore = reply["rcount"].AsLong() > 0 || reply["count"].AsLong() > 0
                || (reply["replies"].IsArray && reply["replies"].Count > 0);
            string time = FormatTimeAgo(reply["ctime"].AsLong());
            long like = reply["like"].AsLong();
            item.InfoLine = like > 0 ? time + "   赞 " + like : time;
            return item;
        }

        private static bool IsPositiveId(string value)
        {
            long id;
            return long.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out id) && id > 0;
        }

        private static string FormatTimeAgo(long unixSeconds)
        {
            if (unixSeconds <= 0)
            {
                return "";
            }

            DateTime epoch = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);
            DateTime time = epoch.AddSeconds(unixSeconds).ToLocalTime();
            TimeSpan span = DateTime.Now - time;

            if (span.TotalMinutes < 1)
            {
                return "刚刚";
            }
            if (span.TotalHours < 1)
            {
                return (int)span.TotalMinutes + "分钟前";
            }
            if (span.TotalDays < 1)
            {
                return (int)span.TotalHours + "小时前";
            }
            if (span.TotalDays < 30)
            {
                return (int)span.TotalDays + "天前";
            }
            return time.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        }

        private static string FriendlyCode(string code)
        {
            if (code == "-404" || code == "12061")
            {
                return "评论区不可用";
            }
            if (code == "-352" || code == "-412")
            {
                return "被风控拦了";
            }
            if (code == "-101")
            {
                return "未登录";
            }
            if (code == "-403")
            {
                return "访问权限不足";
            }
            return "";
        }

        private static string JsonQuote(string value)
        {
            if (string.IsNullOrEmpty(value))
            {
                return "\"\"";
            }

            StringBuilder sb = new StringBuilder(value.Length + 8);
            sb.Append('"');
            for (int i = 0; i < value.Length; i++)
            {
                char c = value[i];
                if (c == '"' || c == '\\')
                {
                    sb.Append('\\');
                }
                sb.Append(c);
            }
            sb.Append('"');
            return sb.ToString();
        }

        private static string Normalize(string url)
        {
            if (url != null && url.StartsWith("//", StringComparison.Ordinal))
            {
                return "https:" + url;
            }
            return url ?? "";
        }
    }
}
