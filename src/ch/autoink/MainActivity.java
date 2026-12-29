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
    View eraserButton;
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

    @Override public void penDown() { ui.removeCallbacks(syncTask); if (waitingSince > 0) scheduleSync(); }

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

    private void showUpdate(String text) { updateBar.setText(text); updateBar.setVisibility(View.VISIBLE); }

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
        status.setTextColor(localError != null || error != null ? 0xffb00020 : 0xff4a5560);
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
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setOnClickListener(l);
        bar.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        return t;
    }

    private GradientDrawable box(int fill, int line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(2), line);
        return g;
    }

    private void pen(int which) { // -1 is the eraser
        ink.eraser = which < 0;
        if (which >= 0) ink.color = COLORS[which];
        for (int i = 0; i < pens.length; i++) pens[i].setBackground(box(i == which ? 0xffdce6f5 : 0, i == which ? 0xff4a78c0 : 0));
        eraserButton.setBackground(box(which < 0 ? 0xffdce6f5 : 0, which < 0 ? 0xff4a78c0 : 0));
    }

    private void step(boolean undo) {
        ink.finish(false);
        Page p = pages.get(at);
        if (undo ? p.step(p.undo, p.redo) : p.step(p.redo, p.undo)) { ink.refresh(); changed(); }
    }

    private void buildViews() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff3f5f8);
        root.setFitsSystemWindows(true);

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
        eraserButton = button(bar, "Eraser", "Eraser", new View.OnClickListener() { public void onClick(View v) { pen(-1); } });
        button(bar, "Undo", "Undo", new View.OnClickListener() { public void onClick(View v) { step(true); } });
        button(bar, "Redo", "Redo", new View.OnClickListener() { public void onClick(View v) { step(false); } });
        button(bar, "\u25C0", "Previous page", new View.OnClickListener() { public void onClick(View v) { if (at > 0) go(at - 1); } });
        pageNo = button(bar, "", "Page number", null);
        button(bar, "\u25B6", "Next page", new View.OnClickListener() { public void onClick(View v) { if (at < pages.size() - 1) go(at + 1); } });
        button(bar, "+ Page", "New page", new View.OnClickListener() { public void onClick(View v) { addPage(); markDirty(); } });
        button(bar, "More", "More", new View.OnClickListener() { public void onClick(View v) { more(); } });
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(bar);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        status = new TextView(this);
        status.setTextSize(12);
        status.setMaxWidth(dp(150));
        status.setPadding(dp(8), 0, dp(12), 0);
        top.addView(status);
        root.addView(top);

        banner = new TextView(this);
        banner.setTextSize(16);
        banner.setTextColor(Color.WHITE);
        banner.setBackgroundColor(0xff2a5db0);
        banner.setPadding(dp(16), dp(12), dp(16), dp(12));
        banner.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { connect(); } });
        root.addView(banner);

        updateBar = new TextView(this);
        updateBar.setTextSize(16);
        updateBar.setTextColor(Color.WHITE);
        updateBar.setBackgroundColor(0xff0a7048);
        updateBar.setPadding(dp(16), dp(12), dp(16), dp(12));
        updateBar.setVisibility(View.GONE);
        updateBar.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { installUpdate(); } });
        root.addView(updateBar);

        ink = new InkView(this);
        ink.listener = this;
        root.addView(ink, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void more() {
        String[] items = {"Write with a finger: " + (ink.fingerDraws ? "on, tap to turn off" : "off, tap to turn on"),
                "Remove this page", "Send to Drive now", "Choose another Drive folder",
                ink.plain ? "Paper: plain, tap for squares" : "Paper: squares, tap for plain",
                "Look for an update (this is version " + Updater.installed(this) + ")"};
        new AlertDialog.Builder(this).setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) {
                switch (which) {
                    case 0:
                        ink.fingerDraws = !ink.fingerDraws;
                        prefs.edit().putBoolean("finger", ink.fingerDraws).apply();
                        break;
                    case 1: removePage(); break;
                    case 2:
                        ink.finish(false);
                        saveLocal();
                        prefs.edit().putBoolean("dirty", true).apply();
                        sync();
                        showState();
                        break;
                    case 3: connect(); break;
                    case 5: lookForUpdate(true); break;
                    default:
                        ink.plain = !ink.plain;
                        prefs.edit().putBoolean("plain", ink.plain).apply();
                        ink.invalidate();
                }
            }
        }).show();
    }
}
