package tv.biliclassic;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import tv.biliclassic.adapter.BaseObservableAdapter;
import tv.biliclassic.model.FavoriteFolder;
import tv.biliclassic.util.GlobalImageCache;
import tv.biliclassic.util.ImageLoader;
import tv.biliclassic.util.SharedPreferencesUtil;

public class FavoriteFolderAdapter extends BaseObservableAdapter<FavoriteFolder> {

    private Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface OnFolderLongClickListener {
        void onFolderLongClick(int position);
    }

    private OnFolderLongClickListener longClickListener;

    public void setOnFolderLongClickListener(OnFolderLongClickListener l) {
        this.longClickListener = l;
    }

    public FavoriteFolderAdapter(Context context, List<FavoriteFolder> list) {
        super(context, list);
        if (this.list == null) {
            this.list = new ArrayList<FavoriteFolder>();
        }
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        if (list == null || position < 0 || position >= list.size()) {
            if (convertView == null) {
                convertView = LayoutInflater.from(context).inflate(R.layout.item_favorite_folder, parent, false);
            }
            return convertView;
        }

        final FavoriteFolder item = list.get(position);
        if (item == null) {
            if (convertView == null) {
                convertView = LayoutInflater.from(context).inflate(R.layout.item_favorite_folder, parent, false);
            }
            return convertView;
        }

        ViewHolder holder;

        if (convertView == null) {
            convertView = LayoutInflater.from(context).inflate(R.layout.item_favorite_folder, parent, false);
            holder = new ViewHolder();
            holder.name = (TextView) convertView.findViewById(R.id.name);
            holder.count = (TextView) convertView.findViewById(R.id.count);
            holder.cover = (ImageView) convertView.findViewById(R.id.cover);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        // 遥控器光标高亮（选中：半透明粉色；未选中：夜间灰 / 白天白底）
        boolean night = tv.biliclassic.metro.MetroTheme.isNight();
        if (position == selectedPosition && !mHideHighlight) {
            tv.biliclassic.util.UiSkin.setBgColorKeepPadding(convertView, 0x66D86DA5);
        } else {
            tv.biliclassic.util.UiSkin.setBgResourceKeepPadding(convertView, night
                    ? R.drawable.item_click_effect_grey : R.drawable.item_click_effect_white);
        }
        holder.name.setTextColor(night ? 0xFFE6E6E6 : 0xFF333333);
        holder.count.setTextColor(night ? 0xFFB0B0B0 : 0xFF999999);
        View coverBox = (View) holder.cover.getParent();
        if (coverBox != null) {
            if (night) {
                tv.biliclassic.util.UiSkin.setBgColorKeepPadding(coverBox, 0xFF484848);
            } else {
                tv.biliclassic.util.UiSkin.setBgResourceKeepPadding(coverBox, R.drawable.bili_thumb_boarder);
            }
        }

        holder.name.setText(item.name != null ? item.name : "");
        holder.count.setText((item.videoCount >= 0 ? item.videoCount : 0) + "个视频");

        View badge = convertView.findViewById(R.id.badge_private);
        if (badge != null) {
            badge.setVisibility(item.isPrivate ? View.VISIBLE : View.GONE);
        }

        ImageLoader.bind(holder.cover, item.cover, R.drawable.bili_default_image_tv_with_bg, 96, 54);

        // ====== 点击：直接使用本次 getView 绑定的 item（避免 convertView 复用 + fid 相同导致跳错） ======
        final long clickedFid = item.fid;
        final String clickedName = item.name;
        final int pos = position;

        convertView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (context instanceof FavoriteFolderListActivity) {
                    // 优先用本次绑定的 item；若因 convertView 复用了旧监听再按 fid
                    FavoriteFolder target = item;
                    if (target == null || target.fid != clickedFid) {
                        target = null;
                        for (FavoriteFolder f : list) {
                            if (f.fid == clickedFid) {
                                target = f;
                                break;
                            }
                        }
                    }
                    System.out.println("Adapter点击: clickedFid=" + clickedFid + ", target=" + (target != null ? target.name : "null"));
                    if (target != null) {
                        ((FavoriteFolderListActivity) context).onFolderClick(target, pos);
                    } else {
                        // 如果找不到（理论上不会），用保存的名称和 fid 构造临时对象
                        FavoriteFolder fallback = new FavoriteFolder();
                        fallback.fid = clickedFid;
                        fallback.name = clickedName;
                        ((FavoriteFolderListActivity) context).onFolderClick(fallback, pos);
                    }
                }
            }
        });

        convertView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (longClickListener != null) {
                    longClickListener.onFolderLongClick(pos);
                    return true;
                }
                return false;
            }
        });

        tv.biliclassic.util.UiSkin.recolorItem(convertView);
        return convertView;
    }

    static class ViewHolder {
        TextView name;
        TextView count;
        ImageView cover;
    }
}
