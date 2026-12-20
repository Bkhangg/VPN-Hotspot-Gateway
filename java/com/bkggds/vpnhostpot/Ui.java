package com.bkggds.vpnhostpot;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * Small programmatic UI kit: two-colour palette (navy + mint) and shape helpers.
 */
final class Ui {
    // Navy base
    static final int BG = Color.parseColor("#0B1220");
    static final int SURFACE = Color.parseColor("#111B2B");
    static final int SURFACE2 = Color.parseColor("#19263A");
    static final int BORDER = Color.parseColor("#223149");
    static final int SCRIM = Color.parseColor("#B3060A12");
    // Mint accent
    static final int ACCENT = Color.parseColor("#2DD4BF");
    static final int ACCENT_DARK = Color.parseColor("#0F766E");
    static final int ACCENT_SOFT = Color.parseColor("#123337");
    // Text
    static final int TEXT = Color.parseColor("#F3F6FA");
    static final int MUTED = Color.parseColor("#8D9DB1");
    static final int MUTED2 = Color.parseColor("#64748B");
    static final int RIPPLE = Color.parseColor("#2E2DD4BF");
    static final int RIPPLE_DARK = Color.parseColor("#330B1220");

    private static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(int fill, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static GradientDrawable roundedStroke(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        GradientDrawable g = rounded(fill, radiusDp, c);
        g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    static GradientDrawable circle(int fill, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        return g;
    }

    static RippleDrawable ripple(Context c, Drawable content, int rippleColor, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content,
                rounded(Color.WHITE, radiusDp, c));
    }

    static RippleDrawable rippleCircle(Context c, Drawable content, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    static TextView tv(Context c, CharSequence text, float sizeSp, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(Lang.t(c, text == null ? "" : text.toString()));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setTypeface(medium ? MEDIUM : REGULAR);
        t.setLineSpacing(0f, 1.18f);
        return t;
    }

    static ViewGroup.MarginLayoutParams margins(ViewGroup.MarginLayoutParams lp, Context c, int l, int t, int r, int b) {
        lp.leftMargin = dp(c, l);
        lp.topMargin = dp(c, t);
        lp.rightMargin = dp(c, r);
        lp.bottomMargin = dp(c, b);
        return lp;
    }
}
