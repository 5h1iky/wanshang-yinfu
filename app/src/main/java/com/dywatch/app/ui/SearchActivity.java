package com.dywatch.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.feed.VideoSource;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 搜索页：支持视频、用户、直播搜索；
 * 视频空输入态提供历史与抖音热搜榜（点热搜强制切视频搜索），输入中自动提供防抖联想词。
 */
public class SearchActivity extends UiActivity {
    public static final String EXTRA_INITIAL_TAB = "initial_tab";
    public static final int VIDEO = 0, USER = 1, LIVE = 2;

    private static final long SUGGEST_DEBOUNCE_MS = 350L;

    private static final class WordAction {
        final String word;
        final boolean forceVideoTab;

        WordAction(String word, boolean forceVideoTab) {
            this.word = word;
            this.forceVideoTab = forceVideoTab;
        }
    }

    private final List<FeedVideo> mVideos = new ArrayList<>();
    private final List<DouyinApi.UserSummary> mUsers = new ArrayList<>();
    private final List<DouyinApi.LiveRoom> mLives = new ArrayList<>();
    private final List<DouyinApi.HotSearchItem> mHotWords = new ArrayList<>();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private MediaRowAdapter mAdapter;
    private RecyclerView mList;
    private EditText mInput;
    private View mClearInput;
    private TextView mHint, mClearHistory;
    private Button[] mTabs;
    private DouyinApi mApi;
    private int mTab = VIDEO, mOffset, mGeneration, mSuggestGen;
    private boolean mHasMore, mLoading, mHotLoaded, mHotLoading, mSuppressTextWatcher;
    private String mKeyword = "", mSearchId = "";
    private LinearLayoutManager mLayout;
    private Runnable mSuggestTask;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        setPageTitle("搜索");
        mInput = findViewById(R.id.et_search);
        mClearInput = findViewById(R.id.btn_search_clear_input);
        mHint = findViewById(R.id.tv_search_hint);
        mClearHistory = findViewById(R.id.btn_search_clear);
        if (mClearInput != null) {
            mClearInput.setOnClickListener(v -> clearToIdle());
        }
        mInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String text = s == null ? "" : s.toString();
                if (mClearInput != null) {
                    mClearInput.setVisibility(!text.isEmpty() ? View.VISIBLE : View.GONE);
                }
                if (mSuppressTextWatcher) return;
                String trimmed = text.trim();
                if (trimmed.isEmpty()) {
                    cancelSuggest();
                    mKeyword = "";
                    mGeneration++;
                    mLoading = false;
                    mHasMore = false;
                    mShowingResults = false;
                    Loading.show(SearchActivity.this, false);
                    renderIdleState();
                } else if (mTab == VIDEO && !trimmed.equals(mKeyword)) {
                    scheduleSuggest(trimmed);
                }
            }
        });
        mClearHistory.setOnClickListener(v -> {
            SearchHistoryStore.clear(this);
            renderIdleState();
        });
        mList = findViewById(R.id.rv_search);
        mLayout = new LinearLayoutManager(this);
        mList.setLayoutManager(mLayout);
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof WordAction) {
                WordAction action = (WordAction) payload;
                runWordAction(action);
            } else {
                onRow(payload);
            }
        });
        mList.setAdapter(mAdapter);
        mTabs = new Button[]{findViewById(R.id.btn_search_video),
                findViewById(R.id.btn_search_user), findViewById(R.id.btn_search_live)};
        Fonts.scale(mClearHistory, R.dimen.t_caption);
        for (int i = 0; i < mTabs.length; i++) {
            final int tab = i;
            mTabs[i].setOnClickListener(v -> switchTab(tab));
        }
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_search_go).setOnClickListener(v -> search());
        mInput.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE) {
                search();
                return true;
            }
            return false;
        });
        mList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || !mShowingResults) return;
                if (mHasMore && mLayout.findLastVisibleItemPosition() >= mAdapter.getItemCount() - 3) {
                    load(false);
                }
            }
        });
        Fonts.scale(mInput, R.dimen.t_body);
        switchTab(getIntent().getIntExtra(EXTRA_INITIAL_TAB, VIDEO));
    }

    private void clearToIdle() {
        cancelSuggest();
        mSuppressTextWatcher = true;
        mInput.setText("");
        mSuppressTextWatcher = false;
        if (mClearInput != null) mClearInput.setVisibility(View.GONE);
        mKeyword = "";
        mGeneration++;
        mLoading = false;
        mHasMore = false;
        mShowingResults = false;
        mVideos.clear();
        mUsers.clear();
        mLives.clear();
        Loading.show(this, false);
        renderIdleState();
    }

    private void runWordAction(WordAction action) {
        cancelSuggest();
        if (action.forceVideoTab && mTab != VIDEO) {
            selectTabVisual(VIDEO);
        }
        mSuppressTextWatcher = true;
        mInput.setText(action.word);
        mInput.setSelection(action.word.length());
        mSuppressTextWatcher = false;
        if (mClearInput != null) mClearInput.setVisibility(View.VISIBLE);
        search();
    }

    private void selectTabVisual(int tab) {
        if (tab < VIDEO || tab > LIVE) tab = VIDEO;
        mTab = tab;
        for (int i = 0; i < mTabs.length; i++) {
            boolean selected = i == tab;
            mTabs[i].setSelected(selected);
            mTabs[i].setTextColor(androidx.core.content.ContextCompat.getColor(this,
                    selected ? R.color.accent : R.color.text_secondary));
        }
        mInput.setHint(tab == VIDEO ? "输入或点下方热搜" : tab == USER ? "输入昵称或抖音号" : "搜索直播间");
    }

    private void switchTab(int tab) {
        cancelSuggest();
        selectTabVisual(tab);
        mGeneration++;
        mLoading = false;
        mHasMore = false;
        mShowingResults = false;
        mSearchId = "";
        mOffset = 0;
        mVideos.clear();
        mUsers.clear();
        mLives.clear();
        mAdapter.clear();
        Loading.show(this, false);
        String currentInput = mInput.getText() == null ? "" : mInput.getText().toString().trim();
        if (!currentInput.isEmpty()) {
            search();
        } else {
            mKeyword = "";
            renderIdleState();
        }
    }

    private boolean mShowingResults;
    private boolean mHotFailed;

    private void scheduleSuggest(final String query) {
        cancelSuggest();
        mShowingResults = false;
        mHasMore = false;
        final int gen = ++mSuggestGen;
        mSuggestTask = () -> fetchSuggestions(query, gen);
        mHandler.postDelayed(mSuggestTask, SUGGEST_DEBOUNCE_MS);
    }

    private void cancelSuggest() {
        mSuggestGen++;
        if (mSuggestTask != null) {
            mHandler.removeCallbacks(mSuggestTask);
            mSuggestTask = null;
        }
    }

    private void fetchSuggestions(final String query, final int gen) {
        new Thread(() -> {
            try {
                List<String> sugs = ensureApi().fetchSearchSuggest(query);
                runOnUiThread(() -> {
                    if (gen != mSuggestGen || isFinishing() || isDestroyed()) return;
                    if (mTab != VIDEO) return;
                    String now = mInput.getText() == null ? "" : mInput.getText().toString().trim();
                    if (!query.equals(now) || query.equals(mKeyword)) return;
                    if (sugs.isEmpty()) return;
                    List<MediaRowAdapter.Item> rows = new ArrayList<>();
                    for (String word : sugs) {
                        rows.add(new MediaRowAdapter.Item(
                                word, "搜索联想 · 点词直搜", "", "",
                                new WordAction(word, true), MediaRowAdapter.KIND_HISTORY));
                    }
                    mClearHistory.setVisibility(View.GONE);
                    mAdapter.submitList(rows);
                    hint("联想词 · 点一下直接搜视频");
                });
            } catch (Exception e) {
                AppLog.i("search", "联想词拉取失败: " + e.getClass().getSimpleName());
            }
        }, "search-suggest").start();
    }

    private void loadHotSearchIfNeeded() {
        if (mHotLoaded || mHotLoading || mHotFailed || isFinishing() || isDestroyed()) return;
        mHotLoading = true;
        new Thread(() -> {
            try {
                final List<DouyinApi.HotSearchItem> list = ensureApi().fetchHotSearch();
                runOnUiThread(() -> {
                    mHotLoading = false;
                    mHotLoaded = true;
                    mHotFailed = false;
                    if (isFinishing() || isDestroyed()) return;
                    mHotWords.clear();
                    mHotWords.addAll(list);
                    if (mKeyword.isEmpty() && mTab == VIDEO) {
                        String now = mInput.getText() == null ? "" : mInput.getText().toString().trim();
                        if (now.isEmpty()) renderIdleState();
                    }
                });
            } catch (Exception e) {
                AppLog.i("search", "热搜榜读取失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    mHotLoading = false;
                    mHotFailed = true;
                    if (isFinishing() || isDestroyed()) return;
                    if (mKeyword.isEmpty() && mTab == VIDEO) {
                        String now = mInput.getText() == null ? "" : mInput.getText().toString().trim();
                        if (now.isEmpty()) renderIdleState();
                    }
                });
            }
        }, "search-hot").start();
    }

    private void search() {
        cancelSuggest();
        String keyword = mInput.getText() == null ? "" : mInput.getText().toString().trim();
        if (keyword.isEmpty()) {
            hint("先输入搜索关键词");
            return;
        }
        mShowingResults = true;
        mInput.clearFocus();
        mClearHistory.setVisibility(View.GONE);
        mKeyword = keyword;
        SearchHistoryStore.add(this, keyword);
        mOffset = 0;
        mSearchId = "";
        mVideos.clear();
        mUsers.clear();
        mLives.clear();
        mAdapter.clear();
        mHasMore = true;
        mGeneration++;
        mLoading = false;
        load(true);
    }

    private void load(boolean first) {
        if (mLoading || !mHasMore || mKeyword.isEmpty() || isFinishing() || isDestroyed()) return;
        mLoading = true;
        final int generation = mGeneration;
        final int offset = mOffset;
        final String keyword = mKeyword, searchId = mSearchId;
        final int tab = mTab;
        hint(first ? "正在搜索…" : "正在加载更多…");
        if (first) Loading.show(this, true);
        new Thread(() -> {
            try {
                DouyinApi api = ensureApi();
                final com.dywatch.app.net.PageResult<?> page;
                final List<FeedVideo> videos;
                final List<DouyinApi.UserSummary> users;
                final List<DouyinApi.LiveRoom> lives;
                if (tab == VIDEO) {
                    com.dywatch.app.net.PageResult<FeedVideo> p =
                            api.searchVideos(keyword, offset, searchId);
                    page = p;
                    videos = p.items();
                    users = null;
                    lives = null;
                } else if (tab == USER) {
                    com.dywatch.app.net.PageResult<DouyinApi.UserSummary> p =
                            api.searchUsers(keyword, offset);
                    page = p;
                    videos = null;
                    users = p.items();
                    lives = null;
                } else {
                    com.dywatch.app.net.PageResult<DouyinApi.LiveRoom> p =
                            api.searchLive(keyword, offset);
                    page = p;
                    videos = null;
                    users = null;
                    lives = p.items();
                }
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    mHasMore = page.hasMore();
                    long next = page.cursor();
                    mOffset = next > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) next;
                    mSearchId = page.searchId();
                    if (mTab == VIDEO && videos != null) {
                        for (FeedVideo v : videos) {
                            if (containsVideo(v.awemeId)) continue;
                            int index = mVideos.size();
                            mVideos.add(v);
                            mAdapter.append(java.util.Collections.singletonList(VideoRows.of(v, index)));
                        }
                    } else if (mTab == USER && users != null) {
                        for (DouyinApi.UserSummary u : users) {
                            if (containsUser(u.secUid)) continue;
                            mUsers.add(u);
                            String meta = u.followerCount > 0
                                    ? FeedVideo.formatCount(u.followerCount) + " 粉丝" : "";
                            mAdapter.append(java.util.Collections.singletonList(new MediaRowAdapter.Item(
                                    u.nickname, meta, u.signature, u.avatarUrl, u,
                                    MediaRowAdapter.KIND_USER)));
                        }
                    } else if (mTab == LIVE && lives != null) {
                        for (DouyinApi.LiveRoom room : lives) {
                            mLives.add(room);
                            mAdapter.append(java.util.Collections.singletonList(new MediaRowAdapter.Item(
                                    room.title, room.ownerName, room.viewerText + " · 直播中",
                                    room.coverUrl, room, MediaRowAdapter.KIND_VIDEO)));
                        }
                    }
                    Loading.show(this, false);
                    if (mAdapter.getItemCount() == 0) hint("没有找到相关内容，换个关键词试试");
                    else if (!mHasMore) hint("已经到底了");
                    else clearHint();
                });
            } catch (Exception e) {
                AppLog.i("search", "读取失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    Loading.show(this, false);
                    hintRetry(DouyinApi.friendlyMessage(e));
                });
            }
        }, "search-load").start();
    }

    private boolean containsVideo(String id) {
        for (FeedVideo v : mVideos) if (v.awemeId.equals(id)) return true;
        return false;
    }

    private boolean containsUser(String id) {
        for (DouyinApi.UserSummary u : mUsers) if (u.secUid.equals(id)) return true;
        return false;
    }

    private void onRow(Object payload) {
        if (payload instanceof Integer) {
            int index = (Integer) payload;
            if (index < 0 || index >= mVideos.size()) return;
            Intent it = new Intent(this, FeedActivity.class);
            it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, FeedListTransfer.put(mVideos));
            it.putExtra(FeedActivity.EXTRA_START_INDEX, index);
            VideoSource source = VideoSource.search(mKeyword, mOffset, mHasMore);
            source.searchId = mSearchId;
            it.putExtra(FeedActivity.EXTRA_VIDEO_SOURCE, source);
            startActivity(it);
        } else if (payload instanceof DouyinApi.UserSummary) {
            DouyinApi.UserSummary user = (DouyinApi.UserSummary) payload;
            Intent it = new Intent(this, UserActivity.class);
            it.putExtra(UserActivity.EXTRA_SEC_UID, user.secUid);
            it.putExtra(UserActivity.EXTRA_NAME, user.nickname);
            startActivity(it);
        } else if (payload instanceof DouyinApi.LiveRoom) {
            LiveActivity.open(this, (DouyinApi.LiveRoom) payload);
        }
    }

    private void renderIdleState() {
        List<String> history = SearchHistoryStore.read(this);
        List<MediaRowAdapter.Item> rows = new ArrayList<>();
        // 视频 Tab 仅展示最近 3 条历史让位给热搜榜；用户/直播 Tab 展示全部历史且不混入视频热搜
        int historyCap = mTab == VIDEO ? Math.min(3, history.size()) : history.size();
        for (int i = 0; i < historyCap; i++) {
            String word = history.get(i);
            rows.add(new MediaRowAdapter.Item(word, "最近搜索", "", "",
                    new WordAction(word, false), MediaRowAdapter.KIND_HISTORY));
        }
        if (mTab == VIDEO) {
            loadHotSearchIfNeeded();
            for (DouyinApi.HotSearchItem h : mHotWords) {
                String tag = h.label == 3 ? "热" : (h.label == 1 ? "新" : "热搜");
                String meta = h.hotValue > 0
                        ? tag + " · " + FeedVideo.formatCount(h.hotValue)
                        : tag;
                rows.add(new MediaRowAdapter.Item(
                        h.position + ". " + h.word, meta, "", "",
                        new WordAction(h.word, true), MediaRowAdapter.KIND_HISTORY));
            }
        }
        mAdapter.submitList(rows);
        mClearHistory.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
        if (mTab == VIDEO) {
            hint(mHotWords.isEmpty()
                    ? (history.isEmpty() ? "输入关键词搜索视频"
                            : (mHotFailed ? "点历史词搜索 · 热搜暂不可用" : "点历史词搜索 · 正在加载热搜…"))
                    : "点下方热搜直接搜视频 · 输入字自动联想");
        } else if (mTab == USER) {
            hint(history.isEmpty() ? "输入昵称或抖音号查找用户" : "点历史词查用户 · 历史仅保存在本机");
        } else {
            hint(history.isEmpty() ? "输入关键词查找直播间" : "点历史词查直播 · 历史仅保存在本机");
        }
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            mApi = NetClients.createDouyinApi(this);
        } else {
            mApi.setSessionCookie(com.dywatch.app.login.LoginManager.getCookies(getApplicationContext()));
        }
        return mApi;
    }

    private void hint(String text) {
        mHint.setText(text);
        mHint.setOnClickListener(null);
        mHint.setClickable(false);
        mHint.setVisibility(View.VISIBLE);
    }

    private void hintRetry(String text) {
        mHint.setText(text + " · 点此重试");
        mHint.setClickable(true);
        mHint.setOnClickListener(v -> {
            mHasMore = true;
            load(mAdapter.getItemCount() == 0);
        });
        mHint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        mHint.setOnClickListener(null);
        mHint.setClickable(false);
        mHint.setVisibility(View.GONE);
    }

    @Override
    protected void onDestroy() {
        cancelSuggest();
        mGeneration++;
        super.onDestroy();
    }
}
