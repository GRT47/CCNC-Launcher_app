package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Custom Hyundai/Kia ccNC dark keyboard with full Korean Dubeolsik Hangul automata
 * (choseong + jungseong + jongseong, compound vowels/finals, splitting on vowel,
 * smart backspace), English QWERTY, and symbols mode.
 * Exact layout reference:
 *   Row 1: 1 2 3 4 5 6 7 8 9 0
 *   Row 2: ㅂ ㅈ ㄷ ㄱ ㅅ ㅛ ㅕ ㅑ ㅐ ㅔ
 *   Row 3: ㅁ ㄴ ㅇ ㄹ ㅎ ㅗ ㅓ ㅏ ㅣ  [ ⌫ ]
 *   Row 4: ㅋ ㅌ ㅊ ㅍ ㅠ ㅜ ㅡ        [    ]
 *   Row 5: ↑  &#  -  [   space   ]  ABC  ⚙  확인
 */
public class CcncKeyboardView extends LinearLayout {
    public interface Listener {
        void onTextChanged(String text);
        void onSubmit(String text);
        void onGearClicked();
    }

    private static final int MODE_KO = 0;
    private static final int MODE_EN = 1;
    private static final int MODE_SYM = 2;

    // Unicode Hangul tables
    private static final char[] CHO = {
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ',
            'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    };
    private static final char[] JUNG = {
            'ㅏ', 'ㅐ', 'ㅑ', 'ㅒ', 'ㅓ', 'ㅔ', 'ㅕ', 'ㅖ', 'ㅗ', 'ㅘ', 'ㅙ',
            'ㅚ', 'ㅛ', 'ㅜ', 'ㅝ', 'ㅞ', 'ㅟ', 'ㅠ', 'ㅡ', 'ㅢ', 'ㅣ'
    };
    private static final char[] JONG = {
            0, 'ㄱ', 'ㄲ', 'ㄳ', 'ㄴ', 'ㄵ', 'ㄶ', 'ㄷ', 'ㄹ', 'ㄺ', 'ㄻ', 'ㄼ', 'ㄽ', 'ㄾ',
            'ㄿ', 'ㅀ', 'ㅁ', 'ㅂ', 'ㅄ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    };

    private static final String[] DIGITS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
    private static final String[] KO_R2 = {"ㅂ", "ㅈ", "ㄷ", "ㄱ", "ㅅ", "ㅛ", "ㅕ", "ㅑ", "ㅐ", "ㅔ"};
    private static final String[] KO_R2_S = {"ㅃ", "ㅉ", "ㄸ", "ㄲ", "ㅆ", "ㅛ", "ㅕ", "ㅑ", "ㅒ", "ㅖ"};
    private static final String[] KO_R3 = {"ㅁ", "ㄴ", "ㅇ", "ㄹ", "ㅎ", "ㅗ", "ㅓ", "ㅏ", "ㅣ"};
    private static final String[] KO_R4 = {"ㅋ", "ㅌ", "ㅊ", "ㅍ", "ㅠ", "ㅜ", "ㅡ"};

    private static final String[] EN_R2 = {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"};
    private static final String[] EN_R3 = {"a", "s", "d", "f", "g", "h", "j", "k", "l"};
    private static final String[] EN_R4 = {"z", "x", "c", "v", "b", "n", "m"};

    private static final String[] SYM_R2 = {"!", "@", "#", "$", "%", "^", "&", "*", "(", ")"};
    private static final String[] SYM_R3 = {"-", "_", "+", "=", "/", ":", ";", "'", "\""};
    private static final String[] SYM_R4 = {".", ",", "?", "~", "[", "]", "\\"};

    private final Context mCtx;
    private final Listener mListener;
    private final Typeface mLightTf;
    private final Typeface mMedTf;

    private int mMode = MODE_KO;
    private boolean mShift = false;
    private final StringBuilder mCommitted = new StringBuilder();
    // Hangul composition state (-1 = empty)
    private int mCho = -1;
    private int mJung = -1;
    private int mJong = 0;

    private TextView mSubmitBtn;

    public CcncKeyboardView(Context ctx, Listener listener) {
        super(ctx);
        mCtx = ctx;
        mListener = listener;
        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        mMedTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        setOrientation(VERTICAL);
        rebuildKeys();
    }

    public String getText() {
        String comp = composeCurrent();
        return comp.isEmpty() ? mCommitted.toString() : mCommitted.toString() + comp;
    }

    public void setText(String text) {
        mCommitted.setLength(0);
        if (text != null) mCommitted.append(text);
        mCho = -1;
        mJung = -1;
        mJong = 0;
        updateSubmitStyle();
    }

    public void clear() {
        setText("");
        notifyChanged();
    }

    private void rebuildKeys() {
        removeAllViews();
        int gap = dp(4);
        int keyH = dp(46);

        // Row 1: Digits 1..0
        LinearLayout r1 = new LinearLayout(mCtx);
        r1.setOrientation(HORIZONTAL);
        for (int i = 0; i < DIGITS.length; i++) {
            final String ch = DIGITS[i];
            View k = makeKey(ch, 19f, 0xFF3E4550, 0xFFF2F5F8, () -> onCharKey(ch, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, keyH, 1f);
            if (i > 0) lp.leftMargin = gap;
            r1.addView(k, lp);
        }
        addView(r1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyH));

        // Row 2: 10 keys
        String[] row2 = (mMode == MODE_KO) ? (mShift ? KO_R2_S : KO_R2)
                : (mMode == MODE_EN ? (mShift ? toUpper(EN_R2) : EN_R2) : SYM_R2);
        LinearLayout r2 = new LinearLayout(mCtx);
        r2.setOrientation(HORIZONTAL);
        for (int i = 0; i < row2.length; i++) {
            final String ch = row2[i];
            View k = makeKey(ch, 18.5f, 0xFF39404A, 0xFFF2F5F8, () -> onCharKey(ch, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, keyH, 1f);
            if (i > 0) lp.leftMargin = gap;
            r2.addView(k, lp);
        }
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyH);
        r2Lp.topMargin = gap;
        addView(r2, r2Lp);

        // Rows 3 + 4 with tall right-side Backspace (matching ccNC layout)
        LinearLayout r34Wrap = new LinearLayout(mCtx);
        r34Wrap.setOrientation(HORIZONTAL);
        LinearLayout r34Left = new LinearLayout(mCtx);
        r34Left.setOrientation(VERTICAL);

        String[] row3 = (mMode == MODE_KO) ? KO_R3
                : (mMode == MODE_EN ? (mShift ? toUpper(EN_R3) : EN_R3) : SYM_R3);
        LinearLayout r3 = new LinearLayout(mCtx);
        r3.setOrientation(HORIZONTAL);
        for (int i = 0; i < row3.length; i++) {
            final String ch = row3[i];
            View k = makeKey(ch, 18.5f, 0xFF39404A, 0xFFF2F5F8, () -> onCharKey(ch, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, keyH, 1f);
            if (i > 0) lp.leftMargin = gap;
            r3.addView(k, lp);
        }
        r34Left.addView(r3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyH));

        String[] row4 = (mMode == MODE_KO) ? KO_R4
                : (mMode == MODE_EN ? (mShift ? toUpper(EN_R4) : EN_R4) : SYM_R4);
        LinearLayout r4 = new LinearLayout(mCtx);
        r4.setOrientation(HORIZONTAL);
        for (int i = 0; i < row4.length; i++) {
            final String ch = row4[i];
            View k = makeKey(ch, 18.5f, 0xFF39404A, 0xFFF2F5F8, () -> onCharKey(ch, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, keyH, 1f);
            if (i > 0) lp.leftMargin = gap;
            r4.addView(k, lp);
        }
        // Pad right side of row 4 with 2-key gap so keys align symmetrically with row 3
        View r4Pad = new View(mCtx);
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(0, keyH, 2f);
        padLp.leftMargin = gap;
        r4.addView(r4Pad, padLp);
        LinearLayout.LayoutParams r4Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyH);
        r4Lp.topMargin = gap;
        r34Left.addView(r4, r4Lp);

        r34Wrap.addView(r34Left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 9f));

        // Tall Backspace spanning rows 3 & 4
        FrameLayout bsKey = new FrameLayout(mCtx);
        bsKey.setBackground(keyBg(0xFF2D333C));
        ImageView bsIv = new ImageView(mCtx);
        bsIv.setImageResource(R.drawable.ic_ccnc_backspace);
        bsIv.setColorFilter(0xFFDDE3EA);
        bsKey.addView(bsIv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        bsKey.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            onBackspace();
        });
        bsKey.setOnLongClickListener(v -> {
            TouchBeep.play(mCtx);
            clear();
            return true;
        });
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(0, keyH * 2 + gap, 1f);
        bsLp.leftMargin = gap;
        r34Wrap.addView(bsKey, bsLp);

        LinearLayout.LayoutParams r34Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r34Lp.topMargin = gap;
        addView(r34Wrap, r34Lp);

        // Row 5: ↑  &#  -  [ space ]  ABC/한글  ⚙  확인
        LinearLayout r5 = new LinearLayout(mCtx);
        r5.setOrientation(HORIZONTAL);

        View shiftKey = makeKey("↑", 16f, mShift ? 0xFF197282 : 0xFF39404A,
                mShift ? 0xFFFFFFFF : 0xFFE6ECF2, () -> {
                    mShift = !mShift;
                    rebuildKeys();
                });
        r5.addView(shiftKey, rowLp(0.95f, keyH, 0));

        View symKey = makeKey(mMode == MODE_SYM ? "한글" : "&#", 13.5f, 0xFF39404A, 0xFFE6ECF2, () -> {
            flushComposition();
            mMode = (mMode == MODE_SYM) ? MODE_KO : MODE_SYM;
            mShift = false;
            rebuildKeys();
        });
        r5.addView(symKey, rowLp(0.95f, keyH, gap));

        View dashKey = makeKey("-", 18f, 0xFF39404A, 0xFFE6ECF2, () -> onCharKey("-", true));
        r5.addView(dashKey, rowLp(0.95f, keyH, gap));

        View spaceKey = makeKey("␣", 18f, 0xFF39404A, 0xFFD0D8E2, () -> onCharKey(" ", true));
        r5.addView(spaceKey, rowLp(3.0f, keyH, gap));

        String langLbl = (mMode == MODE_EN) ? "한글" : "ABC";
        View langKey = makeKey(langLbl, 13.5f, 0xFF39404A, 0xFFE6ECF2, () -> {
            flushComposition();
            mMode = (mMode == MODE_EN) ? MODE_KO : MODE_EN;
            mShift = false;
            rebuildKeys();
        });
        r5.addView(langKey, rowLp(1.1f, keyH, gap));

        FrameLayout gearKey = new FrameLayout(mCtx);
        gearKey.setBackground(keyBg(0xFF39404A));
        ImageView gearIv = new ImageView(mCtx);
        gearIv.setImageResource(R.drawable.ic_ccnc_settings_outline);
        gearIv.setColorFilter(0xFFE6ECF2);
        gearKey.addView(gearIv, new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        gearKey.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            if (mListener != null) mListener.onGearClicked();
        });
        r5.addView(gearKey, rowLp(0.95f, keyH, gap));

        mSubmitBtn = makeKey("확인", 14.5f, 0xFF343B45, 0xFF9AA4B2, () -> {
            flushComposition();
            String t = getText().trim();
            if (mListener != null && !t.isEmpty()) mListener.onSubmit(t);
        });
        r5.addView(mSubmitBtn, rowLp(1.9f, keyH, gap));

        LinearLayout.LayoutParams r5Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyH);
        r5Lp.topMargin = gap;
        addView(r5, r5Lp);

        updateSubmitStyle();
    }

    private void updateSubmitStyle() {
        if (mSubmitBtn == null) return;
        boolean hasText = !getText().trim().isEmpty();
        mSubmitBtn.setBackground(keyBg(hasText ? 0xFF197282 : 0xFF343B45));
        mSubmitBtn.setTextColor(hasText ? 0xFFFFFFFF : 0xFF8C96A4);
    }

    private void onCharKey(String s, boolean rawLiteral) {
        if (s == null || s.isEmpty()) return;
        if (rawLiteral || mMode != MODE_KO) {
            flushComposition();
            mCommitted.append(s);
            if (mMode == MODE_EN && mShift) {
                mShift = false;
                rebuildKeys();
            }
            notifyChanged();
            return;
        }
        char c = s.charAt(0);
        int choIdx = indexOf(CHO, c);
        int jungIdx = indexOf(JUNG, c);
        if (choIdx >= 0) {
            handleConsonant(choIdx, c);
        } else if (jungIdx >= 0) {
            handleVowel(jungIdx);
        } else {
            flushComposition();
            mCommitted.append(c);
        }
        if (mShift) {
            mShift = false;
            rebuildKeys();
        }
        notifyChanged();
    }

    private void handleConsonant(int choIdx, char ch) {
        if (mCho < 0) {
            mCho = choIdx;
            mJung = -1;
            mJong = 0;
            return;
        }
        if (mJung < 0) {
            // Two consonants in a row (chosung search: ㅎㄷㅈㄷㅊ)
            mCommitted.append(CHO[mCho]);
            mCho = choIdx;
            return;
        }
        int asJong = indexOf(JONG, ch);
        if (mJong == 0) {
            if (asJong > 0) {
                mJong = asJong;
            } else {
                flushComposition();
                mCho = choIdx;
            }
            return;
        }
        int combined = combineJong(mJong, ch);
        if (combined > 0) {
            mJong = combined;
        } else {
            flushComposition();
            mCho = choIdx;
        }
    }

    private void handleVowel(int jungIdx) {
        if (mCho < 0) {
            mCommitted.append(JUNG[jungIdx]);
            return;
        }
        if (mJung < 0) {
            mJung = jungIdx;
            return;
        }
        if (mJong == 0) {
            int combined = combineJung(mJung, jungIdx);
            if (combined >= 0) {
                mJung = combined;
            } else {
                flushComposition();
                mCommitted.append(JUNG[jungIdx]);
            }
            return;
        }
        // Split jongseong -> move trailing consonant to next syllable's choseong
        int[] split = splitJong(mJong);
        char nextChoChar = JONG[split[1]];
        mJong = split[0];
        flushComposition();
        mCho = indexOf(CHO, nextChoChar);
        mJung = jungIdx;
        mJong = 0;
    }

    private void onBackspace() {
        if (mJong > 0) {
            int[] split = splitJong(mJong);
            mJong = (split[0] > 0) ? split[0] : 0;
            notifyChanged();
            return;
        }
        if (mJung >= 0) {
            int base = splitJungFirst(mJung);
            mJung = (base >= 0) ? base : -1;
            notifyChanged();
            return;
        }
        if (mCho >= 0) {
            mCho = -1;
            notifyChanged();
            return;
        }
        if (mCommitted.length() > 0) {
            mCommitted.deleteCharAt(mCommitted.length() - 1);
            notifyChanged();
        }
    }

    private void flushComposition() {
        String comp = composeCurrent();
        if (!comp.isEmpty()) mCommitted.append(comp);
        mCho = -1;
        mJung = -1;
        mJong = 0;
    }

    private String composeCurrent() {
        if (mCho < 0) return "";
        if (mJung < 0) return String.valueOf(CHO[mCho]);
        int code = 0xAC00 + (mCho * 21 + mJung) * 28 + mJong;
        return String.valueOf((char) code);
    }

    private void notifyChanged() {
        updateSubmitStyle();
        if (mListener != null) mListener.onTextChanged(getText());
    }

    private static int combineJung(int first, int second) {
        // ㅗ(8): ㅏ(0)->ㅘ(9), ㅐ(1)->ㅙ(10), ㅣ(20)->ㅚ(11)
        if (first == 8 && second == 0) return 9;
        if (first == 8 && second == 1) return 10;
        if (first == 8 && second == 20) return 11;
        // ㅜ(13): ㅓ(4)->ㅝ(14), ㅔ(5)->ㅞ(15), ㅣ(20)->ㅟ(16)
        if (first == 13 && second == 4) return 14;
        if (first == 13 && second == 5) return 15;
        if (first == 13 && second == 20) return 16;
        // ㅡ(18): ㅣ(20)->ㅢ(19)
        if (first == 18 && second == 20) return 19;
        return -1;
    }

    private static int splitJungFirst(int j) {
        if (j == 9 || j == 10 || j == 11) return 8;
        if (j == 14 || j == 15 || j == 16) return 13;
        if (j == 19) return 18;
        return -1;
    }

    private static int combineJong(int jong, char c) {
        char j = JONG[jong];
        if (j == 'ㄱ' && c == 'ㅅ') return 3;  // ㄳ
        if (j == 'ㄴ' && c == 'ㅈ') return 5;  // ㄵ
        if (j == 'ㄴ' && c == 'ㅎ') return 6;  // ㄶ
        if (j == 'ㄹ' && c == 'ㄱ') return 9;  // ㄺ
        if (j == 'ㄹ' && c == 'ㅁ') return 10; // ㄻ
        if (j == 'ㄹ' && c == 'ㅂ') return 11; // ㄼ
        if (j == 'ㄹ' && c == 'ㅅ') return 12; // ㄽ
        if (j == 'ㄹ' && c == 'ㅌ') return 13; // ㄾ
        if (j == 'ㄹ' && c == 'ㅍ') return 14; // ㄿ
        if (j == 'ㄹ' && c == 'ㅎ') return 15; // ㅀ
        if (j == 'ㅂ' && c == 'ㅅ') return 18; // ㅄ
        return 0;
    }

    private static int[] splitJong(int jong) {
        switch (jong) {
            case 3: return new int[]{1, 19};   // ㄳ -> ㄱ, ㅅ
            case 5: return new int[]{4, 22};   // ㄵ -> ㄴ, ㅈ
            case 6: return new int[]{4, 27};   // ㄶ -> ㄴ, ㅎ
            case 9: return new int[]{8, 1};    // ㄺ -> ㄹ, ㄱ
            case 10: return new int[]{8, 16};  // ㄻ -> ㄹ, ㅁ
            case 11: return new int[]{8, 17};  // ㄼ -> ㄹ, ㅂ
            case 12: return new int[]{8, 19};  // ㄽ -> ㄹ, ㅅ
            case 13: return new int[]{8, 25};  // ㄾ -> ㄹ, ㅌ
            case 14: return new int[]{8, 26};  // ㄿ -> ㄹ, ㅍ
            case 15: return new int[]{8, 27};  // ㅀ -> ㄹ, ㅎ
            case 18: return new int[]{17, 19}; // ㅄ -> ㅂ, ㅅ
            default: return new int[]{0, jong};
        }
    }

    private static int indexOf(char[] arr, char c) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == c) return i;
        }
        return -1;
    }

    private static String[] toUpper(String[] arr) {
        String[] out = new String[arr.length];
        for (int i = 0; i < arr.length; i++) out[i] = arr[i].toUpperCase();
        return out;
    }

    private TextView makeKey(String label, float sp, int bgColor, int textColor, Runnable onTap) {
        TextView tv = new TextView(mCtx);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(label.length() > 1 ? mMedTf : mLightTf);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setBackground(keyBg(bgColor));
        tv.setOnClickListener(v -> {
            TouchBeep.play(mCtx);
            onTap.run();
        });
        return tv;
    }

    private LinearLayout.LayoutParams rowLp(float weight, int h, int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, weight);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private GradientDrawable keyBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(4));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * mCtx.getResources().getDisplayMetrics().density);
    }
}
