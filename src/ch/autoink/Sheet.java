package ch.autoink;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;

/** A small sheet of paper on top of everything: a title and rows that do something. All menus and questions use it. */
final class Sheet {
    interface Answer { void is(String text); }

    private final Activity a;
    private final Dialog dialog;
    private final LinearLayout body;

    Sheet(Activity a, String title) {
        this.a = a;
        dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        body = Look.column(a);
        body.setPadding(0, dp(22), 0, dp(12));
        TextView t = Look.text(a, title, 22, Look.INK, Look.NAME);
        t.setPadding(dp(24), 0, dp(24), dp(10));
        body.addView(t);
    }

    private int dp(float v) { return Look.dp(a, v); }

    Sheet say(String text) {
        TextView t = Look.text(a, text, 15, Look.SOFT, Look.TEXT);
        t.setPadding(dp(24), 0, dp(24), dp(10));
        body.addView(t);
        return this;
    }

    Sheet row(String label, String detail, Runnable job) { return row(label, detail, false, job); }

    Sheet row(String label, String detail, boolean chosen, final Runnable job) {
        LinearLayout r = Look.column(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(52));
        r.setPadding(dp(24), dp(8), dp(24), dp(8));
        r.setContentDescription(label);
        TextView name = Look.text(a, label, 16, Look.INK, Look.LABEL);
        if (chosen) { Look.chosen(name, true); name.setPadding(dp(8), dp(4), dp(8), dp(4)); }
        r.addView(name, Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (detail != null) r.addView(Look.text(a, detail, 14, Look.SOFT, Look.TEXT));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dialog.dismiss(); job.run(); } });
        body.addView(r);
        return this;
    }

    void show() {
        ScrollView s = new ScrollView(a);
        s.setBackground(Look.shape(a, Look.PAPER, 20, 0));
        s.addView(body);
        dialog.setContentView(s, new ViewGroup.LayoutParams(Math.min(dp(400), Look.screenWidth(a) - dp(48)), ViewGroup.LayoutParams.WRAP_CONTENT));
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        // Taking the focus only afterwards keeps the system's bars hidden.
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();
        w.getDecorView().setSystemUiVisibility(a.getWindow().getDecorView().getSystemUiVisibility());
        w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    /** One line of text. An empty answer changes nothing. */
    static void ask(Activity a, String title, String now, String button, final Answer answer) {
        final Sheet s = new Sheet(a, title);
        final EditText e = new EditText(a);
        e.setText(now);
        e.setSelectAllOnFocus(true);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setTextSize(18);
        e.setTextColor(Look.INK);
        e.setTypeface(Look.TEXT);
        LinearLayout.LayoutParams p = Look.size(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        s.body.addView(e, Look.margins(p, s.dp(20), 0, s.dp(20), s.dp(6)));
        final Runnable done = new Runnable() { public void run() {
            String t = e.getText().toString().trim();
            if (!t.isEmpty()) answer.is(t);
        } };
        s.row(button, null, true, done);
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int action, KeyEvent k) { s.dialog.dismiss(); done.run(); return true; }
        });
        s.dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        s.show();
        e.requestFocus();
        e.postDelayed(new Runnable() { public void run() {
            ((InputMethodManager) s.a.getSystemService(Activity.INPUT_METHOD_SERVICE)).showSoftInput(e, 0);
        } }, 200);
    }
}
