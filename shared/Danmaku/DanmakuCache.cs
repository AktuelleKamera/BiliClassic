using System;
using System.Collections.Generic;
using System.IO;
using System.Windows.Media;
using BiliClassic.Api;

namespace BiliClassic.Danmaku
{
    internal static class DanmakuCache
    {
        private const int FormatVersion = 1;
        private const int MaxItems = 100000;
        private const int MaxFileBytes = 8 * 1024 * 1024;

        public static void Download(string aid, string cid, string fileName, Action<bool> onDone)
        {
            if (MediaCache.HasDanmaku(fileName))
            {
                onDone(true);
                return;
            }

            List<DanmakuItem> items = new List<DanmakuItem>();
            Dictionary<long, bool> seen = new Dictionary<long, bool>();
            bool tooMany = false;
            DanmakuLoader.Fetch(aid, cid, delegate(List<DanmakuItem> batch)
            {
                for (int i = 0; i < batch.Count && !tooMany; i++)
                {
                    DanmakuItem item = batch[i];
                    if (item.Dmid > 0 && seen.ContainsKey(item.Dmid))
                    {
                        continue;
                    }
                    if (items.Count >= MaxItems)
                    {
                        tooMany = true;
                        break;
                    }
                    if (item.Dmid > 0)
                    {
                        seen.Add(item.Dmid, true);
                    }
                    items.Add(item);
                }
            }, delegate(string error)
            {
                onDone(!tooMany && string.IsNullOrEmpty(error)
                    && MediaCache.SaveDanmaku(fileName, delegate(Stream stream) { Write(stream, items); }));
            });
        }

        public static List<DanmakuItem> Read(string fileName)
        {
            return MediaCache.ReadDanmaku(fileName, ReadItems);
        }

        private static List<DanmakuItem> ReadItems(Stream stream)
        {
            using (BinaryReader reader = new BinaryReader(stream))
            {
                if (stream.Length > MaxFileBytes || reader.ReadInt32() != FormatVersion)
                {
                    throw new IOException("弹幕缓存格式无效");
                }
                int count = reader.ReadInt32();
                if (count < 0 || count > MaxItems || count > (stream.Length - stream.Position) / 32)
                {
                    throw new IOException("弹幕缓存数量无效");
                }
                List<DanmakuItem> items = new List<DanmakuItem>(count);
                for (int i = 0; i < count; i++)
                {
                    DanmakuItem item = new DanmakuItem();
                    item.TimeMs = reader.ReadInt32();
                    item.Mode = (DanmakuMode)reader.ReadInt32();
                    item.TextSize = reader.ReadInt32();
                    item.Color = Color.FromArgb(reader.ReadByte(), reader.ReadByte(), reader.ReadByte(), reader.ReadByte());
                    item.Dmid = reader.ReadInt64();
                    item.PostTime = reader.ReadInt64();
                    item.Text = reader.ReadString();
                    items.Add(item);
                }
                return items;
            }
        }

        private static void Write(Stream stream, List<DanmakuItem> items)
        {
            items.Sort(delegate(DanmakuItem a, DanmakuItem b) { return a.TimeMs.CompareTo(b.TimeMs); });
            using (BinaryWriter writer = new BinaryWriter(stream))
            {
                writer.Write(FormatVersion);
                writer.Write(items.Count);
                for (int i = 0; i < items.Count; i++)
                {
                    DanmakuItem item = items[i];
                    writer.Write(item.TimeMs);
                    writer.Write((int)item.Mode);
                    writer.Write(item.TextSize);
                    writer.Write(item.Color.A);
                    writer.Write(item.Color.R);
                    writer.Write(item.Color.G);
                    writer.Write(item.Color.B);
                    writer.Write(item.Dmid);
                    writer.Write(item.PostTime);
                    writer.Write(item.Text);
                    if (stream.Position > MaxFileBytes)
                    {
                        throw new IOException("弹幕缓存过大");
                    }
                }
            }
        }
    }
}
