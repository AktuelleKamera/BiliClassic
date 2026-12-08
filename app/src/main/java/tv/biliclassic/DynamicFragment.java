package tv.biliclassic;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.support.v4.app.Fragment;
import android.support.v4.widget.SwipeRefreshLayout;
import android.text.InputFilter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import tv.biliclassic.api.DynamicApi;
import tv.biliclassic.model.Dynamic;
import tv.biliclassic.util.DialogUtil;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.biliclassic.widget.LoadingBarView;

/**
 * 动态页：关注动态列表（分页/下拉刷新）、发送文字/带图动态、点赞、删除。
 */
public class DynamicFragment extends Fragment {

    private static final int REQUEST_PICK_DYNAMIC_IMAGE = 4101;
    /** 单条动态最多 9 张图，与网页端一致 */
    private static final int MAX_DYNAMIC_IMAGES = 9;

    private ListView listView;
    // 统一加载条（公共组件）
    private LoadingBarView progressBar;
    private TextView emptyView;
    private SwipeRefreshLayout swipeRefresh;

    private DynamicAdapter adapter;
    private List<Dynamic> feedList = new ArrayList<Dynamic>();
    private boolean mKeyNavActive = false;
    private int mNavIndex = 0;
    private final java.util.WeakHashMap<View, android.graphics.drawable.Drawable>
            mFocusBackgrounds = new java.util.WeakHashMap<View, android.graphics.drawable.Drawable>();

    // null = 尚未加载过；"" = 没有更多
    private String offset = null;
    private boolean isLoading = false;
    private boolean publishing = false;

    // 发布对话框的待发图片（每项为 upload_bfs 返回的图片 JSON）
    private final ArrayList<String> pendingDynamicImages = new ArrayList<String>();
    private TextView dialogImageBtn;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_dynamic, container, false);

        // API 3: 移除 SwipeRefreshLayout（引起 Layout.draw 递归），与推荐页处理一致
        if (tv.biliclassic.util.SdkHelper.getSdkInt() < 4) {
            SwipeRefreshLayout srl = (SwipeRefreshLayout)
                    view.findViewById(R.id.swipe_refresh_dynamic);
            ViewGroup parent = (ViewGroup) view.findViewById(R.id.dynamic_content);
            ListView list = (ListView) view.findViewById(R.id.dynamic_list);
            if (srl != null && parent != null && list != null) {
                int idx = parent.indexOfChild(srl);
                ViewGroup gParent = (ViewGroup) list.getParent();
                if (gParent != null) gParent.removeView(list);
                parent.removeView(srl);
                parent.addView(list, idx, srl.getLayoutParams());
            }
        }

        listView = (ListView) view.findViewById(R.id.dynamic_list);
        progressBar = (LoadingBarView) view.findViewById(R.id.dynamic_progress);
        progressBar.bindBackground(listView);
        emptyView = (TextView) view.findViewById(R.id.dynamic_empty);

        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 4) {
            swipeRefresh = (SwipeRefreshLayout) view.findViewById(R.id.swipe_refresh_dynamic);
            if (swipeRefresh != null) {
                swipeRefresh.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
                    @Override
                    public void onRefresh() {
                        loadFeed();
                    }
                });
            }
        }

        adapter = new DynamicAdapter(getActivity(), feedList, new DynamicAdapter.Listener() {
            @Override
            public void onLike(Dynamic d) {
                doLike(d);
            }

            @Override
            public void onDelete(Dynamic d) {
                confirmDelete(d);
            }
        });
        listView.setAdapter(adapter);

        // 滚动接近底部自动加载下一页
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScroll(AbsListView view, int firstVisibleItem,
                                 int visibleItemCount, int totalItemCount) {
            }

            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    checkLoadMore();
                }
            }
        });

        View btnSend = view.findViewById(R.id.btn_send_dynamic);
        if (btnSend != null) {
            btnSend.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPublishDialog();
                }
            });
        }

        // 生放送按钮：跳转正在直播的关注房间列表
        View btnLive = view.findViewById(R.id.btn_live_list);
        if (btnLive != null) {
            btnLive.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(getActivity(), LiveRoomListActivity.class));
                }
            });
        }

        View btnRefresh = view.findViewById(R.id.btn_refresh_dynamic);
        if (btnRefresh != null) {
            btnRefresh.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadFeed();
                }
            });
        }

        loadFeed();

        return view;
    }

    private boolean isLoggedIn() {
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        String cookies = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
        return mid != 0 && cookies != null && cookies.length() > 0;
    }

    private void showLoading() {
        if (emptyView != null) emptyView.setVisibility(View.GONE);
        if (progressBar != null && feedList.size() == 0) {
            progressBar.showLoading();
        }
        if (listView != null && feedList.size() == 0) {
            listView.setVisibility(View.GONE);
        }
    }

    private void hideLoading() {
        if (progressBar != null) progressBar.hide();
        stopRefreshing();
    }

    private void stopRefreshing() {
        if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
    }

    private void showEmpty(String msg) {
        hideLoading();
        if (emptyView != null) {
            emptyView.setText(msg);
            emptyView.setVisibility(View.VISIBLE);
        }
        if (listView != null && feedList.size() == 0) {
            listView.setVisibility(View.GONE);
        }
    }

    private void showToast(String msg) {
        if (getActivity() != null) {
            Toast.makeText(getActivity(), msg, Toast.LENGTH_SHORT).show();
        }
    }

    /** 刷新（回到第一页） */
    public void loadFeed() {
        if (isLoading) return;
        if (!isLoggedIn()) {
            offset = null;
            feedList.clear();
            if (adapter != null) adapter.notifyDataSetChanged();
            showEmpty(getString(R.string.please_login_first));
            return;
        }
        isLoading = true;
        showLoading();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                final List<Dynamic> items = new ArrayList<Dynamic>();
                String next = "";
                try {
                    next = DynamicApi.getFeedList(items, null);
                } catch (final Exception e) {
                    error = e.getMessage();
                }
                final String fError = error;
                final String fNext = next;
                final int fCount = items.size();
                postUi(new Runnable() {
                    @Override
                    public void run() {
                        isLoading = false;
                        if (getActivity() == null || getView() == null) return;
                        if (fError != null) {
                            android.util.Log.w("NetDiag", "dynamic feed error: " + fError);
                            // 服务端返回「账号未登录」（本地登录态过期）：显示登录提示而不是「失败」
                            if (fError.contains("未登录") || fError.contains("登录")) {
                                feedList.clear();
                                if (adapter != null) adapter.notifyDataSetChanged();
                                if (listView != null) listView.setVisibility(View.GONE);
                                showEmpty(getString(R.string.please_login_first));
                                return;
                            }
                            if (feedList.size() == 0) {
                                showEmpty(getString(R.string.emoticon__failed_need_retry));
                            } else {
                                hideLoading();
                                showToast("刷新失败: " + fError);
                            }
                            return;
                        }
                        offset = fNext;
                        feedList.clear();
                        feedList.addAll(items);
                        adapter.notifyDataSetChanged();
                        hideLoading();
                        if (fCount == 0) {
                            showEmpty(getString(R.string.no_dynamics));
                        } else {
                            if (emptyView != null) emptyView.setVisibility(View.GONE);
                            if (listView != null) listView.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        }).start();
    }

    private void checkLoadMore() {
        if (listView == null || isLoading) return;
        if (offset == null || offset.length() == 0) return;
        if (feedList.size() == 0) return;
        int last = listView.getLastVisiblePosition();
        if (last >= listView.getCount() - 2) {
            loadMore();
        }
    }

    private void loadMore() {
        if (isLoading || offset == null || offset.length() == 0) return;
        isLoading = true;
        final String pageOffset = offset;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                final List<Dynamic> items = new ArrayList<Dynamic>();
                String next = "";
                try {
                    next = DynamicApi.getFeedList(items, pageOffset);
                } catch (final Exception e) {
                    error = e.getMessage();
                }
                final String fError = error;
                final String fNext = next;
                postUi(new Runnable() {
                    @Override
                    public void run() {
                        isLoading = false;
                        if (getActivity() == null || getView() == null) return;
                        if (fError != null) {
                            showToast("加载更多失败: " + fError);
                            return;
                        }
                        offset = fNext;
                        feedList.addAll(items);
                        adapter.notifyDataSetChanged();
                        if (items.size() == 0) {
                            showToast(getString(R.string.emoticon__no_more_data));
                        }
                    }
                });
            }
        }).start();
    }

    private void doLike(final Dynamic d) {
        if (!isLoggedIn()) {
            showToast(getString(R.string.please_login_first));
            return;
        }
        final boolean target = !d.liked;
        new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    code = DynamicApi.likeDynamic(d.dynamicId, target);
                } catch (Exception e) {
                    code = -1;
                }
                final int fCode = code;
                postUi(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null) return;
                        if (fCode == 0) {
                            d.liked = target;
                            d.likeCount += target ? 1 : -1;
                            if (d.likeCount < 0) d.likeCount = 0;
                            adapter.notifyDataSetChanged();
                        } else {
                            showToast(getString(R.string.dynamicfragment_toast_op_fail)
                                    + " (" + fCode + ")");
                        }
                    }
                });
            }
        }).start();
    }

    private void confirmDelete(final Dynamic d) {
        if (getActivity() == null) return;
        new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(getActivity())))
                .setTitle(getString(R.string.dynamicfragment_settitle_delete))
                .setMessage(getString(R.string.dynamicfragment_setmessage_delete))
                .setPositiveButton(getString(R.string.dynamicfragment_btn_ok),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                doDelete(d);
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void doDelete(final Dynamic d) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    code = DynamicApi.deleteDynamic(d.dynamicId);
                } catch (Exception e) {
                    code = -1;
                }
                final int fCode = code;
                postUi(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null) return;
                        if (fCode == 0) {
                            feedList.remove(d);
                            adapter.notifyDataSetChanged();
                            if (feedList.size() == 0) {
                                showEmpty(getString(R.string.no_dynamics));
                            }
                            showToast(getString(R.string.dynamicfragment_toast_op_success));
                        } else {
                            showToast(getString(R.string.dynamicfragment_toast_op_fail)
                                    + " (" + fCode + ")");
                        }
                    }
                });
            }
        }).start();
    }

    private void showPublishDialog() {
        if (getActivity() == null) return;
        if (!isLoggedIn()) {
            showToast(getString(R.string.please_login_first));
            startActivity(new Intent(getActivity(), LoginActivity.class));
            return;
        }
        if (publishing) {
            showToast(getString(R.string.dynamicfragment_toast_sending));
            return;
        }

        pendingDynamicImages.clear();

        // 文字输入 + 底部"添加图片"按钮行的垂直容器
        android.widget.LinearLayout panel = new android.widget.LinearLayout(getActivity());
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);

        final EditText input = new EditText(getActivity());
        input.setHint(getString(R.string.dynamicfragment_hint_input));
        input.setLines(3);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});
        panel.addView(input);

        dialogImageBtn = new TextView(getActivity());
        dialogImageBtn.setText(getString(R.string.dynamicfragment_add_image));
        dialogImageBtn.setTextColor(0xFFD86DA5);
        dialogImageBtn.setTextSize(14);
        dialogImageBtn.setPadding(dp(8), dp(6), dp(8), dp(2));
        dialogImageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pendingDynamicImages.size() >= MAX_DYNAMIC_IMAGES) {
                    showToast(getString(R.string.dynamicfragment_image_limit));
                    return;
                }
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.setType("image/*");
                startActivityForResult(
                        Intent.createChooser(pick, getString(R.string.dynamicfragment_add_image)),
                        REQUEST_PICK_DYNAMIC_IMAGE);
            }
        });
        panel.addView(dialogImageBtn);

        android.app.AlertDialog dlg = new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(getActivity())))
                .setTitle(getString(R.string.dynamicfragment_btn_send))
                .setView(panel)
                .setPositiveButton(getString(R.string.dynamicfragment_btn_ok),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        android.widget.Button positiveBtn = tv.biliclassic.util.SdkHelper.getDialogButton(dlg, AlertDialog.BUTTON_POSITIVE);
        if (positiveBtn != null) positiveBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String text = input.getText().toString().trim();
                        if ((text == null || text.length() == 0) && pendingDynamicImages.isEmpty()) {
                            showToast(getString(R.string.dynamicfragment_toast_empty));
                            return;
                        }
                        publish(text);
                    }
                });
    }

    /** dp → px（发布面板内间距用） */
    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void publish(final String content) {
        if (getActivity() == null || publishing) return;
        publishing = true;
        showToast(getString(R.string.dynamicfragment_toast_sending));

        // 快照待发图片，发布期间再次选图不会影响本次提交
        final ArrayList<String> images = new ArrayList<String>(pendingDynamicImages);
        new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    code = DynamicApi.publishImage(content, buildAttachPicJson(images));
                } catch (Exception e) {
                    code = -1;
                }
                final int fCode = code;
                postUi(new Runnable() {
                    @Override
                    public void run() {
                        publishing = false;
                        if (getActivity() == null) return;
                        if (fCode == 0) {
                            pendingDynamicImages.clear();
                            updateDialogImageBtn();
                            showToast(getString(R.string.dynamicfragment_toast_success));
                            loadFeed();
                        } else {
                            String msg = DynamicApi.getLastPublishMessage();
                            showToast(getString(R.string.dynamicfragment_toast_fail)
                                    + " (" + fCode + ")"
                                    + (msg != null && msg.length() > 0 ? "：" + msg : ""));
                        }
                    }
                });
            }
        }).start();
    }

    /** 把已上传图片的 JSON 列表拼成 attach_pic 参数（字段与 upload_bfs 返回一致） */
    private static String buildAttachPicJson(ArrayList<String> images) {
        if (images.isEmpty()) return null;
        org.json.JSONArray arr = new org.json.JSONArray();
        for (int i = 0; i < images.size(); i++) {
            try {
                org.json.JSONObject imgData = new org.json.JSONObject(images.get(i));
                org.json.JSONObject pic = new org.json.JSONObject();
                pic.put("img_src", imgData.optString("image_url", ""));
                pic.put("img_width", imgData.optInt("image_width", 0));
                pic.put("img_height", imgData.optInt("image_height", 0));
                pic.put("img_size", imgData.optDouble("img_size", 0));
                arr.put(pic);
            } catch (Exception ignored) {
            }
        }
        return arr.length() > 0 ? arr.toString() : null;
    }

    private void updateDialogImageBtn() {
        if (dialogImageBtn != null) {
            dialogImageBtn.setText(pendingDynamicImages.isEmpty()
                    ? getString(R.string.dynamicfragment_add_image)
                    : getString(R.string.dynamicfragment_add_image)
                      + "(" + pendingDynamicImages.size() + ")");
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (requestCode == REQUEST_PICK_DYNAMIC_IMAGE
                && resultCode == android.app.Activity.RESULT_OK && data != null) {
            final android.net.Uri imageUri = data.getData();
            final android.app.Activity activity = getActivity();
            if (imageUri != null && activity != null) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            java.io.InputStream is = activity.getContentResolver().openInputStream(imageUri);
                            if (is == null) throw new IllegalStateException("无法读取所选图片");
                            byte[] imageBytes = NetWorkUtil.readStream(is);
                            is.close();

                            // 原图直传（与评论发图一致）：按 MIME 推断扩展名
                            String mimeType = activity.getContentResolver().getType(imageUri);
                            String ext = "jpg";
                            if (mimeType != null) {
                                if (mimeType.contains("png")) ext = "png";
                                else if (mimeType.contains("gif")) ext = "gif";
                                else if (mimeType.contains("webp")) ext = "webp";
                            }
                            String fileName = "dynamic_" + System.currentTimeMillis() + "." + ext;

                            final String resultJson = tv.biliclassic.api.ReplyApi.uploadReplyImage(
                                    0, imageBytes, fileName);
                            if (resultJson == null) {
                                throw new IllegalStateException(getString(R.string.image_upload_failed));
                            }
                            pendingDynamicImages.add(resultJson);
                            activity.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    updateDialogImageBtn();
                                    showToast(getString(R.string.dynamicfragment_image_uploaded)
                                            + " (" + pendingDynamicImages.size() + ")");
                                }
                            });
                        } catch (final Exception e) {
                            activity.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    showToast("图片上传失败: " + e.getMessage());
                                }
                            });
                        }
                    }
                }).start();
            }
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void postUi(Runnable r) {
        if (getActivity() == null) return;
        runUi(r);
    }

    public boolean isAtTop() {
        return mNavIndex <= 0;
    }

    public void clearKeyHighlight() {
        mKeyNavActive = false;
        restoreFocusBackgrounds();
    }

    public boolean handleRemoteKey(android.view.KeyEvent event) {
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN
                || listView == null || adapter == null) {
            return false;
        }
        int action = tv.biliclassic.util.KeyBindingUtil.classify(event.getKeyCode());
        if (action != tv.biliclassic.util.KeyBindingUtil.ACTION_UP
                && action != tv.biliclassic.util.KeyBindingUtil.ACTION_DOWN
                && action != tv.biliclassic.util.KeyBindingUtil.ACTION_CONFIRM
                && action != tv.biliclassic.util.KeyBindingUtil.ACTION_PAGE_UP
                && action != tv.biliclassic.util.KeyBindingUtil.ACTION_PAGE_DOWN) {
            return false;
        }
        int count = adapter.getCount();
        if (count <= 0) return false;
        if (!mKeyNavActive) {
            mKeyNavActive = true;
            mNavIndex = 0;
            applySelection();
            return true;
        }
        if (event.getRepeatCount() != 0) return true;
        if (mNavIndex < 0 || mNavIndex >= count) mNavIndex = 0;
        if (action == tv.biliclassic.util.KeyBindingUtil.ACTION_PAGE_UP
                || action == tv.biliclassic.util.KeyBindingUtil.ACTION_PAGE_DOWN) {
            int first = listView.getFirstVisiblePosition();
            int last = listView.getLastVisiblePosition();
            int page = Math.max(1, last - first);
            mNavIndex += action == tv.biliclassic.util.KeyBindingUtil.ACTION_PAGE_UP
                    ? -page : page;
            if (mNavIndex < 0) mNavIndex = 0;
            if (mNavIndex >= count) mNavIndex = count - 1;
            applySelection();
            return true;
        }
        if (action == tv.biliclassic.util.KeyBindingUtil.ACTION_UP) {
            if (mNavIndex <= 0) return false;
            mNavIndex--;
            applySelection();
            return true;
        }
        if (action == tv.biliclassic.util.KeyBindingUtil.ACTION_DOWN) {
            if (mNavIndex >= count - 1) return true;
            mNavIndex++;
            applySelection();
            return true;
        }
        if (action == tv.biliclassic.util.KeyBindingUtil.ACTION_CONFIRM) {
            View target = getItemView(mNavIndex);
            if (target != null) target.performClick();
            return true;
        }
        return true;
    }

    private View getItemView(int position) {
        if (listView == null) return null;
        int child = position - listView.getFirstVisiblePosition();
        if (child >= 0 && child < listView.getChildCount()) return listView.getChildAt(child);
        listView.setSelection(position);
        return null;
    }

    private void restoreFocusBackgrounds() {
        for (View v : mFocusBackgrounds.keySet()) {
            android.graphics.drawable.Drawable bg = mFocusBackgrounds.get(v);
            if (v != null) v.setBackgroundDrawable(bg);
        }
        mFocusBackgrounds.clear();
    }

    private void applySelection() {
        if (listView == null) return;
        restoreFocusBackgrounds();
        mKeyNavActive = true;
        listView.setSelection(mNavIndex);
        final int position = mNavIndex;
        listView.post(new Runnable() {
            @Override
            public void run() {
                View target = getItemView(position);
                if (target == null) return;
                mFocusBackgrounds.put(target, target.getBackground());
                android.graphics.drawable.GradientDrawable focus =
                        new android.graphics.drawable.GradientDrawable();
                focus.setColor(0x00000000);
                focus.setStroke(3, 0xFFD86DA5);
                target.setBackgroundDrawable(focus);
            }
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (adapter != null) {
            adapter.clearCache();
        }
    }
    /** UI 线程安全执行：单次读取 getActivity()，避免后台线程两次调用间被置空导致 NPE */
    private void runUi(java.lang.Runnable r) {
        android.support.v4.app.FragmentActivity a = getActivity();
        if (a != null) a.runOnUiThread(r);
    }

}
