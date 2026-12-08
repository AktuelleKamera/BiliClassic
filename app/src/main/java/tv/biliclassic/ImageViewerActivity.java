package tv.biliclassic;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Environment;
import android.support.v4.view.PagerAdapter;
import android.support.v4.view.ViewPager;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.net.Uri;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

import tv.biliclassic.util.FileProviderCompat;
import tv.biliclassic.util.GlobalImageCache;
import tv.biliclassic.util.ImageFileTransfer;
import tv.biliclassic.util.ImageLoader;
import tv.biliclassic.util.PermissionUtil;
import tv.biliclassic.widget.PhotoView;
import tv.biliclassic.widget.PhotoViewPager;

import tv.biliclassic.util.SdkHelper;
public class ImageViewerActivity extends BaseActivity {

    private static final boolean IS_MODERN_DEVICE;

    static {
        boolean isModern = false;
        try {
            if (SdkHelper.getSdkInt() >= 14) {
                long maxMemory = Runtime.getRuntime().maxMemory();
                if (maxMemory > 48 * 1024 * 1024) {
                    isModern = true;
                }
            }
        } catch (Exception e) {
            isModern = false;
        }
        IS_MODERN_DEVICE = isModern;
    }

    private PhotoViewPager viewPager;
    private TextView textView;
    private ArrayList<String> imageList;
    private ImagePagerAdapter adapter;
    private boolean isDestroyed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_image_viewer);

        final Intent intent = getIntent();
        imageList = intent.getStringArrayListExtra("imageList");
        final int startIndex = intent.getIntExtra("index", 0);

        viewPager = (PhotoViewPager) findViewById(R.id.viewPager);
        textView = (TextView) findViewById(R.id.text_page);

        adapter = new ImagePagerAdapter();
        viewPager.setAdapter(adapter);

        if (startIndex > 0 && startIndex < imageList.size()) {
            viewPager.setCurrentItem(startIndex);
        }

        textView.setText("第" + (viewPager.getCurrentItem() + 1) + "/" + imageList.size() + "张");

        viewPager.setOnPageChangeListener(new ViewPager.OnPageChangeListener() {
            @SuppressLint("SetTextI18n")
            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                textView.setText("第" + (position + 1) + "/" + imageList.size() + "张");
            }

            @Override
            public void onPageSelected(int position) {
                textView.setText("第" + (position + 1) + "/" + imageList.size() + "张");
            }

            @Override
            public void onPageScrollStateChanged(int state) {}
        });

        ImageButton btnDownload = (ImageButton) findViewById(R.id.btn_download);
        btnDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int position = viewPager.getCurrentItem();
                if (position < 0 || position >= imageList.size()) return;
                saveImageToGallery(imageList.get(position));
            }
        });
    }

    @Override
    protected void onDestroy() {
        isDestroyed = true;
        super.onDestroy();
    }

    private class ImagePagerAdapter extends PagerAdapter {
        private SparseArray<PhotoView> views = new SparseArray<PhotoView>();

        @Override
        public int getCount() {
            return imageList.size();
        }

        @Override
        public boolean isViewFromObject(View view, Object object) {
            return view == object;
        }

        @Override
        public Object instantiateItem(ViewGroup container, int position) {
            PhotoView photoView = new PhotoView(ImageViewerActivity.this);
            photoView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            String url = imageList.get(position);
            String cacheKey = "viewer:" + url;
            Bitmap cached = GlobalImageCache.getInstance().getAndAcquire(cacheKey);
            if (cached != null && !cached.isRecycled()) {
                photoView.setImageBitmap(cached);
                setMaxScale(photoView, 6.25f);
            } else {
                loadImageForView(photoView, url, cacheKey, position);
            }

            container.addView(photoView);
            views.put(position, photoView);
            return photoView;
        }

        @Override
        public void destroyItem(ViewGroup container, int position, Object object) {
            PhotoView photoView = (PhotoView) object;
            String url = imageList.get(position);
            GlobalImageCache.getInstance().release("viewer:" + url);
            container.removeView(photoView);
            views.remove(position);
        }
    }

    private static String normalizeImageUrl(String url) {
        if (url == null) return null;
        String value = url.trim();
        if (value.startsWith("//")) value = "http:" + value;
        int query = value.indexOf('?');
        String path = query >= 0 ? value.substring(0, query) : value;
        String suffix = query >= 0 ? value.substring(query) : "";
        int at = path.indexOf('@');
        if (at > 0 && path.substring(0, at).toLowerCase(java.util.Locale.US).contains("hdslb.com")) {
            path = path.substring(0, at);
        }
        if (path.startsWith("https://")) {
            path = "http://" + path.substring(8);
        }
        return path + suffix;
    }

    private void loadImageForView(final PhotoView photoView, final String url,
                                   final String cacheKey, final int position) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (isDestroyed) return;
                final Bitmap bitmap = downloadImage(url, false);
                if (bitmap != null && !bitmap.isRecycled()) {
                    GlobalImageCache.getInstance().put(cacheKey, bitmap);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed) return;
                            if (adapter.views.get(position) == photoView) {
                                photoView.setImageBitmap(bitmap);
                                GlobalImageCache.getInstance().acquire(cacheKey);
                                setMaxScale(photoView, 6.25f);
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private void setMaxScale(PhotoView photoView, float maxScale) {
        if (photoView == null) return;
        try {
            java.lang.reflect.Method method = PhotoView.class.getMethod("setMaximumScale", float.class);
            method.invoke(photoView, maxScale);
        } catch (Exception e) {
        }
    }

    private void saveImageToGallery(final String url) {
        if (!PermissionUtil.hasWriteStorage(this)) {
            runWithStoragePermission(new Runnable() {
                @Override
                public void run() {
                    saveImageToGallery(url);
                }
            });
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Bitmap originalBitmap = downloadOriginalImage(url);
                    if (originalBitmap == null || originalBitmap.isRecycled()) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(ImageViewerActivity.this, ImageViewerActivity.this.getString(R.string.load_original_image_failed), Toast.LENGTH_SHORT).show();
                            }
                        });
                        return;
                    }
                    String fileName = "BiliClassic_" + System.currentTimeMillis() + ".jpg";
                    final File file = saveBitmapToFile(originalBitmap, fileName);
                    originalBitmap.recycle();
                    if (file == null) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(ImageViewerActivity.this, ImageViewerActivity.this.getString(R.string.save_failed), Toast.LENGTH_SHORT).show();
                            }
                        });
                        return;
                    }
                    notifyGallery(file);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(ImageViewerActivity.this, "已保存: " + file.getAbsolutePath(), Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (final Exception e) {
                    e.printStackTrace();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(ImageViewerActivity.this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private Bitmap downloadOriginalImage(String urlStr) {
        return downloadImage(urlStr, true);
    }

    private File saveBitmapToFile(Bitmap bitmap, String fileName) throws Exception {
        File targetFile = null;

        try {
            String state = Environment.getExternalStorageState();
            if (Environment.MEDIA_MOUNTED.equals(state) && PermissionUtil.hasWriteStorage(this)) {
                File picturesDir;
                File extPubDir = getExternalStoragePublicDirectoryPictures();
                if (extPubDir != null) {
                    picturesDir = new File(extPubDir, "BiliClassic");
                } else {
                    picturesDir = new File(Environment.getExternalStorageDirectory(), "Pictures/BiliClassic");
                }
                if (!picturesDir.exists()) {
                    picturesDir.mkdirs();
                }
                if (picturesDir.exists() && picturesDir.canWrite()) {
                    File externalFile = new File(picturesDir, fileName);
                    if (ImageLoader.saveJpeg(bitmap, externalFile, 90)) targetFile = externalFile;
                }
            }
        } catch (Exception e) {
        }

        if (targetFile == null) {
            File internalDir = new File(getFilesDir(), "Pictures");
            if (!internalDir.exists()) {
                internalDir.mkdirs();
            }
            File internalFile = new File(internalDir, fileName);
            if (ImageLoader.saveJpeg(bitmap, internalFile, 90)) targetFile = internalFile;
        }

        return targetFile;
    }

    private void notifyGallery(File file) {
        try {
            Intent mediaScanIntent = new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE);
            Uri uri = SdkHelper.getSdkInt() >= 24
                    ? FileProviderCompat.getUriForFile(this, file)
                    : android.net.Uri.fromFile(file);
            mediaScanIntent.setData(uri);
            sendBroadcast(mediaScanIntent);
        } catch (Exception e) {
        }
    }

    private Bitmap downloadImage(String urlStr, boolean original) {
        String address = normalizeImageUrl(urlStr);
        if (address == null || address.length() == 0) return null;
        File file = ImageLoader.downloadVerifiedFile(address, getCacheDir(), 15000, ImageFileTransfer.MAX_IMAGE_BYTES);
        if (file == null) file = ImageLoader.downloadVerifiedFile(address, getCacheDir(), 15000,
                ImageFileTransfer.MAX_IMAGE_BYTES);
        if (file == null) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            String path = file.getAbsolutePath();
            BitmapFactory.decodeFile(path, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            int maxDimension = Math.max(opts.outWidth, opts.outHeight);
            int sampleSize = original ? (maxDimension > 8000 ? 4 : maxDimension > 4000 ? 2 : 1)
                    : IS_MODERN_DEVICE ? 1 : maxDimension > 6000 ? 12 : maxDimension > 4000 ? 8
                    : maxDimension > 3000 ? 6 : 4;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sampleSize;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            try {
                return BitmapFactory.decodeFile(path, opts);
            } catch (OutOfMemoryError e) {
                opts.inSampleSize = Math.max(8, sampleSize * 2);
                try { return BitmapFactory.decodeFile(path, opts); }
                catch (OutOfMemoryError ignored) { return null; }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        } finally {
            file.delete();
        }
    }

    private static File getExternalStoragePublicDirectoryPictures() {
        try {
            String type = (String) Environment.class.getField("DIRECTORY_PICTURES").get(null);
            return (File) Environment.class.getMethod("getExternalStoragePublicDirectory", String.class).invoke(null, type);
        } catch (Exception e) {
            return null;
        }
    }
}
