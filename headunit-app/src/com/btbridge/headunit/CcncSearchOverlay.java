package com.btbridge.headunit;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
    private final AtomicInteger mSuggestGen = new AtomicInteger(0);
    private Runnable mSuggestRunnable;
    private String mLastSuggestQuery = "";
    private final List<CcncSearchStore.PlaceItem> mLastGeoSuggestions = new ArrayList<>();
    private boolean mGeoLoading = false;
    private static final char[] CHOSUNG = {
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ',
            'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    };
    private static final String[] COMMON_KEYWORDS = {
            "주유소", "LPG충전소", "전기차 충전소", "주차장", "공영주차장",
            "카페", "음식점", "맛집", "편의점", "마트", "대형마트",
            "병원", "응급실", "약국", "은행", "세차장", "정비소", "타이어",
            "패스트푸드", "휴게소", "기차역", "터미널", "공항", "백화점",
            "호텔", "공원", "시청", "구청", "경찰서", "우체국", "학교",
            "스타벅스", "투썸플레이스", "메가커피", "이디야", "컴포즈커피",
            "맥도날드", "버거킹", "롯데리아", "올리브영", "다이소",
            "이마트", "홈플러스", "롯데마트", "코스트코", "GS25", "CU", "세븐일레븐",
            "현대모터스튜디오", "블루핸즈", "오토큐", "현대자동차", "기아"
    };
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
    private TextView mNearbyClockTime;
    private TextView mNearbyClockAmPm;
    private final SimpleDateFormat mTimeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat mAmPmFmt = new SimpleDateFormat("a", Locale.US);

    // Results panel views
    private View mResultsRoot;
    private TextView mResTitleView;
    private TextView mResFuelChip;
    private View mResFilterBtn;
    private TextView mResSortBtn;
    private View mResSortDot1;
    private View mResSortDot2;
    private LinearLayout mGasTabsRow;
    private final TextView[] mGasTabViews = new TextView[3];
    private final View[] mGasTabInds = new View[3];
    private LinearLayout mResListBox;
    private TextView mResEmptyView;

    // Recent / Saved list views
    private static final int ROLE_NONE = 0;
    private static final int ROLE_HOME = 1;
    private static final int ROLE_OFFICE = 2;
    private View mSavedRoot;
    private TextView mSavedTitleView;
    private TextView mSavedSortPill;
    private TextView mSavedAddBtn;
    private LinearLayout mSavedTabsRow;
    private LinearLayout mSavedListBox;
    private boolean mSavedIsRecent = true;
    private int mSavedTabIdx = 1;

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

    public void updateClock() {
        Date now = new Date();
        if (mNearbyClockTime != null) mNearbyClockTime.setText(mTimeFmt.format(now));
        if (mNearbyClockAmPm != null) mNearbyClockAmPm.setText(mAmPmFmt.format(now));
    }

    public void openNearbyGrid(String anchorName, double anchorLat, double anchorLng) {
        mAnchorName = anchorName != null ? anchorName.trim() : "";
        mAnchorLat = anchorLat;
        mAnchorLng = anchorLng;
        updateClock();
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
        showSaveTargetDialog(it);
    }

    private void showSaveTargetDialog(final CcncSearchStore.PlaceItem item) {
        final CcncSearchStore.PlaceItem curHome = CcncSearchStore.getHome(mCtx);
        final CcncSearchStore.PlaceItem curOffice = CcncSearchStore.getOffice(mCtx);
        final boolean isHome = CcncSearchStore.samePlace(curHome, item);
        final boolean isOffice = CcncSearchStore.samePlace(curOffice, item);
        final boolean isFav = CcncSearchStore.isSaved(mCtx, item);

        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBox(0xFF1E252F, dp(14), 0x33FFFFFF));
        box.setPadding(dp(18), dp(14), dp(18), dp(14));

        TextView title = new TextView(mCtx);
        title.setText("위치 저장");
        title.setTextColor(0xFFF1F5F8);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(mMedTf);
        box.addView(title, matchWrap());

        TextView placeName = new TextView(mCtx);
        placeName.setText(item.name);
        placeName.setTextColor(0xFF56C9EE);
        placeName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        placeName.setTypeface(mMedTf);
        placeName.setSingleLine(true);
        placeName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams pnLp = matchWrap();
        pnLp.topMargin = dp(6);
        box.addView(placeName, pnLp);

        if (!item.address.isEmpty()) {
            TextView placeAddr = new TextView(mCtx);
            placeAddr.setText(item.address);
            placeAddr.setTextColor(0xFF99A5B2);
            placeAddr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            placeAddr.setSingleLine(true);
            placeAddr.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams paLp = matchWrap();
            paLp.topMargin = dp(1);
            box.addView(placeAddr, paLp);
        }

        final AlertDialog dlg = new AlertDialog.Builder(mCtx).setView(box).create();

        // 1) 우리집
        String homeSub = isHome ? "이미 우리집으로 지정됨 · 탭하면 해제"
                : (curHome != null ? ("현재: " + curHome.name + " · 탭하면 변경") : "홈 화면 [우리집] 버튼에 연결");
        View homeCard = makeSaveChoiceCard(
                R.drawable.ic_ccnc_nav_home, "우리집", homeSub,
                isHome ? "해제" : (curHome != null ? "변경" : "지정"),
                isHome, false,
                () -> {
                    if (isHome) {
                        CcncSearchStore.clearHome(mCtx);
                        Toast.makeText(mCtx, "우리집 지정을 해제했습니다.", Toast.LENGTH_SHORT).show();
                    } else {
                        CcncSearchStore.PlaceItem p = new CcncSearchStore.PlaceItem(
                                item.id, item.name, item.address,
                                item.category.isEmpty() ? "집" : item.category,
                                item.tel, item.lat, item.lng, System.currentTimeMillis());
                        CcncSearchStore.setHome(mCtx, p);
                        Toast.makeText(mCtx, "우리집으로 지정했습니다: " + item.name, Toast.LENGTH_SHORT).show();
                    }
                    mHost.onDockModeChanged(true, CcncSearchStore.isSavedAnywhere(mCtx, item), true);
                    dlg.dismiss();
                });
        LinearLayout.LayoutParams hcLp = matchWrap();
        hcLp.topMargin = dp(12);
        box.addView(homeCard, hcLp);

        // 2) 사무실
        String officeSub = isOffice ? "이미 사무실로 지정됨 · 탭하면 해제"
                : (curOffice != null ? ("현재: " + curOffice.name + " · 탭하면 변경") : "홈 화면 [사무실] 버튼에 연결");
        View officeCard = makeSaveChoiceCard(
                R.drawable.ic_ccnc_nav_office, "사무실", officeSub,
                isOffice ? "해제" : (curOffice != null ? "변경" : "지정"),
                isOffice, false,
                () -> {
                    if (isOffice) {
                        CcncSearchStore.clearOffice(mCtx);
                        Toast.makeText(mCtx, "사무실 지정을 해제했습니다.", Toast.LENGTH_SHORT).show();
                    } else {
                        CcncSearchStore.PlaceItem p = new CcncSearchStore.PlaceItem(
                                item.id, item.name, item.address,
                                item.category.isEmpty() ? "사무실" : item.category,
                                item.tel, item.lat, item.lng, System.currentTimeMillis());
                        CcncSearchStore.setOffice(mCtx, p);
                        Toast.makeText(mCtx, "사무실로 지정했습니다: " + item.name, Toast.LENGTH_SHORT).show();
                    }
                    mHost.onDockModeChanged(true, CcncSearchStore.isSavedAnywhere(mCtx, item), true);
                    dlg.dismiss();
                });
        LinearLayout.LayoutParams ocLp = matchWrap();
        ocLp.topMargin = dp(8);
        box.addView(officeCard, ocLp);

        // 3) 즐겨찾기 (등록 지점)
        String favSub = isFav ? "이미 즐겨찾기에 저장됨 · 탭하면 삭제" : "등록 지점 즐겨찾기 목록에 저장";
        View favCard = makeSaveChoiceCard(
                R.drawable.ic_ccnc_home, "즐겨찾기", favSub,
                isFav ? "삭제" : "저장",
                isFav, true,
                () -> {
                    boolean added = CcncSearchStore.toggleSaved(mCtx, item);
                    Toast.makeText(mCtx, added ? "즐겨찾기에 저장했습니다." : "즐겨찾기에서 삭제했습니다.",
                            Toast.LENGTH_SHORT).show();
                    mHost.onDockModeChanged(true, CcncSearchStore.isSavedAnywhere(mCtx, item), true);
                    dlg.dismiss();
                });
        LinearLayout.LayoutParams fcLp = matchWrap();
        fcLp.topMargin = dp(8);
        box.addView(favCard, fcLp);

        Button closeBtn = makeDialogBtn("닫기", 0xFF232B34, 0xFF9EB0C2, 0x26FFFFFF);
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        cbLp.topMargin = dp(12);
        box.addView(closeBtn, cbLp);

        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            int maxW = Math.max(dp(320), mCtx.getResources().getDisplayMetrics().widthPixels - dp(40));
            dlg.getWindow().setLayout(Math.min(dp(460), maxW), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private View makeSaveChoiceCard(int iconRes, String label, String sub, String actionText,
                                    boolean active, boolean isFavAccent, Runnable onClick) {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(12), dp(10));

        int bg = active ? 0xFF102A20 : 0xFF141B23;
        int stroke = active ? 0xFF2A8A62 : 0x22FFFFFF;
        GradientDrawable norm = roundBox(bg, dp(10), stroke);
        GradientDrawable press = roundBox(0xFF1E3240, dp(10), 0xFF32AFDC);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, press);
        sld.addState(new int[]{}, norm);
        row.setBackground(sld);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            onClick.run();
        });

        FrameLayout icWrap = new FrameLayout(mCtx);
        icWrap.setBackground(roundBox(
                active ? 0xFF174533 : (isFavAccent ? 0xFF142B35 : 0xFF212B36),
                dp(18), Color.TRANSPARENT));
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(iconRes);
        iv.setColorFilter(active ? 0xFF69E2AF : (isFavAccent ? 0xFF56C9EE : 0xFFE6EDF3));
        icWrap.addView(iv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams iwLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        iwLp.rightMargin = dp(12);
        row.addView(icWrap, iwLp);

        LinearLayout tx = new LinearLayout(mCtx);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView nm = new TextView(mCtx);
        nm.setText(label);
        nm.setTextColor(active ? 0xFF7CE8B9 : 0xFFF1F5F8);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        nm.setTypeface(mMedTf);
        tx.addView(nm, matchWrap());

        TextView sb = new TextView(mCtx);
        sb.setText(sub);
        sb.setTextColor(0xFF99A5B2);
        sb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sb.setSingleLine(true);
        sb.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sbLp = matchWrap();
        sbLp.topMargin = dp(1);
        tx.addView(sb, sbLp);
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = new TextView(mCtx);
        pill.setText(actionText);
        pill.setTextColor(active ? 0xFFFF9A9A : 0xFF56C9EE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pill.setTypeface(mMedTf);
        pill.setPadding(dp(10), dp(5), dp(10), dp(5));
        pill.setBackground(roundBox(
                active ? 0xFF3A1A1E : 0xFF142B35,
                dp(6),
                active ? 0xFFCF5858 : 0xFF32AFDC));
        LinearLayout.LayoutParams pLp = wrap();
        pLp.leftMargin = dp(10);
        row.addView(pill, pLp);

        return row;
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
        if (mSuggestRunnable != null) {
            mMain.removeCallbacks(mSuggestRunnable);
            mSuggestRunnable = null;
        }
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
        boolean isSaved = sel != null && CcncSearchStore.isSavedAnywhere(mCtx, sel);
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
        root.setBackgroundColor(0xF711171F);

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

        FrameLayout guideWrap = new FrameLayout(mCtx);
        ScrollView guideScroll = new ScrollView(mCtx);
        guideScroll.setBackground(roundBox(0xFF141B23, dp(6), 0x1AFFFFFF));
        mGuideBody = new LinearLayout(mCtx);
        mGuideBody.setOrientation(LinearLayout.VERTICAL);
        mGuideBody.setPadding(dp(18), dp(18), dp(18), dp(14));
        guideScroll.addView(mGuideBody);
        guideWrap.addView(guideScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.33f);
        gsLp.leftMargin = dp(12);
        mid.addView(guideWrap, gsLp);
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
        String raw = query != null ? query.trim() : "";
        if (mSuggestRunnable != null) {
            mMain.removeCallbacks(mSuggestRunnable);
            mSuggestRunnable = null;
        }

        if (raw.isEmpty()) {
            mSuggestGen.incrementAndGet();
            mLastSuggestQuery = "";
            mLastGeoSuggestions.clear();
            mGeoLoading = false;
            mGuideBody.setPadding(dp(18), dp(18), dp(18), dp(14));
            mGuideBody.removeAllViews();
            addGuideItem("1. 명칭/상호 검색", "현대자동차/ㅎㄷㅈㄷㅊ");
            addGuideItem("2. 도로명/지번 주소", "원효로 74/원효로4가 114-38");
            addGuideItem("3. 전화번호", "0212345678/12345678");
            return;
        }

        if (!raw.equals(mLastSuggestQuery)) {
            mLastSuggestQuery = raw;
            mLastGeoSuggestions.clear();
            final int gen = mSuggestGen.incrementAndGet();
            if (Geocoder.isPresent() && raw.length() >= 2 && !isPureChosung(raw)) {
                mGeoLoading = true;
                final String qForGeo = raw;
                mSuggestRunnable = () -> fetchOnlineAddressSuggestions(qForGeo, gen);
                mMain.postDelayed(mSuggestRunnable, 260L);
            } else {
                mGeoLoading = false;
            }
        }
        renderSuggestionPanel(raw);
    }

    private void fetchOnlineAddressSuggestions(final String q, final int gen) {
        mGeoExec.execute(() -> {
            List<CcncSearchStore.PlaceItem> found = new ArrayList<>();
            try {
                Geocoder geo = new Geocoder(mCtx, Locale.KOREA);
                // Biased to South Korea bounding box
                List<Address> list = geo.getFromLocationName(q, 6, 33.0, 124.5, 38.7, 131.9);
                if (list == null || list.isEmpty()) {
                    list = geo.getFromLocationName(q, 5);
                }
                if (list != null) {
                    Location cur = mHost.getCurrentLocation();
                    List<String> seen = new ArrayList<>();
                    for (Address a : list) {
                        if (a == null) continue;
                        double lat = a.getLatitude();
                        double lng = a.getLongitude();
                        if (lat < 32.5 || lat > 39.0 || lng < 124.0 || lng > 132.5) continue;
                        String addr = a.getAddressLine(0);
                        if (addr == null) addr = "";
                        addr = addr.replaceFirst("^대한민국\\s*", "").trim();
                        String feature = a.getFeatureName();
                        if (feature == null) feature = "";
                        feature = feature.trim();
                        String title;
                        if (!feature.isEmpty() && !feature.matches("^\\d+(-\\d+)?$") && !addr.equals(feature)) {
                            title = feature;
                        } else if (!addr.isEmpty()) {
                            title = addr;
                        } else {
                            continue;
                        }
                        String dedup = title + "|" + addr;
                        if (seen.contains(dedup)) continue;
                        seen.add(dedup);
                        found.add(new CcncSearchStore.PlaceItem(
                                "geo:" + String.format(Locale.US, "%.4f,%.4f", lat, lng),
                                title, title.equals(addr) ? "" : addr,
                                "주소 추천", "", lat, lng, System.currentTimeMillis()));
                    }
                    if (cur != null && found.size() > 1) {
                        final double clat = cur.getLatitude();
                        final double clng = cur.getLongitude();
                        Collections.sort(found, (p1, p2) -> Float.compare(
                                calcDistMeters(clat, clng, p1.lat, p1.lng),
                                calcDistMeters(clat, clng, p2.lat, p2.lng)));
                    }
                }
            } catch (Throwable ignored) {}

            mMain.post(() -> {
                if (gen != mSuggestGen.get() || !isShowing() || mMode != MODE_INPUT) return;
                mGeoLoading = false;
                mLastGeoSuggestions.clear();
                mLastGeoSuggestions.addAll(found);
                renderSuggestionPanel(mLastSuggestQuery);
            });
        });
    }

    private void renderSuggestionPanel(final String raw) {
        if (mGuideBody == null) return;
        mGuideBody.setPadding(dp(12), dp(10), dp(12), dp(10));
        mGuideBody.removeAllViews();

        String qLower = raw.toLowerCase(Locale.KOREA);
        String qCho = extractChosung(qLower);
        boolean choMode = isPureChosung(raw);
        Location cur = mHost.getCurrentLocation();

        // 1) Collect local matches (Home / Office / Saved / Recents) with chosung support
        List<CcncSearchStore.PlaceItem> localPlaces = new ArrayList<>();
        List<Integer> localIcons = new ArrayList<>();
        List<String> localBadges = new ArrayList<>();
        List<String> seenKeys = new ArrayList<>();

        CcncSearchStore.PlaceItem home = CcncSearchStore.getHome(mCtx);
        if (home != null && matchesPlace(home, qLower, qCho, choMode, "우리집")) {
            localPlaces.add(home);
            localIcons.add(R.drawable.ic_ccnc_nav_home);
            localBadges.add("우리집");
            seenKeys.add(home.key());
        }
        CcncSearchStore.PlaceItem office = CcncSearchStore.getOffice(mCtx);
        if (office != null && !seenKeys.contains(office.key())
                && matchesPlace(office, qLower, qCho, choMode, "사무실")) {
            localPlaces.add(office);
            localIcons.add(R.drawable.ic_ccnc_nav_office);
            localBadges.add("사무실");
            seenKeys.add(office.key());
        }
        for (CcncSearchStore.PlaceItem p : CcncSearchStore.getSaved(mCtx)) {
            if (localPlaces.size() >= 5) break;
            if (!seenKeys.contains(p.key()) && matchesPlace(p, qLower, qCho, choMode, "")) {
                localPlaces.add(p);
                localIcons.add(R.drawable.ic_ccnc_home);
                localBadges.add("즐겨찾기");
                seenKeys.add(p.key());
            }
        }
        for (CcncSearchStore.PlaceItem p : CcncSearchStore.getRecents(mCtx)) {
            if (localPlaces.size() >= 5) break;
            if (!seenKeys.contains(p.key()) && matchesPlace(p, qLower, qCho, choMode, "")) {
                localPlaces.add(p);
                localIcons.add(R.drawable.ic_ccnc_flag);
                localBadges.add("최근");
                seenKeys.add(p.key());
            }
        }

        // 2) Match common Korean navigation keywords (substring + chosung)
        List<String> kwMatches = new ArrayList<>();
        for (String kw : COMMON_KEYWORDS) {
            if (kwMatches.size() >= 4) break;
            String kwLow = kw.toLowerCase(Locale.KOREA);
            if (kwLow.contains(qLower) || (choMode && extractChosung(kwLow).contains(qCho))) {
                kwMatches.add(kw);
            }
        }

        // Direct search action header pill at top
        LinearLayout searchNow = new LinearLayout(mCtx);
        searchNow.setOrientation(LinearLayout.HORIZONTAL);
        searchNow.setGravity(Gravity.CENTER_VERTICAL);
        searchNow.setPadding(dp(10), dp(8), dp(10), dp(8));
        searchNow.setBackground(roundBox(0xFF142B35, dp(6), 0x6632AFDC));
        ImageView sIv = new ImageView(mCtx);
        sIv.setImageResource(R.drawable.ic_ccnc_search);
        sIv.setColorFilter(0xFF56C9EE);
        searchNow.addView(sIv, new LinearLayout.LayoutParams(dp(14), dp(14)));
        TextView sTv = new TextView(mCtx);
        sTv.setText("\"" + raw + "\" 전체 검색");
        sTv.setTextColor(0xFF7FD2EE);
        sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sTv.setTypeface(mMedTf);
        sTv.setSingleLine(true);
        sTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(8);
        searchNow.addView(sTv, stLp);
        searchNow.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            executeQuery(raw, false);
        });
        LinearLayout.LayoutParams snLp = matchWrap();
        snLp.bottomMargin = dp(8);
        mGuideBody.addView(searchNow, snLp);

        // Render Recommended Keywords section
        if (!kwMatches.isEmpty()) {
            addSuggestSectionHeader("추천 검색어");
            for (final String kw : kwMatches) {
                LinearLayout row = new LinearLayout(mCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(6), dp(7), dp(6), dp(7));
                row.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    if (mKeyboard != null) mKeyboard.setText(kw);
                    executeQuery(kw, false);
                });
                ImageView iv = new ImageView(mCtx);
                iv.setImageResource(R.drawable.ic_ccnc_search);
                iv.setColorFilter(0xFF8FA3B5);
                row.addView(iv, new LinearLayout.LayoutParams(dp(14), dp(14)));
                TextView tv = new TextView(mCtx);
                tv.setText(highlightQuery(kw, raw, choMode));
                tv.setTextColor(0xFFEAF0F6);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tvLp.leftMargin = dp(9);
                row.addView(tv, tvLp);
                TextView go = new TextView(mCtx);
                go.setText("검색");
                go.setTextColor(0xFF7D93A6);
                go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                row.addView(go, wrap());
                mGuideBody.addView(row, matchWrap());
                addSuggestDivider();
            }
        }

        // Render Local Saved / Recent / Home / Office section
        if (!localPlaces.isEmpty()) {
            addSuggestSectionHeader("저장 · 최근 일치");
            for (int i = 0; i < localPlaces.size(); i++) {
                final CcncSearchStore.PlaceItem item = localPlaces.get(i);
                addSuggestPlaceRow(item, localIcons.get(i), localBadges.get(i), raw, choMode, cur, true);
            }
        }

        // Render Live Online Address Suggestions (Geocoder)
        if (mGeoLoading) {
            addSuggestSectionHeader("실시간 주소 추천");
            TextView loading = new TextView(mCtx);
            loading.setText("추천 주소를 찾는 중...");
            loading.setTextColor(0xFF7F93A6);
            loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            loading.setPadding(dp(6), dp(8), dp(6), dp(8));
            mGuideBody.addView(loading, matchWrap());
        } else if (!mLastGeoSuggestions.isEmpty()) {
            addSuggestSectionHeader("추천 주소 · 장소");
            for (int i = 0; i < Math.min(5, mLastGeoSuggestions.size()); i++) {
                final CcncSearchStore.PlaceItem item = mLastGeoSuggestions.get(i);
                addSuggestPlaceRow(item, R.drawable.ic_ccnc_locate, "주소", raw, choMode, cur, false);
            }
        } else if (kwMatches.isEmpty() && localPlaces.isEmpty()) {
            TextView empty = new TextView(mCtx);
            empty.setText(choMode
                    ? "초성 일치 항목이 없습니다.\n위 [전체 검색]을 눌러 네이버지도에서 찾으세요."
                    : "일치하는 추천이 없습니다.\n위 [전체 검색]을 눌러 네이버지도에서 찾으세요.");
            empty.setTextColor(0xFF7D8A99);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            empty.setPadding(dp(6), dp(12), dp(6), dp(12));
            mGuideBody.addView(empty, matchWrap());
        }
    }

    private void addSuggestSectionHeader(String text) {
        TextView hdr = new TextView(mCtx);
        hdr.setText(text);
        hdr.setTextColor(0xFF40B4DA);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        hdr.setTypeface(mMedTf);
        hdr.setPadding(dp(4), dp(7), dp(4), dp(3));
        mGuideBody.addView(hdr, matchWrap());
    }

    private void addSuggestPlaceRow(final CcncSearchStore.PlaceItem item, int iconRes,
                                    String badge, String raw, boolean choMode,
                                    Location cur, boolean isLocal) {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(7), dp(4), dp(7));
        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (isLocal || item.hasCoords()) {
                CcncSearchStore.addRecent(mCtx, item);
                hide();
                mHost.onSetDestination(item);
            } else {
                if (mKeyboard != null) mKeyboard.setText(item.name);
                executeQuery(item.name, false);
            }
        });

        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(iconRes);
        iv.setColorFilter(("우리집".equals(badge) || "사무실".equals(badge)) ? 0xFF56D4A0 : 0xFF40B4DA);
        row.addView(iv, new LinearLayout.LayoutParams(dp(15), dp(15)));

        LinearLayout col = new LinearLayout(mCtx);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView nm = new TextView(mCtx);
        nm.setText(highlightQuery(item.name, raw, choMode));
        nm.setTextColor(0xFFF0F4F8);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(nm, matchWrap());

        String sub = item.address;
        if (cur != null && item.hasCoords()) {
            String dist = formatDist(calcDistMeters(cur.getLatitude(), cur.getLongitude(), item.lat, item.lng));
            sub = sub.isEmpty() ? dist : (dist + " · " + sub);
        }
        if (!sub.isEmpty()) {
            TextView ad = new TextView(mCtx);
            ad.setText(sub);
            ad.setTextColor(0xFF8C9BA9);
            ad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            ad.setSingleLine(true);
            ad.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(ad, matchWrap());
        }
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.leftMargin = dp(8);
        cLp.rightMargin = dp(6);
        row.addView(col, cLp);

        TextView bTv = new TextView(mCtx);
        bTv.setText(badge);
        bTv.setTextColor(("우리집".equals(badge) || "사무실".equals(badge)) ? 0xFF69E2AF : 0xFF9CB0C2);
        bTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        bTv.setPadding(dp(6), dp(2), dp(6), dp(2));
        bTv.setBackground(roundBox(
                ("우리집".equals(badge) || "사무실".equals(badge)) ? 0xFF102A20 : 0xFF202B36,
                dp(4), 0x1EFFFFFF));
        row.addView(bTv, wrap());

        mGuideBody.addView(row, matchWrap());
        addSuggestDivider();
    }

    private void addSuggestDivider() {
        View d = new View(mCtx);
        d.setBackgroundColor(0x14FFFFFF);
        mGuideBody.addView(d, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private static boolean matchesPlace(CcncSearchStore.PlaceItem p, String qLower, String qCho,
                                        boolean choMode, String extraAlias) {
        if (p == null) return false;
        String n = p.name.toLowerCase(Locale.KOREA);
        String a = p.address.toLowerCase(Locale.KOREA);
        String c = p.category.toLowerCase(Locale.KOREA);
        String e = extraAlias.toLowerCase(Locale.KOREA);
        if (n.contains(qLower) || a.contains(qLower) || c.contains(qLower) || (!e.isEmpty() && e.contains(qLower))) {
            return true;
        }
        if (choMode && !qCho.isEmpty()) {
            return extractChosung(n).contains(qCho)
                    || extractChosung(a).contains(qCho)
                    || (!e.isEmpty() && extractChosung(e).contains(qCho));
        }
        return false;
    }

    private static boolean isPureChosung(String s) {
        if (s == null || s.isEmpty()) return false;
        boolean hasCho = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == ' ') continue;
            if (ch >= 0x3131 && ch <= 0x314E) hasCho = true;
            else return false;
        }
        return hasCho;
    }

    private static String extractChosung(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0xAC00 && ch <= 0xD7A3) {
                sb.append(CHOSUNG[(ch - 0xAC00) / 588]);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static CharSequence highlightQuery(String text, String rawQuery, boolean choMode) {
        if (text == null || text.isEmpty() || rawQuery == null || rawQuery.isEmpty()) return text;
        int start = -1;
        int end = -1;
        String tLow = text.toLowerCase(Locale.KOREA);
        String qLow = rawQuery.toLowerCase(Locale.KOREA);
        int idx = tLow.indexOf(qLow);
        if (idx >= 0) {
            start = idx;
            end = idx + qLow.length();
        } else if (choMode) {
            String tCho = extractChosung(tLow);
            String qCho = extractChosung(qLow);
            int cIdx = tCho.indexOf(qCho);
            if (cIdx >= 0) {
                start = cIdx;
                end = Math.min(text.length(), cIdx + qCho.length());
            }
        }
        if (start >= 0 && end > start) {
            SpannableString ss = new SpannableString(text);
            ss.setSpan(new ForegroundColorSpan(0xFF56C9EE), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return ss;
        }
        return text;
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
        root.setBackgroundColor(0xFF000000);
        root.setPadding(dp(24), dp(8), dp(24), dp(62));

        // Top band matches Hyundai ccNC official D-map_search_category.png:
        // No title header on default nearby search; only right-aligned clock (and optional anchor chip).
        FrameLayout hdr = new FrameLayout(mCtx);
        mNearbyAnchorView = new TextView(mCtx);
        mNearbyAnchorView.setTextColor(0xFF32AFDC);
        mNearbyAnchorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mNearbyAnchorView.setTypeface(mMedTf);
        mNearbyAnchorView.setVisibility(GONE);
        hdr.addView(mNearbyAnchorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout clkRow = new LinearLayout(mCtx);
        clkRow.setOrientation(LinearLayout.HORIZONTAL);
        clkRow.setGravity(Gravity.BOTTOM);
        mNearbyClockTime = new TextView(mCtx);
        mNearbyClockTime.setTextColor(0xFFEAF0F6);
        mNearbyClockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        mNearbyClockTime.setTypeface(mLightTf);
        mNearbyClockTime.setFontFeatureSettings("tnum");
        mNearbyClockAmPm = new TextView(mCtx);
        mNearbyClockAmPm.setTextColor(0xFFA8B3C0);
        mNearbyClockAmPm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mNearbyClockAmPm.setTypeface(mLightTf);
        clkRow.addView(mNearbyClockTime, wrap());
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(3);
        clkRow.addView(mNearbyClockAmPm, apLp);
        hdr.addView(clkRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL));
        updateClock();

        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        hLp.bottomMargin = dp(8);
        root.addView(hdr, hLp);

        int gap = dp(10);
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 6; c++) {
                final int idx = r * 6 + c;
                FrameLayout tile = new FrameLayout(mCtx);
                tile.setBackground(roundBox(0xFF0F181E, dp(6), 0));
                tile.setPadding(dp(16), dp(16), dp(14), dp(14));

                TextView lbl = new TextView(mCtx);
                lbl.setText(POI_TITLES[idx]);
                lbl.setTextColor(0xFFEAF0F6);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
                lbl.setTypeface(mLightTf);
                tile.addView(lbl, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));

                CcncSearchIcons.CategoryIconView iv = new CcncSearchIcons.CategoryIconView(mCtx, idx, POI_COLORS[idx]);
                tile.addView(iv, new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM | Gravity.END));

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
        panel.setBackground(roundBox(0xF2263645, dp(8), 0x33A5B8C8));
        // Header row matched 1:1 to official Hyundai ccNC D-map_searchlist.png
        LinearLayout hdr = new LinearLayout(mCtx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(14), dp(13), dp(16), dp(12));

        FrameLayout backMini = new FrameLayout(mCtx);
        ImageView bmIv = new ImageView(mCtx);
        bmIv.setImageResource(R.drawable.ic_ccnc_back);
        bmIv.setColorFilter(0xFFDDE5EE);
        backMini.addView(bmIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        backMini.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            handleBack();
        });
        hdr.addView(backMini, new LinearLayout.LayoutParams(dp(30), dp(34)));

        mResTitleView = new TextView(mCtx);
        mResTitleView.setText("검색 결과");
        mResTitleView.setTextColor(0xFFF2F6FA);
        mResTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mResTitleView.setTypeface(mLightTf);
        mResTitleView.setSingleLine(true);
        mResTitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rtLp.leftMargin = dp(4);
        hdr.addView(mResTitleView, rtLp);

        mResFuelChip = new TextView(mCtx);
        mResFuelChip.setText("일반");
        mResFuelChip.setTextColor(0xFFFFFFFF);
        mResFuelChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mResFuelChip.setTypeface(mMedTf);
        mResFuelChip.setPadding(dp(9), dp(4), dp(9), dp(4));
        mResFuelChip.setBackground(roundBox(0xFF1E8FA3, dp(3), 0));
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
        fcLp.rightMargin = dp(8);
        hdr.addView(mResFuelChip, fcLp);

        // Funnel icon filter button (matching D-map_searchlist_select.png)
        FrameLayout fbBox = new FrameLayout(mCtx);
        fbBox.setBackground(roundBox(0xFF233240, dp(4), 0x664F6B82));
        final FunnelIconView funnelIv = new FunnelIconView(mCtx);
        fbBox.addView(funnelIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        fbBox.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            mGasFilterMode = (mGasFilterMode + 1) % 3;
            fbBox.setBackground(roundBox(mGasFilterMode == 0 ? 0xFF233240 : 0xFF1A6D80, dp(4),
                    mGasFilterMode == 0 ? 0x664F6B82 : 0xFF32AFDC));
            Toast.makeText(mCtx, mGasFilterMode == 0 ? "필터: 전체" : (mGasFilterMode == 1 ? "필터: 셀프만" : "필터: 최저가만"), Toast.LENGTH_SHORT).show();
            applySortAndRenderResults();
        });
        mResFilterBtn = fbBox;
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(dp(42), dp(36));
        fbLp.rightMargin = dp(8);
        hdr.addView(mResFilterBtn, fbLp);

        // Tall bordered sort pill with 2 stacked vertical dots (top cyan / bottom gray)
        LinearLayout sortPill = new LinearLayout(mCtx);
        sortPill.setOrientation(LinearLayout.HORIZONTAL);
        sortPill.setGravity(Gravity.CENTER_VERTICAL);
        sortPill.setMinimumWidth(dp(122));
        sortPill.setPadding(dp(12), dp(6), dp(16), dp(6));
        sortPill.setBackground(roundBox(0xFF233240, dp(4), 0x664F6B82));

        LinearLayout dotsCol = new LinearLayout(mCtx);
        dotsCol.setOrientation(LinearLayout.VERTICAL);
        dotsCol.setGravity(Gravity.CENTER_HORIZONTAL);
        mResSortDot1 = new View(mCtx);
        mResSortDot1.setBackground(roundBox(0xFF32AFDC, dp(99), 0));
        dotsCol.addView(mResSortDot1, new LinearLayout.LayoutParams(dp(5), dp(5)));
        mResSortDot2 = new View(mCtx);
        mResSortDot2.setBackground(roundBox(0xFF6B7D8E, dp(99), 0));
        LinearLayout.LayoutParams d2Lp = new LinearLayout.LayoutParams(dp(5), dp(5));
        d2Lp.topMargin = dp(4);
        dotsCol.addView(mResSortDot2, d2Lp);
        sortPill.addView(dotsCol, wrap());

        mResSortBtn = new TextView(mCtx);
        mResSortBtn.setText("추천순");
        mResSortBtn.setTextColor(0xFFEAF0F6);
        mResSortBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        mResSortBtn.setTypeface(mLightTf);
        mResSortBtn.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.leftMargin = dp(10);
        sortPill.addView(mResSortBtn, sbLp);
        sortPill.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (mIsGasMode) {
                mSortMode = (mSortMode == SORT_PRICE) ? SORT_DIST : SORT_PRICE;
            } else {
                mSortMode = (mSortMode == SORT_DEFAULT) ? SORT_DIST : SORT_DEFAULT;
            }
            applySortAndRenderResults();
        });
        hdr.addView(sortPill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        panel.addView(hdr, matchWrap());

        // Gas 3-tab strip: 경로 | 현 위치 ↻ | 목적지
        mGasTabsRow = new LinearLayout(mCtx);
        mGasTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        mGasTabsRow.setBackgroundColor(0xFF323C47);
        String[] gTabs = {"경로", "현 위치 ↻", "목적지"};
        for (int i = 0; i < 3; i++) {
            final int ti = i;
            LinearLayout tab = new LinearLayout(mCtx);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            TextView tv = new TextView(mCtx);
            tv.setText(gTabs[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            tv.setTypeface(mLightTf);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dp(10), 0, dp(9));
            View ind = new View(mCtx);
            ind.setBackgroundColor(0xFF32AFDC);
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

        FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(dp(580), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        pLp.leftMargin = dp(12);
        pLp.topMargin = dp(10);
        pLp.bottomMargin = dp(60);
        outer.addView(panel, pLp);
        outer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            if (w > dp(200)) {
                int targetW = Math.min(dp(610), Math.round(w * 0.48f));
                if (panel.getLayoutParams().width != targetW) {
                    panel.getLayoutParams().width = targetW;
                    panel.requestLayout();
                }
            }
        });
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

        // Update header & tab states with muted count matching D-map_searchlist.png
        String titleBase = mIsGasMode ? "주유소/LPG충전소" : "검색 결과";
        String countPart = " (" + mDisplayResults.size() + ")";
        SpannableString titleSp = new SpannableString(titleBase + countPart);
        titleSp.setSpan(new ForegroundColorSpan(0xFF9EB0C2), titleBase.length(),
                titleBase.length() + countPart.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        mResTitleView.setText(titleSp);
        mResFuelChip.setVisibility(mIsGasMode ? VISIBLE : GONE);
        mResFuelChip.setText(FUEL_LABELS[mFuelType]);
        mResFilterBtn.setVisibility(mIsGasMode ? VISIBLE : GONE);
        mGasTabsRow.setVisibility(mIsGasMode ? VISIBLE : GONE);
        boolean primarySort = mIsGasMode ? (mSortMode == SORT_PRICE) : (mSortMode == SORT_DEFAULT);
        mResSortBtn.setText(mSortMode == SORT_PRICE ? "가격순" : (mSortMode == SORT_DIST ? "거리순" : "추천순"));
        if (mResSortDot1 != null) mResSortDot1.setBackground(roundBox(primarySort ? 0xFF32AFDC : 0xFF6B7D8E, dp(99), 0));
        if (mResSortDot2 != null) mResSortDot2.setBackground(roundBox(primarySort ? 0xFF6B7D8E : 0xFF32AFDC, dp(99), 0));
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
            rowWrap.setBackgroundColor(sel ? 0x1A32AFDC : Color.TRANSPARENT);

            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(14), dp(16), dp(14));

            // Bearing arrow + distance column (spacious 64dp column matching official ccNC)
            LinearLayout distCol = new LinearLayout(mCtx);
            distCol.setOrientation(LinearLayout.VERTICAL);
            distCol.setGravity(Gravity.CENTER);
            float distM = (refLat != 0.0 && item.hasCoords()) ? calcDistMeters(refLat, refLng, item.lat, item.lng) : -1f;
            float bearing = (refLat != 0.0 && item.hasCoords()) ? calcBearing(refLat, refLng, item.lat, item.lng) : 0f;
            CcncSearchIcons.BearingArrowView arrow = new CcncSearchIcons.BearingArrowView(mCtx);
            arrow.setArrow(bearing, sel ? 0xFF32AFDC : 0xFF8CCAE0);
            distCol.addView(arrow, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView dTv = new TextView(mCtx);
            dTv.setText(distM >= 0 ? formatDist(distM) : "-");
            dTv.setTextColor(sel ? 0xFF32AFDC : 0xFFCBD5DF);
            dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            dTv.setTypeface(mLightTf);
            dTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dtLp = wrap();
            dtLp.topMargin = dp(4);
            distCol.addView(dTv, dtLp);
            row.addView(distCol, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));

            // Brand / Place badge (larger 34dp square card matching official D-map_searchlist.png)
            TextView badge = new TextView(mCtx);
            String bTxt = mIsGasMode ? shortBrand(item.brand) : "P";
            int bCol = mIsGasMode ? brandColor(item.brand) : 0xFFFFFFFF;
            int bTxtCol = mIsGasMode ? Color.WHITE : 0xFF22303D;
            badge.setText(bTxt);
            badge.setTextColor(bTxtCol);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, mIsGasMode ? 10.5f : 14f);
            badge.setTypeface(mMedTf);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(roundBox(bCol, dp(4), 0x22000000));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(34), dp(34));
            bLp.leftMargin = dp(6);
            bLp.rightMargin = dp(12);
            row.addView(badge, bLp);

            // Title + address (spacious 18.5sp / 14.5sp)
            LinearLayout infoCol = new LinearLayout(mCtx);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            TextView nTv = new TextView(mCtx);
            nTv.setText(item.name);
            nTv.setTextColor(sel ? 0xFF32AFDC : 0xFFF0F5FA);
            nTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f);
            nTv.setTypeface(mLightTf);
            nTv.setSingleLine(true);
            nTv.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(nTv, matchWrap());

            TextView aTv = new TextView(mCtx);
            String addrText = !item.address.isEmpty() ? item.address
                    : (item.hasCoords() ? String.format(Locale.US, "%.4f, %.4f", item.lat, item.lng) : "");
            aTv.setText(addrText);
            aTv.setTextColor(sel ? 0xFF32AFDC : 0xFF96A4B2);
            aTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            aTv.setTypeface(mLightTf);
            aTv.setSingleLine(true);
            aTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams atLp = matchWrap();
            atLp.topMargin = dp(3);
            infoCol.addView(aTv, atLp);
            row.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (mIsGasMode && fuelPrice > 0) {
                LinearLayout pCol = new LinearLayout(mCtx);
                pCol.setOrientation(LinearLayout.VERTICAL);
                pCol.setGravity(Gravity.END);
                TextView pTv = new TextView(mCtx);
                pTv.setText(String.format(Locale.US, "₩ %,d", fuelPrice));
                pTv.setTextColor(isLowest ? 0xFF32AFDC : 0xFFE6EEF6);
                pTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f);
                pTv.setTypeface(mLightTf);
                pTv.setFontFeatureSettings("tnum");
                pCol.addView(pTv, wrap());
                if (item.isSelf) {
                    TextView sf = new TextView(mCtx);
                    sf.setText("셀프");
                    sf.setTextColor(0xFF9FB0C2);
                    sf.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    pCol.addView(sf, wrap());
                }
                LinearLayout.LayoutParams pcLp = wrap();
                pcLp.leftMargin = dp(10);
                row.addView(pCol, pcLp);
            } else {
                TextView chev = new TextView(mCtx);
                chev.setText(mExpandedIdx == idx ? "⌃" : "⌄");
                chev.setTextColor(0xFFCBD5DF);
                chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
                chev.setPadding(dp(10), dp(4), dp(6), dp(4));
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
                ext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                ext.setPadding(dp(78), 0, dp(16), dp(12));
                rowWrap.addView(ext, matchWrap());
            }

            View sep = new View(mCtx);
            sep.setBackgroundColor(0x22FFFFFF);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            spLp.leftMargin = dp(16);
            spLp.rightMargin = dp(16);
            rowWrap.addView(sep, spLp);
            mResListBox.addView(rowWrap, matchWrap());
        }

        CcncSearchStore.PlaceItem selItem = getSelectedItem();
        mHost.onDockModeChanged(true, selItem != null && CcncSearchStore.isSavedAnywhere(mCtx, selItem), selItem != null);
    }

    // =========================================================================
    // SCREEN 5: RECENT DESTINATIONS / SAVED PLACES
    // =========================================================================
    private View buildSavedView() {
        // Matches Hyundai ccNC D-map_searchlist_destination.png & D-map_place_main.png:
        // Translucent left-side card over the live map with tab bar + cyan active indicator.
        FrameLayout outer = new FrameLayout(mCtx);
        outer.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout panel = new LinearLayout(mCtx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundBox(0xF91E2A35, dp(8), 0x1EFFFFFF));
        LinearLayout hdr = new LinearLayout(mCtx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(14), dp(12), dp(14), dp(10));

        FrameLayout bk = new FrameLayout(mCtx);
        ImageView bkIv = new ImageView(mCtx);
        bkIv.setImageResource(R.drawable.ic_ccnc_back);
        bkIv.setColorFilter(0xFFDDE5EE);
        bk.addView(bkIv, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        bk.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            handleBack();
        });
        hdr.addView(bk, new LinearLayout.LayoutParams(dp(28), dp(28)));

        mSavedTitleView = new TextView(mCtx);
        mSavedTitleView.setTextColor(0xFFF0F5FA);
        mSavedTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mSavedTitleView.setTypeface(mMedTf);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(4);
        hdr.addView(mSavedTitleView, stLp);

        mSavedSortPill = new TextView(mCtx);
        mSavedSortPill.setText("• 날짜순");
        mSavedSortPill.setTextColor(0xFFDCE4EC);
        mSavedSortPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mSavedSortPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        mSavedSortPill.setBackground(roundBox(0xFF2B3946, dp(4), 0x2EFFFFFF));
        hdr.addView(mSavedSortPill, wrap());

        mSavedAddBtn = new TextView(mCtx);
        mSavedAddBtn.setText("+ 지점 추가");
        mSavedAddBtn.setTextColor(0xFF56C9EE);
        mSavedAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mSavedAddBtn.setTypeface(mMedTf);
        mSavedAddBtn.setPadding(dp(11), dp(5), dp(11), dp(5));
        mSavedAddBtn.setBackground(roundBox(0xFF142B35, dp(5), 0xFF32AFDC));
        mSavedAddBtn.setVisibility(GONE);
        mSavedAddBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            showSavedEditorDialog(null, ROLE_NONE);
        });
        hdr.addView(mSavedAddBtn, wrap());
        panel.addView(hdr, matchWrap());

        mSavedTabsRow = new LinearLayout(mCtx);
        mSavedTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        mSavedTabsRow.setBackgroundColor(0xFF25323E);
        panel.addView(mSavedTabsRow, matchWrap());

        View div = new View(mCtx);
        div.setBackgroundColor(0x1EFFFFFF);
        panel.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView sv = new ScrollView(mCtx);
        mSavedListBox = new LinearLayout(mCtx);
        mSavedListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(mSavedListBox);
        panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(dp(520), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        pLp.leftMargin = dp(12);
        pLp.topMargin = dp(10);
        pLp.bottomMargin = dp(58);
        outer.addView(panel, pLp);
        outer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            if (w > dp(200)) {
                int targetW = Math.min(dp(540), Math.round(w * 0.47f));
                if (panel.getLayoutParams().width != targetW) {
                    panel.getLayoutParams().width = targetW;
                    panel.requestLayout();
                }
            }
        });
        return outer;
    }

    private void populateSavedOrRecent(boolean isRecent) {
        if (mSavedIsRecent != isRecent) {
            mSavedTabIdx = isRecent ? 1 : 0;
        }
        mSavedIsRecent = isRecent;
        mSavedTitleView.setText(isRecent ? "최근 목적지" : "등록 지점");
        if (mSavedSortPill != null) mSavedSortPill.setVisibility(isRecent ? VISIBLE : GONE);
        if (mSavedAddBtn != null) mSavedAddBtn.setVisibility(isRecent ? GONE : VISIBLE);
        if (mSavedTabsRow != null) {
            mSavedTabsRow.removeAllViews();
            String[] tabs = isRecent ? new String[]{"자주 가는 위치", "목적지", "검색지"}
                    : new String[]{"전체 등록지점", "집 · 사무실"};
            for (int i = 0; i < tabs.length; i++) {
                final int ti = i;
                boolean on = (i == mSavedTabIdx);
                LinearLayout tab = new LinearLayout(mCtx);
                tab.setOrientation(LinearLayout.VERTICAL);
                tab.setGravity(Gravity.CENTER);
                TextView tv = new TextView(mCtx);
                tv.setText(tabs[i]);
                tv.setTextColor(on ? 0xFF32AFDC : 0xFF98A5B3);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tv.setTypeface(on ? mMedTf : mLightTf);
                tv.setGravity(Gravity.CENTER);
                tv.setPadding(0, dp(8), 0, dp(7));
                View ind = new View(mCtx);
                ind.setBackgroundColor(on ? 0xFF32AFDC : Color.TRANSPARENT);
                tab.addView(tv, matchWrap());
                tab.addView(ind, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
                tab.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    mSavedTabIdx = ti;
                    if (!isRecent) {
                        populateSavedOrRecent(false);
                    } else {
                        Toast.makeText(mCtx, tabs[ti] + " 항목을 표시합니다", Toast.LENGTH_SHORT).show();
                    }
                });
                mSavedTabsRow.addView(tab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
        mSavedListBox.removeAllViews();
        Location cur = mHost.getCurrentLocation();

        if (!isRecent) {
            // Quick Home / Office slots at top of Saved Places
            addQuickRoleRow(ROLE_HOME, CcncSearchStore.getHome(mCtx), cur);
            addQuickRoleRow(ROLE_OFFICE, CcncSearchStore.getOffice(mCtx), cur);
            if (mSavedTabIdx == 1) {
                return;
            }
            List<CcncSearchStore.PlaceItem> savedItems = CcncSearchStore.getSaved(mCtx);
            TextView sec = new TextView(mCtx);
            sec.setText("저장한 지점 (" + savedItems.size() + ")");
            sec.setTextColor(0xFF8FA3B5);
            sec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            sec.setTypeface(mMedTf);
            sec.setBackgroundColor(0xFF19242E);
            sec.setPadding(dp(14), dp(6), dp(14), dp(6));
            mSavedListBox.addView(sec, matchWrap());
            if (savedItems.isEmpty()) {
                TextView emp = new TextView(mCtx);
                emp.setText("저장된 지점이 없습니다.\n우측 상단 [+ 지점 추가] 또는 검색 결과의 [위치 저장]으로 추가하세요.");
                emp.setTextColor(0xFF8E9EAE);
                emp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                emp.setGravity(Gravity.CENTER);
                emp.setPadding(dp(20), dp(26), dp(20), dp(26));
                emp.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    showSavedEditorDialog(null, ROLE_NONE);
                });
                mSavedListBox.addView(emp, matchWrap());
                return;
            }
            for (CcncSearchStore.PlaceItem item : savedItems) {
                addSavedOrRecentRow(false, item, cur, null, null);
            }
            return;
        }

        List<CcncSearchStore.PlaceItem> items = CcncSearchStore.getRecents(mCtx);
        if (items.isEmpty()) {
            TextView emp = new TextView(mCtx);
            emp.setText("최근 목적지 기록이 없습니다.");
            emp.setTextColor(0xFF8E9EAE);
            emp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emp.setGravity(Gravity.CENTER);
            emp.setPadding(dp(20), dp(40), dp(20), dp(40));
            mSavedListBox.addView(emp, matchWrap());
            return;
        }
        SimpleDateFormat dFmt = new SimpleDateFormat("yyyy. MM. dd.", Locale.US);
        SimpleDateFormat tFmt = new SimpleDateFormat("h:mm a", Locale.US);
        for (CcncSearchStore.PlaceItem item : items) {
            addSavedOrRecentRow(true, item, cur, dFmt, tFmt);
        }
    }

    private void addQuickRoleRow(final int role, final CcncSearchStore.PlaceItem item, Location cur) {
        final boolean isHome = (role == ROLE_HOME);
        final String roleTitle = isHome ? "우리집" : "사무실";
        LinearLayout rowWrap = new LinearLayout(mCtx);
        rowWrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout iconCol = new LinearLayout(mCtx);
        iconCol.setOrientation(LinearLayout.VERTICAL);
        iconCol.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(isHome ? R.drawable.ic_ccnc_nav_home : R.drawable.ic_ccnc_nav_office);
        iv.setColorFilter(item != null ? 0xFF56D4A0 : 0xFF7B8C9C);
        iconCol.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        if (cur != null && item != null && item.hasCoords()) {
            float d = calcDistMeters(cur.getLatitude(), cur.getLongitude(), item.lat, item.lng);
            TextView dTv = new TextView(mCtx);
            dTv.setText(formatDist(d));
            dTv.setTextColor(0xFF56D4A0);
            dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            dTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dLp = wrap();
            dLp.topMargin = dp(2);
            iconCol.addView(dTv, dLp);
        }
        row.addView(iconCol, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(mCtx);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout topLine = new LinearLayout(mCtx);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView tag = new TextView(mCtx);
        tag.setText(roleTitle);
        tag.setTextColor(item != null ? 0xFF69E2AF : 0xFF9EB0C2);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tag.setTypeface(mMedTf);
        tag.setPadding(dp(6), dp(1), dp(6), dp(1));
        tag.setBackground(roundBox(item != null ? 0xFF102A20 : 0xFF25323E, dp(4),
                item != null ? 0xFF2A8A62 : 0x22FFFFFF));
        topLine.addView(tag, wrap());
        TextView nt = new TextView(mCtx);
        nt.setText(item != null ? item.name : (roleTitle + " 미등록"));
        nt.setTextColor(item != null ? 0xFFF0F5FA : 0xFF8FA0B0);
        nt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        nt.setTypeface(mMedTf);
        nt.setSingleLine(true);
        nt.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ntLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ntLp.leftMargin = dp(6);
        topLine.addView(nt, ntLp);
        col.addView(topLine, matchWrap());

        TextView at = new TextView(mCtx);
        if (item != null && !item.address.isEmpty()) {
            at.setText(item.address);
            at.setTextColor(0xFF9EB0C2);
        } else if (item != null) {
            at.setText(item.hasCoords() ? "좌표 저장됨 · 탭하면 바로 안내" : "주소 검색으로 안내");
            at.setTextColor(0xFF7FA0B2);
        } else {
            at.setText("탭하거나 [설정]을 눌러 주소를 등록하세요");
            at.setTextColor(0xFF718394);
        }
        at.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        at.setSingleLine(true);
        at.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = matchWrap();
        aLp.topMargin = dp(2);
        col.addView(at, aLp);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.leftMargin = dp(6);
        cLp.rightMargin = dp(8);
        row.addView(col, cLp);

        LinearLayout rCol = new LinearLayout(mCtx);
        rCol.setOrientation(LinearLayout.HORIZONTAL);
        rCol.setGravity(Gravity.CENTER_VERTICAL);

        TextView edit = new TextView(mCtx);
        edit.setText(item != null ? "편집" : "설정");
        edit.setTextColor(0xFF7AD6F2);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        edit.setPadding(dp(9), dp(5), dp(9), dp(5));
        edit.setBackground(roundBox(0xFF1A303D, dp(4), 0x6632AFDC));
        edit.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            showSavedEditorDialog(item, role);
        });
        rCol.addView(edit, wrap());

        if (item != null) {
            TextView del = new TextView(mCtx);
            del.setText("삭제");
            del.setTextColor(0xFFD0DAE4);
            del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            del.setPadding(dp(9), dp(5), dp(9), dp(5));
            del.setBackground(roundBox(0xFF2B3948, dp(4), 0x22FFFFFF));
            del.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                if (isHome) CcncSearchStore.clearHome(mCtx);
                else CcncSearchStore.clearOffice(mCtx);
                populateSavedOrRecent(false);
            });
            LinearLayout.LayoutParams delLp = wrap();
            delLp.leftMargin = dp(6);
            rCol.addView(del, delLp);
        }
        row.addView(rCol, wrap());

        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (item == null) {
                showSavedEditorDialog(null, role);
            } else {
                hide();
                mHost.onSetDestination(item);
            }
        });
        rowWrap.addView(row, matchWrap());
        View sep = new View(mCtx);
        sep.setBackgroundColor(0x18FFFFFF);
        rowWrap.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        mSavedListBox.addView(rowWrap, matchWrap());
    }

    private void addSavedOrRecentRow(final boolean isRecent, final CcncSearchStore.PlaceItem item,
                                     Location cur, SimpleDateFormat dFmt, SimpleDateFormat tFmt) {
        LinearLayout rowWrap = new LinearLayout(mCtx);
        rowWrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));

        LinearLayout iconCol = new LinearLayout(mCtx);
        iconCol.setOrientation(LinearLayout.VERTICAL);
        iconCol.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(isRecent ? R.drawable.ic_ccnc_flag : R.drawable.ic_ccnc_home);
        iv.setColorFilter(0xFF32AFDC);
        iconCol.addView(iv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        if (cur != null && item.hasCoords()) {
            float d = calcDistMeters(cur.getLatitude(), cur.getLongitude(), item.lat, item.lng);
            TextView dTv = new TextView(mCtx);
            dTv.setText(formatDist(d));
            dTv.setTextColor(0xFF32AFDC);
            dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            dTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dLp = wrap();
            dLp.topMargin = dp(3);
            iconCol.addView(dTv, dLp);
        }
        row.addView(iconCol, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(mCtx);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView nt = new TextView(mCtx);
        nt.setText(item.name);
        nt.setTextColor(0xFF32AFDC);
        nt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        nt.setTypeface(mMedTf);
        nt.setSingleLine(true);
        nt.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(nt, matchWrap());
        String subLine = item.address;
        if (subLine.isEmpty() && !item.category.isEmpty()) subLine = item.category;
        else if (!subLine.isEmpty() && !item.category.isEmpty()) subLine = item.category + " · " + subLine;
        if (!subLine.isEmpty()) {
            TextView at = new TextView(mCtx);
            at.setText(subLine);
            at.setTextColor(0xFF9EB0C2);
            at.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            at.setSingleLine(true);
            at.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams aLp = matchWrap();
            aLp.topMargin = dp(2);
            col.addView(at, aLp);
        }
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.leftMargin = dp(6);
        cLp.rightMargin = dp(8);
        row.addView(col, cLp);

        LinearLayout rCol = new LinearLayout(mCtx);
        rCol.setOrientation(LinearLayout.HORIZONTAL);
        rCol.setGravity(Gravity.CENTER_VERTICAL);
        if (isRecent && item.savedMs > 0 && dFmt != null && tFmt != null) {
            LinearLayout ts = new LinearLayout(mCtx);
            ts.setOrientation(LinearLayout.VERTICAL);
            ts.setGravity(Gravity.END);
            Date dt = new Date(item.savedMs);
            TextView dv = new TextView(mCtx);
            dv.setText(dFmt.format(dt));
            dv.setTextColor(0xFF7CA7B8);
            dv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            ts.addView(dv, wrap());
            TextView tv = new TextView(mCtx);
            tv.setText(tFmt.format(dt));
            tv.setTextColor(0xFF7CA7B8);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            ts.addView(tv, wrap());
            rCol.addView(ts, wrap());
        } else if (!isRecent) {
            TextView edit = new TextView(mCtx);
            edit.setText("편집");
            edit.setTextColor(0xFF7AD6F2);
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            edit.setPadding(dp(9), dp(5), dp(9), dp(5));
            edit.setBackground(roundBox(0xFF1A303D, dp(4), 0x6632AFDC));
            edit.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                showSavedEditorDialog(item, ROLE_NONE);
            });
            rCol.addView(edit, wrap());
        }

        TextView del = new TextView(mCtx);
        del.setText("삭제");
        del.setTextColor(0xFFD0DAE4);
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        del.setPadding(dp(9), dp(5), dp(9), dp(5));
        del.setBackground(roundBox(0xFF2B3948, dp(4), 0x22FFFFFF));
        del.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (isRecent) CcncSearchStore.removeRecent(mCtx, item);
            else CcncSearchStore.removeSaved(mCtx, item);
            populateSavedOrRecent(isRecent);
        });
        LinearLayout.LayoutParams delLp = wrap();
        delLp.leftMargin = dp(6);
        rCol.addView(del, delLp);
        row.addView(rCol, wrap());

        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            CcncSearchStore.addRecent(mCtx, item);
            hide();
            mHost.onSetDestination(item);
        });
        rowWrap.addView(row, matchWrap());
        View sep = new View(mCtx);
        sep.setBackgroundColor(0x18FFFFFF);
        rowWrap.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        mSavedListBox.addView(rowWrap, matchWrap());
    }

    private void showSavedEditorDialog(final CcncSearchStore.PlaceItem existing, final int fixedRole) {
        final boolean isEdit = (existing != null);
        final String dialogTitle;
        if (fixedRole == ROLE_HOME) dialogTitle = isEdit ? "우리집 편집" : "우리집 등록";
        else if (fixedRole == ROLE_OFFICE) dialogTitle = isEdit ? "사무실 편집" : "사무실 등록";
        else dialogTitle = isEdit ? "등록 지점 편집" : "등록 지점 추가";

        final double[] coordHolder = {
                existing != null ? existing.lat : 0.0,
                existing != null ? existing.lng : 0.0
        };
        final int[] assignRole = {fixedRole};
        if (fixedRole == ROLE_NONE && existing != null) {
            CcncSearchStore.PlaceItem h = CcncSearchStore.getHome(mCtx);
            CcncSearchStore.PlaceItem o = CcncSearchStore.getOffice(mCtx);
            if (h != null && (existing.key().equals(h.key()) || existing.name.equals(h.name))) {
                assignRole[0] = ROLE_HOME;
            } else if (o != null && (existing.key().equals(o.key()) || existing.name.equals(o.name))) {
                assignRole[0] = ROLE_OFFICE;
            }
        }

        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBox(0xFF1E252F, dp(12), 0x33FFFFFF));
        box.setPadding(dp(18), dp(14), dp(18), dp(12));

        TextView titleTv = new TextView(mCtx);
        titleTv.setText(dialogTitle);
        titleTv.setTextColor(0xFFF1F5F8);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(mMedTf);
        box.addView(titleTv, matchWrap());

        // Row 1: Name + Category
        LinearLayout r1 = new LinearLayout(mCtx);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = matchWrap();
        r1Lp.topMargin = dp(10);
        final EditText nameEt = makeDialogInput(fixedRole == ROLE_HOME ? "장소 이름 (예: 우리집)"
                : (fixedRole == ROLE_OFFICE ? "장소 이름 (예: 사무실)" : "장소 이름 * (예: 자주 가는 카페)"));
        if (existing != null) nameEt.setText(existing.name);
        else if (fixedRole == ROLE_HOME) nameEt.setText("우리집");
        else if (fixedRole == ROLE_OFFICE) nameEt.setText("사무실");
        r1.addView(nameEt, new LinearLayout.LayoutParams(0, dp(38), 1.45f));

        final EditText catEt = makeDialogInput("분류/메모 (선택)");
        if (existing != null && !existing.category.isEmpty()) catEt.setText(existing.category);
        else if (fixedRole == ROLE_HOME) catEt.setText("집");
        else if (fixedRole == ROLE_OFFICE) catEt.setText("사무실");
        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(0, dp(38), 0.9f);
        catLp.leftMargin = dp(8);
        r1.addView(catEt, catLp);
        box.addView(r1, r1Lp);

        // Row 2: Address + Auto-geocode button
        LinearLayout r2 = new LinearLayout(mCtx);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams r2Lp = matchWrap();
        r2Lp.topMargin = dp(8);
        final EditText addrEt = makeDialogInput("주소 또는 검색어 (예: 경기 고양시 일산서구 킨텍스로 217-6)");
        if (existing != null) addrEt.setText(existing.address);
        r2.addView(addrEt, new LinearLayout.LayoutParams(0, dp(38), 1f));

        final TextView coordTv = new TextView(mCtx);
        coordTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        if (existing != null && existing.hasCoords()) {
            coordTv.setText(String.format(Locale.US, "좌표 확인됨 (%.4f, %.4f)", existing.lat, existing.lng));
            coordTv.setTextColor(0xFF69E2AF);
        } else {
            coordTv.setText("좌표 없음 (저장 시 주소 자동 변환 시도)");
            coordTv.setTextColor(0xFF8FA0B0);
        }

        Button geoBtn = makeDialogBtn("좌표 찾기", 0xFF142B35, 0xFF40B4DA, 0xFF32AFDC);
        geoBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            final String q = addrEt.getText().toString().trim();
            final String fallbackName = nameEt.getText().toString().trim();
            final String lookup = !q.isEmpty() ? q : fallbackName;
            if (lookup.isEmpty()) {
                Toast.makeText(mCtx, "먼저 주소나 장소 이름을 입력하세요.", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!Geocoder.isPresent()) {
                Toast.makeText(mCtx, "이 기기에서 지오코더를 사용할 수 없습니다.", Toast.LENGTH_SHORT).show();
                return;
            }
            coordTv.setText("좌표 검색 중...");
            coordTv.setTextColor(0xFF40B4DA);
            mGeoExec.execute(() -> {
                try {
                    Geocoder geo = new Geocoder(mCtx, Locale.KOREA);
                    List<Address> res = geo.getFromLocationName(lookup, 1);
                    if (res != null && !res.isEmpty()) {
                        final Address a = res.get(0);
                        mMain.post(() -> {
                            coordHolder[0] = a.getLatitude();
                            coordHolder[1] = a.getLongitude();
                            if (addrEt.getText().toString().trim().isEmpty()) {
                                String line = a.getAddressLine(0);
                                if (line != null) addrEt.setText(line.replaceFirst("^대한민국\\s*", "").trim());
                            }
                            coordTv.setText(String.format(Locale.US, "좌표 확인됨 (%.4f, %.4f)",
                                    coordHolder[0], coordHolder[1]));
                            coordTv.setTextColor(0xFF69E2AF);
                        });
                    } else {
                        mMain.post(() -> {
                            coordTv.setText("좌표를 찾지 못했습니다 (주소로 검색 안내됨)");
                            coordTv.setTextColor(0xFFF2B65A);
                        });
                    }
                } catch (Throwable t) {
                    mMain.post(() -> {
                        coordTv.setText("좌표 검색 실패: " + t.getMessage());
                        coordTv.setTextColor(0xFFF2B65A);
                    });
                }
            });
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(dp(82), dp(38));
        gLp.leftMargin = dp(8);
        r2.addView(geoBtn, gLp);
        box.addView(r2, r2Lp);

        // Row 3: Phone + coordinate status
        LinearLayout r3 = new LinearLayout(mCtx);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams r3Lp = matchWrap();
        r3Lp.topMargin = dp(8);
        final EditText telEt = makeDialogInput("전화번호 (선택)");
        if (existing != null && !existing.tel.isEmpty()) telEt.setText(existing.tel);
        r3.addView(telEt, new LinearLayout.LayoutParams(0, dp(36), 0.9f));
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        ctLp.leftMargin = dp(10);
        r3.addView(coordTv, ctLp);
        box.addView(r3, r3Lp);

        // Row 4: Quick-assign Home / Office chips (only when editing regular saved place)
        if (fixedRole == ROLE_NONE) {
            LinearLayout roleRow = new LinearLayout(mCtx);
            roleRow.setOrientation(LinearLayout.HORIZONTAL);
            roleRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rrLp = matchWrap();
            rrLp.topMargin = dp(8);
            final TextView[] chips = new TextView[3];
            final String[] labels = {"일반 저장", "우리집으로도 지정", "사무실로도 지정"};
            final int[] vals = {ROLE_NONE, ROLE_HOME, ROLE_OFFICE};
            for (int i = 0; i < 3; i++) {
                final int idx = i;
                TextView ch = new TextView(mCtx);
                ch.setText(labels[i]);
                ch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                ch.setGravity(Gravity.CENTER);
                ch.setPadding(dp(10), dp(6), dp(10), dp(6));
                ch.setOnClickListener(v -> {
                    TouchBeep.play(mCtx);
                    assignRole[0] = vals[idx];
                    for (int j = 0; j < 3; j++) {
                        boolean on = (assignRole[0] == vals[j]);
                        chips[j].setBackground(roundBox(on ? 0xFF142B35 : 0xFF141B23, dp(6),
                                on ? 0xFF32AFDC : 0x22FFFFFF));
                        chips[j].setTextColor(on ? 0xFF56C9EE : 0xFF98A5B3);
                    }
                });
                chips[i] = ch;
                boolean on = (assignRole[0] == vals[i]);
                ch.setBackground(roundBox(on ? 0xFF142B35 : 0xFF141B23, dp(6),
                        on ? 0xFF32AFDC : 0x22FFFFFF));
                ch.setTextColor(on ? 0xFF56C9EE : 0xFF98A5B3);
                LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) chLp.leftMargin = dp(6);
                roleRow.addView(ch, chLp);
            }
            box.addView(roleRow, rrLp);
        }

        final AlertDialog dlg = new AlertDialog.Builder(mCtx).setView(box).create();

        // Bottom actions
        LinearLayout btns = new LinearLayout(mCtx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btLp = matchWrap();
        btLp.topMargin = dp(12);
        if (isEdit) {
            Button delBtn = makeDialogBtn("삭제", 0xFF3A1A1E, 0xFFFF8A8A, 0xFFCF5858);
            delBtn.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                if (fixedRole == ROLE_HOME) CcncSearchStore.clearHome(mCtx);
                else if (fixedRole == ROLE_OFFICE) CcncSearchStore.clearOffice(mCtx);
                else CcncSearchStore.removeSaved(mCtx, existing);
                populateSavedOrRecent(false);
                Toast.makeText(mCtx, "삭제했습니다.", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            });
            LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(0, dp(36), 0.75f);
            dlLp.rightMargin = dp(8);
            btns.addView(delBtn, dlLp);
        }

        Button cancelBtn = makeDialogBtn("취소", 0xFF232B34, 0xFF9EB0C2, 0x26FFFFFF);
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        clLp.rightMargin = dp(8);
        btns.addView(cancelBtn, clLp);

        Button saveBtn = makeDialogBtn("저장", 0xFF142B35, 0xFF56C9EE, 0xFF32AFDC);
        saveBtn.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            String nm = nameEt.getText().toString().trim();
            String ad = addrEt.getText().toString().trim();
            String ct = catEt.getText().toString().trim();
            String tl = telEt.getText().toString().trim();
            if (nm.isEmpty()) {
                Toast.makeText(mCtx, "장소 이름을 입력해 주세요.", Toast.LENGTH_SHORT).show();
                return;
            }
            final CcncSearchStore.PlaceItem saved = new CcncSearchStore.PlaceItem(
                    existing != null ? existing.id : "",
                    nm, ad, ct, tl, coordHolder[0], coordHolder[1],
                    existing != null && existing.savedMs > 0L ? existing.savedMs : System.currentTimeMillis());
            if (fixedRole == ROLE_HOME) {
                CcncSearchStore.setHome(mCtx, saved);
            } else if (fixedRole == ROLE_OFFICE) {
                CcncSearchStore.setOffice(mCtx, saved);
            } else {
                if (isEdit) CcncSearchStore.updateSaved(mCtx, existing, saved);
                else CcncSearchStore.addSaved(mCtx, saved);
                if (assignRole[0] == ROLE_HOME) CcncSearchStore.setHome(mCtx, saved);
                else if (assignRole[0] == ROLE_OFFICE) CcncSearchStore.setOffice(mCtx, saved);
            }
            populateSavedOrRecent(false);
            Toast.makeText(mCtx, isEdit ? "수정되었습니다: " + nm : "추가되었습니다: " + nm, Toast.LENGTH_SHORT).show();
            dlg.dismiss();

            // Best-effort background geocode if user typed an address without pressing 좌표 찾기
            if (!saved.hasCoords() && !ad.isEmpty() && Geocoder.isPresent()) {
                final String q = ad;
                mGeoExec.execute(() -> {
                    try {
                        Geocoder geo = new Geocoder(mCtx, Locale.KOREA);
                        List<Address> res = geo.getFromLocationName(q, 1);
                        if (res != null && !res.isEmpty()) {
                            Address a = res.get(0);
                            CcncSearchStore.PlaceItem withCoords = new CcncSearchStore.PlaceItem(
                                    saved.id, saved.name, saved.address, saved.category, saved.tel,
                                    a.getLatitude(), a.getLongitude(), saved.savedMs);
                            mMain.post(() -> {
                                if (fixedRole == ROLE_HOME) CcncSearchStore.setHome(mCtx, withCoords);
                                else if (fixedRole == ROLE_OFFICE) CcncSearchStore.setOffice(mCtx, withCoords);
                                else CcncSearchStore.updateSaved(mCtx, saved, withCoords);
                                if (isShowing() && mMode == MODE_SAVED && !mSavedIsRecent) {
                                    populateSavedOrRecent(false);
                                }
                            });
                        }
                    } catch (Throwable ignored) {}
                });
            }
        });
        btns.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        box.addView(btns, btLp);

        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            int maxW = Math.max(dp(340), mCtx.getResources().getDisplayMetrics().widthPixels - dp(40));
            dlg.getWindow().setLayout(Math.min(dp(560), maxW), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private EditText makeDialogInput(String hint) {
        EditText et = new EditText(mCtx);
        et.setHint(hint);
        et.setHintTextColor(0xFF636F7D);
        et.setTextColor(0xFFF1F5F8);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        et.setSingleLine(true);
        et.setPadding(dp(10), dp(6), dp(10), dp(6));
        et.setBackground(roundBox(0xFF131920, dp(7), 0x26FFFFFF));
        return et;
    }

    private Button makeDialogBtn(String label, int bg, int fg, int stroke) {
        Button b = new Button(mCtx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        b.setTypeface(mMedTf);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setMinimumHeight(0);
        b.setMinimumWidth(0);
        GradientDrawable norm = roundBox(bg, dp(7), stroke);
        GradientDrawable press = roundBox(0xFF283644, dp(7), 0xFF56C9EE);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, press);
        sld.addState(new int[]{}, norm);
        b.setBackground(sld);
        return b;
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

    private static final class FunnelIconView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        FunnelIconView(Context ctx) {
            super(ctx);
            mPaint.setColor(0xFFEAF0F6);
            mPaint.setStyle(Paint.Style.FILL);
        }
        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            Path p = new Path();
            p.moveTo(w * 0.14f, h * 0.18f);
            p.lineTo(w * 0.86f, h * 0.18f);
            p.lineTo(w * 0.56f, h * 0.55f);
            p.lineTo(w * 0.56f, h * 0.86f);
            p.lineTo(w * 0.44f, h * 0.78f);
            p.lineTo(w * 0.44f, h * 0.55f);
            p.close();
            c.drawPath(p, mPaint);
        }
    }

    private int dp(int v) {
        return Math.round(v * mCtx.getResources().getDisplayMetrics().density);
    }
}
