#if WP81
using System;
using System.Collections.Generic;
using System.Text;
using System.Threading.Tasks;
using Windows.Networking;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;
using Windows.Web.Http;

namespace BiliClassic.Api
{
    /// <summary>本机HTTP代理，给MediaElement补Referer</summary>
    public static class LocalProxy
    {
        private const int Port = 19001;

        private static StreamSocketListener _listener;

        /// <summary>绑成功的地址，客户端必须跟它同族</summary>
        private static string _host = "";

        /// <summary>用来作废还没完成的绑定</summary>
        private static int _generation;

        private static volatile string _videoUrl = "";
        private static volatile string _audioUrl = "";

        /// <summary>两轨各一个客户端：连接池是按客户端分的</summary>
        private static readonly HttpClient VideoClient = new HttpClient();
        private static readonly HttpClient AudioClient = new HttpClient();

        private const int MaxStreamRetries = 3;

        /// <summary>代理战况：服务了几个、还挂着几个、最后一个多大</summary>
        private static int _served;
        private static int _inFlight;
        private static string _last = "";

        /// <summary>还开着的连接，Stop时要一起关掉</summary>
        private static readonly List<StreamSocket> Live = new List<StreamSocket>();

        /// <summary>自检结果；绑失败时是原因。播不出来要显示</summary>
        public static string Status = "";

        /// <summary>转发时带的 Referer，直播要改成 live.bilibili.com</summary>
        public static string Referer = Http.Referer;

        /// <summary>一行战况，DASH卡住时贴在提示里</summary>
        public static string Summary()
        {
            return "代理" + _served + "个/挂" + _inFlight + " " + _last;
        }

        public static bool IsRunning
        {
            get { return _listener != null; }
        }

        /// <summary>带nonce和后缀，强制MediaElement重载</summary>
        public static string VideoSource(int nonce)
        {
            return Origin() + "/video.mp4?n=" + nonce;
        }

        public static string AudioSource(int nonce)
        {
            return Origin() + "/audio.mp4?n=" + nonce;
        }

        /// <summary>IPv6要带方括号</summary>
        private static string Origin()
        {
            return _host.IndexOf(':') >= 0
                ? "http://[" + _host + "]:" + Port
                : "http://" + _host + ":" + Port;
        }

        public static void SetTargets(string videoUrl, string audioUrl)
        {
            _videoUrl = videoUrl == null ? "" : videoUrl;
            _audioUrl = audioUrl == null ? "" : audioUrl;
        }



        public static void Start()
        {
            Start(null);
        }

        /// <summary>起监听，绑上并自检后回报状态。回调不在UI线程</summary>
        public static void Start(Action<string> onReady)
        {
            if (_listener != null)
            {
                if (onReady != null)
                {
                    onReady(Status);
                }
                return;
            }

            Bind(onReady);
        }

        /// <summary>
        /// 逐个试回环地址
        /// localhost可能只落到IPv6，而客户端连的是127.0.0.1
        /// 那样连接直接被拒，两轨一个字节都进不来
        /// </summary>
        private static async void Bind(Action<string> onReady)
        {
            int generation = _generation;
            string[] hosts = new string[] { "127.0.0.1", "localhost", "::1" };

            for (int i = 0; i < hosts.Length; i++)
            {
                StreamSocketListener listener = new StreamSocketListener();
                listener.ConnectionReceived += OnConnection;
                try
                {
                    await listener.BindEndpointAsync(new HostName(hosts[i]), Port.ToString());
                    if (generation != _generation)
                    {
                        // 期间已经Stop，别把监听又挂回来
                        listener.Dispose();
                        return;
                    }

                    _listener = listener;
                    _host = hosts[i];
                    Check(onReady);
                    return;
                }
                catch (Exception ex)
                {
                    try { listener.Dispose(); } catch (Exception) { }
                    Status = hosts[i] + "绑定失败 " + ex.Message;
                }
            }

            if (onReady != null)
            {
                onReady(Status);
            }
        }

        /// <summary>自检：本进程能不能连上自己</summary>
        private static async void Check(Action<string> onReady)
        {
            try
            {
                HttpClient client = new HttpClient();
                HttpResponseMessage response = await client.GetAsync(new Uri(Origin() + "/ping"));
                Status = (int)response.StatusCode == 200
                    ? "通"
                    : "自检 " + (int)response.StatusCode;
                response.Dispose();
            }
            catch (Exception ex)
            {
                Status = "自检失败 " + ex.Message;
            }

            if (onReady != null)
            {
                onReady(Status);
            }
        }

        public static void Stop()
        {
            _generation++;

            StreamSocketListener listener = _listener;
            _listener = null;
            _host = "";
            Status = "";
            if (listener != null)
            {
                try { listener.Dispose(); } catch (Exception) { }
            }

            // 已经接上的连接也要断，否则被放弃的那条流还在偷偷往下拉
            lock (Live)
            {
                foreach (StreamSocket socket in Live)
                {
                    try { socket.Dispose(); } catch (Exception) { }
                }
                Live.Clear();
            }

            _videoUrl = "";
            _audioUrl = "";
        }

        private static async void OnConnection(StreamSocketListener sender,
                                               StreamSocketListenerConnectionReceivedEventArgs args)
        {
            StreamSocket socket = args.Socket;
            lock (Live)
            {
                Live.Add(socket);
            }

            try
            {
                // 响应头写的是Connection: close，所以这里正常只跑一圈
                // 留着循环是防客户端硬复用这条连接，那样第二个请求会永远等不到响应
                while (true)
                {
                    string request = await ReadRequest(socket);
                    if (request.Length == 0 || !await Handle(socket, request))
                    {
                        return;
                    }
                }
            }
            catch (Exception) { }
            finally
            {
                lock (Live)
                {
                    Live.Remove(socket);
                }
                try { socket.Dispose(); } catch (Exception) { }
            }
        }

        /// <summary>处理一个请求，返回false表示这条连接用完就关</summary>
        private static async Task<bool> Handle(StreamSocket socket, string request)
        {
            string first = FirstLine(request);
            string path = PathOf(first);

            // 自检用，不打上游
            if (path.StartsWith("/ping", StringComparison.OrdinalIgnoreCase))
            {
                await WriteSimple(socket, 200, "ok");
                return false;
            }

            bool audio = path.StartsWith("/audio", StringComparison.OrdinalIgnoreCase);
            string target = audio ? _audioUrl : _videoUrl;
            if (target.Length == 0)
            {
                return false;
            }

            _inFlight++;
            try
            {
                return await Serve(socket, target, HeaderValue(request, "Range"),
                    first.StartsWith("HEAD", StringComparison.OrdinalIgnoreCase), audio);
            }
            finally
            {
                _inFlight--;
            }
        }

        private static async Task<string> ReadRequest(StreamSocket socket)
        {
            StringBuilder sb = new StringBuilder();
            DataReader reader = new DataReader(socket.InputStream);
            reader.InputStreamOptions = InputStreamOptions.Partial;
            try
            {
                while (sb.Length < 16384)
                {
                    uint read = await reader.LoadAsync(1024);
                    if (read == 0)
                    {
                        break;
                    }

                    sb.Append(reader.ReadString(read));
                    if (sb.ToString().IndexOf("\r\n\r\n", StringComparison.Ordinal) >= 0)
                    {
                        break;
                    }
                }
            }
            finally
            {
                // 别让Dispose把输入流一起关掉，复用这条连接就没戏了
                reader.DetachStream();
                reader.Dispose();
            }
            return sb.ToString();
        }

        /// <summary>
        /// 转发一个请求
        /// 返回false表示响应体靠EOF结尾，客户端必须换连接
        /// </summary>
        private static async Task<bool> Serve(StreamSocket socket, string target, string range,
                                              bool head, bool audio)
        {
            // 明文那条会301到https，跳转还可能把Range丢掉
            // 等于每次都要整份文件，几路并发就把连接占满
            HttpResponseMessage response = await Get(target, range, head, audio);
            if ((response == null || !IsOk((int)response.StatusCode))
                && target.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            {
                if (response != null)
                {
                    response.Dispose();
                }
                response = await Get("http://" + target.Substring(8), range, head, audio);
            }

            if (response == null)
            {
                await WriteSimple(socket, 502, "Bad Gateway");
                return false;
            }

            if (!IsOk((int)response.StatusCode))
            {
                // 上游真报错时不能冒充200
                // 媒体管线会把错误页当码流吃下去，然后整个卡死
                int code = (int)response.StatusCode;
                response.Dispose();
                await WriteSimple(socket, code, "Upstream");
                return false;
            }

            _served++;
            _last = (audio ? "audio " : "video ") + (int)response.StatusCode;
            if (response.Content.Headers.ContentLength.HasValue)
            {
                _last += " " + (response.Content.Headers.ContentLength.Value / 1024) + "K";
            }

            bool keepAlive = await WriteHeaders(socket, response);
            if (head)
            {
                response.Dispose();
                return keepAlive;
            }

            long total = response.Content.Headers.ContentLength.HasValue
                ? (long)response.Content.Headers.ContentLength.Value
                : -1;
            long written = 0;

            // 上游这条流半路断掉的话，客户端拿到的就是残流，表现是画面卡住不动
            // 只在"读完了但不够长"时接着要；异常（客户端断开）不重试，免得白发请求
            for (int attempt = 0; attempt <= MaxStreamRetries; attempt++)
            {
                bool ended = false;
                long copied = 0;
                try
                {
                    IInputStream input = await response.Content.ReadAsInputStreamAsync();
                    using (input)
                    {
                        copied = (long)await RandomAccessStream.CopyAsync(input, socket.OutputStream);
                    }
                    ended = true;
                }
                catch (Exception) { }
                finally
                {
                    response.Dispose();
                }

                written += copied;
                if (!ended || total < 0 || written >= total)
                {
                    break;
                }

                // 续传要从客户端那段区间的起始处往后数，不能直接拿已发字节当偏移
                response = await Get(target, "bytes=" + (RangeStart(range) + written) + "-", false, audio);
                if (response == null || !IsOk((int)response.StatusCode))
                {
                    if (response != null)
                    {
                        response.Dispose();
                    }
                    break;
                }
            }

            return keepAlive;
        }


        private static async Task<HttpResponseMessage> Get(string url, string range, bool head, bool audio)
        {
            try
            {
                HttpRequestMessage request = new HttpRequestMessage(
                    head ? HttpMethod.Head : HttpMethod.Get, new Uri(url));
                request.Headers.Referer = new Uri(Referer);
                request.Headers.UserAgent.ParseAdd(Http.UserAgent);

                if (!head)
                {
                    // 客户端没带也要bytes=0-，远端才会给Content-Range
                    request.Headers.TryAppendWithoutValidation("Range",
                        string.IsNullOrEmpty(range) ? "bytes=0-" : range);
                }

                // 两轨各用一个客户端：连接池是按客户端分的
                // 共用的话视频的后续Range会被音频占着的连接卡住
                HttpClient client = audio ? AudioClient : VideoClient;
                return await client.SendRequestAsync(request, HttpCompletionOption.ResponseHeadersRead);
            }
            catch (Exception)
            {
                return null;
            }
        }

        private static bool IsOk(int code)
        {
            return code >= 200 && code < 300;
        }

        /// <summary>取Range的起点，取不到当0（含客户端没带Range的情况）</summary>
        private static long RangeStart(string range)
        {
            if (string.IsNullOrEmpty(range))
            {
                return 0;
            }

            int equals = range.IndexOf('=');
            if (equals < 0)
            {
                return 0;
            }

            string spec = range.Substring(equals + 1);
            int dash = spec.IndexOf('-');
            if (dash <= 0)
            {
                return 0;
            }

            long start;
            return long.TryParse(spec.Substring(0, dash), out start) ? start : 0;
        }

        /// <summary>
        /// 写响应头
        /// 一律 Connection: close，一个请求一条连接
        /// keep-alive 试过：真机上两轨都不再打开，连MP4回退也卡在加载，退回旧行为
        /// </summary>
        private static async Task<bool> WriteHeaders(StreamSocket socket, HttpResponseMessage response)
        {
            int code = (int)response.StatusCode;
            StringBuilder sb = new StringBuilder();
            sb.Append(code == 206 ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            sb.Append("Accept-Ranges: bytes\r\n");

            if (response.Content.Headers.ContentRange != null)
            {
                sb.Append("Content-Range: ")
                    .Append(response.Content.Headers.ContentRange.ToString()).Append("\r\n");
            }

            string type = response.Content.Headers.ContentType != null
                ? response.Content.Headers.ContentType.ToString()
                : "video/mp4";
            sb.Append("Content-Type: ").Append(type).Append("\r\n");

            if (response.Content.Headers.ContentLength.HasValue)
            {
                sb.Append("Content-Length: ")
                    .Append(response.Content.Headers.ContentLength.Value).Append("\r\n");
            }

            sb.Append("Connection: close\r\n\r\n");

            await Write(socket, sb.ToString());
            return false;
        }

        private static async Task WriteSimple(StreamSocket socket, int status, string reason)
        {
            string body = reason + "\r\n";
            string head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + Encoding.UTF8.GetByteCount(body) + "\r\n"
                + "Connection: close\r\n\r\n";
            await Write(socket, head + body);
        }

        private static async Task Write(StreamSocket socket, string text)
        {
            DataWriter writer = new DataWriter(socket.OutputStream);
            try
            {
                // 走字节而不是WriteString，免得响应头前面多出BOM
                writer.WriteBytes(Encoding.UTF8.GetBytes(text));
                await writer.StoreAsync();
                // 别让Dispose关掉socket流
                writer.DetachStream();
            }
            finally
            {
                writer.Dispose();
            }
        }

        private static string FirstLine(string request)
        {
            int idx = request.IndexOf("\r\n", StringComparison.Ordinal);
            return idx > 0 ? request.Substring(0, idx) : request;
        }

        private static string PathOf(string firstLine)
        {
            string[] parts = firstLine.Split(' ');
            return parts.Length >= 2 ? parts[1] : "/";
        }

        private static string HeaderValue(string request, string name)
        {
            string[] lines = request.Split(new string[] { "\r\n" }, StringSplitOptions.None);
            for (int i = 0; i < lines.Length; i++)
            {
                int idx = lines[i].IndexOf(':');
                if (idx <= 0)
                {
                    continue;
                }

                if (string.Compare(lines[i].Substring(0, idx).Trim(), name,
                        StringComparison.OrdinalIgnoreCase) == 0)
                {
                    return lines[i].Substring(idx + 1).Trim();
                }
            }
            return "";
        }
    }
}
#endif
