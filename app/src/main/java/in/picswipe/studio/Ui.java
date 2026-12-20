package in.picswipe.studio;

import static android.view.Gravity.*;
import static android.view.ViewGroup.LayoutParams.*;

import android.app.Activity;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.util.*;
import android.view.*;
import android.widget.*;

import java.text.*;
import java.util.*;

abstract class Ui extends Activity {
    static final int F = MATCH_PARENT, W = WRAP_CONTENT;
    static final int INK = 0xff1e1b31,
            DIM = 0xff66637a,
            PURPLE = 0xff623de6,
            LILAC = 0xffebe6ff,
            BG = 0xfffaf9fe,
            RED = 0xffbc2444,
            GREEN = 0xff006545,
            WHITE = 0xffffffff,
            NIGHT = 0xff0e0e14,
            LIGHT = 0xffc4c2d1,
            LINE = 0xffe8e6ee;
    FrameLayout root;
    boolean hindi;
    SharedPreferences prefs;

    int d(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    int width() {
        return getResources().getConfiguration().screenWidthDp;
    }

    int height() {
        return getResources().getConfiguration().screenHeightDp;
    }

    String t(String en, String hi) {
        return hindi ? hi : en;
    }

    String num(int n) {
        return NumberFormat.getIntegerInstance(new Locale("en", "IN")).format(n);
    }

    String amount(int n) {
        return num(n) + t(n == 1 ? " photo" : " photos", " फ़ोटो");
    }

    String date(long stamp) {
        return stamp > 0
                ? new SimpleDateFormat(
                                "d MMM yyyy", hindi ? new Locale("hi", "IN") : Locale.ENGLISH)
                        .format(new Date(stamp))
                : "";
    }

    String bytes(long n) {
        return android.text.format.Formatter.formatShortFileSize(this, n);
    }

    void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("picswipe", MODE_PRIVATE);
        hindi = prefs.getBoolean("hi", true);
        getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        root.setOnApplyWindowInsetsListener(
                (v, w) -> {
                    Insets i =
                            w.getInsets(
                                    WindowInsets.Type.systemBars()
                                            | WindowInsets.Type.displayCutout());
                    v.setPadding(i.left, i.top, i.right, i.bottom);
                    return w;
                });
        setContentView(root);
    }

    LinearLayout screen(boolean night) {
        root.removeAllViews();
        root.setBackgroundColor(night ? NIGHT : BG);
        WindowInsetsController wc = getWindow().getInsetsController();
        int flags =
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (Build.VERSION.SDK_INT == 30) {
            View decor = getWindow().getDecorView();
            int mask =
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(
                    (decor.getSystemUiVisibility() & ~mask) | (night ? 0 : mask));
        }
        if (wc != null) {
            wc.setSystemBarsAppearance(night ? 0 : flags, flags);
            wc.show(WindowInsets.Type.systemBars());
        }
        LinearLayout l = col();
        root.addView(l, new FrameLayout.LayoutParams(F, F));
        return l;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(CENTER_VERTICAL);
        return l;
    }

    void pad(View v, int x, int y) {
        v.setPadding(d(x), d(y), d(x), d(y));
    }

    void put(LinearLayout p, View v, int w, int h) {
        p.addView(v, new LinearLayout.LayoutParams(w, h));
    }

    void margin(LinearLayout p, View v, int w, int h, int x, int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMargins(d(x), d(top), d(x), d(bottom));
        p.addView(v, lp);
    }

    void flex(LinearLayout p, View v) {
        p.addView(
                v,
                p.getOrientation() == LinearLayout.VERTICAL
                        ? new LinearLayout.LayoutParams(F, 0, 1)
                        : new LinearLayout.LayoutParams(0, F, 1));
    }

    void gap(LinearLayout p, int dp) {
        put(p, new Space(this), d(dp), d(dp));
    }

    void spring(LinearLayout p) {
        flex(p, new Space(this));
    }

    void frame(FrameLayout p, View child, int w, int h, int gravity) {
        p.addView(child, new FrameLayout.LayoutParams(w, h, gravity));
    }

    GradientDrawable round(int c, int r) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(c);
        shape.setCornerRadius(d(r));
        return shape;
    }

    void click(View v, Runnable cb) {
        v.setOnClickListener(b -> cb.run());
        v.setFocusable(true);
        v.setForeground(
                new RippleDrawable(ColorStateList.valueOf(0x286052a0), null, round(WHITE, 16)));
    }

    TextView text(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setTypeface(
                Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL),
                bold ? Typeface.BOLD : Typeface.NORMAL);
        v.setGravity(CENTER_VERTICAL);
        v.setIncludeFontPadding(false);
        if (size >= 22) v.setLetterSpacing(hindi ? 0 : -.025f);
        return v;
    }

    TextView line(String s, int size, int color, boolean bold) {
        TextView v = text(s, size, color, bold);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    TextView center(String s, int size, int color, boolean bold) {
        TextView v = text(s, size, color, bold);
        v.setGravity(CENTER);
        return v;
    }

    Drawable drawable(int res, int color, int size) {
        Drawable b = getDrawable(res).mutate();
        b.setTint(color);
        b.setBounds(0, 0, d(size), d(size));
        return b;
    }

    TextView pill(String title, int icon, int fg, int bg, Runnable cb) {
        TextView v = line(title, 15, fg, true);
        v.setGravity(CENTER);
        pad(v, 14, 0);
        v.setBackground(round(bg, 17));
        if (icon != 0) {
            v.setCompoundDrawablesRelative(drawable(icon, fg, 19), null, null, null);
            v.setCompoundDrawablePadding(d(7));
        }
        if (cb != null) click(v, cb);
        return v;
    }

    ImageView icon(int res, int c, int inner) {
        ImageView v = new ImageView(this);
        v.setImageDrawable(drawable(res, c, inner));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return v;
    }

    ImageView iconButton(int res, String desc, int color, int bg, Runnable cb) {
        ImageView v = icon(res, color, 24);
        pad(v, 11, 11);
        if (bg != 0) v.setBackground(round(bg, 25));
        v.setContentDescription(desc);
        click(v, cb);
        return v;
    }

    ImageView logo(int radius) {
        ImageView v = new ImageView(this);
        v.setImageResource(R.drawable.mark);
        v.setBackground(round(PURPLE, radius));
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        return v;
    }

    ScrollView scroll(LinearLayout p, LinearLayout body) {
        ScrollView wrap = new ScrollView(this);
        wrap.setVerticalScrollBarEnabled(false);
        wrap.setFillViewport(true);
        wrap.addView(body, new FrameLayout.LayoutParams(F, W));
        flex(p, wrap);
        return wrap;
    }

    void loading(LinearLayout p) {
        FrameLayout wrap = new FrameLayout(this);
        frame(wrap, new ProgressBar(this), d(40), d(40), CENTER);
        flex(p, wrap);
    }

    void empty(LinearLayout p, int res, String title, String message) {
        LinearLayout body = col();
        body.setGravity(CENTER);
        pad(body, 28, 16);
        ImageView ic = icon(res, PURPLE, 34);
        ic.setBackground(round(LILAC, 26));
        pad(ic, 20, 20);
        put(body, ic, d(76), d(76));
        gap(body, 18);
        put(body, center(title, 21, INK, true), F, W);
        gap(body, 9);
        TextView desc = center(message, 15, DIM, false);
        desc.setLineSpacing(d(4), 1);
        put(body, desc, F, W);
        scroll(p, body);
    }
}
