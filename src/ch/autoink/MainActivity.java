package ch.autoink;

import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Puts the parts together: the paper, the tools over it, the desk with all notes, saving, Drive and updates. */
public final class MainActivity extends Activity implements InkView.Listener, Library.Host {
    static final int PICK = 1;
    static final long QUIET = 3000, LONGEST = 20000, RETRY = 30000;
    static final long ASK = 8000, ASK_LATER = 60000, ACTIVE = 15 * 60000;
    static final int HIGHLIGHTER = 4, ERASER = -1, LASSO = -2; // 0 to 3 are the pens

    final Handler ui = new Handler(Looper.getMainLooper());
    /** All files of the app are read and written on this one thread, in order, also across a restart of the window. */
    static final ExecutorService disk = Executors.newSingleThreadExecutor();
    /** Drive can be slow, so it has its own thread. */
    static final ExecutorService drive = Executors.newSingleThreadExecutor();
    static final ExecutorService net = Executors.newSingleThreadExecutor(), mail = Executors.newSingleThreadExecutor();
    private static final Pdf pdf = new Pdf(); // used on the Drive thread only

    Store store;
    SharedPreferences prefs;
    Shelf shelf;
    Shelf.Note note; // the open note, or null while there is none
    Page page;
    InkView ink;
    Library library;
    Updater.Release update;

    LinearLayout panel, lassoBar, messages;
    TextView noteName, noteDate, banner, updateBar, trouble, answerBar;
    final View[] tools = new View[7]; // pens, highlighter, eraser, lasso
    final TextView[] lassoButtons = new TextView[4]; // cut, copy, delete, paste
    private LinearLayout stack, wide, narrow, nameBox, toolBox;
    private FrameLayout settingsBox;
    private HorizontalScrollView toolScroll;
    private View badge;
    private int tool;
    private long waitingSince;
    private boolean inkDirty;
    private String localError;
    private Hand hand;
    private long active;      // the last time the person did something
    private boolean asking;
    private long answeredNote; // where the message about an answer leads
    private float answeredAt;

    private final Runnable saveTask = new Runnable() { public void run() { saveLocal(); } };
    private final Runnable askTask = new Runnable() { public void run() { ask(); } };
    private final Runnable syncTask = new Runnable() { public void run() { sync(); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("autoink", MODE_PRIVATE);
        store = new Store(new File(getFilesDir(), "notes"));
        try {
            shelf = disk.submit(new Callable<Shelf>() { public Shelf call() throws Exception { return store.loadShelf(); } }).get();
        } catch (Exception e) {
            // Never start empty over notes that exist but could not be read.
            TextView t = Look.text(this, "The notes on this tablet could not be opened. Nothing was changed.\n\n" + e, 18, Look.INK, Look.TEXT);
            t.setPadding(60, 60, 60, 60);
            setContentView(t);
            return;
        }
        buildViews();
        pen(0);
        ink.fingerDraws = prefs.getBoolean("finger", false);
        ink.plain = prefs.getBoolean("plain", false);
        Shelf.Note last = shelf.find(prefs.getLong("open", 0));
        if (last != null) openNote(last);
        else if (shelf.notes.isEmpty()) newNote(null);
        else showDesk(true);
        showState();
        int version = Updater.installed(this);
        if (prefs.getInt("version", 0) != version) { // the PDF says what this version can do
            prefs.edit().putInt("version", version).apply();
            if (prefs.getString("uri", null) != null) markDirty();
        }
        if (prefs.getBoolean("dirty", false)) syncSoon();
        if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) onNewIntent(getIntent());
    }

    // ---- notes

    @Override public Shelf shelf() { return shelf; }

    @Override public void newNote(String folder) {
        String name = new SimpleDateFormat("EEEE, HH:mm", Locale.ENGLISH).format(new Date()); // the date is kept anyway
        openNote(shelf.add(name, folder));
        saveShelf();
    }

    @Override public void openNote(final Shelf.Note n) {
        if (n != note) {
            closeNote();
            try { page = disk.submit(new Callable<Page>() { public Page call() throws IOException { return store.load(n.id); } }).get(); }
            catch (Exception e) { say("This note could not be opened: " + e.getMessage()); return; }
            page.edited = n.edited;
            note = n;
            prefs.edit().putLong("open", n.id).apply();
            ink.show(page);
        }
        if (n.id == answeredNote) { answerBar.setVisibility(View.GONE); showBadge(); }
        showName();
        showDesk(false);
        slips(true);
    }

    private void showName() {
        noteName.setText(note.name);
        noteDate.setText((note.folder.isEmpty() ? "" : note.folder + ", ") + Look.date(note.created()));
    }

    /** Saves the open note. One that was never written on disappears again. */
    private void closeNote() {
        ink.finish(false);
        ink.unselect();
        saveLocal();
        if (note != null && note.fresh) {
            shelf.notes.remove(note);
            saveShelf();
        }
        note = null;
        page = null;
    }

    void showDesk(boolean yes) {
        if (yes) {
            closeNote();
            prefs.edit().putLong("open", 0).apply();
        }
        LinearLayout to = yes ? library.messages : stack;
        if (messages.getParent() != to) {
            ((ViewGroup) messages.getParent()).removeView(messages);
            to.addView(messages, yes ? 0 : 1);
        }
        if (yes) { messages.setAlpha(1); messages.setTag(null); messages.setVisibility(View.VISIBLE); library.refresh(); }
        Look.show(library, yes);
    }

    boolean onDesk() { return note == null; }

    @Override public void shelfChanged() {
        saveShelf();
        markDirty(); // names and folders stand in the PDF
        if (onDesk()) library.refresh(); else showName();
    }

    @Override public void noteMenu(final Shelf.Note n) {
        new Sheet(this, n.name).say("Created " + Look.date(n.created()) + ", " + Look.time(n.created()) + "\nChanged " + Library.when(n.edited))
                .row("Rename", null, new Runnable() { public void run() {
                    Sheet.ask(MainActivity.this, "Rename note", n.name, "Rename", new Sheet.Answer() { public void is(String name) { n.name = name; n.fresh = false; shelfChanged(); } });
                } })
                .row("Move to folder", n.folder.isEmpty() ? "In no folder now" : "In " + n.folder + " now", new Runnable() { public void run() { folders(n); } })
                .row("Delete", "It also leaves the PDF in Drive", new Runnable() { public void run() {
                    new Sheet(MainActivity.this, "Delete \"" + n.name + "\"?")
                            .row("Delete", null, new Runnable() { public void run() { delete(n); } })
                            .row("Keep", null, new Runnable() { public void run() { } }).show();
                } }).show();
    }

    private void folders(final Shelf.Note n) {
        Sheet s = new Sheet(this, "Move to folder");
        for (final String f : shelf.folders)
            s.row(f, null, f.equals(n.folder), new Runnable() { public void run() { n.folder = f; shelfChanged(); } });
        if (!n.folder.isEmpty()) s.row("No folder", null, new Runnable() { public void run() { n.folder = ""; shelfChanged(); } });
        s.row("New folder", null, new Runnable() { public void run() { library.newFolder(n); } }).show();
    }

    private void delete(final Shelf.Note n) {
        if (n == note) showDesk(true);
        shelf.notes.remove(n);
        disk.execute(new Runnable() { public void run() { store.trash(n.id); } });
        shelfChanged();
    }

    @Override public ArrayList<Stroke> inkOf(final long id) throws Exception {
        return disk.submit(new Callable<ArrayList<Stroke>>() { public ArrayList<Stroke> call() throws IOException { return store.load(id).strokes; } }).get();
    }

    @Override public void onBackPressed() { if (library == null || onDesk()) super.onBackPressed(); else showDesk(true); }

    // ---- saving on the tablet

    @Override public void penDown() {
        ui.removeCallbacks(backTask);
        active = SystemClock.uptimeMillis();
        if (localError == null) slips(false);
        ui.removeCallbacks(syncTask);
        if (waitingSince > 0) scheduleSync();
    }

    @Override public void changed() {
        inkDirty = true;
        note.edited = page.edited;
        note.fresh = false;
        ui.removeCallbacks(saveTask);
        ui.postDelayed(saveTask, 250);
        markDirty();
    }

    private void saveLocal() {
        ui.removeCallbacks(saveTask);
        if (!inkDirty) return;
        inkDirty = false;
        final Page p = page.snapshot();
        write(new Callable<Void>() { public Void call() throws IOException { store.savePage(p); return null; } });
        saveShelf();
    }

    private void saveShelf() {
        final String json;
        try { json = shelf.write(); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        write(new Callable<Void>() { public Void call() throws IOException { store.saveShelf(json); return null; } });
    }

    private void write(final Callable<Void> job) {
        disk.execute(new Runnable() {
            public void run() {
                String error = null;
                try { job.call(); } catch (Exception e) { error = "Not saved on the tablet: " + e.getMessage(); }
                final String result = error;
                ui.post(new Runnable() { public void run() {
                    if (result == null && localError == null) return;
                    localError = result;
                    showState();
                } });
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
        shelf.sort();
        final ArrayList<Shelf.Note> list = new ArrayList<Shelf.Note>();
        for (Shelf.Note n : shelf.notes) list.add(n.copy());
        final Page open = page == null ? null : page.snapshot();
        final long change = prefs.getLong("change", 0);
        final ContentResolver files = getApplicationContext().getContentResolver();
        drive.execute(new Runnable() {
            public void run() {
                Exception error = null;
                try {
                    pdf.answers = prefs.getString("script", null) != null;
                    byte[] data = pdf.make(list, new Pdf.Source() { public Page load(final long id) throws Exception {
                        if (open != null && open.id == id) return open;
                        return disk.submit(new Callable<Page>() { public Page call() throws IOException { return store.load(id); } }).get();
                    } });
                    OutputStream o = files.openOutputStream(Uri.parse(uri), "wt");
                    if (o == null) throw new IOException("Drive did not open the file");
                    try { o.write(data); } finally { o.close(); }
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
        catch (ActivityNotFoundException e) { say("This device has no file picker."); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (!String.valueOf(u.getAuthority()).startsWith("com.google.android.apps.docs")) {
            // The picker has just made this empty file for us in the wrong place.
            try { DocumentsContract.deleteDocument(getContentResolver(), u); } catch (Exception ignored) { }
            new Sheet(this, "That was not Google Drive").say("Claude could not read the notes there. Open the menu with the three lines at the top left and choose Drive.")
                    .row("Try again", null, new Runnable() { public void run() { connect(); } }).show();
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            say("Drive allowed this only until the tablet restarts.");
        }
        prefs.edit().putString("uri", u.toString()).putBoolean("dirty", true).remove("error").remove("sent").apply();
        sync();
        showState();
    }

    private String driveState() {
        if (prefs.getString("uri", null) == null) return "Not connected, the notes are only on this tablet";
        if (prefs.getString("error", null) != null) return "The last try failed, it goes on by itself";
        if (prefs.getBoolean("dirty", false)) return "New writing is on its way";
        return "Up to date since " + new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(prefs.getLong("sent", 0)));
    }

    private void showState() {
        if (banner == null) return;
        String uri = prefs.getString("uri", null), error = prefs.getString("error", null);
        boolean lost = "lost".equals(error);
        banner.setVisibility(uri == null || lost ? View.VISIBLE : View.GONE);
        banner.setText(lost ? "The PDF in Drive cannot be reached any more. Tap to make a new one."
                : "Tap to choose the Google Drive folder that Claude reads. Once is enough.");
        trouble.setVisibility(localError != null || (error != null && !lost) ? View.VISIBLE : View.GONE);
        trouble.setText(localError != null ? localError : "Drive cannot be reached at the moment. Your notes are safe on the tablet, AutoInk keeps trying.");
        showBadge();
        if (localError != null) slips(true);
    }

    // ---- Claude's answers

    /** The page of the Google script has a button that leads here. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (ink == null || i == null || i.getData() == null || !"autoink".equals(i.getData().getScheme())) return;
        setIntent(new Intent()); // once is enough
        String to = Mailbox.address(i.getData().getQueryParameter("to"));
        if (to == null) say("This address does not belong to a Google script.");
        else if (!to.equals(prefs.getString("script", null))) offer(to);
        else say("Claude can already write on your pages.");
    }

    private void offer(final String to) {
        new Sheet(this, "Let Claude write on your pages?")
                .say("Its answers come through the script in your own Google account. They have their own colour, and you can move or erase them like everything else.")
                .row("Connect", null, true, new Runnable() { public void run() { meet(to); } })
                .row("Not now", null, new Runnable() { public void run() { } }).show();
    }

    /** Tries the script once before it is kept. */
    void meet(final String to) {
        say("Asking the script");
        mail.execute(new Runnable() { public void run() {
            Mailbox.Post p = null;
            String problem = null;
            try { p = Mailbox.ask(to, System.currentTimeMillis()); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final Mailbox.Post post = p;
            final String error = problem;
            ui.post(new Runnable() { public void run() {
                if (isDestroyed()) return;
                if (error != null) {
                    new Sheet(MainActivity.this, "That did not work").say("The answer was: " + error + ".")
                            .row("Try again", null, true, new Runnable() { public void run() { meet(to); } })
                            .row("Close", null, new Runnable() { public void run() { } }).show();
                    return;
                }
                prefs.edit().putString("script", to).putLong("since", post.now).putString("had", "").remove("mail").apply();
                say("Connected. Claude can now write on your pages.");
                markDirty(); // the PDF now says how
                askSoon();
            } });
        } });
    }

    private void askSoon() {
        active = SystemClock.uptimeMillis();
        ui.removeCallbacks(askTask);
        ui.post(askTask);
    }

    /** Often while somebody is working, rarely otherwise, never while the app is closed. */
    private void ask() {
        ui.removeCallbacks(askTask);
        final String to = prefs.getString("script", null);
        if (to == null || asking) return;
        asking = true;
        final long since = prefs.getLong("since", 0);
        mail.execute(new Runnable() { public void run() {
            Mailbox.Post p = null;
            String problem = null;
            try { p = Mailbox.ask(to, since - 600000); } // some minutes twice: Drive may show an older file later
            catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final Mailbox.Post post = p;
            final String error = problem;
            ui.post(new Runnable() { public void run() {
                asking = false;
                if (isDestroyed()) return;
                if (error == null) prefs.edit().remove("mail").apply(); else prefs.edit().putString("mail", error).apply();
                if (post != null) for (Mailbox.Letter l : post.letters) receive(l);
                if (started && to.equals(prefs.getString("script", null)))
                    ui.postDelayed(askTask, error == null && SystemClock.uptimeMillis() - active < ACTIVE ? ASK : ASK_LATER);
            } });
        } });
    }

    private boolean started;

    private void receive(final Mailbox.Letter l) {
        String had = prefs.getString("had", "");
        if (had.contains(l.id)) return;
        if (ink.busy()) { ui.postDelayed(new Runnable() { public void run() { if (!isDestroyed()) receive(l); } }, 700); return; }
        prefs.edit().putString("had", (l.id + " " + had).substring(0, Math.min(3000, l.id.length() + 1 + had.length())))
                .putLong("since", Math.max(prefs.getLong("since", 0), l.time)).apply();
        try { answer(Reply.read(l.text)); }
        catch (Exception e) { say("Claude's answer could not be read: " + e.getMessage()); }
    }

    private void answer(org.json.JSONObject j) throws Exception {
        if (hand == null) hand = new Hand(getResources().openRawResource(R.raw.hand));
        shelf.sort();
        final Shelf.Note n = Reply.note(j) != 0 ? shelf.find(Reply.note(j)) : shelf.notes.isEmpty() ? null : shelf.notes.get(0);
        if (n == null) { say("Claude answered on a note that is no longer here."); return; }
        final Page p = n == note ? page : disk.submit(new Callable<Page>() { public Page call() throws IOException { return store.load(n.id); } }).get();
        ArrayList<Stroke> all = Reply.keep(j, p.strokes), more = Reply.write(hand, j, all);
        if (more.isEmpty() && all.size() == p.strokes.size()) return;
        all.addAll(more);
        if (n == note) ink.put(all);
        else {
            p.strokes = all;
            n.edited++;
            p.edited = n.edited;
            write(new Callable<Void>() { public Void call() throws IOException { store.savePage(p); return null; } });
            shelfChanged();
        }
        if (more.isEmpty()) return; // it only erased, nothing to go and see
        float top = 1e9f, bottom = 0;
        for (Stroke s : more) { top = Math.min(top, s.minY); bottom = Math.max(bottom, s.maxY); }
        if (n == note && ink.sees(top, bottom)) return; // it can be seen, nothing to say
        answeredNote = n.id;
        answeredAt = top;
        answerBar.setText(n == note ? "Claude wrote on another part of this note. Tap to go there." : "Claude wrote on \"" + n.name + "\". Tap to open it.");
        answerBar.setVisibility(View.VISIBLE);
        slips(true);
        showBadge();
    }

    void goToAnswer() {
        answerBar.setVisibility(View.GONE);
        showBadge();
        Shelf.Note n = shelf.find(answeredNote);
        if (n == null) return;
        if (n != note) openNote(n);
        ink.look(answeredAt);
    }

    private void mailSettings() {
        final String to = prefs.getString("script", null);
        if (to != null) {
            new Sheet(this, "Claude on the page").say("Ask Claude in the chat to look at your page. What it writes appears here by itself while the app is open.")
                    .row("Look for answers now", mailState(), new Runnable() { public void run() { askSoon(); } })
                    .row("Disconnect", "What Claude wrote stays", new Runnable() { public void run() { prefs.edit().remove("script").apply(); } }).show();
            return;
        }
        String copied = null;
        try { copied = String.valueOf(((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip().getItemAt(0).coerceToText(this)); }
        catch (Exception e) { /* nothing copied */ }
        if (Mailbox.address(copied) != null) offer(Mailbox.address(copied));
        else new Sheet(this, "Claude on the page").say("Claude can write next to your handwriting. It needs a small script in your Google account, once. Claude gives it to you in the chat. Copy the address of the script, then tap here again.")
                .row("Close", null, new Runnable() { public void run() { } }).show();
    }

    private String mailState() {
        if (prefs.getString("script", null) == null) return "Not connected";
        String e = prefs.getString("mail", null);
        return e == null ? "Connected" : "The last try failed: " + e;
    }

    // ---- updates

    /** Quietly once per start and at most every hour, or with an answer in any case when asked for. */
    void lookForUpdate(final boolean asked) {
        long now = System.currentTimeMillis();
        if (!asked && Math.abs(now - prefs.getLong("looked", 0)) < 3600000) return;
        prefs.edit().putLong("looked", now).apply();
        if (asked) say("Looking for an update");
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
                            showUpdate("Version " + found.name + " is ready. Tap to install it."
                                    + (found.news.isEmpty() ? "" : "\n" + found.news));
                            if (asked) slips(true);
                        } else if (asked) say(error != null ? "Could not look for an update: " + error : "This is the newest version.");
                    }
                });
            }
        });
    }

    private void showUpdate(String text) { updateBar.setText(text); updateBar.setVisibility(View.VISIBLE); showBadge(); }

    void installUpdate() {
        if (update == null) return;
        if (!Updater.allowed(this)) {
            say("Turn on \"Allow from this source\", go back and tap the yellow slip again.");
            try { startActivity(Updater.allow(this)); } catch (ActivityNotFoundException e) { say("Allow AutoInk to install apps in the settings."); }
            return;
        }
        ink.finish(false);
        saveLocal();
        final Updater.Release r = update;
        final Context app = getApplicationContext();
        updateBar.setText("Downloading version " + r.name);
        net.execute(new Runnable() {
            public void run() {
                String text = "Version " + r.name + " is ready. Tap to install it.";
                try { Updater.install(app, r); }
                catch (Exception e) { text = "The update did not work: " + e.getMessage() + ". Tap to try again."; }
                final String result = text;
                ui.post(new Runnable() { public void run() { if (!isDestroyed()) showUpdate(result); } });
            }
        });
    }

    // ---- the window

    /** Leaving the app sends at once. */
    @Override protected void onStop() {
        started = false;
        ui.removeCallbacks(askTask);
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
        started = true;
        askSoon();
        lookForUpdate(false);
    }

    @Override protected void onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy(); }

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

    // ---- the tools

    /** Messages leave when the pen comes. A yellow point on the settings says that there is one, a tap there shows it again. */
    void slips(boolean yes) { if (!onDesk()) Look.show(messages, yes); }

    private void showBadge() {
        boolean message = banner.getVisibility() == View.VISIBLE || updateBar.getVisibility() == View.VISIBLE || trouble.getVisibility() == View.VISIBLE || answerBar.getVisibility() == View.VISIBLE;
        badge.setVisibility(message ? View.VISIBLE : View.GONE);
    }

    void pen(int which) {
        ink.finish(false);
        ink.unselect();
        ui.removeCallbacks(backTask);
        ink.wiped = false;
        if (which == ERASER && tool != ERASER) before = tool;
        tool = which;
        ink.eraser = which == ERASER;
        ink.lasso = which == LASSO;
        if (which >= 0) ink.color = which == HIGHLIGHTER ? Look.HIGHLIGHT : Look.PENS[which];
        for (int i = 0; i < 7; i++) Look.chosen(tools[i], i == (which >= 0 ? which : which == ERASER ? 5 : 6));
        selection();
    }

    private int before; // the tool that was in the hand before the eraser
    private final Runnable backTask = new Runnable() { public void run() { if (tool == ERASER) pen(before); } };

    /** After erasing, the last tool comes back by itself. The short wait leaves time to erase the next word. */
    @Override public void erased() {
        ui.removeCallbacks(backTask);
        if (tool == ERASER) ui.postDelayed(backTask, 600);
    }

    /** The small bar over the page offers only what is possible now. */
    @Override public void selection() {
        boolean some = ink.hasSelection(), copied = !InkView.clipboard.isEmpty();
        for (int i = 0; i < 4; i++) lassoButtons[i].setVisibility((i < 3 ? some : copied) ? View.VISIBLE : View.GONE);
        lassoBar.setVisibility(ink.lasso && !ink.held() && (some || copied) ? View.VISIBLE : View.GONE);
    }

    private void step(boolean undo) {
        ink.finish(false);
        if (undo ? page.step(page.undo, page.redo) : page.step(page.redo, page.undo)) { ink.refresh(); changed(); }
    }

    @Override public void settings() {
        new Sheet(this, "Settings")
                .row("Paper", ink.plain ? "Plain" : "Squares", new Runnable() { public void run() {
                    ink.plain = !ink.plain;
                    prefs.edit().putBoolean("plain", ink.plain).apply();
                    ink.invalidate();
                } })
                .row("Write with a finger", ink.fingerDraws ? "On" : "Off", new Runnable() { public void run() {
                    ink.fingerDraws = !ink.fingerDraws;
                    prefs.edit().putBoolean("finger", ink.fingerDraws).apply();
                } })
                .row("Send to Drive now", driveState(), new Runnable() { public void run() {
                    ink.finish(false);
                    saveLocal();
                    prefs.edit().putBoolean("dirty", true).apply();
                    sync();
                    showState();
                } })
                .row("Change the Drive folder", "Makes a new AutoInk.pdf where you choose", new Runnable() { public void run() { connect(); } })
                .row("Claude on the page", mailState(), new Runnable() { public void run() { mailSettings(); } })
                .row("Look for an update", "This is version " + Updater.version(this), new Runnable() { public void run() { lookForUpdate(true); } })
                .show();
    }

    // ---- views

    private int dp(float v) { return Look.dp(this, v); }

    private void say(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private View tool(LinearLayout bar, int picture, String name, View.OnClickListener l) {
        ImageView v = Look.icon(this, picture, name, l);
        bar.addView(v, Look.size(dp(43), dp(44)));
        return v;
    }

    private void divider(LinearLayout bar) {
        View line = new View(this);
        line.setBackgroundColor(Look.LINE);
        bar.addView(line, Look.margins(Look.size(dp(1), dp(24)), dp(7), 0, dp(7), 0));
    }

    private TextView slip(int fill, int color, View.OnClickListener l) {
        TextView t = Look.text(this, "", 15, color, Look.LABEL);
        t.setBackground(Look.shape(this, fill, 14, 0));
        t.setElevation(dp(4));
        t.setPadding(dp(18), dp(13), dp(18), dp(13));
        t.setVisibility(View.GONE);
        if (l != null) t.setOnClickListener(l);
        messages.addView(t, Look.margins(Look.size(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT), dp(4), dp(8), dp(4), 0));
        return t;
    }

    private void buildViews() {
        ink = new InkView(this);
        ink.listener = this;

        nameBox = Look.floating(Look.row(this), 16);
        nameBox.setPadding(dp(4), 0, dp(6), 0);
        tool(nameBox, R.drawable.notes, "All notes", new View.OnClickListener() { public void onClick(View v) { showDesk(true); } });
        LinearLayout words = Look.column(this);
        words.setGravity(Gravity.CENTER_VERTICAL);
        words.setPadding(dp(2), 0, dp(10), 0);
        words.setContentDescription("This note");
        words.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { noteMenu(note); } });
        noteName = Look.text(this, "", 15, Look.INK, Look.NAME);
        noteName.setSingleLine(true);
        noteName.setEllipsize(TextUtils.TruncateAt.END);
        noteName.setMaxWidth(dp(176));
        noteName.setIncludeFontPadding(false);
        noteDate = Look.text(this, "", 12, Look.SOFT, Look.TEXT);
        noteDate.setIncludeFontPadding(false);
        noteDate.setSingleLine(true);
        noteDate.setEllipsize(TextUtils.TruncateAt.END);
        noteDate.setMaxWidth(dp(176));
        noteDate.setPadding(0, dp(2), 0, 0);
        words.addView(noteName, Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        words.addView(noteDate, Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        nameBox.addView(words, Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));

        toolBox = Look.row(this);
        toolBox.setPadding(dp(6), 0, dp(6), 0);
        String[] names = {"Black pen", "Blue pen", "Red pen", "Green pen", "Highlighter"};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            tools[i] = tool(toolBox, i == HIGHLIGHTER ? R.drawable.highlighter : R.drawable.pen, names[i], new View.OnClickListener() { public void onClick(View v) { pen(k); } });
            if (i < HIGHLIGHTER) ((ImageView) tools[i]).setColorFilter(Look.PENS[i]);
        }
        divider(toolBox);
        tools[5] = tool(toolBox, R.drawable.eraser, "Eraser", new View.OnClickListener() { public void onClick(View v) { pen(ERASER); } });
        tools[6] = tool(toolBox, R.drawable.lasso, "Lasso", new View.OnClickListener() { public void onClick(View v) { pen(LASSO); } });
        divider(toolBox);
        tool(toolBox, R.drawable.undo, "Undo", new View.OnClickListener() { public void onClick(View v) { step(true); } });
        tool(toolBox, R.drawable.redo, "Redo", new View.OnClickListener() { public void onClick(View v) { step(false); } });
        toolScroll = Look.floating(new HorizontalScrollView(this), 16);
        toolScroll.setHorizontalScrollBarEnabled(false);
        toolScroll.setClipToOutline(true);
        toolScroll.addView(toolBox);

        settingsBox = Look.floating(new FrameLayout(this), 16);
        ImageView gear = Look.icon(this, R.drawable.settings, "Settings", new View.OnClickListener() { public void onClick(View v) { slips(true); settings(); } });
        settingsBox.addView(gear, new FrameLayout.LayoutParams(dp(44), dp(44)));
        badge = new View(this);
        badge.setBackground(Look.shape(this, Look.MARK, 6, Look.INK));
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.TOP | Gravity.RIGHT);
        corner.topMargin = corner.rightMargin = dp(5);
        settingsBox.addView(badge, corner);

        panel = Look.column(this);
        wide = Look.row(this);
        narrow = Look.row(this);
        panel.addView(wide);
        panel.addView(narrow, Look.size(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (LinearLayout l : new LinearLayout[]{panel, wide, narrow}) { l.setClipChildren(false); l.setClipToPadding(false); } // room for the shadows

        messages = Look.column(this);
        banner = slip(Look.BLUE, Look.PAPER, new View.OnClickListener() { public void onClick(View v) { connect(); } });
        updateBar = slip(Look.MARK, Look.INK, new View.OnClickListener() { public void onClick(View v) { installUpdate(); } });
        trouble = slip(Look.WARN, Look.PAPER, null);
        answerBar = slip(Look.VIOLET, Look.PAPER, new View.OnClickListener() { public void onClick(View v) { goToAnswer(); } });

        lassoBar = Look.floating(Look.row(this), 16);
        lassoBar.setPadding(dp(8), 0, dp(8), 0);
        String[] acts = {"Cut", "Copy", "Delete", "Paste"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = lassoButtons[i] = Look.text(this, acts[i], 15, Look.INK, Look.LABEL);
            t.setContentDescription(acts[i]);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(14), 0, dp(14), 0);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (k < 2) ink.copy();
                if (k == 1) say("Copied. Paste puts it into the middle of the screen, in any note.");
                if (k == 0 || k == 2) ink.delete();
                if (k == 3) ink.paste();
            } });
            lassoBar.addView(t, Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
        }
        lassoBar.setVisibility(View.GONE);

        // Everything floats over the paper, so the paper has the whole screen and never jumps.
        stack = Look.column(this);
        stack.setPadding(dp(4), dp(4), dp(4), dp(12));
        stack.setClipToPadding(false);
        stack.setClipChildren(false);
        stack.addView(panel);
        stack.addView(messages);
        LinearLayout.LayoutParams under = Look.margins(Look.size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT), 0, dp(8), 0, 0);
        under.gravity = Gravity.CENTER_HORIZONTAL;
        stack.addView(lassoBar, under);

        library = new Library(this, this, new File(getFilesDir(), "notes"));
        library.setElevation(dp(12));
        library.setVisibility(View.GONE);

        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.addView(ink);
        root.addView(stack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        root.addView(library);
        arrange();
        setContentView(root);
    }

    /** One row where the screen is wide enough, otherwise the tools get a row of their own. */
    private void arrange() {
        for (View v : new View[]{nameBox, toolScroll, settingsBox}) if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        wide.removeAllViews();
        boolean one = Look.screenWidth(this) >= dp(720);
        wide.setPadding(dp(4), dp(4), dp(4), 0);
        narrow.setPadding(dp(4), one ? 0 : dp(6), dp(4), 0);
        wide.addView(nameBox);
        wide.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (one) {
            wide.addView(toolScroll);
            wide.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        } else narrow.addView(toolScroll);
        int cell = Math.min(dp(43), (Look.screenWidth(this) - dp(56)) / 9); // in a narrow window all tools still fit
        for (int i = 0; i < toolBox.getChildCount(); i++) if (toolBox.getChildAt(i) instanceof ImageView) toolBox.getChildAt(i).getLayoutParams().width = cell;
        toolBox.requestLayout();
        wide.addView(settingsBox);
    }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); if (wide != null) arrange(); }
}
