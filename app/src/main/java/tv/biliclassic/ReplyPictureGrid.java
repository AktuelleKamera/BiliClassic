package tv.biliclassic;

import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import tv.biliclassic.util.DeviceUtil;
import tv.biliclassic.util.ImageLoader;

/** Lazily reuses the picture rows of a parent comment or a recycled reply. */
final class ReplyPictureGrid {
    interface ExpansionListener {
        void onExpansionChanged(boolean expanded);
    }

    private static final int COLUMNS = 3;
    private static final int MAX_PICTURES = 9;
    private final LinearLayout container;
    private final LinearLayout[] rows = new LinearLayout[3];
    private final ImageView[] images = new ImageView[MAX_PICTURES];
    private final int size = DeviceUtil.dpToPx(80);
    private final int gap = DeviceUtil.dpToPx(4);
    private final ExpansionListener listener;
    private List<String> urls;
    private boolean expanded;
    private TextView more;
    private TextView collapse;

    ReplyPictureGrid(LinearLayout container, ExpansionListener listener) {
        this.container = container;
        this.listener = listener;
        container.setOrientation(LinearLayout.VERTICAL);
    }

    void bind(List<String> urls, boolean expanded) {
        this.urls = urls;
        this.expanded = expanded;
        int total = urls == null ? 0 : urls.size();
        int count = Math.min(total, expanded ? MAX_PICTURES : COLUMNS);
        int index = 0;
        for (int row = 0; row < rows.length; row++) {
            int rowCount = Math.min(COLUMNS, Math.max(0, count - index));
            if (rowCount > 0) {
                LinearLayout rowView = ensureRow(row);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rowView.getLayoutParams();
                int margin = index + rowCount < count ? gap : 0;
                if (lp.bottomMargin != margin) {
                    lp.bottomMargin = margin;
                    rowView.setLayoutParams(lp);
                }
            }
            if (rows[row] != null) rows[row].setVisibility(rowCount > 0 ? View.VISIBLE : View.GONE);
            for (int column = 0; column < COLUMNS; column++, index++) {
                if (column < rowCount) {
                    ImageView image = ensureImage(row, index);
                    image.setVisibility(View.VISIBLE);
                    ImageLoader.bindPixels(image, urls.get(index),
                            R.drawable.bili_default_image_tv_with_bg, size, size);
                } else if (images[index] != null && images[index].getVisibility() != View.GONE) {
                    ImageView image = images[index];
                    image.setVisibility(View.GONE);
                    image.setTag(null);
                    image.setImageDrawable(null);
                }
            }
        }

        if (total > COLUMNS) {
            ensureToggles();
            String label = "+" + (total - COLUMNS);
            if (!TextUtils.equals(label, more.getText())) more.setText(label);
        }
        if (more != null) more.setVisibility(total > COLUMNS && !expanded ? View.VISIBLE : View.GONE);
        if (collapse != null) collapse.setVisibility(total > COLUMNS && expanded ? View.VISIBLE : View.GONE);
        container.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }

    private LinearLayout ensureRow(int index) {
        if (rows[index] == null) {
            LinearLayout row = new LinearLayout(container.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            container.addView(row, index, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            rows[index] = row;
        }
        return rows[index];
    }

    private ImageView ensureImage(int row, final int index) {
        if (images[index] == null) {
            ImageView image = new ImageView(container.getContext());
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.rightMargin = gap;
            rows[row].addView(image, lp);
            image.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (urls == null || index >= urls.size()) return;
                    Context context = container.getContext();
                    Intent intent = new Intent(context, ImageViewerActivity.class);
                    intent.putStringArrayListExtra("imageList", new ArrayList<String>(urls));
                    intent.putExtra("index", index);
                    context.startActivity(intent);
                }
            });
            images[index] = image;
        }
        return images[index];
    }

    private void ensureToggles() {
        if (more != null) return;
        Context context = container.getContext();
        View.OnClickListener toggle = new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (urls == null || urls.size() <= COLUMNS) return;
                boolean next = !expanded;
                if (listener != null) listener.onExpansionChanged(next);
                bind(urls, next);
            }
        };
        more = new TextView(context);
        more.setTextSize(14);
        more.setTextColor(0xFFFFFFFF);
        more.setGravity(Gravity.CENTER);
        more.setBackgroundColor(0x88000000);
        more.setOnClickListener(toggle);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.leftMargin = gap;
        container.addView(more, lp);

        collapse = new TextView(context);
        collapse.setText(R.string.common_collapse);
        collapse.setTextSize(12);
        collapse.setTextColor(0xFFD86DA5);
        collapse.setGravity(Gravity.CENTER);
        collapse.setPadding(0, gap, 0, 0);
        collapse.setOnClickListener(toggle);
        container.addView(collapse);
    }
}
