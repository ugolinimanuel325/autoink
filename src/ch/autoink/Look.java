package ch.autoink;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** The look of the app in one place. What it is meant to be stands in DESIGN.md. */
final class Look {
    static final int INK = 0xff1b2a41, SOFT = 0xff5d6b80, LINE = 0xffd9e0e8, PAPER = 0xffffffff, DESK = 0xffe7ecf2,
            BLUE = 0xff2447b5, MARK = 0xffffe14d, WARN = 0xffb3261e, SQUARES = 0xffe9eef4,
            EMPTY = 0x80ffffff, DASHES = 0xffa9b5c4, BLUE_WASH = 0x142447b5, INK_WASH = 0x501b2a41;
    /** Claude's pen. The alpha marks it: 253 and 252 take turns, so that one thing it wrote can be told from the next. */
    static final int CLAUDE = 0xfd7b3fb5, CLAUDE_TOO = 0xfc7b3fb5, VIOLET = 0xff7b3fb5;
    /** The highlighter's ink. The alpha 254 marks it as such: it always lies under the writing. */
    static final int HIGHLIGHT = 0xfeffec6e;
    static final int[] PENS = {0xff111111, 0xff1a4fd0, 0xffd02020, 0xff0a8040};
    static final Typeface NAME = Typeface.create("serif", Typeface.BOLD), TEXT = Typeface.create("sans-serif", Typeface.NORMAL),
            LABEL = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable shape(Context c, int fill, float radius, int line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        if (line != 0) g.setStroke(Math.max(1, dp(c, 1)), line);
        return g;
    }

    /** Something that lies on the paper: white, round, a fine line and a soft shadow. */
    static <V extends View> V floating(V v, float radius) {
        v.setBackground(shape(v.getContext(), PAPER, radius, LINE));
        v.setElevation(dp(v.getContext(), 6));
        v.setClickable(true); // nothing goes through to the paper
        return v;
    }

    static String date(long t) { return new SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(new Date(t)); }

    static String time(long t) { return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(t)); }

    static TextView text(Context c, String s, float size, int color, Typeface face) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }

    static ImageView icon(Context c, int picture, String description, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageResource(picture);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(description);
        if (l != null) v.setOnClickListener(l);
        return v;
    }

    /** What is chosen looks as if somebody had gone over it with a marker. */
    static void chosen(View v, boolean yes) { v.setBackground(yes ? new Marker() : null); }

    private static final class Marker extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Marker() { paint.setColor(MARK); }
        @Override protected void onBoundsChange(Rect b) {
            float w = b.width(), h = b.height(), l = b.left, t = b.top, in = Math.min(w, h);
            path.reset();
            path.moveTo(l + in * 0.10f, t + h * 0.24f);
            path.quadTo(l + w * 0.5f, t + h * 0.13f, l + w - in * 0.05f, t + h * 0.17f);
            path.quadTo(l + w - in * 0.01f, t + h * 0.45f, l + w - in * 0.09f, t + h * 0.79f);
            path.quadTo(l + w * 0.5f, t + h * 0.84f, l + in * 0.05f, t + h * 0.87f);
            path.quadTo(l + in * 0.01f, t + h * 0.5f, l + in * 0.10f, t + h * 0.24f);
            path.close();
        }
        @Override public void draw(Canvas c) { c.drawPath(path, paint); }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static LinearLayout.LayoutParams size(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int l, int t, int r, int b) { p.setMargins(l, t, r, b); return p; }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Comes and goes softly and quickly. */
    static void show(final View v, boolean yes) {
        if (yes == (v.getTag() != Boolean.FALSE) && yes == (v.getVisibility() == View.VISIBLE)) return;
        v.setTag(yes);
        v.animate().cancel();
        if (yes) {
            if (v.getVisibility() != View.VISIBLE) { v.setAlpha(0); v.setVisibility(View.VISIBLE); }
            v.animate().alpha(1).setDuration(140).withEndAction(null);
        } else v.animate().alpha(0).setDuration(140).withEndAction(new Runnable() {
            public void run() { if (v.getTag() == Boolean.FALSE) v.setVisibility(View.GONE); }
        });
    }

    static int screenWidth(Activity a) { return a.getResources().getDisplayMetrics().widthPixels; }
}
