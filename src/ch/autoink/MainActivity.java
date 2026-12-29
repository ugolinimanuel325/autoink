package ch.autoink;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements InkView.Listener {
    static final int PICK = 1;
    static final long QUIET = 3000, LONGEST = 20000, RETRY = 30000;
    static final int[] COLORS = {0xff111111, 0xff1a4fd0, 0xffd02020, 0xff0a8040};

    final Handler ui = new Handler(Looper.getMainLooper());
    /** One worker does all writing, in order. It is shared, so a new window never writes next to an old one. */
    static final ExecutorService worker = Executors.newSingleThreadExecutor();

    Store store;
    SharedPreferences prefs;
    ArrayList<Page> pages;
    int at;
    InkView ink;
    TextView status, banner, updateBar, pageNo;
    Updater.Release update;
    View eraserButton, lassoButton;
    LinearLayout lassoBar, panel; // the panel holds all tools and messages and hides while the pen writes
    TextView dot;                  // stands for the panel while it is hidden
    private int tool;
    final TextView[] lassoButtons = new TextView[4]; // cut, copy, delete, paste
    final View[] pens = new View[COLORS.length];
    private long waitingSince;
    private boolean pageDirty;
    private String localError;

    private final Runnable saveTask = new Runnable() { public void run() { saveLocal(); } };
    private final Runnable syncTask = new Runnable() { public void run() { sync(); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("autoink", MODE_PRIVATE);
        store = new Store(new File(getFilesDir(), "notes"));
        try {
            // Wait for writes that an earlier window left in the queue, then read.
            pages = worker.submit(new Callable<ArrayList<Page>>() {
                public ArrayList<Page> call() throws IOException { return store.load(); }
            }).get();
        } catch (Exception e) {
            // Never start empty over notes that exist but could not be read.
            TextView t = new TextView(this);
            t.setPadding(60, 60, 60, 60);
            t.setTextSize(18);
            t.setText("The notes on this tablet could not be opened. Nothing was changed.\n\n" + e);
            setContentView(t);
            return;
        }
        buildViews();
        if (pages.isEmpty()) addPage();
        else go(Math.max(0, Math.min(pages.size() - 1, prefs.getInt("at", 0))));
        pen(0);
        ink.fingerDraws = prefs.getBoolean("finger", false);
        ink.plain = prefs.getBoolean("plain", false);
        showState();
        if (prefs.getBoolean("dirty", false)) syncSoon();
    }

    // ---- pages

    private void addPage() {
        long id = System.currentTimeMillis();
        for (Page p : pages) id = Math.max(id, p.id + 1);
        pages.add(new Page(id));
        saveOrder();
        go(pages.size() - 1);
    }

    private void go(int i) {
        ink.finish(false);
        saveLocal();
        at = i;
        prefs.edit().putInt("at", at).apply();
        ink.show(pages.get(at));
        pageNo.setText((at + 1) + " / " + pages.size());
    }

    private void removePage() {
        new AlertDialog.Builder(this).setMessage("Remove page " + (at + 1) + "? It also disappears from the PDF in Drive.")
                .setNegativeButton("Keep", null)
                .setPositiveButton("Remove", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ink.finish(false);
                        saveLocal();
                        final long id = pages.remove(at).id;
                        saveOrder();
                        worker.execute(new Runnable() { public void run() { store.trash(id); } });
                        if (pages.isEmpty()) addPage();
                        else go(Math.min(at, pages.size() - 1));
                        markDirty();
                    }
                }).show();
    }

    // ---- saving on the tablet

    @Override public void penDown() {
        if (localError == null) open(false);
        ui.removeCallbacks(syncTask); if (waitingSince > 0) scheduleSync(); }

    @Override public void changed() {
        pageDirty = true;
        ui.removeCallbacks(saveTask);
        ui.postDelayed(saveTask, 250);
        markDirty();
    }

    private void saveLocal() {
        ui.removeCallbacks(saveTask);
        if (!pageDirty) return;
        pageDirty = false;
        final Page p = pages.get(at).snapshot();
        write(new Callable<Void>() { public Void call() throws IOException { store.savePage(p); return null; } });
    }

    private void saveOrder() {
        final ArrayList<Long> ids = new ArrayList<Long>();
        for (Page p : pages) ids.add(p.id);
        write(new Callable<Void>() { public Void call() throws IOException { store.saveOrder(ids); return null; } });
    }

    private void write(final Callable<Void> job) {
        worker.execute(new Runnable() {
            public void run() {
                String error = null;
                try { job.call(); } catch (Exception e) { error = "NOT SAVED on the tablet: " + e.getMessage(); }
                final String result = error;
                ui.post(new Runnable() { public void run() { localError = result; showState(); } });
            }
        });
    }

    // ---- the PDF in Drive

    private void markDirty() {
        prefs.edit().putBoolean("dirty", true).putLong("change", prefs.getLong("change", 0) + 1).apply();
        syncSoon();
        showState();
    }

    private void syncSoon() {
        if (waitingSince == 0) waitingSince = SystemClock.uptimeMillis();
        scheduleSync();
    }

    /** After three quiet seconds; while writing goes on without a pause, every twenty seconds. */
    private void scheduleSync() {
        ui.removeCallbacks(syncTask);
        long now = SystemClock.uptimeMillis();
        ui.postAtTime(syncTask, Math.max(now, Math.min(now + QUIET, waitingSince + LONGEST)));
    }

    private void sync() {
        ui.removeCallbacks(syncTask);
        waitingSince = 0;
        final String uri = prefs.getString("uri", null);
        if (uri == null || !prefs.getBoolean("dirty", false)) return;
        final ArrayList<Page> copy = new ArrayList<Page>();
        for (Page p : pages) copy.add(p.snapshot());
        final long change = prefs.getLong("change", 0);
        final ContentResolver files = getApplicationContext().getContentResolver();
        worker.execute(new Runnable() {
            public void run() {
                Exception error = null;
                try {
                    byte[] pdf = Pdf.make(copy);
                    OutputStream o = files.openOutputStream(Uri.parse(uri), "wt");
                    if (o == null) throw new IOException("Drive did not open the file");
                    try { o.write(pdf); } finally { o.close(); }
                    // Written here, not on the screen's thread, so it also holds when the app is closing.
                    if (prefs.getLong("change", 0) == change) prefs.edit().putBoolean("dirty", false).apply();
                    prefs.edit().putLong("sent", System.currentTimeMillis()).remove("error").apply();
                } catch (Exception e) {
                    error = e;
                    prefs.edit().putString("error", e instanceof SecurityException || e instanceof FileNotFoundException
                            ? "lost" : String.valueOf(e.getMessage())).apply();
                }
                final boolean failed = error != null;
                ui.post(new Runnable() {
                    public void run() {
                        showState();
                        if (failed && !isDestroyed()) {
                            ui.removeCallbacks(syncTask);
                            ui.postDelayed(syncTask, RETRY);
                        }
                    }
                });
            }
        });
    }

    private void connect() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf").putExtra(Intent.EXTRA_TITLE, "AutoInk.pdf");
        try { startActivityForResult(i, PICK); }
        catch (ActivityNotFoundException e) { toast("This device has no file picker."); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (!String.valueOf(u.getAuthority()).startsWith("com.google.android.apps.docs")) {
            // The picker has just made this empty file for us in the wrong place.
            try { DocumentsContract.deleteDocument(getContentResolver(), u); } catch (Exception ignored) { }
            new AlertDialog.Builder(this).setMessage("That place is not Google Drive, so Claude could not read it. "
                    + "Try again and choose Drive in the menu (three lines) at the top left.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            toast("Drive allowed this only until the tablet restarts.");
        }
        prefs.edit().putString("uri", u.toString()).putBoolean("dirty", true).remove("error").remove("sent").apply();
        sync();
        showState();
    }

    // ---- updates

    private static final ExecutorService net = Executors.newSingleThreadExecutor();

    /** Quietly once per start and at most every hour, or with an answer in any case when asked for. */
    void lookForUpdate(final boolean asked) {
        long now = System.currentTimeMillis();
        if (!asked && Math.abs(now - prefs.getLong("looked", 0)) < 3600000) return;
        prefs.edit().putLong("looked", now).apply();
        if (asked) toast("Looking for an update");
        net.execute(new Runnable() {
            public void run() {
                Updater.Release r = null;
                String problem = null;
                try { r = Updater.latest(); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
                final Updater.Release found = r;
                final String error = problem;
                ui.post(new Runnable() {
                    public void run() {
                        if (isDestroyed()) return;
                        if (found != null && found.code > Updater.installed(MainActivity.this)) {
                            update = found;
                            showUpdate("Version " + found.name + " is ready. Tap here to install it."
                                    + (found.news.isEmpty() ? "" : "\n" + found.news));
                        } else if (asked) toast(error != null ? "Could not look for an update: " + error : "This is the newest version.");
                    }
                });
            }
        });
    }

    private void showUpdate(String text) { updateBar.setText(text); updateBar.setVisibility(View.VISIBLE); showDot(); }

    void installUpdate() {
        if (update == null) return;
        if (!Updater.allowed(this)) {
            toast("Turn on \"Allow from this source\", go back and tap the green bar again.");
            try { startActivity(Updater.allow(this)); } catch (ActivityNotFoundException e) { toast("Allow AutoInk to install apps in the settings."); }
            return;
        }
        ink.finish(false);
        saveLocal();
        final Updater.Release r = update;
        final Context app = getApplicationContext();
        updateBar.setText("Downloading version " + r.name);
        net.execute(new Runnable() {
            public void run() {
                String text = "Version " + r.name + " is ready. Tap here to install it.";
                try { Updater.install(app, r); }
                catch (Exception e) { text = "The update did not work: " + e.getMessage() + ". Tap to try again."; }
                final String result = text;
                ui.post(new Runnable() { public void run() { if (!isDestroyed()) showUpdate(result); } });
            }
        });
    }

    private void showState() {
        if (status == null) return;
        String uri = prefs.getString("uri", null), error = prefs.getString("error", null);
        boolean lost = "lost".equals(error);
        banner.setVisibility(uri == null || lost ? View.VISIBLE : View.GONE);
        banner.setText(lost ? "The PDF in Drive cannot be reached any more. Tap to make a new one."
                : "Tap here once to choose the Google Drive folder that Claude reads.");
        long sent = prefs.getLong("sent", 0);
        String when = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(sent));
        String s;
        if (localError != null) s = localError;
        else if (uri == null) s = "Saved on tablet only";
        else if (error != null) s = "Drive failed, trying again";
        else if (prefs.getBoolean("dirty", false)) s = "Sending soon";
        else s = "Given to Drive " + when;
        status.setText(s);
        // The bar mentions Drive only when something is wrong. The settings always tell.
        status.setVisibility(localError != null || (uri != null && error != null) ? View.VISIBLE : View.GONE);
        status.setTextColor(localError != null || error != null ? 0xffb00020 : 0xff4a5560);
        showDot();
        if (localError != null) open(true);
    }

    /** Leaving the app sends at once. */
    @Override protected void onStop() {
        if (ink != null) {
            ink.finish(false);
            saveLocal();
            sync();
        }
        super.onStop();
    }

    @Override protected void onStart() {
        super.onStart();
        if (ink == null) return;
        if (prefs.getBoolean("dirty", false)) syncSoon();
        lookForUpdate(false);
    }

    @Override protected void onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy(); }

    // ---- views

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private TextView button(LinearLayout bar, String label, String description, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setContentDescription(description);
        t.setTextSize(16);
        t.setTextColor(0xff1c2530);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(48));
        t.setPadding(dp(7), 0, dp(7), 0);
        t.setOnClickListener(l);
        bar.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        return t;
    }

    private View icon(LinearLayout bar, int picture, String description, View.OnClickListener l) {
        ImageView v = new ImageView(this);
        v.setImageResource(picture);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(description);
        v.setOnClickListener(l);
        bar.addView(v, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return v;
    }

    private GradientDrawable box(int fill, int line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(2), line);
        return g;
    }

    static final int ERASER = -1, LASSO = -2;

    private void pen(int which) {
        ink.finish(false);
        ink.unselect();
        ink.eraser = which == ERASER;
        ink.lasso = which == LASSO;
        if (which >= 0) ink.color = COLORS[which];
        for (int i = 0; i < pens.length; i++) pens[i].setBackground(box(i == which ? 0xffdce6f5 : 0, i == which ? 0xff4a78c0 : 0));
        tool = which;
        mark(eraserButton, which == ERASER);
        mark(lassoButton, which == LASSO);
        selection();
        showDot();
    }

    // ---- full screen

    void open(boolean yes) {
        panel.setVisibility(yes ? View.VISIBLE : View.GONE);
        dot.setVisibility(yes ? View.GONE : View.VISIBLE);
    }

    /** Shows the present tool, and "!" when the panel has something to say. */
    private void showDot() {
        boolean message = banner.getVisibility() == View.VISIBLE || updateBar.getVisibility() == View.VISIBLE
                || prefs.getString("error", null) != null || localError != null;
        dot.setText((tool < 0 ? "" : "\u25CF") + (message ? " !" : ""));
        dot.setTextSize(20);
        dot.setCompoundDrawablesWithIntrinsicBounds(tool == ERASER ? R.drawable.eraser : tool == LASSO ? R.drawable.lasso : 0, 0, 0, 0);
        dot.setTextColor(tool < 0 ? 0xff1c2530 : COLORS[tool]);
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) fullScreen();
    }

    /** No status bar and no navigation bar. A swipe from the edge brings them back for a moment. */
    private void fullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 28) try { // use the strip next to a camera notch as well
            WindowManager.LayoutParams p = getWindow().getAttributes();
            java.lang.reflect.Field f = WindowManager.LayoutParams.class.getField("layoutInDisplayCutoutMode");
            if (f.getInt(p) != 1) { f.setInt(p, 1); getWindow().setAttributes(p); }
        } catch (Exception ignored) { }
    }

    private void mark(View v, boolean on) { v.setBackground(box(on ? 0xffdce6f5 : 0, on ? 0xff4a78c0 : 0)); }

    /** The small bar over the page offers only what is possible now. */
    @Override public void selection() {
        boolean some = ink.hasSelection(), copied = !InkView.clipboard.isEmpty();
        for (int i = 0; i < 4; i++) lassoButtons[i].setVisibility((i < 3 ? some : copied) ? View.VISIBLE : View.GONE);
        lassoBar.setVisibility(ink.lasso && !ink.held() && (some || copied) ? View.VISIBLE : View.GONE);
    }

    private void step(boolean undo) {
        ink.finish(false);
        Page p = pages.get(at);
        if (undo ? p.step(p.undo, p.redo) : p.step(p.redo, p.undo)) { ink.refresh(); changed(); }
    }

    private void buildViews() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true); // nothing goes through to the paper

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        String[] names = {"Black pen", "Blue pen", "Red pen", "Green pen"};
        for (int i = 0; i < COLORS.length; i++) {
            final int k = i;
            TextView t = button(bar, "\u25CF", names[i], new View.OnClickListener() { public void onClick(View v) { pen(k); } });
            t.setTextSize(24);
            t.setTextColor(COLORS[i]);
            pens[i] = t;
        }
        View line = new View(this);
        line.setBackgroundColor(0xffc4ccd6);
        LinearLayout.LayoutParams thin = new LinearLayout.LayoutParams(dp(1), dp(24));
        thin.leftMargin = thin.rightMargin = dp(8);
        bar.addView(line, thin);
        eraserButton = icon(bar, R.drawable.eraser, "Eraser", new View.OnClickListener() { public void onClick(View v) { pen(ERASER); } });
        lassoButton = icon(bar, R.drawable.lasso, "Lasso", new View.OnClickListener() { public void onClick(View v) { pen(LASSO); } });
        icon(bar, R.drawable.undo, "Undo", new View.OnClickListener() { public void onClick(View v) { step(true); } });
        icon(bar, R.drawable.redo, "Redo", new View.OnClickListener() { public void onClick(View v) { step(false); } });
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(bar);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        status = new TextView(this);
        status.setTextSize(12);
        status.setMaxWidth(dp(150));
        status.setPadding(dp(8), 0, dp(8), 0);
        top.addView(status);
        pageNo = button(top, "", "Pages", new View.OnClickListener() { public void onClick(View v) { pagesMenu(); } });
        icon(top, R.drawable.settings, "Settings", new View.OnClickListener() { public void onClick(View v) { settings(); } });
        top.setBackgroundColor(0xf5f3f5f8);
        panel.addView(top);

        banner = new TextView(this);
        banner.setTextSize(16);
        banner.setTextColor(Color.WHITE);
        banner.setBackgroundColor(0xff2a5db0);
        banner.setPadding(dp(16), dp(12), dp(16), dp(12));
        banner.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { connect(); } });
        panel.addView(banner);

        updateBar = new TextView(this);
        updateBar.setTextSize(16);
        updateBar.setTextColor(Color.WHITE);
        updateBar.setBackgroundColor(0xff0a7048);
        updateBar.setPadding(dp(16), dp(12), dp(16), dp(12));
        updateBar.setVisibility(View.GONE);
        updateBar.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { installUpdate(); } });
        panel.addView(updateBar);

        ink = new InkView(this);
        ink.listener = this;
        lassoBar = new LinearLayout(this);
        lassoBar.setBackground(box(0xffffffff, 0xff4a78c0));
        lassoBar.setPadding(dp(6), 0, dp(6), 0);
        lassoButtons[0] = button(lassoBar, "Cut", "Cut", new View.OnClickListener() { public void onClick(View v) { ink.copy(); ink.delete(); } });
        lassoButtons[1] = button(lassoBar, "Copy", "Copy", new View.OnClickListener() { public void onClick(View v) { ink.copy(); toast("Copied. Paste puts it into the middle of the screen, on any page."); } });
        lassoButtons[2] = button(lassoBar, "Delete", "Delete", new View.OnClickListener() { public void onClick(View v) { ink.delete(); } });
        lassoButtons[3] = button(lassoBar, "Paste", "Paste", new View.OnClickListener() { public void onClick(View v) { ink.paste(); } });
        lassoBar.setVisibility(View.GONE);
        dot = new TextView(this);
        dot.setContentDescription("Show the tools");
        dot.setGravity(Gravity.CENTER);
        dot.setMinWidth(dp(44));
        dot.setPadding(dp(8), 0, dp(8), 0);
        dot.setBackground(box(0xd8ffffff, 0x604a78c0));
        dot.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { open(true); } });

        // Everything floats over the paper, so the paper has the whole screen and never jumps.
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.addView(panel);
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        under.gravity = Gravity.CENTER_HORIZONTAL;
        under.topMargin = dp(8);
        stack.addView(lassoBar, under);
        FrameLayout root = new FrameLayout(this);
        root.addView(ink);
        root.addView(stack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.TOP | Gravity.RIGHT);
        corner.topMargin = corner.rightMargin = dp(8);
        root.addView(dot, corner);
        open(true);
        setContentView(root);
    }

    // ---- menus

    /** A list to choose from. Every label is followed by what it does. */
    private void menu(String title, Object... entries) {
        final ArrayList<String> labels = new ArrayList<String>();
        final ArrayList<Runnable> jobs = new ArrayList<Runnable>();
        for (int i = 0; i < entries.length; i += 2) if (entries[i] != null) {
            labels.add((String) entries[i]);
            jobs.add((Runnable) entries[i + 1]);
        }
        new AlertDialog.Builder(this).setTitle(title).setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) { jobs.get(which).run(); }
        }).show();
    }

    void newPage() { addPage(); markDirty(); }

    private void pagesMenu() {
        menu("Page " + (at + 1) + " of " + pages.size(),
                at < pages.size() - 1 ? "Next page" : null, new Runnable() { public void run() { go(at + 1); } },
                at > 0 ? "Previous page" : null, new Runnable() { public void run() { go(at - 1); } },
                "New page", new Runnable() { public void run() { newPage(); } },
                "Remove this page", new Runnable() { public void run() { removePage(); } });
    }

    private void settings() {
        menu("Settings",
                "Paper: " + (ink.plain ? "plain" : "squares"), new Runnable() { public void run() {
                    ink.plain = !ink.plain;
                    prefs.edit().putBoolean("plain", ink.plain).apply();
                    ink.invalidate();
                } },
                "Write with a finger: " + (ink.fingerDraws ? "on" : "off"), new Runnable() { public void run() {
                    ink.fingerDraws = !ink.fingerDraws;
                    prefs.edit().putBoolean("finger", ink.fingerDraws).apply();
                } },
                "Send to Drive now (" + status.getText() + ")", new Runnable() { public void run() {
                    ink.finish(false);
                    saveLocal();
                    prefs.edit().putBoolean("dirty", true).apply();
                    sync();
                    showState();
                } },
                "Choose another Drive folder", new Runnable() { public void run() { connect(); } },
                "Look for an update (this is " + Updater.version(this) + ")", new Runnable() { public void run() { lookForUpdate(true); } });
    }
}
