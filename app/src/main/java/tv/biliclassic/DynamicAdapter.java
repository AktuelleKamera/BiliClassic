package tv.biliclassic;

import tv.biliclassic.util.DeviceUtil;
import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import tv.biliclassic.adapter.BaseObservableAdapter;
import tv.biliclassic.model.Dynamic;
import tv.biliclassic.util.ImageLoader;
import tv.biliclassic.util.SharedPreferencesUtil;

/**
 * 动态列表适配器：头像/图片/封面异步加载（GlobalImageCache），
 * 支持点赞、删除、查看大图、跳转视频/专栏/直播/用户主页。
 */
public class DynamicAdapter extends BaseObservableAdapter<Dynamic> {

    public interface Listener {
        void onLike(Dynamic d);

        void onDelete(Dynamic d);
    }

    private static final int MAX_PICS_SHOWN = 3;

    private final Listener listener;

    private int picHeight = 0;

    public DynamicAdapter(Context context, List<Dynamic> list, Listener listener) {
        super(context, list);
        this.listener = listener;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(context).inflate(R.layout.item_dynamic, parent, false);
            Holder h = new Holder();
            h.avatar = (ImageView) view.findViewById(R.id.dyn_avatar);
            h.name = (TextView) view.findViewById(R.id.dyn_name);
            h.time = (TextView) view.findViewById(R.id.dyn_time);
            h.content = (TextView) view.findViewById(R.id.dyn_content);
            h.picsRow = (LinearLayout) view.findViewById(R.id.dyn_pics_row);
            h.pics = new ImageView[MAX_PICS_SHOWN];
            h.pics[0] = (ImageView) view.findViewById(R.id.dyn_pic1);
            h.pics[1] = (ImageView) view.findViewById(R.id.dyn_pic2);
            h.pics[2] = (ImageView) view.findViewById(R.id.dyn_pic3);
            h.picsMore = (TextView) view.findViewById(R.id.dyn_pics_more);
            h.cardBox = (LinearLayout) view.findViewById(R.id.dyn_card_box);
            h.cardCover = (ImageView) view.findViewById(R.id.dyn_card_cover);
            h.cardTitle = (TextView) view.findViewById(R.id.dyn_card_title);
            h.cardInfo = (TextView) view.findViewById(R.id.dyn_card_info);
            h.forwardBox = (LinearLayout) view.findViewById(R.id.dyn_forward_box);
            h.forwardName = (TextView) view.findViewById(R.id.dyn_forward_name);
            h.forwardContent = (TextView) view.findViewById(R.id.dyn_forward_content);
            h.forwardTitle = (TextView) view.findViewById(R.id.dyn_forward_title);
            h.like = (TextView) view.findViewById(R.id.dyn_like);
            h.likeIcon = (ImageView) view.findViewById(R.id.dyn_like_icon);
            h.delete = (TextView) view.findViewById(R.id.dyn_delete);
            view.setTag(h);
        }
        bind(view, (Holder) view.getTag(), (Dynamic) getItem(position));
        return view;
    }

    private void bind(final View root, final Holder h, final Dynamic d) {
        if (d == null) return;

        // 列表项是滚动时动态创建的，UiSkin 的遍历覆盖不到，这里显式套色（夜间 + 自定义背景图时的透明）
        final boolean night = tv.biliclassic.metro.MetroTheme.isNight();
        final boolean trans = tv.biliclassic.util.BgUtil.hasImage();
        // 旧 ROM 上 setBackgroundResource 会把 XML padding 重置为 0（内容全挤到左边），用保留 padding 的版本
        tv.biliclassic.util.UiSkin.setBgResourceKeepPadding(root, trans
                ? R.drawable.item_click_effect_translucent
                : (night ? R.drawable.item_click_effect_grey : R.drawable.item_click_effect_white));
        h.name.setTextColor(night ? 0xFFE6E6E6 : 0xFF333333);
        h.time.setTextColor(night ? 0xFFB0B0B0 : 0xFF999999);
        h.content.setTextColor(night ? 0xFFB0B0B0 : 0xFF555555);
        int boxBg = trans ? (night ? 0xB3101010 : 0xB3E8E8E8)
                : (night ? 0xFF2A2A2A : 0xFFE8E8E8);
        if (h.cardBox != null) tv.biliclassic.util.UiSkin.setBgColorKeepPadding(h.cardBox, boxBg);
        if (h.forwardBox != null) tv.biliclassic.util.UiSkin.setBgColorKeepPadding(h.forwardBox, boxBg);
        if (h.cardTitle != null) h.cardTitle.setTextColor(night ? 0xFFE6E6E6 : 0xFF333333);
        if (h.cardInfo != null) h.cardInfo.setTextColor(night ? 0xFFB0B0B0 : 0xFF999999);
        if (h.forwardContent != null) h.forwardContent.setTextColor(night ? 0xFFB0B0B0 : 0xFF666666);
        if (h.forwardTitle != null) h.forwardTitle.setTextColor(night ? 0xFFB0B0B0 : 0xFF999999);

        h.name.setText(d.uname == null || d.uname.length() == 0 ? "哔哩哔哩用户" : d.uname);
        h.time.setText(d.pubTime == null ? "" : d.pubTime);
        loadBitmap(h.avatar, d.avatar, DeviceUtil.dpToPx(42), DeviceUtil.dpToPx(42), R.drawable.bili_default_avatar);
        addAvatarBorder(h.avatar);
        View.OnClickListener userClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openProfile(d.mid);
            }
        };
        h.avatar.setOnClickListener(userClick);
        h.name.setOnClickListener(userClick);

        setTextAndVisibility(h.content, d.content);

        // 图片行（最多显示3张，其余提示）
        boolean noImage = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NO_IMAGE_MODE, false);
        int picCount = d.pics != null ? d.pics.size() : 0;
        if (picCount > 0 && !noImage) {
            ensurePicHeight();
            h.picsRow.setVisibility(View.VISIBLE);
            for (int i = 0; i < MAX_PICS_SHOWN; i++) {
                final ImageView iv = h.pics[i];
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) iv.getLayoutParams();
                if (lp.height != picHeight) {
                    lp.height = picHeight;
                    iv.setLayoutParams(lp);
                }
                if (i < picCount) {
                    iv.setVisibility(View.VISIBLE);
                    loadBitmap(iv, d.pics.get(i), picHeight, picHeight,
                            R.drawable.bili_default_image_tv_with_bg);
                    final int index = i;
                    iv.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openImages(d, index);
                        }
                    });
                } else {
                    iv.setVisibility(View.GONE);
                }
            }
            if (picCount > MAX_PICS_SHOWN) {
                h.picsMore.setVisibility(View.VISIBLE);
                h.picsMore.setText("+" + (picCount - MAX_PICS_SHOWN)
                        + "张，点击图片可查看全部");
            } else {
                h.picsMore.setVisibility(View.GONE);
            }
        } else {
            h.picsRow.setVisibility(View.GONE);
            h.picsMore.setVisibility(View.GONE);
        }

        // 卡片（视频/合集/番剧/专栏/直播）
        if (d.videoCard != null) {
            h.cardBox.setVisibility(View.VISIBLE);
            h.cardBox.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCard(d);
                }
            });
            h.cardTitle.setText(d.videoCard.title == null ? "" : d.videoCard.title);
            String info = d.cardLabel == null ? "" : d.cardLabel;
            if (d.videoCard.view != null && d.videoCard.view.length() > 0
                    && !"0".equals(d.videoCard.view)) {
                info += " " + d.videoCard.view + "播放";
            }
            h.cardInfo.setText(info);
            loadBitmap(h.cardCover, d.videoCard.cover, DeviceUtil.dpToPx(96), DeviceUtil.dpToPx(60),
                    R.drawable.bili_default_image_tv_with_bg);
        } else {
            h.cardBox.setVisibility(View.GONE);
            h.cardBox.setOnClickListener(null);
        }

        // 转发摘要
        if (d.forward != null) {
            h.forwardBox.setVisibility(View.VISIBLE);
            h.forwardName.setText("@"
                    + (d.forward.uname == null ? "" : d.forward.uname));
            String fc = d.forward.content;
            if (fc != null && fc.length() > 0) {
                h.forwardContent.setVisibility(View.VISIBLE);
                h.forwardContent.setText(fc);
            } else {
                h.forwardContent.setVisibility(View.GONE);
            }
            boolean hasFwdTitle = d.forward.videoCard != null
                    && d.forward.videoCard.title != null
                    && d.forward.videoCard.title.length() > 0;
            if (hasFwdTitle) {
                h.forwardTitle.setVisibility(View.VISIBLE);
                h.forwardTitle.setText("[" + safeLabel(d.forward) + "] "
                        + d.forward.videoCard.title);
            } else if (d.forward.pics != null && d.forward.pics.size() > 0) {
                h.forwardTitle.setVisibility(View.VISIBLE);
                h.forwardTitle.setText("[图片x" + d.forward.pics.size() + "]");
            } else {
                h.forwardTitle.setVisibility(View.GONE);
            }
            h.forwardBox.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCard(d.forward);
                }
            });
        } else {
            h.forwardBox.setVisibility(View.GONE);
            h.forwardBox.setOnClickListener(null);
        }

        // 操作行（评论风格：图标 + 数字 + 文字按钮）
        h.like.setText(String.valueOf(d.likeCount));
        h.like.setTextColor(d.liked ? 0xFFD86DA5 : (night ? 0xFFB0B0B0 : 0xFF999999));
        final View.OnClickListener likeClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onLike(d);
            }
        };
        if (h.likeIcon != null) {
            if (d.liked) {
                h.likeIcon.setColorFilter(0xFFD86DA5, android.graphics.PorterDuff.Mode.SRC_ATOP);
            } else {
                h.likeIcon.setColorFilter((android.graphics.ColorFilter) null);
            }
            h.likeIcon.setOnClickListener(likeClick);
        }
        h.like.setOnClickListener(likeClick);
        if (d.canDelete) {
            h.delete.setVisibility(View.VISIBLE);
            h.delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) listener.onDelete(d);
                }
            });
        } else {
            h.delete.setVisibility(View.GONE);
            h.delete.setOnClickListener(null);
        }

        // 整条点击：意义不明的网页查看
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDetail(d.dynamicId);
            }
        });
        root.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (!d.canDelete || listener == null) return false;
                listener.onDelete(d);
                return true;
            }
        });
    }

    private String safeLabel(Dynamic d) {
        return d.cardLabel != null && d.cardLabel.length() > 0 ? d.cardLabel : "动态";
    }

    private void setTextAndVisibility(TextView tv, String text) {
        if (text != null && text.length() > 0) {
            tv.setVisibility(View.VISIBLE);
            tv.setText(text);
        } else {
            tv.setVisibility(View.GONE);
        }
    }

    private void openImages(Dynamic d, int index) {
        if (context == null || d.pics == null || d.pics.size() == 0) return;
        Intent intent = new Intent(context, ImageViewerActivity.class);
        intent.putStringArrayListExtra("imageList", new java.util.ArrayList<String>(d.pics));
        intent.putExtra("index", index);
        context.startActivity(intent);
    }

    private void openCard(Dynamic d) {
        if (context == null || d == null) return;
        if (d.videoCard != null) {
            if (d.videoCard.aid != 0 || (d.videoCard.bvid != null && d.videoCard.bvid.length() > 0)) {
                Intent intent = new Intent(context, VideoDetailActivity.class);
                if (d.videoCard.aid != 0) {
                    intent.putExtra("aid", d.videoCard.aid);
                } else {
                    intent.putExtra("bvid", d.videoCard.bvid);
                }
                context.startActivity(intent);
                return;
            }
        }
        if (d.articleId != 0) {
            openArticle(d.articleId, d.videoCard != null ? d.videoCard.title : "专栏文章");
            return;
        }
        if (d.roomId != 0) {
            openLive(d.roomId);
            return;
        }
        if (d.epid != 0) {
            openWeb("https://www.bilibili.com/bangumi/play/ep" + d.epid, "番剧");
            return;
        }
        if (d.dynamicId != 0) {
            openDetail(d.dynamicId);
        }
    }

    /** 点击动态：只开原生详情页（网页版老设备看不了，不回退网页） */
    private void openDetail(long dynamicId) {
        if (dynamicId == 0 || context == null) return;
        try {
            Intent intent = new Intent(context, DynamicDetailActivity.class);
            intent.putExtra("id", dynamicId);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private void openArticle(long cvid, String title) {
        if (context == null || cvid == 0) return;
        try {
            Intent intent = new Intent(context, ArticleActivity.class);
            intent.putExtra("cvid", cvid);
            intent.putExtra("title", title);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private void openLive(long roomId) {
        if (context == null || roomId == 0) return;
        try {
            Intent intent = new Intent(context, LiveInfoActivity.class);
            intent.putExtra("room_id", roomId);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private void openWeb(String url, String title) {
        try {
            Intent intent = new Intent(context, WebViewActivity.class);
            intent.putExtra("url", url);
            intent.putExtra("title", title);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private void ensurePicHeight() {
        if (picHeight <= 0) {
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            // 与评论一致：外层左右各 10dp + 头像 40dp + 内容列左内边距 10dp
            int rowWidth = screenWidth - DeviceUtil.dpToPx(70);
            picHeight = Math.max(DeviceUtil.dpToPx(70), rowWidth / MAX_PICS_SHOWN);
        }
    }

    /** 异步加载图片：内存缓存命中直接显示，否则交给 ImageLoader 统一下载/解码 */
    private void loadBitmap(final ImageView iv, String rawUrl, final int w, final int h,
                            final int defaultRes) {
        if (iv == null) return;
        ImageLoader.bindPixels(iv, rawUrl, defaultRes, w, h);
    }

    public void clearCache() {
    }

    /** 评论同款头像描边框 */
    private void addAvatarBorder(ImageView imageView) {
        if (imageView == null) return;
        try {
            android.graphics.drawable.Drawable borderDrawable =
                    context.getResources().getDrawable(R.drawable.image_border_overlay);
            tv.biliclassic.util.UiSkin.setBgDrawableKeepPadding(imageView, borderDrawable);
            int paddingPx = DeviceUtil.dpToPx(2);
            imageView.setPadding(paddingPx, paddingPx, paddingPx, paddingPx);
        } catch (Exception e) {
        }
    }

    private void openProfile(long mid) {
        if (mid == 0 || context == null) return;
        try {
            Intent intent = new Intent(context, UserProfileActivity.class);
            intent.putExtra("mid", mid);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    static class Holder {
        ImageView avatar;
        TextView name;
        TextView time;
        TextView content;
        LinearLayout picsRow;
        ImageView[] pics;
        TextView picsMore;
        LinearLayout cardBox;
        ImageView cardCover;
        TextView cardTitle;
        TextView cardInfo;
        LinearLayout forwardBox;
        TextView forwardName;
        TextView forwardContent;
        TextView forwardTitle;
        TextView like;
        ImageView likeIcon;
        TextView delete;
    }
}
