package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Pixel-accurate Hyundai/Kia ccNC "내비게이션" settings screen (5 tabs):
 *  0) 표시 정보  - 차량 속도 / 턴 안내 카드(TBT) / 차선 안내 / 주변·경로선 교통정보(원본)
 *  1) 경로 안내  - 경로 탐색 옵션(원본) / 남은 거리 안내(구간별|합산) / 고속도로·음성(원본) / HUD 모드
 *  2) 경고      - 단속 카메라 표시 / 카메라 경고 시점 / 과속 강조 / 구간단속 평균 속도
 *  3) 지도 화면  - 지도 모드 / HUD 글자 크기(크게|보통) / HUD·지도 색상(자동|라이트|다크) / 앱 DPI
 *  4) 편의      - 최근 목적지 / 등록 지점 / BT 목적지 자동 시작 / 터치 효과음 / 원본 설정
 * Pitch-black canvas, teal pill toggles/segments, and custom right-side illustrations.
 */
public class CcncNavSettingsView extends LinearLayout {
    public interface Host {
        void onClose();
        void onPrefsChanged();
        void onOpenSearch();
        void onOpenRecent();
        void onOpenSaved();
        void onOpenNativeSettings();
        void onOpenLauncherMapSettings();
    }

    private static final String[] TAB_NAMES = {"표시 정보", "경로 안내", "경고", "지도 화면", "편의"};
    private static final String[] TAB_DESCS = {
            "정보 표시 방식을 설정합니다.",
            "경로 안내 방식을 설정합니다.",
            "경고 방식을 설정합니다.",
            "지도 표시 방식을 설정합니다.",
            "편의 기능을 설정합니다."
    };

    private static final int COLOR_BG = 0xFF000000;
    private static final int COLOR_TEAL = 0xFF40A4BC;
    private static final int COLOR_SEG_ON = 0xFF147488;
    private static final int COLOR_SEG_OFF = 0xFF1F2833;
    private static final int COLOR_DIV = 0x1EFFFFFF;

    private final Context mCtx;
    private final Host mHost;
    private final Typeface mLightTf;
    private final Typeface mMedTf;
    private final SimpleDateFormat mTimeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat mAmPmFmt = new SimpleDateFormat("a", Locale.US);

    private int mTab = 0;
    private final LinearLayout[] mNavRows = new LinearLayout[5];
    private final View[] mNavBars = new View[5];
    private final TextView[] mNavTexts = new TextView[5];
    private TextView mDescView;
    private LinearLayout mContentBox;
    private NavIllustView mIllustView;
    private TextView mClockTime;
    private TextView mClockAmPm;

    public CcncNavSettingsView(Context ctx, Host host) {
        super(ctx);
        mCtx = ctx;
        mHost = host;
        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        mMedTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        setOrientation(VERTICAL);
        setBackgroundColor(COLOR_BG);
        setClickable(true);
        setVisibility(GONE);
        buildUi();
    }

    public void open(int tab) {
        mTab = Math.max(0, Math.min(4, tab));
        updateClock();
        selectTab(mTab);
        setVisibility(VISIBLE);
    }

    public void close() {
        setVisibility(GONE);
    }

    public boolean isShowing() {
        return getVisibility() == VISIBLE;
    }

    public void updateClock() {
        if (mClockTime != null) mClockTime.setText(mTimeFmt.format(new Date()));
        if (mClockAmPm != null) mClockAmPm.setText(mAmPmFmt.format(new Date()));
    }

    private void buildUi() {
        // Top header bar: Q 내비게이션    |    12:00 AM
        FrameLayout hdr = new FrameLayout(mCtx);
        hdr.setPadding(dp(20), dp(10), dp(22), dp(8));

        LinearLayout hLeft = new LinearLayout(mCtx);
        hLeft.setOrientation(HORIZONTAL);
        hLeft.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout backHit = new FrameLayout(mCtx);
        ImageView backIv = new ImageView(mCtx);
        backIv.setImageResource(R.drawable.ic_ccnc_back);
        backIv.setColorFilter(0xFFDCE4EC);
        backHit.addView(backIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        backHit.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            close();
            mHost.onClose();
        });
        hLeft.addView(backHit, new LinearLayout.LayoutParams(dp(30), dp(30)));

        ImageView sIv = new ImageView(mCtx);
        sIv.setImageResource(R.drawable.ic_ccnc_search);
        sIv.setColorFilter(0xFFDDE5EE);
        sIv.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            close();
            mHost.onOpenSearch();
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        sLp.leftMargin = dp(8);
        hLeft.addView(sIv, sLp);

        TextView title = new TextView(mCtx);
        title.setText("내비게이션");
        title.setTextColor(0xFFEEF3F7);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        title.setTypeface(mLightTf);
        LinearLayout.LayoutParams tLp = wrap();
        tLp.leftMargin = dp(10);
        hLeft.addView(title, tLp);
        hdr.addView(hLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout clkRow = new LinearLayout(mCtx);
        clkRow.setOrientation(HORIZONTAL);
        clkRow.setGravity(Gravity.BOTTOM);
        mClockTime = new TextView(mCtx);
        mClockTime.setTextColor(0xFFEAF0F6);
        mClockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mClockTime.setTypeface(mLightTf);
        mClockTime.setFontFeatureSettings("tnum");
        mClockAmPm = new TextView(mCtx);
        mClockAmPm.setTextColor(0xFFA6B2BE);
        mClockAmPm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mClockAmPm.setTypeface(mLightTf);
        clkRow.addView(mClockTime, wrap());
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(2);
        clkRow.addView(mClockAmPm, apLp);
        hdr.addView(clkRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
        addView(hdr, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Main 3-column body
        LinearLayout body = new LinearLayout(mCtx);
        body.setOrientation(HORIZONTAL);

        // Column 1: Left sidebar (5 tabs)
        LinearLayout sidebar = new LinearLayout(mCtx);
        sidebar.setOrientation(VERTICAL);
        sidebar.setPadding(0, dp(10), 0, dp(10));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(mCtx);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(14), dp(14), dp(14));
            row.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                selectTab(idx);
            });
            View bar = new View(mCtx);
            bar.setBackgroundColor(COLOR_TEAL);
            row.addView(bar, new LinearLayout.LayoutParams(dp(3), dp(22)));

            TextView tv = new TextView(mCtx);
            tv.setText(TAB_NAMES[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            tv.setTypeface(mLightTf);
            LinearLayout.LayoutParams nLp = wrap();
            nLp.leftMargin = dp(18);
            row.addView(tv, nLp);

            mNavRows[i] = row;
            mNavBars[i] = bar;
            mNavTexts[i] = tv;
            sidebar.addView(row, matchWrap());
        }
        body.addView(sidebar, new LinearLayout.LayoutParams(dp(156), ViewGroup.LayoutParams.MATCH_PARENT));

        // Column 2: Settings list
        LinearLayout center = new LinearLayout(mCtx);
        center.setOrientation(VERTICAL);
        center.setPadding(dp(22), dp(12), dp(20), dp(10));

        LinearLayout descRow = new LinearLayout(mCtx);
        descRow.setOrientation(HORIZONTAL);
        descRow.setGravity(Gravity.CENTER_VERTICAL);
        View descBar = new View(mCtx);
        descBar.setBackgroundColor(0x889AA8B6);
        descRow.addView(descBar, new LinearLayout.LayoutParams(dp(1), dp(13)));
        mDescView = new TextView(mCtx);
        mDescView.setTextColor(0xFF8C9AA8);
        mDescView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mDescView.setTypeface(mLightTf);
        LinearLayout.LayoutParams dLp = wrap();
        dLp.leftMargin = dp(8);
        descRow.addView(mDescView, dLp);
        LinearLayout.LayoutParams drLp = matchWrap();
        drLp.bottomMargin = dp(10);
        center.addView(descRow, drLp);

        ScrollView sv = new ScrollView(mCtx);
        mContentBox = new LinearLayout(mCtx);
        mContentBox.setOrientation(VERTICAL);
        sv.addView(mContentBox);
        center.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(center, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Subtle vertical divider between center list and right illustration
        View vDiv = new View(mCtx);
        vDiv.setBackgroundColor(COLOR_DIV);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
        vdLp.topMargin = dp(16);
        vdLp.bottomMargin = dp(24);
        body.addView(vDiv, vdLp);

        // Column 3: Right illustration panel
        FrameLayout right = new FrameLayout(mCtx);
        mIllustView = new NavIllustView(mCtx);
        right.addView(mIllustView, new FrameLayout.LayoutParams(dp(200), dp(200), Gravity.CENTER));
        body.addView(right, new LinearLayout.LayoutParams(dp(224), ViewGroup.LayoutParams.MATCH_PARENT));

        addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void selectTab(int idx) {
        mTab = idx;
        for (int i = 0; i < 5; i++) {
            boolean on = (i == idx);
            mNavBars[i].setVisibility(on ? VISIBLE : INVISIBLE);
            mNavTexts[i].setTextColor(on ? COLOR_TEAL : 0xFFAAB4BF);
        }
        mDescView.setText(TAB_DESCS[idx]);
        mIllustView.setMode(idx);
        rebuildTabContent(idx);
    }

    private void rebuildTabContent(int tab) {
        mContentBox.removeAllViews();
        switch (tab) {
            case 0: // 표시 정보
                addToggleRow("차량 속도", "지도 화면에서 차량 속도를 항상 표시합니다.",
                        HeadunitPrefs.isHudShowSpeed(mCtx), v -> {
                            HeadunitPrefs.setHudShowSpeed(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addToggleRow("턴 안내 카드 (TBT)", "우측에 다음 회전 방향과 남은 거리를 표시합니다.",
                        HeadunitPrefs.isHudShowTbt(mCtx), v -> {
                            HeadunitPrefs.setHudShowTbt(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addToggleRow("차선 안내", "하단에 실시간 차선 및 권장 주행 차선을 표시합니다.",
                        HeadunitPrefs.isHudShowLane(mCtx), v -> {
                            HeadunitPrefs.setHudShowLane(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addNavRow("주변 / 경로선 교통정보", "네이버지도 원본 지도설정에서 켜고 끕니다.", () -> {
                    close();
                    mHost.onOpenNativeSettings();
                });
                break;

            case 1: // 경로 안내
                addNavRow("경로 탐색 옵션", "네이버지도 원본 경로 옵션 화면을 엽니다.", () -> {
                    close();
                    mHost.onOpenNativeSettings();
                });
                addSegmentRow("남은 거리 안내", null,
                        new String[]{"구간별 거리", "합산 거리"},
                        HeadunitPrefs.getHudDistMode(mCtx), idx -> {
                            HeadunitPrefs.setHudDistMode(mCtx, idx);
                            mHost.onPrefsChanged();
                            rebuildTabContent(1);
                        });
                addNavRow("고속도로 · 안내 음성 크기", "네이버지도 원본 안내 음성/경고음 설정을 엽니다.", () -> {
                    close();
                    mHost.onOpenNativeSettings();
                });
                addSegmentRow("안내 표시 방식", "전체화면 ccNC HUD와 원본 UI를 전환합니다.",
                        new String[]{"전체화면 HUD", "원본 UI"},
                        HeadunitPrefs.isFullCcncHudEnabled(mCtx) ? 0 : 1, idx -> {
                            HeadunitPrefs.setFullCcncHudEnabled(mCtx, idx == 0);
                            mHost.onPrefsChanged();
                            rebuildTabContent(1);
                        });
                break;

            case 2: // 경고
                addToggleRow("단속 카메라 표시", "제한속도 원형 표지와 잔여 거리를 표시합니다.",
                        HeadunitPrefs.isHudShowCamera(mCtx), v -> {
                            HeadunitPrefs.setHudShowCamera(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                int curAlert = HeadunitPrefs.getHudCamAlertMeters(mCtx);
                int alertIdx = curAlert == 300 ? 1 : (curAlert == 600 ? 2 : (curAlert == 1000 ? 3 : 0));
                addSegmentRow("카메라 경고 시점", "설정한 거리 이내에 들어올 때 표시합니다.",
                        new String[]{"항상", "300 m", "600 m", "1 km"},
                        alertIdx, idx -> {
                            int[] vals = {0, 300, 600, 1000};
                            HeadunitPrefs.setHudCamAlertMeters(mCtx, vals[idx]);
                            mHost.onPrefsChanged();
                            rebuildTabContent(2);
                        });
                addToggleRow("과속 시 강조 표시", "제한속도를 초과하면 속도와 경고 테두리를 강조합니다.",
                        HeadunitPrefs.isHudOverSpeedWarn(mCtx), v -> {
                            HeadunitPrefs.setHudOverSpeedWarn(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addToggleRow("구간단속 평균 속도", "구간단속 구간에서 우측 평균 속도 배지를 표시합니다.",
                        HeadunitPrefs.isHudShowAvgSpeed(mCtx), v -> {
                            HeadunitPrefs.setHudShowAvgSpeed(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                break;

            case 3: // 지도 화면
                int cleanMode = HeadunitPrefs.getHomeMapCleanMode(mCtx);
                String modeName = cleanMode == 2 ? "C안 (LSPosed 순수 지도)" : (cleanMode == 1 ? "A안 (가장자리 크롭)" : "전체 UI");
                addNavRow("홈 지도 모드 · " + modeName, "탭하여 A안/C안/전체 UI 모드를 순환합니다.", () -> {
                    int next = (HeadunitPrefs.getHomeMapCleanMode(mCtx) + 1) % 3;
                    HeadunitPrefs.setHomeMapCleanMode(mCtx, next);
                    Toast.makeText(mCtx, next == 2 ? "홈 지도: C안 (LSPosed)" : (next == 1 ? "홈 지도: A안 (크롭)" : "홈 지도: 전체 UI"), Toast.LENGTH_SHORT).show();
                    rebuildTabContent(3);
                });
                addSegmentRow("HUD 글자 크기", "주행 HUD 숫자 및 안내 문구 크기를 설정합니다.",
                        new String[]{"크게", "보통"},
                        HeadunitPrefs.isHudLargeText(mCtx) ? 0 : 1, idx -> {
                            HeadunitPrefs.setHudLargeText(mCtx, idx == 0);
                            mHost.onPrefsChanged();
                            rebuildTabContent(3);
                        });
                addSegmentRow("HUD 카드 색상", "주간/야간 시인성에 맞춰 HUD 명도를 조절합니다.",
                        new String[]{"자동", "라이트", "다크"},
                        HeadunitPrefs.getHudThemeMode(mCtx), idx -> {
                            HeadunitPrefs.setHudThemeMode(mCtx, idx);
                            mHost.onPrefsChanged();
                            rebuildTabContent(3);
                        });
                addNavRow("앱별 DPI · 런처 화면 설정", "런처의 화면 · 지도 설정 화면을 엽니다.", () -> {
                    close();
                    mHost.onOpenLauncherMapSettings();
                });
                break;

            case 4: // 편의
                addNavRow("최근 목적지", null, () -> {
                    close();
                    mHost.onOpenRecent();
                });
                addNavRow("등록 지점", null, () -> {
                    close();
                    mHost.onOpenSaved();
                });
                addToggleRow("BT 목적지 자동 안내 시작", "메인폰에서 전송 시 경로 제안 대신 안내를 바로 시작합니다.",
                        HeadunitPrefs.isDestAutoStartEnabled(mCtx), v -> {
                            HeadunitPrefs.setDestAutoStartEnabled(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addToggleRow("터치 효과음", "버튼 터치 시 헤드유닛 비프음을 재생합니다.",
                        HeadunitPrefs.isTouchBeepEnabled(mCtx), v -> {
                            HeadunitPrefs.setTouchBeepEnabled(mCtx, v);
                            mHost.onPrefsChanged();
                        });
                addNavRow("네이버지도 원본 설정 열기", "원본 오버레이를 잠시 표시합니다.", () -> {
                    close();
                    mHost.onOpenNativeSettings();
                });
                break;
        }
    }

    private interface BoolCb { void onChanged(boolean v); }
    private interface IntCb { void onSelected(int idx); }

    private void addToggleRow(String title, String sub, boolean initial, BoolCb cb) {
        final boolean[] state = {initial};
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(14), dp(4), dp(14));

        CcncToggleSwitch sw = new CcncToggleSwitch(mCtx, initial);
        row.addView(sw, new LinearLayout.LayoutParams(dp(42), dp(22)));

        LinearLayout texts = new LinearLayout(mCtx);
        texts.setOrientation(VERTICAL);
        TextView tv = new TextView(mCtx);
        tv.setText(title);
        tv.setTextColor(0xFFF0F4F8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(mMedTf);
        texts.addView(tv, matchWrap());
        if (sub != null && !sub.isEmpty()) {
            TextView st = new TextView(mCtx);
            st.setText(sub);
            st.setTextColor(0xFF7B8794);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams stLp = matchWrap();
            stLp.topMargin = dp(2);
            texts.addView(st, stLp);
        }
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        txLp.leftMargin = dp(14);
        row.addView(texts, txLp);

        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            state[0] = !state[0];
            sw.setChecked(state[0]);
            cb.onChanged(state[0]);
        });
        mContentBox.addView(row, matchWrap());
        addSeparator();
    }

    private void addNavRow(String title, String sub, Runnable onTap) {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(15), dp(6), dp(15));

        LinearLayout texts = new LinearLayout(mCtx);
        texts.setOrientation(VERTICAL);
        TextView tv = new TextView(mCtx);
        tv.setText(title);
        tv.setTextColor(0xFFF0F4F8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(mMedTf);
        texts.addView(tv, matchWrap());
        if (sub != null && !sub.isEmpty()) {
            TextView st = new TextView(mCtx);
            st.setText(sub);
            st.setTextColor(0xFF7B8794);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams stLp = matchWrap();
            stLp.topMargin = dp(2);
            texts.addView(st, stLp);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(mCtx);
        chev.setText("›");
        chev.setTextColor(0xFF7D8A98);
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        chev.setTypeface(mLightTf);
        row.addView(chev, wrap());

        row.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            onTap.run();
        });
        mContentBox.addView(row, matchWrap());
        addSeparator();
    }

    private void addSegmentRow(String title, String sub, String[] labels, int selectedIdx, IntCb cb) {
        LinearLayout wrapCol = new LinearLayout(mCtx);
        wrapCol.setOrientation(VERTICAL);
        wrapCol.setPadding(dp(2), dp(13), dp(4), dp(14));

        TextView tv = new TextView(mCtx);
        tv.setText(title);
        tv.setTextColor(0xFFF0F4F8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(mMedTf);
        wrapCol.addView(tv, matchWrap());

        if (sub != null && !sub.isEmpty()) {
            TextView st = new TextView(mCtx);
            st.setText(sub);
            st.setTextColor(0xFF7B8794);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams stLp = matchWrap();
            stLp.topMargin = dp(2);
            wrapCol.addView(st, stLp);
        }

        LinearLayout segBox = new LinearLayout(mCtx);
        segBox.setOrientation(HORIZONTAL);
        GradientDrawable track = new GradientDrawable();
        track.setColor(COLOR_SEG_OFF);
        track.setCornerRadius(dp(8));
        segBox.setBackground(track);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean on = (i == selectedIdx);
            TextView btn = new TextView(mCtx);
            btn.setText(labels[i]);
            btn.setTextColor(on ? Color.WHITE : 0xFF9EAAB7);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            btn.setTypeface(on ? mMedTf : mLightTf);
            btn.setGravity(Gravity.CENTER);
            if (on) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setColor(COLOR_SEG_ON);
                selBg.setCornerRadius(dp(8));
                btn.setBackground(selBg);
            }
            btn.setOnClickListener(v -> {
                TouchBeep.play(mCtx);
                cb.onSelected(idx);
            });
            segBox.addView(btn, new LinearLayout.LayoutParams(0, dp(34), 1f));
        }

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                labels.length <= 2 ? dp(240) : ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        sbLp.topMargin = dp(10);
        wrapCol.addView(segBox, sbLp);
        mContentBox.addView(wrapCol, matchWrap());
        addSeparator();
    }

    private void addSeparator() {
        View sep = new View(mCtx);
        sep.setBackgroundColor(COLOR_DIV);
        mContentBox.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * mCtx.getResources().getDisplayMetrics().density);
    }

    /** Crisp flat ccNC pill toggle switch (matching reference screenshots). */
    private static final class CcncToggleSwitch extends View {
        private boolean mChecked;
        private final Paint mTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mThumb = new Paint(Paint.ANTI_ALIAS_FLAG);

        CcncToggleSwitch(Context ctx, boolean checked) {
            super(ctx);
            mChecked = checked;
            mThumb.setColor(0xFFE6EDF3);
        }

        void setChecked(boolean v) {
            mChecked = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float r = h * 0.5f;
            mTrack.setColor(mChecked ? 0xFF147488 : 0xFF535E6B);
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, mTrack);
            float thumbR = h * 0.44f;
            float cx = mChecked ? (w - r) : r;
            c.drawCircle(cx, r, thumbR, mThumb);
        }
    }

    /** Right-column minimal ccNC illustrations matching all 5 uploaded settings screens. */
    private static final class NavIllustView extends View {
        private int mMode = 0;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);

        NavIllustView(Context ctx) {
            super(ctx);
        }

        void setMode(int mode) {
            mMode = mode;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (mMode == 0 || mMode == 1) {
                // Dark fading road grid + navigation puck (+ glowing cyan route for mode 1)
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setStrokeWidth(Math.max(3f, w * 0.025f));
                mPaint.setShader(new LinearGradient(0, h * 0.90f, 0, h * 0.22f,
                        new int[]{0x00242A32, 0xFF28303A, 0x00242A32}, null, Shader.TileMode.CLAMP));
                c.drawLine(w * 0.22f, h * 0.85f, w * 0.42f, h * 0.22f, mPaint);
                c.drawLine(w * 0.78f, h * 0.85f, w * 0.58f, h * 0.22f, mPaint);
                c.drawLine(w * 0.50f, h * 0.85f, w * 0.50f, h * 0.22f, mPaint);
                c.drawLine(w * 0.28f, h * 0.44f, w * 0.72f, h * 0.44f, mPaint);
                c.drawLine(w * 0.20f, h * 0.62f, w * 0.80f, h * 0.62f, mPaint);
                mPaint.setShader(null);

                if (mMode == 1) {
                    // Glowing cyan turning route
                    mPaint.setStrokeWidth(Math.max(4f, w * 0.032f));
                    mPaint.setStrokeCap(Paint.Cap.ROUND);
                    mPaint.setStrokeJoin(Paint.Join.ROUND);
                    Path route = new Path();
                    route.moveTo(w * 0.50f, h * 0.72f);
                    route.lineTo(w * 0.50f, h * 0.44f);
                    route.lineTo(w * 0.36f, h * 0.31f);
                    route.lineTo(w * 0.58f, h * 0.24f);
                    mPaint.setColor(0xFF43BFD6);
                    c.drawPath(route, mPaint);
                }

                // Bottom puck (white disc + teal rim + arrow)
                float px = w * 0.50f, py = h * 0.72f;
                mFill.setStyle(Paint.Style.FILL);
                mFill.setColor(0xFF1E8FA8);
                c.drawOval(new RectF(px - w * 0.14f, py - h * 0.08f, px + w * 0.14f, py + h * 0.08f), mFill);
                mFill.setColor(0xFFF2F6FA);
                c.drawOval(new RectF(px - w * 0.12f, py - h * 0.068f, px + w * 0.12f, py + h * 0.068f), mFill);
                Path arrow = new Path();
                arrow.moveTo(px, py - h * 0.038f);
                arrow.lineTo(px + w * 0.055f, py + h * 0.028f);
                arrow.lineTo(px, py + h * 0.012f);
                arrow.lineTo(px - w * 0.055f, py + h * 0.028f);
                arrow.close();
                mFill.setColor(0xFF195F72);
                c.drawPath(arrow, mFill);
                return;
            }

            if (mMode == 2) {
                // Bold red warning triangle "!" over fading dark road lane
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setStrokeWidth(Math.max(3f, w * 0.022f));
                mPaint.setShader(new LinearGradient(0, h * 0.90f, 0, h * 0.55f,
                        new int[]{0x001D2229, 0xFF3E4550}, null, Shader.TileMode.CLAMP));
                c.drawLine(w * 0.10f, h * 0.92f, w * 0.34f, h * 0.56f, mPaint);
                c.drawLine(w * 0.90f, h * 0.92f, w * 0.66f, h * 0.56f, mPaint);
                mPaint.setShader(null);

                Path tri = new Path();
                tri.moveTo(w * 0.50f, h * 0.16f);
                tri.lineTo(w * 0.78f, h * 0.62f);
                tri.lineTo(w * 0.22f, h * 0.62f);
                tri.close();
                mPaint.setColor(0xFFFF1313);
                mPaint.setStrokeWidth(Math.max(6f, w * 0.052f));
                mPaint.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(tri, mPaint);

                mFill.setStyle(Paint.Style.FILL);
                mFill.setColor(0xFFFF1313);
                c.drawRoundRect(new RectF(w * 0.478f, h * 0.31f, w * 0.522f, h * 0.48f), w * 0.02f, w * 0.02f, mFill);
                c.drawCircle(w * 0.50f, h * 0.54f, w * 0.025f, mFill);
                return;
            }

            if (mMode == 3) {
                // Miniature rounded screen preview + metallic gear bottom-right
                RectF screen = new RectF(w * 0.08f, h * 0.30f, w * 0.86f, h * 0.68f);
                mFill.setShader(new RadialGradient(w * 0.47f, h * 0.52f, w * 0.45f,
                        0xFF28303B, 0xFF14181F, Shader.TileMode.CLAMP));
                c.drawRoundRect(screen, w * 0.05f, w * 0.05f, mFill);
                mFill.setShader(null);
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setColor(0xFF4B5563);
                mPaint.setStrokeWidth(2.5f);
                c.drawRoundRect(screen, w * 0.05f, w * 0.05f, mPaint);

                mPaint.setColor(0xFF333B46);
                mPaint.setStrokeWidth(2f);
                c.drawLine(w * 0.28f, h * 0.64f, w * 0.40f, h * 0.38f, mPaint);
                c.drawLine(w * 0.66f, h * 0.64f, w * 0.54f, h * 0.38f, mPaint);
                c.drawLine(w * 0.18f, h * 0.51f, w * 0.76f, h * 0.51f, mPaint);

                // Puck on mini screen
                mFill.setColor(0xFF2D8FA5);
                c.drawOval(new RectF(w * 0.40f, h * 0.59f, w * 0.54f, h * 0.66f), mFill);
                mFill.setColor(0xFFF0F4F8);
                c.drawOval(new RectF(w * 0.415f, h * 0.598f, w * 0.525f, h * 0.652f), mFill);

                drawGear(c, w * 0.80f, h * 0.68f, w * 0.11f, 0xFFAAB5C2, 0xFF0A0E14);
                return;
            }

            // Mode 4: Crisp slate-blue outline gear
            drawGear(c, w * 0.50f, h * 0.50f, w * 0.28f, 0xFF7B8E9F, 0x00000000);
        }

        private void drawGear(Canvas c, float cx, float cy, float r, int strokeColor, int fillColor) {
            Path p = new Path();
            int teeth = 8;
            for (int i = 0; i < teeth; i++) {
                double a0 = i * (2 * Math.PI / teeth) - Math.PI / teeth * 0.55;
                double a1 = i * (2 * Math.PI / teeth) - Math.PI / teeth * 0.28;
                double a2 = i * (2 * Math.PI / teeth) + Math.PI / teeth * 0.28;
                double a3 = i * (2 * Math.PI / teeth) + Math.PI / teeth * 0.55;
                float rIn = r * 0.78f;
                float rOut = r * 1.02f;
                if (i == 0) p.moveTo(cx + (float) Math.cos(a0) * rIn, cy + (float) Math.sin(a0) * rIn);
                else p.lineTo(cx + (float) Math.cos(a0) * rIn, cy + (float) Math.sin(a0) * rIn);
                p.lineTo(cx + (float) Math.cos(a1) * rOut, cy + (float) Math.sin(a1) * rOut);
                p.lineTo(cx + (float) Math.cos(a2) * rOut, cy + (float) Math.sin(a2) * rOut);
                p.lineTo(cx + (float) Math.cos(a3) * rIn, cy + (float) Math.sin(a3) * rIn);
            }
            p.close();
            if (fillColor != 0) {
                mFill.setStyle(Paint.Style.FILL);
                mFill.setColor(fillColor);
                c.drawPath(p, mFill);
            }
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setColor(strokeColor);
            mPaint.setStrokeWidth(Math.max(2f, r * 0.08f));
            mPaint.setStrokeJoin(Paint.Join.ROUND);
            c.drawPath(p, mPaint);
            c.drawCircle(cx, cy, r * 0.42f, mPaint);
        }
    }
}
