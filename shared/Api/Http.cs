using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Text;
using System.Threading;
using BiliClassic.Danmaku;

namespace BiliClassic.Api
{
    public sealed class HttpResult
    {
        public string Body = "";

        public string Error = "";

        public string SetCookie = "";

        public bool Ok
        {
            get { return Error.Length == 0; }
        }
    }

    public static class Http
    {
        public const string UserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.6261.95 Safari/537.36";

        // 【重要】播放地址/图片都要它，缺了CDN直接 403，喵
        public const string Referer = "https://www.bilibili.com/";

        public const string Origin = "https://www.bilibili.com";

        public static string HeaderSupport = "（还没发过请求）";

        private static readonly Dictionary<string, string> HeaderResults =
            new Dictionary<string, string>();

        private static readonly object HeaderLock = new object();
        private const int MaxTextResponseBytes = 8 * 1024 * 1024;

        public static void GetText(string url, string referer, Action<HttpResult> onDone)
        {
            GetText(url, referer, Origin, onDone);
        }

        public static void GetText(string url, string referer, string origin,
                                   Action<HttpResult> onDone)
        {
            GetText(url, referer, origin, true, onDone, 2);
        }

        public static void GetTextStreaming(string url, string referer, Action<HttpResult> onDone)
        {
            GetText(url, referer, Origin, false, onDone, 2);
        }

        private static void GetText(string url, string referer, string origin, bool bufferResponse,
                                    Action<HttpResult> onDone, int attemptsLeft)
        {
            if (url != null && url.StartsWith("//"))
            {
                url = "https:" + url;
            }

            if (string.IsNullOrEmpty(url))
            {
                onDone(Fail("URL 为空"));
                return;
            }

            HttpWebRequest request;
            try
            {
                request = (HttpWebRequest)WebRequest.Create(CreateUri(url));
                request.Method = "GET";
                request.AllowReadStreamBuffering = bufferResponse;
                request.UserAgent = UserAgent;
                ApplyCommonHeaders(request, referer, origin);
            }
            catch (Exception ex)
            {
                onDone(Fail("创建请求失败: " + ex.Message));
                return;
            }

            string retryUrl = url;
            string retryReferer = referer;
            HttpWebRequest captured = request;

            request.BeginGetResponse(delegate(IAsyncResult ar)
            {
                HttpResult result = new HttpResult();
                HttpWebResponse response = null;
                string stage = "接收响应";
                try
                {
                    response = (HttpWebResponse)captured.EndGetResponse(ar);
                    stage = "读取正文";
                    result.Body = ReadTextBody(response);
                    result.SetCookie = ReadSetCookie(response);
                }
                catch (WebException wex)
                {
                    result.Body = ReadWebExceptionBody(wex);
                    if (string.IsNullOrEmpty(result.Body))
                    {
                        result.Error = DescribeWebException(wex);
                    }
                }
                catch (Exception ex)
                {
                    result.Error = "读取响应失败（" + stage + "，" + ex.GetType().Name
                        + ErrorCode(ex) + "）"
                        + (string.IsNullOrEmpty(ex.Message) || ex.Message.Trim().Length == 0
                            ? "" : "：" + ex.Message.Trim());
                }
                finally
                {
                    CloseResponse(response);
                }

                if (!result.Ok && attemptsLeft > 1)
                {
                    GetText(retryUrl, retryReferer, origin, bufferResponse, onDone, attemptsLeft - 1);
                    return;
                }

                onDone(result);
            }, null);
        }

        private static string GetTextZuSe(string url, string referer)
        {
            // 如果是 UI 线程调用，先在后台线程执行阻塞逻辑，避免死锁
            if (System.Windows.Deployment.Current.Dispatcher.CheckAccess())
            {
                string syncResult = null;
                using (var uiWait = new ManualResetEvent(false))
                {
                    ThreadPool.QueueUserWorkItem(_ =>
                    {
                        try
                        {
                            syncResult = GetTextZuSeCore(url, referer);
                        }
                        finally
                        {
                            uiWait.Set();
                        }
                    });
                    uiWait.WaitOne();
                }
                return syncResult;
            }

            return GetTextZuSeCore(url, referer);
        }

        public static string GetTextZuSeCore(string url, string referer)
        {
            if (url != null && url.StartsWith("//"))
            {
                url = "https:" + url;
            }

            if (string.IsNullOrEmpty(url))
            {
                return "URL 为空";
            }

            HttpWebRequest request;
            try
            {
                request = (HttpWebRequest)WebRequest.Create(CreateUri(url));
                request.Method = "GET";
                request.AllowReadStreamBuffering = true;
                request.UserAgent = UserAgent;
                ApplyCommonHeaders(request, referer);
            }
            catch (Exception ex)
            {
                return "创建请求失败: " + ex.Message;
            }

            string body = null;
            string error = null;
            HttpWebRequest captured = request;

            using (var waitHandle = new ManualResetEvent(false))
            {
                request.BeginGetResponse(delegate(IAsyncResult ar)
                {
                    try
                    {
                        HttpWebResponse response = (HttpWebResponse)captured.EndGetResponse(ar);
                        using (Stream stream = response.GetResponseStream())
                        {
                            using (StreamReader reader = new StreamReader(stream, Encoding.UTF8))
                            {
                                body = reader.ReadToEnd();
                            }
                        }
                        ReadSetCookie(response);
                        response.Close();
                    }
                    catch (WebException wex)
                    {
                        string exBody = ReadWebExceptionBody(wex);
                        if (!string.IsNullOrEmpty(exBody))
                        {
                            body = exBody;
                        }
                        else
                        {
                            error = DescribeWebException(wex);
                        }
                    }
                    catch (Exception ex)
                    {
                        error = "读取响应失败: " + ex.Message;
                    }
                    finally
                    {
                        waitHandle.Set();
                    }
                }, null);

                // 阻塞等待，带超时
                if (!waitHandle.WaitOne(TimeSpan.FromSeconds(30)))
                {
                    return "请求超时";
                }
            }

            if (body != null)
            {
                return body;
            }
            return error ?? "未知错误";
        }

        private static string DescribeWebException(WebException wex)
        {
            switch (wex.Status)
            {
                case WebExceptionStatus.NameResolutionFailure:
                case WebExceptionStatus.ConnectFailure:
                case WebExceptionStatus.Timeout:
                case WebExceptionStatus.SecureChannelFailure:
                case WebExceptionStatus.TrustFailure:
                case WebExceptionStatus.UnknownError:
                    return "请检查网络连接";
            }
            return "HTTP 失败 [" + wex.Status + "]: " + wex.Message;
        }

        private static string ReadWebExceptionBody(WebException wex)
        {
            WebResponse response = wex.Response;
            try
            {
                return response == null ? "" : ReadTextBody(response);
            }
            catch (Exception)
            {
                return "";
            }
            finally
            {
                CloseResponse(response);
            }
        }

        private static string ErrorCode(Exception ex)
        {
            try
            {
                var property = typeof(Exception).GetProperty("HResult");
                if (property != null)
                {
                    return " 0x" + ((int)property.GetValue(ex, null)).ToString("X8");
                }
            }
            catch (Exception)
            {
            }
            return "";
        }

        private static void CloseResponse(WebResponse response)
        {
            if (response == null)
            {
                return;
            }
            try
            {
                response.Close();
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine("关闭响应失败：" + ex.GetType().Name);
            }
        }

        public static void GetBytes(string url, string referer, Action<byte[], string> onDone)
        {
            GetBytes(url, referer, int.MaxValue, onDone);
        }

        private static string ReadTextBody(WebResponse response)
        {
            using (Stream stream = response.GetResponseStream())
            using (MemoryStream buffer = new MemoryStream())
            {
                if (stream == null)
                {
                    return "";
                }
                byte[] chunk = new byte[8192];
                int read;
                while ((read = stream.Read(chunk, 0, chunk.Length)) > 0)
                {
                    if (buffer.Length + read > MaxTextResponseBytes)
                    {
                        throw new IOException("响应内容过大");
                    }
                    buffer.Write(chunk, 0, read);
                }
                byte[] data = buffer.ToArray();
                if (Inflate.IsWrapped(data))
                {
                    data = Inflate.Decompress(data);
                }
                using (StreamReader reader = new StreamReader(new MemoryStream(data), Encoding.UTF8))
                {
                    return reader.ReadToEnd();
                }
            }
        }

        public static void GetBytes(string url, string referer, int maxBytes, Action<byte[], string> onDone)
        {
            if (url != null && url.StartsWith("//"))
            {
                url = "https:" + url;
            }

            if (string.IsNullOrEmpty(url))
            {
                onDone(null, "URL 为空");
                return;
            }

            HttpWebRequest request;
            try
            {
                request = (HttpWebRequest)WebRequest.Create(CreateUri(url));
                request.Method = "GET";
                request.AllowReadStreamBuffering = true;
                request.UserAgent = UserAgent;
                ApplyCommonHeaders(request, referer);
            }
            catch (Exception ex)
            {
                onDone(null, "创建请求失败: " + ex.Message);
                return;
            }

            request.BeginGetResponse(delegate(IAsyncResult ar)
            {
                byte[] data;
                try
                {
                    using (HttpWebResponse response = (HttpWebResponse)request.EndGetResponse(ar))
                    using (Stream stream = response.GetResponseStream())
                    using (MemoryStream buffer = new MemoryStream())
                    {
                        byte[] chunk = new byte[8192];
                        int read = stream.Read(chunk, 0, chunk.Length);
                        while (read > 0)
                        {
                            if (buffer.Length + read > maxBytes)
                            {
                                throw new IOException("响应内容过大");
                            }
                            buffer.Write(chunk, 0, read);
                            read = stream.Read(chunk, 0, chunk.Length);
                        }
                        data = buffer.ToArray();
                    }
                }
                catch (WebException wex)
                {
                    onDone(null, "HTTP 失败 [" + wex.Status + "]: " + wex.Message);
                    return;
                }
                catch (Exception ex)
                {
                    onDone(null, "读取失败: " + ex.Message);
                    return;
                }
                onDone(data, "");
            }, null);
        }

        public static void PostForm(string url, string formBody, string referer, Action<HttpResult> onDone)
        {
            PostForm(url, formBody, referer, null, null, onDone);
        }

        public static void PostForm(string url, string formBody, string referer,
                                    Dictionary<string, string> headers, string userAgent,
                                    Action<HttpResult> onDone)
        {
            if (string.IsNullOrEmpty(url))
            {
                onDone(Fail("URL 为空"));
                return;
            }

            HttpWebRequest request;
            try
            {
                request = (HttpWebRequest)WebRequest.Create(CreateUri(url));
                request.Method = "POST";
                request.ContentType = "application/x-www-form-urlencoded; charset=utf-8";
                request.AllowReadStreamBuffering = true;
                request.UserAgent = string.IsNullOrEmpty(userAgent) ? UserAgent : userAgent;
                ApplyCommonHeaders(request, referer);
                if (headers != null)
                {
                    foreach (KeyValuePair<string, string> pair in headers)
                    {
                        TrySetHeader(request, pair.Key, pair.Value);
                    }
                }
            }
            catch (Exception ex)
            {
                onDone(Fail("创建请求失败: " + ex.Message));
                return;
            }

            byte[] payload = Encoding.UTF8.GetBytes(formBody ?? "");

            request.BeginGetRequestStream(delegate(IAsyncResult ar)
            {
                try
                {
                    using (Stream stream = request.EndGetRequestStream(ar))
                    {
                        stream.Write(payload, 0, payload.Length);
                    }
                }
                catch (Exception ex)
                {
                    onDone(Fail("写请求体失败: " + ex.Message));
                    return;
                }

                request.BeginGetResponse(delegate(IAsyncResult ar2)
                {
                    HttpResult result = new HttpResult();
                    try
                    {
                        HttpWebResponse response = (HttpWebResponse)request.EndGetResponse(ar2);
                        using (Stream stream = response.GetResponseStream())
                        {
                            using (StreamReader reader = new StreamReader(stream, Encoding.UTF8))
                            {
                                result.Body = reader.ReadToEnd();
                            }
                        }
                        result.SetCookie = ReadSetCookie(response);
                        response.Close();
                    }
                    catch (WebException wex)
                    {
                        result.Body = ReadWebExceptionBody(wex);
                        if (string.IsNullOrEmpty(result.Body))
                        {
                            result.Error = DescribeWebException(wex);
                        }
                    }
                    catch (Exception ex)
                    {
                        result.Error = "读取响应失败: " + ex.Message;
                    }
                    onDone(result);
                }, null);
            }, null);
        }

        private static HttpResult Fail(string error)
        {
            HttpResult result = new HttpResult();
            result.Error = error;
            return result;
        }

        private static string ReadSetCookie(HttpWebResponse response)
        {
            StringBuilder sb = new StringBuilder();

            try
            {
                string[] keys = response.Headers.AllKeys;
                for (int i = 0; i < keys.Length; i++)
                {
                    if (string.Compare(keys[i], "Set-Cookie", StringComparison.OrdinalIgnoreCase) != 0)
                    {
                        continue;
                    }
                    string value = response.Headers[keys[i]];
                    if (!string.IsNullOrEmpty(value))
                    {
                        sb.Append(value).Append('\n');
                    }
                }
            }
            catch (Exception)
            {
            }

            try
            {
                foreach (Cookie cookie in response.Cookies)
                {
                    if (string.IsNullOrEmpty(cookie.Name) || string.IsNullOrEmpty(cookie.Value))
                    {
                        continue;
                    }
                    sb.Append(cookie.Name).Append('=').Append(cookie.Value).Append('\n');
                }
            }
            catch (Exception)
            {
            }

            return sb.ToString();
        }

        private static Uri CreateUri(string url)
        {
            try
            {
                return new Uri(url, UriKind.Absolute);
            }
            catch (Exception)
            {
                string encoded = url.Replace("[", "%5B").Replace("]", "%5D");
                return new Uri(encoded, UriKind.Absolute);
            }
        }

        private static void ApplyCommonHeaders(HttpWebRequest request, string referer)
        {
            ApplyCommonHeaders(request, referer, Origin);
        }

        private static void ApplyCommonHeaders(HttpWebRequest request, string referer,
                                               string origin)
        {
            TrySetHeader(request, "Accept", "application/json, text/plain, */*");
            TrySetHeader(request, "Referer", string.IsNullOrEmpty(referer) ? Referer : referer);
            TrySetHeader(request, "Origin", string.IsNullOrEmpty(origin) ? Origin : origin);

            try
            {
                request.CookieContainer = BiliSession.GetContainer();
            }
            catch (Exception)
            {
            }
        }

        private static void TrySetHeader(HttpWebRequest request, string name, string value)
        {
            if (string.IsNullOrEmpty(value))
            {
                return;
            }
            try
            {
                request.Headers[name] = value;
                RecordHeader(name, "OK");
            }
            catch (Exception ex)
            {
                RecordHeader(name, "失败(" + ex.GetType().Name + ")");
            }
        }

        private static void RecordHeader(string name, string result)
        {
            lock (HeaderLock)
            {
                HeaderResults[name] = result;

                StringBuilder sb = new StringBuilder();
                foreach (KeyValuePair<string, string> pair in HeaderResults)
                {
                    if (sb.Length > 0)
                    {
                        sb.Append(", ");
                    }
                    sb.Append(pair.Key).Append('=').Append(pair.Value);
                }
                HeaderSupport = sb.ToString();
            }
        }
    }
}
