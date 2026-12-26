using System;
using System.Collections.Generic;

namespace BiliClassic.Api
{
    public sealed class RelatedResult
    {
        public List<VideoItem> Items = new List<VideoItem>();

        public string Error = "";
    }

    public static class RelatedService
    {
        public const string Endpoint = "https://api.bilibili.com/x/web-interface/archive/related";

        public static void Fetch(string bvid, Action<RelatedResult> onDone)
        {
            RelatedResult result = new RelatedResult();

            if (string.IsNullOrEmpty(bvid))
            {
                result.Error = "缺少 BV 号";
                onDone(result);
                return;
            }

            string url = Endpoint + "?bvid=" + bvid;

            Http.GetText(url, Http.Referer, delegate(HttpResult http)
            {
                try
                {
                    if (http == null || string.IsNullOrEmpty(http.Body))
                    {
                        result.Error = (http == null || string.IsNullOrEmpty(http.Error))
                            ? "相关推荐请求无响应"
                            : "相关推荐请求失败: " + http.Error;
                    }
                    else
                    {
                        Parse(http.Body, result);
                    }
                }
                catch (Exception ex)
                {
                    result.Error = "解析相关推荐失败: " + ex.Message;
                }
                onDone(result);
            });
        }

        private static void Parse(string body, RelatedResult result)
        {
            JsonValue root = JsonValue.Parse(body.TrimStart('\uFEFF'));
            string code = root["code"].AsString();
            if (code != "0")
            {
                string message = root["message"].AsString();
                result.Error = code.Length == 0 ? "相关推荐响应格式无效"
                    : "接口返回code=" + code + (message.Length > 0 ? "：" + message : "");
                return;
            }

            JsonValue videos = root["data"];
            for (int i = 0; i < videos.Count; i++)
            {
                JsonValue video = videos[i];
                string bvid = video["bvid"].AsString();
                if (bvid.Length == 0)
                {
                    continue;
                }

                VideoItem item = new VideoItem();
                item.Bvid = bvid;
                item.Aid = video["aid"].AsLong() > 0 ? video["aid"].AsString() : "";
                item.Pic = video["pic"].AsString();
                if (item.Pic.StartsWith("//", StringComparison.Ordinal))
                {
                    item.Pic = "https:" + item.Pic;
                }
                item.Title = JsonText.StripHtml(video["title"].AsString());
                item.Author = video["owner"]["name"].AsString();
                item.View = video["stat"]["view"].AsString();
                item.Danmaku = video["stat"]["danmaku"].AsString();
                result.Items.Add(item);
            }
        }

    }
}
