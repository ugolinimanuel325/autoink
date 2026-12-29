package ch.autoink;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import java.util.*;
import java.util.concurrent.*;

/**
 * The finished ink of one page as small pictures in several sharpness levels, drawn in the background.
 * Level 0 fits the screen width, each level up is twice as sharp, and level -2 is a rough preview of the
 * whole page that always stays in memory. While a sharp piece is missing, the best other level fills in,
 * so moving and zooming never waits and never shows a gap. Everything except render() runs on the UI thread.
 */
final class Tiles {
    static final int PX = 512, ROUGH = -2, TOP = 3, KEEP = 170;
    private static final int THREADS = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
    private static final ExecutorService pool = Executors.newFixedThreadPool(THREADS, new ThreadFactory() {
        public Thread newThread(Runnable r) { Thread t = new Thread(r, "ink"); t.setDaemon(true); return t; }
    });

    static final class Tile {
        final int level, i, j;
        Bitmap bmp;            // null when there is no ink here
        boolean ready, running;
        int need = 1, done;    // re-drawn whenever done < need
        long used;
        Tile(int level, int i, int j) { this.level = level; this.i = i; this.j = j; }
    }

    private final HashMap<Long, Tile> all = new HashMap<Long, Tile>();
    private final ArrayList<Tile> wanted = new ArrayList<Tile>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private ArrayList<Stroke> strokes = new ArrayList<Stroke>();
    private float base = 1;
    private int running, epoch;
    private long clock;
    int holes; // pieces in the last frame for which nothing at all was ready

    Tiles(Runnable changed) { this.changed = changed; }

    void reset(ArrayList<Stroke> s, float baseScale) {
        strokes = s; base = baseScale; epoch++; running = 0;
        all.clear(); wanted.clear();
    }

    boolean idle() { return running == 0 && wanted.isEmpty(); }

    private float size(int level) { return PX / (base * (float) Math.pow(2, level)); } // in page points

    private static long key(int level, int i, int j) { return ((long) (level + 8) << 48) | ((long) i << 32) | j; }

    private Tile find(int level, int i, int j) { return all.get(key(level, i, j)); }

    /** Takes over the new list of lines and repairs only the pieces that the difference touches. */
    void update(ArrayList<Stroke> next) {
        ArrayList<Stroke> old = strokes;
        strokes = next;
        int n = old.size();
        boolean added = next.size() >= n;
        for (int i = 0; added && i < n; i++) added = next.get(i) == old.get(i);
        if (added) { // only new lines at the end: draw them in at once
            for (Tile t : all.values()) {
                boolean hit = false;
                for (Stroke s : next.subList(n, next.size())) if (touches(s, t)) {
                    hit = true;
                    if (!t.ready) break;
                    if (t.bmp == null) t.bmp = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888);
                    paint(t.bmp, t.level, t.i, t.j, s);
                }
                if (hit && (t.running || t.done < t.need)) t.need++;
            }
            return;
        }
        Set<Stroke> a = Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>()), b = Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>());
        a.addAll(old); b.addAll(next);
        for (Stroke s : old) if (!b.contains(s)) stale(s);
        for (Stroke s : next) if (!a.contains(s)) stale(s);
    }

    private void stale(Stroke s) { for (Tile t : all.values()) if (touches(s, t)) t.need++; }

    private boolean touches(Stroke s, Tile t) { return touches(s, size(t.level), t.i, t.j); }

    private static boolean touches(Stroke s, float z, int i, int j) {
        return s.maxX + s.pad > i * z && s.minX - s.pad < (i + 1) * z && s.maxY + s.pad > j * z && s.minY - s.pad < (j + 1) * z;
    }

    private void paint(Bitmap b, int level, int i, int j, Stroke s) {
        Canvas c = new Canvas(b);
        c.translate(-i * PX, -j * PX);
        float k = PX / size(level);
        c.scale(k, k);
        lay(c, s, ink);
    }

    private static final PorterDuffXfermode UNDER = new PorterDuffXfermode(PorterDuff.Mode.DST_OVER);

    /** Writing goes on top of what is there, the highlighter goes under it, whichever came first. */
    private static void lay(Canvas c, Stroke s, Paint p) {
        p.setColor(s.color);
        p.setXfermode(s.marker() ? UNDER : null);
        c.drawPath(shape(s), p);
    }

    static Path shape(Stroke s) {
        synchronized (s) {
            if (s.shape == null) {
                Path p = path(s);
                p.computeBounds(new RectF(), true); // so that several threads only ever read it
                s.shape = p;
            }
            return (Path) s.shape;
        }
    }

    static Path path(Stroke s) {
        final Path p = new Path(); // filled by winding, so overlaps stay solid
        Outline.make(s, 0.6f, new Outline.Sink() {
            public void move(float x, float y) { p.moveTo(x, y); }
            public void line(float x, float y) { p.lineTo(x, y); }
            public void close() { p.close(); }
        });
        return p;
    }

    /** Draws the ink of the visible part and asks for what is missing. */
    void draw(Canvas c, float scale, float tx, float ty, int w, int h, float pageHeight) {
        clock++;
        holes = 0;
        wanted.clear();
        // A piece is stretched by at most 1.2 before the next sharper level takes over.
        int level = Math.max(-1, Math.min(TOP, (int) Math.ceil(Math.log(scale / base) / Math.log(2) - 0.26)));
        float l = Math.max(0, -tx / scale), t = Math.max(0, -ty / scale);
        float r = Math.min(Page.W, (w - tx) / scale), b = Math.min(pageHeight, (h - ty) / scale), high = b - t;
        c.save();
        c.clipRect(tx + l * scale, ty + t * scale, tx + r * scale, ty + b * scale);
        float z = size(level);
        for (int j = (int) (t / z); j * z < b; j++) for (int i = (int) (l / z); i * z < r; i++) {
            Tile x = want(level, i, j);
            if (!x.ready && !finer(c, x, scale, tx, ty) && !coarser(c, x, scale, tx, ty)) holes++;
            if (x.ready) blit(c, x, 0, 0, 1, x, scale, tx, ty);
        }
        c.restore();
        // Then what the next movement will need: the rough page, the screen-wide level and a margin.
        range(ROUGH, 0, Page.W, t - high, b + 2 * high);
        range(Math.min(0, level), 0, Page.W, t - high * 0.3f, b + high * 0.6f);
        if (level > 0) range(level, l - z / 2, r + z / 2, t - z / 2, b + z / 2);
        range(ROUGH, 0, Page.W, 0, Math.min(pageHeight, 40 * Page.H));
        trim();
        start();
    }

    private void range(int level, float l, float r, float t, float b) {
        float z = size(level);
        for (int j = (int) (Math.max(0, t) / z); j * z < b; j++)
            for (int i = (int) (Math.max(0, l) / z); i * z < Math.min(Page.W, r); i++) want(level, i, j);
    }

    private Tile want(int level, int i, int j) {
        Tile t = find(level, i, j);
        if (t == null) all.put(key(level, i, j), t = new Tile(level, i, j));
        if (t.used != clock) {
            t.used = clock;
            if (t.done < t.need && !t.running) wanted.add(t);
        }
        return t;
    }

    private boolean finer(Canvas c, Tile x, float scale, float tx, float ty) {
        if (x.level >= TOP) return false;
        for (int k = 0; k < 4; k++) {
            Tile f = find(x.level + 1, 2 * x.i + k % 2, 2 * x.j + k / 2);
            if (f == null || !f.ready) return false;
        }
        for (int k = 0; k < 4; k++) {
            Tile f = find(x.level + 1, 2 * x.i + k % 2, 2 * x.j + k / 2);
            f.used = clock;
            blit(c, f, 0, 0, 1, f, scale, tx, ty);
        }
        return true;
    }

    private boolean coarser(Canvas c, Tile x, float scale, float tx, float ty) {
        for (int up = 1; x.level - up >= ROUGH; up++) {
            Tile p = find(x.level - up, x.i >> up, x.j >> up);
            if (p == null || !p.ready) continue;
            p.used = clock;
            blit(c, p, x.i & (1 << up) - 1, x.j & (1 << up) - 1, 1 << up, x, scale, tx, ty);
            return true;
        }
        return false;
    }

    /** Puts one of parts x parts sections of a piece on the place of the piece "at". */
    private void blit(Canvas c, Tile from, int i, int j, int parts, Tile at, float scale, float tx, float ty) {
        if (from.bmp == null) return;
        int s = PX / parts;
        float z = size(at.level) * scale;
        src.set(i * s, j * s, (i + 1) * s, (j + 1) * s);
        dst.set(tx + at.i * z, ty + at.j * z, tx + (at.i + 1) * z, ty + (at.j + 1) * z);
        c.drawBitmap(from.bmp, src, dst, blit);
    }

    private void trim() {
        int n = 0;
        for (Tile t : all.values()) if (t.level != ROUGH) n++;
        if (n <= KEEP) return;
        ArrayList<Tile> old = new ArrayList<Tile>();
        for (Tile t : all.values()) if (t.level != ROUGH && t.used != clock && !t.running) old.add(t);
        Collections.sort(old, new Comparator<Tile>() { public int compare(Tile a, Tile b) { return Long.compare(a.used, b.used); } });
        for (int i = 0; i < old.size() && n > KEEP * 3 / 4; i++, n--) { Tile t = old.get(i); all.remove(key(t.level, t.i, t.j)); }
    }

    private void start() {
        while (running < THREADS + 2 && !wanted.isEmpty()) {
            final Tile t = wanted.remove(0);
            final int version = t.need, at = epoch;
            final ArrayList<Stroke> list = strokes; // these lists are replaced, never changed
            final float z = size(t.level);
            t.running = true;
            running++;
            pool.execute(new Runnable() {
                public void run() {
                    Bitmap b = null;
                    try { b = render(list, t.i, t.j, z); }
                    finally {
                        final Bitmap result = b;
                        ui.post(new Runnable() { public void run() { finished(t, version, at, result); } });
                    }
                }
            });
        }
    }

    private void finished(Tile t, int version, int at, Bitmap b) {
        if (at != epoch) return;
        running--;
        t.running = false;
        // A picture that is already behind is used only where there was none: otherwise a new line would blink.
        if (version == t.need || !t.ready) { t.bmp = b; t.ready = true; t.done = version; }
        if (t.used == clock) { if (t.done < t.need) wanted.add(0, t); changed.run(); }
        start();
    }

    /** The upper part of a note as a small picture for the file view. */
    static Bitmap thumbnail(ArrayList<Stroke> list, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float k = w / Page.W;
        c.scale(k, k);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        p.setStrokeWidth(0.5f / k); // thin lines would fade at this size
        for (Stroke s : list) if (s.minY < h / k) lay(c, s, p);
        return b;
    }

    private static Bitmap render(ArrayList<Stroke> list, int i, int j, float z) {
        Bitmap b = null;
        Canvas c = null;
        Paint p = null;
        for (Stroke s : list) if (touches(s, z, i, j)) {
            if (b == null) {
                b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888);
                c = new Canvas(b);
                c.translate(-i * PX, -j * PX);
                c.scale(PX / z, PX / z);
                p = new Paint(Paint.ANTI_ALIAS_FLAG);
            }
            lay(c, s, p);
        }
        return b;
    }
}
