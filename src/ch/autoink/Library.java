package ch.autoink;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** The desk: all notes as sheets of paper, and the folders above them. */
final class Library extends LinearLayout {
    interface Host {
        Shelf shelf();
        void openNote(Shelf.Note n);
        void newNote(String folder);
        void noteMenu(Shelf.Note n);
        void shelfChanged();
        void settings();
        ArrayList<Stroke> inkOf(long id) throws Exception; // called in the background
    }

    private static final ExecutorService painter = Executors.newSingleThreadExecutor();
    private static final int W = 420, H = 480;

    final LinearLayout messages; // where the activity puts its messages while the desk is open
    String folder;               // null shows all notes
    private final Activity a;
    private final Host host;
    private final File dir;
    private final LinearLayout tabs;
    private final GridView grid;
    private final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(60);
    private final HashSet<String> asked = new HashSet<String>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ArrayList<Shelf.Note> shown = new ArrayList<Shelf.Note>();

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return shown.size() + 1; }
        @Override public Object getItem(int i) { return i == 0 ? null : shown.get(i - 1); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) { return card(i == 0 ? null : shown.get(i - 1), old); }
    };

    Library(Activity a, Host host, File dir) {
        super(a);
        this.a = a; this.host = host; this.dir = dir;
        setOrientation(VERTICAL);
        setBackgroundColor(Look.DESK);
        setClickable(true);

        LinearLayout head = Look.row(a);
        head.setPadding(dp(32), dp(28), dp(20), dp(4));
        head.addView(Look.text(a, "Notes", 34, Look.INK, Look.NAME), Look.size(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LayoutParams) head.getChildAt(0).getLayoutParams()).weight = 1;
        head.addView(Look.icon(a, R.drawable.settings, "Settings", new OnClickListener() { public void onClick(View v) { Library.this.host.settings(); } }), Look.size(dp(48), dp(48)));
        addView(head);

        tabs = Look.row(a);
        tabs.setPadding(dp(22), 0, dp(22), 0);
        HorizontalScrollView scroll = new HorizontalScrollView(a);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(tabs);
        addView(scroll);

        messages = Look.column(a);
        messages.setPadding(dp(24), 0, dp(24), 0);
        addView(messages);

        grid = new GridView(a);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(22));
        grid.setVerticalSpacing(dp(22));
        grid.setPadding(dp(32), dp(16), dp(32), dp(40));
        grid.setClipToPadding(false);
        grid.setScrollBarStyle(SCROLLBARS_OUTSIDE_OVERLAY);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setAdapter(adapter);
        addView(grid, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    private int dp(float v) { return Look.dp(a, v); }

    @Override protected void onMeasure(int w, int h) {
        grid.setNumColumns(Math.max(2, (MeasureSpec.getSize(w) - dp(42)) / dp(198)));
        super.onMeasure(w, h);
    }

    void refresh() {
        Shelf s = host.shelf();
        s.sort();
        if (folder != null && !s.folders.contains(folder)) folder = null;
        shown = s.in(folder);
        tabs.removeAllViews();
        tab("All", null);
        for (String f : s.folders) tab(f, f);
        TextView add = Look.text(a, "New folder", 15, Look.SOFT, Look.TEXT);
        add.setContentDescription("New folder");
        add.setPadding(dp(12), dp(12), dp(12), dp(12));
        add.setOnClickListener(new OnClickListener() { public void onClick(View v) { newFolder(null); } });
        tabs.addView(add);
        adapter.notifyDataSetChanged();
    }

    private void tab(String label, final String f) {
        TextView t = Look.text(a, label, 16, Look.INK, Look.LABEL);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        t.setContentDescription("Folder " + label);
        Look.chosen(t, f == null ? folder == null : f.equals(folder));
        t.setOnClickListener(new OnClickListener() { public void onClick(View v) { folder = f; refresh(); } });
        if (f != null) t.setOnLongClickListener(new OnLongClickListener() { public boolean onLongClick(View v) { folderMenu(f); return true; } });
        tabs.addView(t);
    }

    /** Makes a folder. A note given goes into it at once. */
    void newFolder(final Shelf.Note into) {
        Sheet.ask(a, "New folder", "", "Create", new Sheet.Answer() { public void is(String name) {
            host.shelf().addFolder(name);
            if (into != null) into.folder = name; else folder = name;
            host.shelfChanged();
        } });
    }

    private void folderMenu(final String f) {
        new Sheet(a, f)
                .row("Rename", null, new Runnable() { public void run() {
                    Sheet.ask(a, "Rename folder", f, "Rename", new Sheet.Answer() { public void is(String name) {
                        host.shelf().renameFolder(f, name);
                        folder = name;
                        host.shelfChanged();
                    } });
                } })
                .row("Remove folder", "Its notes stay under All", new Runnable() { public void run() {
                    host.shelf().renameFolder(f, "");
                    host.shelfChanged();
                } }).show();
    }

    private static final class Holder { ImageView paper; TextView name, date, time; View more; }

    private View card(final Shelf.Note n, View old) {
        Holder h;
        LinearLayout c = (LinearLayout) old;
        if (c == null) {
            h = new Holder();
            c = Look.column(a);
            h.paper = new ImageView(a) {
                @Override protected void onMeasure(int w, int x) {
                    int width = MeasureSpec.getSize(w);
                    setMeasuredDimension(width, width * H / W);
                }
            };
            h.paper.setClipToOutline(true);
            c.addView(h.paper, Look.size(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout foot = Look.row(a), words = Look.column(a);
            h.name = Look.text(a, "", 16, Look.INK, Look.NAME);
            h.name.setSingleLine(true);
            h.name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(h.name);
            words.addView(h.date = second());
            words.addView(h.time = second());
            LayoutParams p = Look.size(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.weight = 1;
            foot.addView(words, p);
            h.more = Look.icon(a, R.drawable.more, "", null);
            foot.addView(h.more, Look.size(dp(40), dp(44)));
            foot.setPadding(dp(4), dp(6), 0, 0);
            c.addView(foot);
            c.setTag(h);
        } else h = (Holder) c.getTag();

        GradientDrawable sheet = Look.shape(a, n == null ? Look.EMPTY : Look.PAPER, 10, Look.LINE);
        if (n == null) sheet.setStroke(dp(1.5f), Look.DASHES, dp(7), dp(5));
        h.paper.setBackground(sheet);
        h.paper.setElevation(n == null ? 0 : dp(2));
        h.paper.setScaleType(n == null ? ImageView.ScaleType.CENTER : ImageView.ScaleType.FIT_START);
        h.more.setVisibility(n == null ? INVISIBLE : VISIBLE);
        if (n == null) {
            h.paper.setImageResource(R.drawable.plus);
            h.name.setText("New note");
            h.date.setText(folder == null ? "" : "in " + folder);
            h.time.setText("");
            c.setContentDescription("New note");
            c.setOnClickListener(new OnClickListener() { public void onClick(View v) { host.newNote(folder); } });
            c.setLongClickable(false);
            return c;
        }
        h.paper.setImageBitmap(picture(n));
        h.name.setText(n.name);
        h.date.setText((folder == null && !n.folder.isEmpty() ? n.folder + ", " : "") + Look.date(n.created()));
        h.time.setText("changed " + when(n.edited));
        c.setContentDescription("Note " + n.name);
        c.setOnClickListener(new OnClickListener() { public void onClick(View v) { host.openNote(n); } });
        c.setOnLongClickListener(new OnLongClickListener() { public boolean onLongClick(View v) { host.noteMenu(n); return true; } });
        h.more.setContentDescription("Options for " + n.name);
        h.more.setOnClickListener(new OnClickListener() { public void onClick(View v) { host.noteMenu(n); } });
        return c;
    }

    private TextView second() {
        TextView t = Look.text(a, "", 13, Look.SOFT, Look.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static String when(long t) {
        Calendar now = Calendar.getInstance(), then = Calendar.getInstance();
        then.setTimeInMillis(t);
        String time = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(t));
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return "today, " + time;
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return "yesterday, " + time;
        return new SimpleDateFormat("d MMM, HH:mm", Locale.ENGLISH).format(new Date(t));
    }

    /** The picture of a note is painted once per change, in the background, and kept as a file. */
    private Bitmap picture(final Shelf.Note n) {
        final long id = n.id;
        final String key = "thumb-" + id + "-" + n.edited + ".png";
        Bitmap b = pictures.get(key);
        if (b != null || !asked.add(key)) return b;
        painter.execute(new Runnable() { public void run() {
            Bitmap made = null;
            try {
                File f = new File(dir, key);
                if (f.exists()) made = BitmapFactory.decodeFile(f.getPath());
                if (made == null) {
                    made = Tiles.thumbnail(host.inkOf(id), W, H);
                    String[] old = dir.list();
                    if (old != null) for (String o : old) if (o.startsWith("thumb-" + id + "-")) new File(dir, o).delete();
                    FileOutputStream o = new FileOutputStream(f);
                    try { made.compress(Bitmap.CompressFormat.PNG, 100, o); } finally { o.close(); }
                }
            } catch (Exception e) { /* the card stays white */ }
            final Bitmap result = made;
            ui.post(new Runnable() { public void run() {
                asked.remove(key);
                if (result == null) return;
                pictures.put(key, result);
                adapter.notifyDataSetChanged();
            } });
        } });
        return null;
    }

    static void waitForPictures() throws Exception { painter.submit(new Runnable() { public void run() { } }).get(); }
}
