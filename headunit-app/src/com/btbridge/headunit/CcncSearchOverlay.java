package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Full 4-screen Hyundai/Kia ccNC Navigation Search overlay powered by LSPosed hooks on Naver Map:
 *  1) MODE_INPUT  : Custom Hangul/EN/Symbol keyboard + guide card + [최근 목적지 | 주변 검색 | 등록 지점]
 *  2) MODE_NEARBY : 6x2 Nearby POI category grid with custom Canvas line icons
 *  3) MODE_RESULTS: Translucent left panel over live Naver Map pins (with Fuel Price / Sort / Tab bar)
 *  4) MODE_RECENT / MODE_SAVED: Local recent destinations & saved places list
 */
public class CcncSearchOverlay extends FrameLayout {
    public interface Host {
        void onExecuteSearch(String query, double anchorLat, double anchorLng);
        void onSetDestination(CcncSearchStore.PlaceItem item);
        void onAddWaypoint(CcncSearchStore.PlaceItem item);
        void onStartVoiceSearch();
        void onOpenNativeSearch();
        void onCloseOverlay();
        void onDockModeChanged(boolean showResultActions, boolean isSelectedSaved, boolean hasSelection);
        Location getCurrentLocation();
        String getActiveDestinationName();
    }

    public static final int MODE_NONE = 0;
    public static final int MODE_INPUT = 1;
    public static final int MODE_NEARBY = 2;
    public static final int MODE_RESULTS = 3;
    public static final int MODE_RECENT = 4;
    public static final int MODE_SAVED = 5;

    private static final int FUEL_GASOLINE = 0; // 일반
    private static final int FUEL_PREMIUM = 1;  // 고급
    private static final int FUEL_DIESEL = 2;   // 경유
    private static final int FUEL_LPG = 3;      // LPG
    private static final String[] FUEL_LABELS = {"일반", "고급", "경유", "LPG"};

    private static final int SORT_DEFAULT = 0; // 추천순
    private static final int SORT_DIST = 1;    // 거리순
    private static final int SORT_PRICE = 2;   // 가격순

    private static final int GAS_TAB_ROUTE = 0; // 경로
    private static final int GAS_TAB_LOC = 1;   // 현 위치
    private static final int GAS_TAB_DEST = 2;  // 목적지

    private static final Pattern PAT_GAS = Pattern.compile("휘\\s*([\\d,]{3,5})");
    private static final Pattern PAT_PREM = Pattern.compile("고(?:급)?\\s*([\\d,]{3,5})");
    private static final Pattern PAT_DSL = Pattern.compile("경\\s*([\\d,]{3,5})");
    private static final Pattern PAT_LPG = Pattern.compile("(?:LPG|엘피지|가스)\\s*([\\d,]{3,5})", Pattern.CASE_INSENSITIVE);

    private static final String[] POI_TITLES = {
            "주유소/\nLPG충전소", "맛집 로드", "음식점", "주차장", "카페", "편의점",
            "정비소", "패스트푸드", "마트", "경치 좋은 길", "전문 세차장", "은행"
    };
    private static final String[] POI_QUERIES = {
            "주유소", "맛집", "음식점", "주차장", "카페", "편의점",
            "자동차정비소", "패스트푸드", "마트", "드라이브코스", "세차장", "은행"
    };
    private static final int[] POI_COLORS = {
            0xFF9AA8BA, 0xFFB8BEC9, 0xFFC5CCD6, 0xFFD9BE8A, 0xFFAC9CD2, 0xFFD8BF8A,
            0xFF77B4DF, 0xFF66B9A6, 0xFFB49ED8, 0xFF83C9A3, 0xFF7AB8E8, 0xFF86ACD8
    };

    private final Context mCtx;
    private final Host mHost;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mGeoExec = Executors.newSingleThreadExecutor();
    private final Typeface mLightTf;
    private final Typeface mMedTf;
    private final Map<String, String> mAddrCache = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Entry<String, String> eldest) {
            return size() > 120;
        }
    };

    private int mMode = MODE_NONE;
    private boolean mIsGasMode = false;
    private int mFuelType = FUEL_GASOLINE;
    private int mSortMode = SORT_DEFAULT;
    private int mGasFilterMode = 0; // 0=전체, 1=셀프, 2=최저가
    private int mGasTab = GAS_TAB_LOC;
    private String mActiveQuery = "";
    private String mAnchorName = "";
    private double mAnchorLat = 0.0;
    private double mAnchorLng = 0.0;
    private long mSearchRequestedMs = 0L;

    private final List<CcncSearchStore.PlaceItem> mRawResults = new ArrayList<>();
    private final List<CcncSearchStore.PlaceItem> mDisplayResults = new ArrayList<>();
    private int mSelectedIdx = 0;
    private int mExpandedIdx = -1;

    // Input mode views
    private View mInputRoot;
    private TextView mSearchTextView;
    private CcncKeyboardView mKeyboard;
    private LinearLayout mGuideBody;

    // Nearby grid views
    private View mNearbyRoot;
    private TextView mNearbyAnchorView;

    // Results panel views
    private View mResultsRoot;
    private TextView mResTitleView;
    private TextView mResFuelChip;
    private View mResFilterBtn;
    private TextView mResSortBtn;
    private LinearLayout mGasTabsRow;
    private final TextView[] mGasTabViews = new TextView[3];
    private final View[] mGasTabInds = new View[3];
    private LinearLayout mResListBox;
    private TextView mResEmptyView;

    // Recent / Saved list views
    private View mSavedRoot;
    private TextView mSavedTitleView;
    private LinearLayout mSavedListBox;

    public CcncSearchOverlay(Context ctx, Host host) {
        super(ctx);
        mCtx = ctx;
        mHost = host;
        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        mMedTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        setBackgroundColor(Color.TRANSPARENT);
        setVisibility(GONE);

        mInputRoot = buildInputView();
        mNearbyRoot = buildNearbyView();
        mResultsRoot = buildResultsView();
        mSavedRoot = buildSavedView();

        addView(mInputRoot, matchMatch());
        addView(mNearbyRoot, matchMatch());
        addView(mResultsRoot, matchMatch());
        addView(mSavedRoot, matchMatch());
    }

    public int getMode() {
        return mMode;
    }

    public boolean isShowing() {
        return mMode != MODE_NONE && getVisibility() == VISIBLE;
    }

    public void openSearchInput() {
        mAnchorName = "";
        mAnchorLat = 0.0;
        mAnchorLng = 0.0;
        if (mKeyboard != null) mKeyboard.clear();
        if (mSearchTextView != null) {
            mSearchTextView.setText("검색어를 입력하십시오.");
            mSearchTextView.setTextColor(0xFF7B8794);
        }
        rebuildGuideOrMatches("");
        showMode(MODE_INPUT);
    }

    public void openNearbyGrid(String anchorName, double anchorLat, double anchorLng) {
        mAnchorName = anchorName != null ? anchorName.trim() : "";
        mAnchorLat = anchorLat;
        mAnchorLng = anchorLng;
        if (mNearbyAnchorView != null) {
            if (!mAnchorName.isEmpty()) {
                mNearbyAnchorView.setText("선택지 주변 검색 · " + mAnchorName);
                mNearbyAnchorView.setVisibility(VISIBLE);
            } else {
                mNearbyAnchorView.setVisibility(GONE);
            }
        }
        showMode(MODE_NEARBY);
    }

    public void openRecentList() {
        populateSavedOrRecent(true);
        showMode(MODE_RECENT);
    }

    public void openSavedList() {
        populateSavedOrRecent(false);
        showMode(MODE_SAVED);
    }

    public void hide() {
        showMode(MODE_NONE);
    }

    public void handleBack() {
        if (mMode == MODE_RESULTS) {
            showMode(mIsGasMode ? MODE_NEARBY : MODE_INPUT);
        } else if (mMode == MODE_NEARBY || mMode == MODE_RECENT || mMode == MODE_SAVED) {
            showMode(MODE_INPUT);
        } else {
            hide();
            mHost.onCloseOverlay();
        }
    }

    public void onVoiceResult(String spoken) {
        if (spoken == null || spoken.trim().isEmpty()) return;
        String q = spoken.trim();
        if (mKeyboard != null) mKeyboard.setText(q);
        executeQuery(q, false);
    }

    public CcncSearchStore.PlaceItem getSelectedItem() {
        if (mSelectedIdx >= 0 && mSelectedIdx < mDisplayResults.size()) {
            return mDisplayResults.get(mSelectedIdx);
        }
        return null;
    }

    public void triggerDockSetDestination() {
        CcncSearchStore.PlaceItem it = getSelectedItem();
        if (it == null) return;
        CcncSearchStore.addRecent(mCtx, it);
        hide();
        mHost.onSetDestination(it);
    }

    public void triggerDockAddWaypoint() {
        CcncSearchStore.PlaceItem it = getSelectedItem();
        if (it == null) return;
        hide();
        mHost.onAddWaypoint(it);
    }

    public void triggerDockToggleSave() {
        CcncSearchStore.PlaceItem it = getSelectedItem();
        if (it == null) return;
        boolean saved = CcncSearchStore.toggleSaved(mCtx, it);
        Toast.makeText(mCtx, saved ? "등록 지점에 저장했습니다." : "등록 지점에서 삭제했습니다.", Toast.LENGTH_SHORT).show();
        mHost.onDockModeChanged(true, saved, true);
    }

    public void triggerDockSearchAround() {
        CcncSearchStore.PlaceItem it = getSelectedItem();
        if (it == null) return;
        openNearbyGrid(it.name, it.lat, it.lng);
    }

    public void onSearchPayloadFromHook(String json, long timeMs) {
        if (json == null || json.isEmpty() || timeMs < mSearchRequestedMs - 500L) return;
        try {
            JSONObject wrap = new JSONObject(json);
            JSONArray arr = wrap.optJSONArray("items");
            if (arr == null) return;
            List<CcncSearchStore.PlaceItem> parsed = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String name = o.optString("name", "").trim();
                if (name.isEmpty()) continue;
                String id = o.optString("id", "");
                double lat = o.optDouble("lat", 0.0);
                double lng = o.optDouble("lng", 0.0);
                String road = o.optString("road", o.optString("addr", "")).trim();
                if (road.isEmpty() && mAddrCache.containsKey(id)) road = mAddrCache.get(id);
                String tel = o.optString("tel", "").trim();
                String lbl = o.optString("label", "").trim();
                String brand = o.optString("brand", "");
                if (brand.isEmpty()) brand = detectBrandFromName(name);
                boolean isSelf = o.optBoolean("self", false) || name.contains("셀프");
                boolean isMin = o.optBoolean("minP", false) || lbl.contains("최저");

                int pGas = parsePrice(o.optString("gas", ""));
                int pPrem = parsePrice(o.optString("pgas", ""));
                int pDsl = parsePrice(o.optString("dsl", ""));
                int pLpg = parsePrice(o.optString("lpg", ""));
                if (pGas == 0) pGas = extractRegexPrice(PAT_GAS, lbl);
                if (pPrem == 0) pPrem = extractRegexPrice(PAT_PREM, lbl);
                if (pDsl == 0) pDsl = extractRegexPrice(PAT_DSL, lbl);
                if (pLpg == 0) pLpg = extractRegexPrice(PAT_LPG, lbl);

                parsed.add(new CcncSearchStore.PlaceItem(id, name, road, "", tel,
                        lat, lng, System.currentTimeMillis(),
                        pGas, pPrem, pDsl, pLpg, isSelf, isMin, brand));
            }
            mMain.post(() -> {
                if (parsed.isEmpty()) return;
                mRawResults.clear();
                mRawResults.addAll(parsed);
                if (mMode == MODE_RESULTS) {
                    applySortAndRenderResults();
                    resolveMissingAddressesAsync(parsed);
                }
            });
        } catch (Throwable ignored) {}
    }

    public void destroy() {
        mGeoExec.shutdownNow();
    }

    private void showMode(int mode) {
        mMode = mode;
        setVisibility(mode == MODE_NONE ? GONE : VISIBLE);
        mInputRoot.setVisibility(mode == MODE_INPUT ? VISIBLE : GONE);
        mNearbyRoot.setVisibility(mode == MODE_NEARBY ? VISIBLE : GONE);
        mResultsRoot.setVisibility(mode == MODE_RESULTS ? VISIBLE : GONE);
        mSavedRoot.setVisibility((mode == MODE_RECENT || mode == MODE_SAVED) ? VISIBLE : GONE);

        CcncSearchStore.PlaceItem sel = getSelectedItem();
        boolean isSaved = sel != null && CcncSearchStore.isSaved(mCtx, sel);
        mHost.onDockModeChanged(mode == MODE_RESULTS, isSaved, sel != null);
    }

    private void executeQuery(String query, boolean isGas) {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) return;
        mActiveQuery = q;
        mIsGasMode = isGas || q.contains("주유소") || q.contains("LPG") || q.contains("충전소");
        mSortMode = mIsGasMode ? SORT_PRICE : SORT_DEFAULT;
        mGasFilterMode = 0;
        mSelectedIdx = 0;
        mExpandedIdx = -1;
        mRawResults.clear();
        mDisplayResults.clear();
        mSearchRequestedMs = System.currentTimeMillis();

        String finalQuery = (!mAnchorName.isEmpty() && !q.contains(mAnchorName))
                ? (mAnchorName + " " + q) : q;
        showMode(MODE_RESULTS);
        applySortAndRenderResults();
        mHost.onExecuteSearch(finalQuery, mAnchorLat, mAnchorLng);

        // Fallback timeout hint if no items arrive yet
        final long reqMs = mSearchRequestedMs;
        mMain.postDelayed(() -> {
            if (mMode == MODE_RESULTS && mSearchRequestedMs == reqMs && mRawResults.isEmpty() && mResEmptyView != null) {
                mResEmptyView.setText("네이버지도에서 결과를 불러오는 중...\n(표시되지 않으면 LSPosed 적용 여부를 확인하세요)");
            }
        }, 4500L);
    }

    // =========================================================================
    // SCREEN 1: INTEGRATED SEARCH + ccNC KEYBOARD
    // =========================================================================
    private View buildInputView() {
        LinearLayout root = new LinearLayout(mCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xEE182028);

        // Top search bar
        LinearLayout top = new LinearLayout(mCtx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(18), dp(10), dp(18), dp(6));

        FrameLayout micBtn = new FrameLayout(mCtx);
        micBtn.setBackground(roundBox(0x00000000, dp(20), 0));
        ImageView micIv = new ImageView(mCtx);
        micIv.setImageResource(R.drawable.ic_ccnc_mic);
        micIv.setColorFilter(0xFFE6ECF2);
        micBtn.addView(micIv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        micBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            mHost.onStartVoiceSearch();
        });
        top.addView(micBtn, new LinearLayout.LayoutParams(dp(40), dp(38)));

        LinearLayout inputBar = new LinearLayout(mCtx);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(dp(6), 0, dp(6), dp(4));

        ImageView sIv = new ImageView(mCtx);
        sIv.setImageResource(R.drawable.ic_ccnc_search);
        sIv.setColorFilter(0xFF7B8794);
        inputBar.addView(sIv, new LinearLayout.LayoutParams(dp(18), dp(18)));

        mSearchTextView = new TextView(mCtx);
        mSearchTextView.setText("검색어를 입력하십시오.");
        mSearchTextView.setTextColor(0xFF7B8794);
        mSearchTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        mSearchTextView.setTypeface(mLightTf);
        mSearchTextView.setSingleLine(true);
        mSearchTextView.setEllipsize(TextUtils.TruncateAt.START);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(10);
        inputBar.addView(mSearchTextView, stLp);

        FrameLayout clearBtn = new FrameLayout(mCtx);
        ImageView xIv = new ImageView(mCtx);
        xIv.setImageResource(R.drawable.ic_ccnc_close);
        xIv.setColorFilter(0xFFB5BFC9);
        clearBtn.addView(xIv, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        clearBtn.setBackground(roundBox(0x33FFFFFF, dp(11), 0));
        clearBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (mKeyboard != null) mKeyboard.clear();
        });
        inputBar.addView(clearBtn, new LinearLayout.LayoutParams(dp(22), dp(22)));

        LinearLayout inputWrap = new LinearLayout(mCtx);
        inputWrap.setOrientation(LinearLayout.VERTICAL);
        inputWrap.addView(inputBar, matchWrap());
        View underline = new View(mCtx);
        underline.setBackgroundColor(0x66DCE4EC);
        inputWrap.addView(underline, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout.LayoutParams iwLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.66f);
        iwLp.leftMargin = dp(8);
        top.addView(inputWrap, iwLp);

        TextView rightHdr = new TextView(mCtx);
        rightHdr.setText("내비게이션");
        rightHdr.setTextColor(0xFFEAF0F6);
        rightHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        rightHdr.setTypeface(mMedTf);
        LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.34f);
        rhLp.leftMargin = dp(20);
        top.addView(rightHdr, rhLp);
        root.addView(top, matchWrap());

        // Middle: Keyboard (66%) + Guide card (34%)
        LinearLayout mid = new LinearLayout(mCtx);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setPadding(dp(14), dp(4), dp(14), dp(8));

        mKeyboard = new CcncKeyboardView(mCtx, new CcncKeyboardView.Listener() {
            @Override
            public void onTextChanged(String text) {
                if (mSearchTextView != null) {
                    if (text == null || text.isEmpty()) {
                        mSearchTextView.setText("검색어를 입력하십시오.");
                        mSearchTextView.setTextColor(0xFF7B8794);
                    } else {
                        mSearchTextView.setText(text);
                        mSearchTextView.setTextColor(0xFFF2F6FA);
                    }
                }
                rebuildGuideOrMatches(text != null ? text : "");
            }

            @Override
            public void onSubmit(String text) {
                executeQuery(text, false);
            }

            @Override
            public void onGearClicked() {
                hide();
                mHost.onOpenNativeSearch();
            }
        });
        mid.addView(mKeyboard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.67f));

        ScrollView guideScroll = new ScrollView(mCtx);
        guideScroll.setBackground(roundBox(0xF0151C24, dp(6), 0x22FFFFFF));
        mGuideBody = new LinearLayout(mCtx);
        mGuideBody.setOrientation(LinearLayout.VERTICAL);
        mGuideBody.setPadding(dp(16), dp(16), dp(16), dp(16));
        guideScroll.addView(mGuideBody);

        LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.33f);
        gsLp.leftMargin = dp(12);
        mid.addView(guideScroll, gsLp);
        root.addView(mid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom strip: [<]  최근 목적지 | 주변 검색 | 등록 지점
        LinearLayout bBar = new LinearLayout(mCtx);
        bBar.setOrientation(LinearLayout.HORIZONTAL);
        bBar.setGravity(Gravity.CENTER_VERTICAL);
        bBar.setBackgroundColor(0xFF131920);
        bBar.setPadding(dp(4), 0, dp(16), 0);

        FrameLayout backBtn = new FrameLayout(mCtx);
        backBtn.setBackground(roundBox(0xFF26303B, dp(4), 0x1FFFFFFF));
        ImageView bkIv = new ImageView(mCtx);
        bkIv.setImageResource(R.drawable.ic_ccnc_back);
        bkIv.setColorFilter(0xFFE6ECF2);
        backBtn.addView(bkIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        backBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            hide();
            mHost.onCloseOverlay();
        });
        bBar.addView(backBtn, new LinearLayout.LayoutParams(dp(64), dp(40)));

        LinearLayout tabs = new LinearLayout(mCtx);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.addView(makeInputTab("최근 목적지", 0xFFD0D9E3, this::openRecentList), new LinearLayout.LayoutParams(0, dp(42), 1f));
        tabs.addView(makeDivider(), new LinearLayout.LayoutParams(dp(1), dp(18)));
        tabs.addView(makeInputTab("주변 검색", 0xFFF2F6FA, () -> openNearbyGrid("", 0, 0)), new LinearLayout.LayoutParams(0, dp(42), 1f));
        tabs.addView(makeDivider(), new LinearLayout.LayoutParams(dp(1), dp(18)));
        tabs.addView(makeInputTab("등록 지점", 0xFFD0D9E3, this::openSavedList), new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        tabsLp.leftMargin = dp(20);
        tabsLp.rightMargin = dp(64);
        bBar.addView(tabs, tabsLp);

        root.addView(bBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        rebuildGuideOrMatches("");
        return root;
    }

    private void rebuildGuideOrMatches(String query) {
        if (mGuideBody == null) return;
        mGuideBody.removeAllViews();
        String q = query != null ? query.trim().toLowerCase(Locale.KOREA) : "";
        if (!q.isEmpty()) {
            List<CcncSearchStore.PlaceItem> matches = new ArrayList<>();
            for (CcncSearchStore.PlaceItem p : CcncSearchStore.getSaved(mCtx)) {
                if (p.name.toLowerCase(Locale.KOREA).contains(q) || p.address.toLowerCase(Locale.KOREA).contains(q)) {
                    matches.add(p);
                }
            }
            for (CcncSearchStore.PlaceItem p : CcncSearchStore.getRecents(mCtx)) {
                if (p.name.toLowerCase(Locale.KOREA).contains(q)) {
                    matches.add(p);
                }
            }
            if (!matches.isEmpty()) {
                TextView hdr = new TextView(mCtx);
                hdr.setText("저장 · 최근 일치");
                hdr.setTextColor(0xFF40A4BC);
                hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                hdr.setTypeface(mMedTf);
                mGuideBody.addView(hdr, matchWrap());
                for (int i = 0; i < Math.min(5, matches.size()); i++) {
                    final CcncSearchStore.PlaceItem item = matches.get(i);
                    TextView tv = new TextView(mCtx);
                    tv.setText(item.name);
                    tv.setTextColor(0xFFF0F4F8);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    tv.setPadding(0, dp(10), 0, dp(10));
                    tv.setOnClickListener(v -> {
                        TouchBeep.play(mCtx);
                        hide();
                        mHost.onSetDestination(item);
                    });
                    mGuideBody.addView(tv, matchWrap());
                }
                return;
            }
        }
        addGuideItem("1. 명칭/상호 검색", "현대자동차/ㅎㄷㅈㄷㅊ");
        addGuideItem("2. 도로명/지번 주소", "원효로 74/원효로4가 114-38");
        addGuideItem("3. 전화번호", "0212345678/12345678");
    }

    private void addGuideItem(String title, String example) {
        TextView t = new TextView(mCtx);
        t.setText(title);
        t.setTextColor(0xFFF0F4F8);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        t.setTypeface(mMedTf);
        mGuideBody.addView(t, matchWrap());

        TextView ex = new TextView(mCtx);
        ex.setText(example);
        ex.setTextColor(0xFF7D8A99);
        ex.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams eLp = matchWrap();
        eLp.topMargin = dp(4);
        eLp.bottomMargin = dp(18);
        mGuideBody.addView(ex, eLp);
    }

    // =========================================================================
    // SCREEN 3: NEARBY POI 6x2 CATEGORY GRID
    // =========================================================================
    private View buildNearbyView() {
        LinearLayout root = new LinearLayout(mCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xF50A0F15);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout hdr = new LinearLayout(mCtx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        mNearbyAnchorView = new TextView(mCtx);
        mNearbyAnchorView.setTextColor(0xFF40A4BC);
        mNearbyAnchorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mNearbyAnchorView.setTypeface(mMedTf);
        mNearbyAnchorView.setVisibility(GONE);
        hdr.addView(mNearbyAnchorView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams hLp = matchWrap();
        hLp.bottomMargin = dp(8);
        root.addView(hdr, hLp);

        int gap = dp(8);
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 6; c++) {
                final int idx = r * 6 + c;
                FrameLayout tile = new FrameLayout(mCtx);
                tile.setBackground(roundBox(0xFF171E27, dp(6), 0x16FFFFFF));
                tile.setPadding(dp(14), dp(14), dp(12), dp(12));

                TextView lbl = new TextView(mCtx);
                lbl.setText(POI_TITLES[idx]);
                lbl.setTextColor(0xFFEAF0F6);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                lbl.setTypeface(mLightTf);
                tile.addView(lbl, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));

                CcncSearchIcons.CategoryIconView iv = new CcncSearchIcons.CategoryIconView(mCtx, idx, POI_COLORS[idx]);
                tile.addView(iv, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM | Gravity.END));

                tile.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    String q = (idx == 0 && mFuelType == FUEL_LPG) ? "LPG충전소" : POI_QUERIES[idx];
                    if (idx == 0) {
                        mGasTab = !mAnchorName.isEmpty() ? GAS_TAB_DEST : GAS_TAB_LOC;
                    }
                    executeQuery(q, idx == 0);
                });

                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) tLp.leftMargin = gap;
                row.addView(tile, tLp);
            }
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (r > 0) rLp.topMargin = gap;
            root.addView(row, rLp);
        }
        return root;
    }

    // =========================================================================
    // SCREENS 2 & 4: SEARCH RESULTS + GAS/LPG PRICE LIST PANEL
    // =========================================================================
    private View buildResultsView() {
        FrameLayout outer = new FrameLayout(mCtx);
        outer.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout panel = new LinearLayout(mCtx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundBox(0xF522303D, dp(6), 0x24FFFFFF));

        // Header row
        LinearLayout hdr = new LinearLayout(mCtx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(12), dp(10), dp(12), dp(8));

        FrameLayout backMini = new FrameLayout(mCtx);
        ImageView bmIv = new ImageView(mCtx);
        bmIv.setImageResource(R.drawable.ic_ccnc_back);
        bmIv.setColorFilter(0xFFDDE5EE);
        backMini.addView(bmIv, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        backMini.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            handleBack();
        });
        hdr.addView(backMini, new LinearLayout.LayoutParams(dp(26), dp(28)));

        mResTitleView = new TextView(mCtx);
        mResTitleView.setText("검색 결과");
        mResTitleView.setTextColor(0xFFF0F5FA);
        mResTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mResTitleView.setTypeface(mMedTf);
        mResTitleView.setSingleLine(true);
        mResTitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rtLp.leftMargin = dp(4);
        hdr.addView(mResTitleView, rtLp);

        mResFuelChip = new TextView(mCtx);
        mResFuelChip.setText("일반");
        mResFuelChip.setTextColor(0xFFEAF6F8);
        mResFuelChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mResFuelChip.setTypeface(mMedTf);
        mResFuelChip.setPadding(dp(7), dp(3), dp(7), dp(3));
        mResFuelChip.setBackground(roundBox(0xFF1D6E7D, dp(4), 0));
        mResFuelChip.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            mFuelType = (mFuelType + 1) % FUEL_LABELS.length;
            mResFuelChip.setText(FUEL_LABELS[mFuelType]);
            if (mFuelType == FUEL_LPG && !mActiveQuery.contains("LPG")) {
                executeQuery("LPG충전소", true);
            } else {
                applySortAndRenderResults();
            }
        });
        LinearLayout.LayoutParams fcLp = wrap();
        fcLp.rightMargin = dp(6);
        hdr.addView(mResFuelChip, fcLp);

        mResFilterBtn = new TextView(mCtx);
        TextView fbTv = (TextView) mResFilterBtn;
        fbTv.setText("필터: 전체");
        fbTv.setTextColor(0xFFD5E0EB);
        fbTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        fbTv.setPadding(dp(8), dp(4), dp(8), dp(4));
        fbTv.setBackground(roundBox(0xFF2D3C4B, dp(4), 0x30FFFFFF));
        fbTv.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            mGasFilterMode = (mGasFilterMode + 1) % 3;
            fbTv.setText(mGasFilterMode == 0 ? "필터: 전체" : (mGasFilterMode == 1 ? "셀프만" : "최저가만"));
            applySortAndRenderResults();
        });
        LinearLayout.LayoutParams fbLp = wrap();
        fbLp.rightMargin = dp(6);
        hdr.addView(mResFilterBtn, fbLp);

        mResSortBtn = new TextView(mCtx);
        mResSortBtn.setText("• 추천순");
        mResSortBtn.setTextColor(0xFFEAF0F6);
        mResSortBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mResSortBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        mResSortBtn.setBackground(roundBox(0xFF2C3B4A, dp(4), 0x38FFFFFF));
        mResSortBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (mIsGasMode) {
                mSortMode = (mSortMode == SORT_PRICE) ? SORT_DIST : SORT_PRICE;
            } else {
                mSortMode = (mSortMode == SORT_DEFAULT) ? SORT_DIST : SORT_DEFAULT;
            }
            applySortAndRenderResults();
        });
        hdr.addView(mResSortBtn, wrap());
        panel.addView(hdr, matchWrap());

        // Gas 3-tab strip: 경로 | 현 위치 ↻ | 목적지
        mGasTabsRow = new LinearLayout(mCtx);
        mGasTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        mGasTabsRow.setBackgroundColor(0xFF333B46);
        String[] gTabs = {"경로", "현 위치 ↻", "목적지"};
        for (int i = 0; i < 3; i++) {
            final int ti = i;
            LinearLayout tab = new LinearLayout(mCtx);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            TextView tv = new TextView(mCtx);
            tv.setText(gTabs[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dp(7), 0, dp(6));
            View ind = new View(mCtx);
            ind.setBackgroundColor(0xFF40A4BC);
            tab.addView(tv, matchWrap());
            tab.addView(ind, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
            tab.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                mGasTab = ti;
                String base = (mFuelType == FUEL_LPG) ? "LPG충전소" : "주유소";
                if (ti == GAS_TAB_DEST) {
                    String dn = mHost.getActiveDestinationName();
                    mAnchorName = (dn != null && !dn.isEmpty()) ? dn : "";
                    executeQuery(mAnchorName.isEmpty() ? base : (mAnchorName + " " + base), true);
                } else {
                    mAnchorName = "";
                    executeQuery(base, true);
                }
            });
            mGasTabViews[i] = tv;
            mGasTabInds[i] = ind;
            mGasTabsRow.addView(tab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        panel.addView(mGasTabsRow, matchWrap());

        View div = new View(mCtx);
        div.setBackgroundColor(0x1FFFFFFF);
        panel.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView sv = new ScrollView(mCtx);
        mResListBox = new LinearLayout(mCtx);
        mResListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(mResListBox);
        panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mResEmptyView = new TextView(mCtx);
        mResEmptyView.setText("검색 중...");
        mResEmptyView.setTextColor(0xFF9FB0C2);
        mResEmptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mResEmptyView.setGravity(Gravity.CENTER);
        mResEmptyView.setPadding(dp(16), dp(24), dp(16), dp(24));
        mResListBox.addView(mResEmptyView, matchWrap());

        FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(dp(420), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        pLp.leftMargin = dp(8);
        pLp.topMargin = dp(8);
        pLp.bottomMargin = dp(8);
        outer.addView(panel, pLp);
        return outer;
    }

    private void applySortAndRenderResults() {
        Location cur = mHost.getCurrentLocation();
        double refLat = mAnchorLat != 0.0 ? mAnchorLat : (cur != null ? cur.getLatitude() : 0.0);
        double refLng = mAnchorLng != 0.0 ? mAnchorLng : (cur != null ? cur.getLongitude() : 0.0);

        List<CcncSearchStore.PlaceItem> list = new ArrayList<>();
        int minPrice = Integer.MAX_VALUE;
        for (CcncSearchStore.PlaceItem it : mRawResults) {
            int p = it.priceForFuel(mFuelType);
            if (p > 0 && p < minPrice) minPrice = p;
        }
        for (CcncSearchStore.PlaceItem it : mRawResults) {
            if (mIsGasMode && mGasFilterMode == 1 && !it.isSelf) continue;
            if (mIsGasMode && mGasFilterMode == 2) {
                int p = it.priceForFuel(mFuelType);
                if (p <= 0 || p > minPrice) continue;
            }
            list.add(it);
        }

        if (mSortMode == SORT_DIST && refLat != 0.0) {
            Collections.sort(list, Comparator.comparingDouble(it -> calcDistMeters(refLat, refLng, it.lat, it.lng)));
        } else if (mSortMode == SORT_PRICE && mIsGasMode) {
            Collections.sort(list, (a, b) -> {
                int pa = a.priceForFuel(mFuelType);
                int pb = b.priceForFuel(mFuelType);
                if (pa <= 0 && pb <= 0) return 0;
                if (pa <= 0) return 1;
                if (pb <= 0) return -1;
                return Integer.compare(pa, pb);
            });
        }

        mDisplayResults.clear();
        mDisplayResults.addAll(list);
        if (mSelectedIdx >= mDisplayResults.size()) mSelectedIdx = 0;

        // Update header & tab states
        String titleBase = mIsGasMode ? "주유소/LPG충전소" : "검색 결과";
        mResTitleView.setText(titleBase + " (" + mDisplayResults.size() + ")");
        mResFuelChip.setVisibility(mIsGasMode ? VISIBLE : GONE);
        mResFuelChip.setText(FUEL_LABELS[mFuelType]);
        mResFilterBtn.setVisibility(mIsGasMode ? VISIBLE : GONE);
        mGasTabsRow.setVisibility(mIsGasMode ? VISIBLE : GONE);
        mResSortBtn.setText(mSortMode == SORT_PRICE ? "• 가격순" : (mSortMode == SORT_DIST ? "• 거리순" : "• 추천순"));
        for (int i = 0; i < 3; i++) {
            boolean on = (i == mGasTab);
            mGasTabViews[i].setTextColor(on ? 0xFFF0F5FA : 0xFF98A3B0);
            mGasTabInds[i].setVisibility(on ? VISIBLE : INVISIBLE);
        }

        mResListBox.removeAllViews();
        if (mDisplayResults.isEmpty()) {
            mResEmptyView.setText(mRawResults.isEmpty() ? "검색 중..." : "조건에 맞는 결과가 없습니다.");
            mResListBox.addView(mResEmptyView, matchWrap());
            mHost.onDockModeChanged(true, false, false);
            return;
        }

        for (int i = 0; i < mDisplayResults.size(); i++) {
            final int idx = i;
            final CcncSearchStore.PlaceItem item = mDisplayResults.get(i);
            final boolean sel = (i == mSelectedIdx);
            final int fuelPrice = mIsGasMode ? item.priceForFuel(mFuelType) : 0;
            final boolean isLowest = mIsGasMode && fuelPrice > 0 && fuelPrice == minPrice;

            LinearLayout rowWrap = new LinearLayout(mCtx);
            rowWrap.setOrientation(LinearLayout.VERTICAL);
            rowWrap.setBackgroundColor(sel ? 0x2240A4BC : Color.TRANSPARENT);

            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10));

            // Bearing arrow + distance column
            LinearLayout distCol = new LinearLayout(mCtx);
            distCol.setOrientation(LinearLayout.VERTICAL);
            distCol.setGravity(Gravity.CENTER);
            float distM = (refLat != 0.0 && item.hasCoords()) ? calcDistMeters(refLat, refLng, item.lat, item.lng) : -1f;
            float bearing = (refLat != 0.0 && item.hasCoords()) ? calcBearing(refLat, refLng, item.lat, item.lng) : 0f;
            CcncSearchIcons.BearingArrowView arrow = new CcncSearchIcons.BearingArrowView(mCtx);
            arrow.setArrow(bearing, sel ? 0xFF40A4BC : 0xFF8CCAE0);
            distCol.addView(arrow, new LinearLayout.LayoutParams(dp(16), dp(16)));
            TextView dTv = new TextView(mCtx);
            dTv.setText(distM >= 0 ? formatDist(distM) : "-");
            dTv.setTextColor(sel ? 0xFF40A4BC : 0xFF9FB0C2);
            dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            dTv.setGravity(Gravity.CENTER);
            distCol.addView(dTv, wrap());
            row.addView(distCol, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));

            // Brand / Place badge
            TextView badge = new TextView(mCtx);
            String bTxt = mIsGasMode ? shortBrand(item.brand) : "P";
            int bCol = mIsGasMode ? brandColor(item.brand) : 0xFFEAF0F6;
            int bTxtCol = mIsGasMode ? Color.WHITE : 0xFF22303D;
            badge.setText(bTxt);
            badge.setTextColor(bTxtCol);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, mIsGasMode ? 8.5f : 11f);
            badge.setTypeface(mMedTf);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(roundBox(bCol, dp(4), 0x22000000));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(26), dp(26));
            bLp.leftMargin = dp(4);
            bLp.rightMargin = dp(8);
            row.addView(badge, bLp);

            // Title + address
            LinearLayout infoCol = new LinearLayout(mCtx);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            TextView nTv = new TextView(mCtx);
            nTv.setText(item.name);
            nTv.setTextColor(sel ? 0xFF40A4BC : 0xFFEEF3F8);
            nTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            nTv.setTypeface(mMedTf);
            nTv.setSingleLine(true);
            nTv.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(nTv, matchWrap());

            TextView aTv = new TextView(mCtx);
            String addrText = !item.address.isEmpty() ? item.address
                    : (item.hasCoords() ? String.format(Locale.US, "%.4f, %.4f", item.lat, item.lng) : "");
            aTv.setText(addrText);
            aTv.setTextColor(sel ? 0xFF40A4BC : 0xFF8E9EAE);
            aTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            aTv.setSingleLine(true);
            aTv.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(aTv, matchWrap());
            row.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (mIsGasMode && fuelPrice > 0) {
                LinearLayout pCol = new LinearLayout(mCtx);
                pCol.setOrientation(LinearLayout.VERTICAL);
                pCol.setGravity(Gravity.END);
                TextView pTv = new TextView(mCtx);
                pTv.setText(String.format(Locale.US, "₩ %,d", fuelPrice));
                pTv.setTextColor(isLowest ? 0xFF40A4BC : 0xFFE6EEF6);
                pTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                pTv.setTypeface(mMedTf);
                pCol.addView(pTv, wrap());
                if (item.isSelf) {
                    TextView sf = new TextView(mCtx);
                    sf.setText("셀프");
                    sf.setTextColor(0xFF9FB0C2);
                    sf.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                    pCol.addView(sf, wrap());
                }
                LinearLayout.LayoutParams pcLp = wrap();
                pcLp.leftMargin = dp(6);
                row.addView(pCol, pcLp);
            } else {
                TextView chev = new TextView(mCtx);
                chev.setText(mExpandedIdx == idx ? "⌃" : "⌄");
                chev.setTextColor(0xFF9EB0C0);
                chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                chev.setPadding(dp(8), dp(2), dp(4), dp(2));
                chev.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    mExpandedIdx = (mExpandedIdx == idx) ? -1 : idx;
                    applySortAndRenderResults();
                });
                row.addView(chev, wrap());
            }

            row.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                mSelectedIdx = idx;
                applySortAndRenderResults();
            });
            rowWrap.addView(row, matchWrap());

            if (mExpandedIdx == idx) {
                TextView ext = new TextView(mCtx);
                String extra = (item.tel.isEmpty() ? "" : "전화: " + item.tel + "  ·  ")
                        + String.format(Locale.US, "좌표: %.5f, %.5f", item.lat, item.lng);
                ext.setText(extra);
                ext.setTextColor(0xFF9EB0C2);
                ext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                ext.setPadding(dp(58), 0, dp(12), dp(10));
                rowWrap.addView(ext, matchWrap());
            }

            View sep = new View(mCtx);
            sep.setBackgroundColor(0x18FFFFFF);
            rowWrap.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            mResListBox.addView(rowWrap, matchWrap());
        }

        CcncSearchStore.PlaceItem selItem = getSelectedItem();
        mHost.onDockModeChanged(true, selItem != null && CcncSearchStore.isSaved(mCtx, selItem), selItem != null);
    }

    // =========================================================================
    // SCREEN 5: RECENT DESTINATIONS / SAVED PLACES
    // =========================================================================
    private View buildSavedView() {
        LinearLayout root = new LinearLayout(mCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xF5141C25);
        root.setPadding(dp(18), dp(12), dp(18), dp(12));

        LinearLayout hdr = new LinearLayout(mCtx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout bk = new FrameLayout(mCtx);
        ImageView bkIv = new ImageView(mCtx);
        bkIv.setImageResource(R.drawable.ic_ccnc_back);
        bkIv.setColorFilter(0xFFE6ECF2);
        bk.addView(bkIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        bk.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            handleBack();
        });
        hdr.addView(bk, new LinearLayout.LayoutParams(dp(34), dp(34)));

        mSavedTitleView = new TextView(mCtx);
        mSavedTitleView.setTextColor(0xFFF0F5FA);
        mSavedTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mSavedTitleView.setTypeface(mMedTf);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(8);
        hdr.addView(mSavedTitleView, stLp);
        root.addView(hdr, matchWrap());

        ScrollView sv = new ScrollView(mCtx);
        mSavedListBox = new LinearLayout(mCtx);
        mSavedListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(mSavedListBox);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = dp(8);
        root.addView(sv, svLp);
        return root;
    }

    private void populateSavedOrRecent(boolean isRecent) {
        mSavedTitleView.setText(isRecent ? "최근 목적지" : "등록 지점");
        mSavedListBox.removeAllViews();
        List<CcncSearchStore.PlaceItem> items = isRecent
                ? CcncSearchStore.getRecents(mCtx) : CcncSearchStore.getSaved(mCtx);
        if (items.isEmpty()) {
            TextView emp = new TextView(mCtx);
            emp.setText(isRecent ? "최근 목적지 기록이 없습니다." : "등록된 지점이 없습니다.\n검색 결과에서 [위치 저장]을 눌러 추가하세요.");
            emp.setTextColor(0xFF8E9EAE);
            emp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emp.setGravity(Gravity.CENTER);
            emp.setPadding(dp(20), dp(40), dp(20), dp(40));
            mSavedListBox.addView(emp, matchWrap());
            return;
        }
        Location cur = mHost.getCurrentLocation();
        for (CcncSearchStore.PlaceItem item : items) {
            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(roundBox(0xFF1D2834, dp(6), 0x1AFFFFFF));
            row.setPadding(dp(14), dp(12), dp(12), dp(12));

            LinearLayout col = new LinearLayout(mCtx);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView nt = new TextView(mCtx);
            nt.setText(item.name);
            nt.setTextColor(0xFFF0F5FA);
            nt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            nt.setTypeface(mMedTf);
            col.addView(nt, matchWrap());
            String sub = item.address;
            if (cur != null && item.hasCoords()) {
                float d = calcDistMeters(cur.getLatitude(), cur.getLongitude(), item.lat, item.lng);
                sub = formatDist(d) + (sub.isEmpty() ? "" : "  ·  " + sub);
            }
            if (!sub.isEmpty()) {
                TextView at = new TextView(mCtx);
                at.setText(sub);
                at.setTextColor(0xFF93A3B3);
                at.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                col.addView(at, matchWrap());
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView del = new TextView(mCtx);
            del.setText("삭제");
            del.setTextColor(0xFF9FB0C2);
            del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            del.setPadding(dp(10), dp(6), dp(10), dp(6));
            del.setBackground(roundBox(0xFF2B3948, dp(5), 0x22FFFFFF));
            del.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                if (isRecent) CcncSearchStore.removeRecent(mCtx, item);
                else CcncSearchStore.removeSaved(mCtx, item);
                populateSavedOrRecent(isRecent);
            });
            row.addView(del, wrap());

            row.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                CcncSearchStore.addRecent(mCtx, item);
                hide();
                mHost.onSetDestination(item);
            });
            LinearLayout.LayoutParams rLp = matchWrap();
            rLp.bottomMargin = dp(6);
            mSavedListBox.addView(row, rLp);
        }
    }

    // =========================================================================
    // HELPERS (Geocoder address lookup, fuel regex, brand colors, bearing)
    // =========================================================================
    private void resolveMissingAddressesAsync(List<CcncSearchStore.PlaceItem> items) {
        if (!Geocoder.isPresent()) return;
        final List<CcncSearchStore.PlaceItem> copy = new ArrayList<>(items);
        mGeoExec.execute(() -> {
            Geocoder geo = new Geocoder(mCtx, Locale.KOREA);
            boolean updated = false;
            int looked = 0;
            for (CcncSearchStore.PlaceItem it : copy) {
                if (!it.address.isEmpty() || !it.hasCoords()) continue;
                if (mAddrCache.containsKey(it.id)) continue;
                if (looked >= 10) break;
                looked++;
                try {
                    @SuppressWarnings("deprecation")
                    List<Address> addrs = geo.getFromLocation(it.lat, it.lng, 1);
                    if (addrs != null && !addrs.isEmpty()) {
                        String line = addrs.get(0).getAddressLine(0);
                        if (line != null) {
                            line = line.replaceFirst("^대한민국\\s+", "").trim();
                            mAddrCache.put(it.id, line);
                            updated = true;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (updated) {
                mMain.post(() -> {
                    for (int i = 0; i < mRawResults.size(); i++) {
                        CcncSearchStore.PlaceItem p = mRawResults.get(i);
                        if (p.address.isEmpty() && mAddrCache.containsKey(p.id)) {
                            mRawResults.set(i, new CcncSearchStore.PlaceItem(
                                    p.id, p.name, mAddrCache.get(p.id), p.category, p.tel,
                                    p.lat, p.lng, p.savedMs,
                                    p.priceGasoline, p.pricePremium, p.priceDiesel, p.priceLpg,
                                    p.isSelf, p.isMinPrice, p.brand));
                        }
                    }
                    if (mMode == MODE_RESULTS) applySortAndRenderResults();
                });
            }
        });
    }

    private static int parsePrice(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int extractRegexPrice(Pattern p, String txt) {
        if (txt == null || txt.isEmpty()) return 0;
        Matcher m = p.matcher(txt);
        return m.find() ? parsePrice(m.group(1)) : 0;
    }

    private static String detectBrandFromName(String name) {
        String u = name.toUpperCase(Locale.US);
        if (u.contains("SK")) return "SK";
        if (u.contains("GS")) return "GS";
        if (u.contains("S-OIL") || u.contains("SOIL") || name.contains("에쓰오일")) return "S-OIL";
        if (u.contains("HD") || name.contains("현대오일") || name.contains("오일뱅크")) return "HD";
        if (u.contains("NH") || name.contains("농협")) return "NH";
        if (name.contains("알뜰")) return "알뜰";
        if (u.contains("E1")) return "E1";
        if (u.contains("LPG") || name.contains("충전")) return "LPG";
        return "";
    }

    private static String shortBrand(String b) {
        if (b == null || b.isEmpty()) return "주유";
        if (b.equals("S-OIL")) return "S";
        if (b.length() > 2) return b.substring(0, 2);
        return b;
    }

    private static int brandColor(String b) {
        if ("SK".equals(b)) return 0xFFD71920;
        if ("GS".equals(b)) return 0xFF009B72;
        if ("S-OIL".equals(b)) return 0xFFD4A000;
        if ("HD".equals(b)) return 0xFF005BAC;
        if ("NH".equals(b)) return 0xFF008B45;
        if ("알뜰".equals(b)) return 0xFFE66000;
        if ("E1".equals(b) || "LPG".equals(b)) return 0xFF1A96B8;
        return 0xFF475666;
    }

    private static float calcDistMeters(double lat1, double lng1, double lat2, double lng2) {
        float[] out = new float[1];
        Location.distanceBetween(lat1, lng1, lat2, lng2, out);
        return out[0];
    }

    private static float calcBearing(double lat1, double lng1, double lat2, double lng2) {
        float[] out = new float[2];
        Location.distanceBetween(lat1, lng1, lat2, lng2, out);
        return out[1];
    }

    private static String formatDist(float m) {
        if (m >= 1000f) return String.format(Locale.US, "%.1f km", m / 1000f);
        return Math.round(m) + " m";
    }

    private TextView makeInputTab(String label, int color, Runnable onTap) {
        TextView tv = new TextView(mCtx);
        tv.setText(label);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setGravity(Gravity.CENTER);
        tv.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            onTap.run();
        });
        return tv;
    }

    private View makeDivider() {
        View d = new View(mCtx);
        d.setBackgroundColor(0x33FFFFFF);
        return d;
    }

    private GradientDrawable roundBox(int fill, int r, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(r);
        if (stroke != 0) d.setStroke(1, stroke);
        return d;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private FrameLayout.LayoutParams matchMatch() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * mCtx.getResources().getDisplayMetrics().density);
    }
}
