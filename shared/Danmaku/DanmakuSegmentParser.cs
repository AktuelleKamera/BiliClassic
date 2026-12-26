using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Windows.Media;

namespace BiliClassic.Danmaku
{
    internal static class DanmakuSegmentParser
    {
        public static ulong ReadSegmentCount(byte[] data)
        {
            Wire view = Open(data);
            while (view.HasNext)
            {
                uint tag = view.ReadTag();
                if (tag == 34)
                {
                    Wire config = view.ReadMessage();
                    while (config.HasNext)
                    {
                        uint field = config.ReadTag();
                        if (field == 16)
                        {
                            return config.ReadVarint();
                        }
                        config.Skip(field);
                    }
                }
                else
                {
                    view.Skip(tag);
                }
            }
            return 0;
        }

        public static void AppendSegment(byte[] data, List<DanmakuItem> items)
        {
            Wire segment = Open(data);
            while (segment.HasNext)
            {
                uint tag = segment.ReadTag();
                if (tag == 10)
                {
                    DanmakuItem item = ReadItem(segment.ReadMessage());
                    if (item != null)
                    {
                        items.Add(item);
                    }
                }
                else
                {
                    segment.Skip(tag);
                }
            }
        }

        private static DanmakuItem ReadItem(Wire element)
        {
            ulong progress = 0;
            ulong mode = 0;
            DanmakuItem item = new DanmakuItem();
            while (element.HasNext)
            {
                uint tag = element.ReadTag();
                switch (tag)
                {
                    case 8: item.Dmid = unchecked((long)element.ReadVarint()); break;
                    case 16: progress = element.ReadVarint(); break;
                    case 24: mode = element.ReadVarint(); break;
                    case 32:
                        ulong size = element.ReadVarint();
                        if (size > 0 && size <= int.MaxValue)
                        {
                            item.TextSize = (int)size;
                        }
                        break;
                    case 40:
                        ulong rgb = element.ReadVarint();
                        item.Color = Color.FromArgb(255, (byte)((rgb >> 16) & 255),
                            (byte)((rgb >> 8) & 255), (byte)(rgb & 255));
                        break;
                    case 58: item.Text = element.ReadString(); break;
                    case 64: item.PostTime = unchecked((long)element.ReadVarint()); break;
                    default: element.Skip(tag); break;
                }
            }

            if (mode == 2 || mode == 3)
            {
                mode = 1;
            }
            if (mode > int.MaxValue || progress > int.MaxValue || item.Text.Length == 0)
            {
                return null;
            }
            item.Mode = (DanmakuMode)mode;
            item.TimeMs = (int)progress;
            return item.Mode.IsSupported() ? item : null;
        }

        private static Wire Open(byte[] data)
        {
            if (data.Length > 2 && ((data[0] == 0x1F && data[1] == 0x8B)
                || (data[0] == 0x78 && ((data[0] << 8) | data[1]) % 31 == 0)))
            {
                data = Inflate.Decompress(data);
            }
            return new Wire(data, 0, data.Length);
        }

        private sealed class Wire
        {
            private readonly byte[] _data;
            private readonly int _end;
            private int _pos;

            public Wire(byte[] data, int start, int end)
            {
                _data = data;
                _pos = start;
                _end = end;
            }

            public bool HasNext { get { return _pos < _end; } }

            public ulong ReadVarint()
            {
                ulong value = 0;
                for (int shift = 0; shift <= 63 && HasNext; shift += 7)
                {
                    byte b = _data[_pos++];
                    if (shift == 63 && b > 1)
                    {
                        break;
                    }
                    value |= (ulong)(b & 127) << shift;
                    if ((b & 128) == 0)
                    {
                        return value;
                    }
                }
                throw new IOException("弹幕整数格式无效");
            }

            public uint ReadTag()
            {
                ulong tag = ReadVarint();
                if (tag < 8 || tag > uint.MaxValue)
                {
                    throw new IOException("弹幕字段编号无效");
                }
                return (uint)tag;
            }

            public Wire ReadMessage()
            {
                ulong length = ReadVarint();
                int start = _pos;
                Advance(length);
                return new Wire(_data, start, _pos);
            }

            public string ReadString()
            {
                Wire text = ReadMessage();
                return Encoding.UTF8.GetString(_data, text._pos, text._end - text._pos);
            }

            public void Skip(uint tag)
            {
                switch (tag & 7)
                {
                    case 0: ReadVarint(); break;
                    case 1: Advance(8); break;
                    case 2: Advance(ReadVarint()); break;
                    case 5: Advance(4); break;
                    default: throw new IOException("弹幕字段类型无效");
                }
            }

            private void Advance(ulong length)
            {
                if (length > (ulong)(_end - _pos))
                {
                    throw new IOException("弹幕数据不完整");
                }
                _pos += (int)length;
            }
        }
    }
}
