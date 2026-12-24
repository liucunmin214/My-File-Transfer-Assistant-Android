package com.myfiletransfer.assistant;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 统一的浅色主题与控件工厂，配色与桌面端保持一致。 */
final class Ui {
    static final int ACCENT = 0xFF5B3DF5;
    static final int ACCENT_DARK = 0xFF4C31D6;
    static final int ACCENT_SOFT = 0xFFF1EEFF;
    static final int BG = 0xFFF6F7FB;
    static final int CARD = 0xFFFFFFFF;
    static final int TEXT = 0xFF1B1E28;
    static final int MUTED = 0xFF5F6673;
    static final int LINE = 0xFFE6E8EE;

    private Ui() {}

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable round(int fill, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable roundStroke(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable d = round(fill, radiusDp, c);
        d.setStroke(dp(c, 1), stroke);
        return d;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(roundStroke(CARD, LINE, 14, c));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return l;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static TextView sectionTitle(Context c, String s) {
        TextView t = text(c, s, 16, TEXT);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView hint(Context c, String s) {
        TextView t = text(c, s, 12.5f, MUTED);
        t.setLineSpacing(dp(c, 2), 1f);
        return t;
    }

    static EditText input(Context c, String value, String hintText) {
        EditText e = new EditText(c);
        e.setText(value);
        e.setHint(hintText);
        e.setTextSize(14);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setSingleLine(true);
        e.setBackground(roundStroke(CARD, LINE, 10, c));
        int p = dp(c, 10);
        e.setPadding(p, p, p, p);
        return e;
    }

    static Button primary(Context c, String s) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(14);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackground(round(ACCENT, 10, c));
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    static Button secondary(Context c, String s) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(14);
        b.setTextColor(TEXT);
        b.setAllCaps(false);
        b.setBackground(roundStroke(CARD, LINE, 10, c));
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    static void margin(View v, int left, int top, int right, int bottom) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        if (lp == null) return;
        lp.setMargins(left, top, right, bottom);
        v.setLayoutParams(lp);
    }

    static LinearLayout.LayoutParams lpMatchWidth(Context c) {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams lpWeight(Context c, float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    static void divider(Context c, LinearLayout parent) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.5f)));
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 8);
        parent.addView(v, lp);
    }
}