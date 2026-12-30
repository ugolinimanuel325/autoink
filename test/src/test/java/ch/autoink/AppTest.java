package ch.autoink;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import java.io.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Callable;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w800dp-h1280dp-port-xhdpi")
public class AppTest {
    static final Uri DRIVE = Uri.parse("content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3D5");
    static final int PEN = MotionEvent.TOOL_TYPE_STYLUS, FINGER = MotionEvent.TOOL_TYPE_FINGER;
    ActivityController<MainActivity> c;
    MainActivity a;
    int opens;

    @Before public void dir() { new File("/tmp/shots").mkdirs(); Updater.home = "http://127.0.0.1:1/"; }
    void start() { c = Robolectric.buildActivity(MainActivity.class).setup(); a = c.get(); settle(); }

    void settle() {
        for (int i = 0; i < 3; i++) {
            try { for (java.util.concurrent.ExecutorService x : new java.util.concurrent.ExecutorService[]{MainActivity.drive, MainActivity.disk}) x.submit(new Callable<Void>() { public Void call() { return null; } }).get(); Library.waitForPictures(); } catch (Exception e) { throw new RuntimeException(e); }
            shadowOf(Looper.getMainLooper()).idle();
        }
    }
    void pass(int ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); settle(); }

    long down;
    void ev(int action, int tool, int buttons, float pressure, float... xy) {
        long t = SystemClock.uptimeMillis();
        if (action == 0 || action == 211) down = t;
        int n = xy.length / 2;
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            pp[i] = new MotionEvent.PointerProperties(); pp[i].id = i; pp[i].toolType = tool;
            pc[i] = new MotionEvent.PointerCoords(); pc[i].x = xy[2 * i]; pc[i].y = xy[2 * i + 1]; pc[i].pressure = pressure;
        }
        MotionEvent e = MotionEvent.obtain(down, t, action, n, pp, pc, 0, buttons, 1, 1, 0, 0, tool == PEN ? InputDevice.SOURCE_STYLUS : InputDevice.SOURCE_TOUCHSCREEN, 0);
        a.ink.dispatchTouchEvent(e);
    }
    void line(int tool, float x0, float y0, float x1, float y1) {
        ev(0, tool, 0, .3f, x0, y0);
        for (int i = 1; i <= 20; i++) ev(2, tool, 0, .3f + .03f * i, x0 + (x1 - x0) * i / 20, y0 + (y1 - y0) * i / 20 + (float) Math.sin(i) * 6);
        ev(1, tool, 0, 0, x1, y1);
    }
    int count() { return a.page.strokes.size(); }

    void drive(final File f) {
        shadowOf(a.getContentResolver()).registerOutputStreamSupplier(DRIVE, () -> {
            opens++;
            try { return new FileOutputStream(f); } catch (IOException e) { throw new RuntimeException(e); }
        });
    }
    void pick(Uri u) { a.onActivityResult(MainActivity.PICK, -1, new Intent().setData(u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)); settle(); }

    /** Lets the background finish all pieces for the present view. */
    void sharp(Bitmap b) throws Exception {
        for (int i = 0; i < 2000; i++) { a.ink.draw(new Canvas(b)); if (a.ink.tiles.idle()) return; Thread.sleep(2); shadowOf(Looper.getMainLooper()).idle(); }
        fail("pieces never finished");
    }

    void shot(String name) throws Exception {
        View v = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        sharp(b);
        b.eraseColor(0); v.draw(new Canvas(b));
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/" + name + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test public void writeSaveSyncRestart() throws Exception {
        new File("/tmp/shots").mkdirs();
        File pdf = new File("/tmp/shots/drive.pdf"); pdf.delete();
        start();
        assertEquals(View.VISIBLE, a.banner.getVisibility());
        line(PEN, 200, 300, 900, 320); click("Eraser"); a.pen(2); line(PEN, 200, 500, 1200, 800);
        assertEquals(2, count());
        shot("1-not-connected");
        assertFalse(pdf.exists());
        drive(pdf); pick(DRIVE);
        assertTrue(pdf.length() > 500);
        assertEquals(View.GONE, a.banner.getVisibility());
        long before = opens;
        line(PEN, 200, 900, 1200, 1000);
        pass(1000); assertEquals(before, opens);
        pass(2500); assertEquals(before + 1, opens);
        assertEquals(View.GONE, a.trouble.getVisibility()); assertFalse(a.prefs.getBoolean("dirty", true));
        shot("2-connected");
        // a second note, then the window is destroyed without any pause for the timers
        long one = a.note.id; a.newNote(null);
        line(PEN, 300, 300, 1000, 1500);
        c.pause().stop().destroy(); settle();
        assertEquals(before + 2, opens);
        start();
        assertEquals(2, a.shelf.notes.size()); assertNotEquals(one, a.note.id); assertEquals(1, count());
        a.openNote(a.shelf.find(one)); assertEquals(3, count());
        assertEquals(0xffd02020, a.page.strokes.get(1).color);
    }
    List<View> views() { ArrayList<View> l = new ArrayList<>(); walk(a.getWindow().getDecorView(), l); return l; }
    void walk(View v, List<View> l) { l.add(v); if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(((ViewGroup) v).getChildAt(i), l); }

    @Test public void steadyWritingStillSends() throws Exception {
        start(); File f = File.createTempFile("drive", "pdf"); drive(f); pick(DRIVE); int before = opens;
        for (int i = 0; i < 12; i++) { line(PEN, 100, 100 + 50 * i, 900, 100 + 50 * i); pass(2000); }
        assertTrue("sent while writing without a break: " + (opens - before), opens > before);
    }

    @Test public void eraserUndoAndPenButton() {
        start();
        line(PEN, 100, 300, 900, 300); line(PEN, 100, 700, 900, 700);
        ev(211, PEN, 0, .5f, 500, 200); ev(213, PEN, 0, .5f, 500, 400); ev(212, PEN, 0, 0, 500, 400);
        assertEquals("Samsung pen button erases", 1, count());
        click("Undo"); assertEquals(2, count());
        click("Redo"); assertEquals(1, count());
        click("Eraser"); line(PEN, 500, 600, 520, 800); assertEquals(0, count());
        click("Undo"); assertEquals(1, count());
        a.pen(0);
        ev(0, PEN, MotionEvent.BUTTON_STYLUS_PRIMARY, .5f, 500, 600); ev(2, PEN, MotionEvent.BUTTON_STYLUS_PRIMARY, .5f, 500, 800); ev(1, PEN, 0, 0, 500, 800);
        assertEquals("standard pen button erases", 0, count());
        pass(500); c.pause().stop().destroy(); settle(); start(); assertEquals(0, count());
    }
    @Test public void theLastToolComesBackAfterErasing() {
        start(); for (int i = 0; i < 4; i++) line(PEN, 100, 400 + 200 * i, 900, 400 + 200 * i);
        click("Red pen"); click("Eraser"); line(PEN, 1200, 300, 1300, 340); pass(2000); assertTrue("it has erased nothing yet", a.ink.eraser); assertEquals(4, count());
        line(PEN, 500, 350, 520, 450); assertEquals(3, count()); pass(300); assertTrue("time for the next word", a.ink.eraser);
        line(PEN, 500, 550, 520, 650); assertEquals(2, count()); pass(300); line(PEN, 1200, 300, 1300, 340); assertTrue(a.ink.eraser); pass(700); assertFalse(a.ink.eraser);
        line(PEN, 100, 1500, 900, 1500); assertEquals(3, count()); assertEquals(Look.PENS[2], a.page.strokes.get(2).color);
        click("Undo"); click("Undo"); assertEquals("undo brings the word back", 3, count());
        // choosing something else in between counts
        click("Eraser"); line(PEN, 500, 350, 520, 450); line(PEN, 500, 750, 520, 850); click("Blue pen"); pass(2000); line(PEN, 100, 1700, 900, 1700); assertEquals(Look.PENS[1], a.page.strokes.get(count() - 1).color);
        // a long stroke of the eraser is never cut off
        click("Highlighter"); click("Eraser"); int n = count(); line(PEN, 500, 950, 520, 1050); assertEquals(n - 1, count()); pass(400); ev(0, PEN, 0, .5f, 1200, 300); pass(3000); assertTrue(a.ink.eraser); ev(1, PEN, 0, 0, 1200, 300); pass(700);
        line(PEN, 100, 1900, 900, 1900); assertEquals(Look.HIGHLIGHT, a.page.strokes.get(count() - 1).color);
    }
    void click(String d) { pass(20); for (View v : views()) if (d.equals(v.getContentDescription())) { v.performClick(); return; } fail(d); }

    @Test public void fingersMoveAndDoNotDraw() throws Exception {
        start();
        line(PEN, 100, 300, 900, 300);
        pass(1000); line(FINGER, 100, 900, 500, 300);
        assertEquals(1, count());
        ev(0, FINGER, 0, 1, 700, 700); ev(5 | 1 << 8, FINGER, 0, 1, 700, 700, 900, 900);
        ev(2, FINGER, 0, 1, 500, 500, 1100, 1100); ev(6 | 1 << 8, FINGER, 0, 1, 500, 500, 1100, 1100); ev(1, FINGER, 0, 1, 500, 500);
        shot("3-zoomed");
        line(PEN, 100, 300, 900, 300); assertEquals(2, count());
        Stroke s = a.page.strokes.get(1); // zoomed in, so the same hand movement is shorter on paper
        assertTrue("" + (s.maxX - s.minX), s.maxX - s.minX < 200);
        pass(1000); a.ink.fingerDraws = true; line(FINGER, 100, 500, 900, 500); assertEquals(3, count());
    }

    /** Screen position of the paper's corner, seen through where a pen dot lands. */
    float topOfPaper() { ev(0, PEN, 0, .5f, 400, 1000); ev(1, PEN, 0, 0, 400, 1000); float y = a.page.strokes.get(count() - 1).minY; return y; }

    @Test public void restingHandIsIgnored() {
        start(); a.ink.layout(0, 0, 1600, 1200); // landscape, so the page can be moved
        float y0 = topOfPaper();
        line(FINGER, 800, 900, 800, 300);            // hand slides right after the pen lifted
        assertEquals(y0, topOfPaper(), .01f);
        pass(1000);
        ev(0, FINGER, 0, 1, 800, 900); ev(211, PEN, 0, .5f, 10, 10); ev(212, PEN, 0, 0, 10, 10); pass(2000);  a.ink.layout(0, 0, 1600, 1200);
        long t = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.toolType = PEN;
        MotionEvent.PointerCoords q = new MotionEvent.PointerCoords(); q.x = 5; q.y = 5;
        a.ink.dispatchGenericMotionEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_HOVER_MOVE, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{q}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0));
        line(FINGER, 800, 900, 800, 300);            // pen hovers
        assertEquals(y0, topOfPaper(), .01f);
        pass(1000); System.out.println("height " + a.ink.getHeight()); a.ink.layout(0, 0, 1600, 1200); line(FINGER, 800, 900, 800, 300); // no pen near: the finger moves the page
        assertTrue(topOfPaper() > y0 + 50);
    }

    Page longPage(int sheets) {
        Page q = new Page(1); q.edited = 1; Random r = new Random(1);
        for (int row = 0; row < sheets * 33; row++) for (int s = 0; s < 24; s++) {
            Stroke k = new Stroke(0xff000000); float x = 25 + s * 23, y = 30 + row * 25;
            for (int i = 0; i < 40; i++) k.add(x + i * .35f + 4 * (float) Math.sin(i * .5), y + 6 * (float) Math.cos(i * .5) + r.nextFloat() * .2f, 1.2f);
            q.strokes.add(k); }
        return q;
    }

    /** A slow drag: 20 steps of 25 ms. */
    void slow(float x0, float y0, float x1, float y1) { ev(0, FINGER, 0, 1, x0, y0); for (int i = 1; i <= 20; i++) { pass(25); ev(2, FINGER, 0, 1, x0 + (x1 - x0) * i / 20, y0 + (y1 - y0) * i / 20); } }

    @Test public void theFirstFingerAfterThePenCounts() {
        start(); line(PEN, 200, 600, 900, 620); float top = a.page.viewTop;
        pass(60); slow(800, 1800, 800, 1000); ev(1, FINGER, 0, 0, 800, 1000); pass(50); float moved = a.page.viewTop; assertTrue("the first drag scrolls " + moved, moved > top + 100); pass(3000);
        // the hand: it lies there right after the pen, trembles a little, and the pen comes back again and again
        line(PEN, 200, 900, 900, 920); top = a.page.viewTop; pass(60); slow(1200, 1500, 1210, 1508); pass(1500); ev(2, FINGER, 0, 1, 1205, 1512); assertEquals(top, a.page.viewTop, .001f);
        for (int i = 0; i < 6; i++) { hover(); pass(120); ev(2, FINGER, 0, 1, 1200 + 40 * i, 1500 + 40 * i); } assertEquals("the hand moves on along the line", top, a.page.viewTop, .001f);
        ev(1, FINGER, 0, 0, 1400, 1700); assertEquals(2, count());
        // two fingers right after the pen zoom at once
        line(PEN, 200, 900, 900, 920); pass(60); ev(0, FINGER, 0, 1, 700, 900); ev(5 | 1 << 8, FINGER, 0, 1, 700, 900, 900, 1100);
        for (int i = 1; i <= 20; i++) { pass(25); ev(2, FINGER, 0, 1, 700 - 20 * i, 900 - 20 * i, 900 + 20 * i, 1100 + 20 * i); }
        ev(6 | 1 << 8, FINGER, 0, 1, 300, 500, 1300, 1500); ev(1, FINGER, 0, 1, 300, 500); pass(1000);
        ev(0, PEN, 0, .5f, 400, 800); ev(2, PEN, 0, .5f, 800, 800); ev(1, PEN, 0, 0, 800, 800); Stroke l = a.page.strokes.get(count() - 1); assertTrue("zoomed in " + (l.maxX - l.minX), l.maxX - l.minX < 400 * Page.W / a.ink.getWidth() * .7f);
        // and one finger takes a selection
        click("Lasso"); circle(600, 800, 300); assertTrue(a.ink.hasSelection()); float x = a.page.strokes.get(count() - 1).minX; pass(170); slow(600, 800, 800, 1000); ev(1, FINGER, 0, 0, 800, 1000); assertTrue(a.ink.hasSelection()); assertNotEquals(x, a.page.strokes.get(count() - 1).minX, 5);
    }

    @Test public void movingNeverShowsAGapOnALongPage() throws Exception {
        start(); Page q = longPage(10); a.page = q; q.viewTop = 0; a.ink.show(q);
        Bitmap bm = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888);
        sharp(bm); pass(1000);
        int frames = 0; long worst = 0, sum = 0;
        // Pinch in, move far, pinch out, move on. The background gets no time at all between frames.
        ev(0, FINGER, 0, 1, 700, 700); ev(5 | 1 << 8, FINGER, 0, 1, 700, 700, 900, 900);
        for (int i = 0; i <= 60; i++) { ev(2, FINGER, 0, 1, 700 - i * 8, 700 - i * 8, 900 + i * 8, 900 + i * 8);
            long t = System.nanoTime(); a.ink.draw(new Canvas(bm)); t = System.nanoTime() - t; sum += t; worst = Math.max(worst, t); frames++; assertEquals("zoom in " + i, 0, a.ink.tiles.holes); }
        for (int i = 0; i <= 60; i++) { ev(2, FINGER, 0, 1, 220 + i * 8, 220 + i * 8 - i * 30, 1380 - i * 8, 1380 - i * 8 - i * 30);
            long t = System.nanoTime(); a.ink.draw(new Canvas(bm)); t = System.nanoTime() - t; sum += t; worst = Math.max(worst, t); frames++; assertEquals("zoom out " + i, 0, a.ink.tiles.holes); }
        ev(6 | 1 << 8, FINGER, 0, 1, 700, 0, 900, 0); ev(1, FINGER, 0, 1, 700, 0);
        for (int k = 0; k < 8; k++) { pass(20); ev(0, FINGER, 0, 1, 800, 2000);
            for (int i = 1; i <= 10; i++) { ev(2, FINGER, 0, 1, 800, 2000 - 180 * i); a.ink.draw(new Canvas(bm)); frames++; assertEquals("scroll " + k + "/" + i, 0, a.ink.tiles.holes); }
            ev(3, FINGER, 0, 1, 800, 200); }
        assertTrue("moved far down: " + q.viewTop, q.viewTop > 4000);
        System.out.println(frames + " moving frames without a gap, " + sum / 122 / 1000 + " us average, " + worst / 1000 + " us worst");
    }

    @Test public void piecesLookLikeADirectDrawing() throws Exception {
        start(); Page q = longPage(1); q.viewTop = 1e-4f; a.page = q; a.ink.plain = true; a.ink.show(q);
        line(PEN, 200, 300, 900, 900);                       // before any piece is ready
        Bitmap one = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888), two = one.copy(one.getConfig(), true);
        sharp(one); line(PEN, 1200, 300, 300, 1900); click("Undo"); click("Redo"); click("Eraser"); line(PEN, 100, 1000, 1500, 1100); sharp(one);
        Canvas c = new Canvas(two); c.drawColor(-1); float k = two.getWidth() / Page.W; c.scale(k, k); Paint p = new Paint(1);
        for (Stroke s : a.page.strokes) { p.setColor(s.color); c.drawPath(Tiles.path(s), p); }
        int bad = 0; for (int y = 0; y < one.getHeight(); y += 3) for (int x = 0; x < one.getWidth(); x += 3) if (Math.abs((one.getPixel(x, y) & 255) - (two.getPixel(x, y) & 255)) > 60) bad++;
        assertEquals(0, bad);
        assertTrue(a.page.strokes.size() < 24 * 33);
    }

    @Test public void longPageGrowsSavesAndSplits() throws Exception {
        start(); File f = File.createTempFile("drive", "pdf"); drive(f); pick(DRIVE);
        for (int k = 0; k < 12; k++) {
            line(PEN, 200, 2000, 900, 2050); pass(1000);
            ev(0, FINGER, 0, 1, 800, 2000); for (int i = 1; i <= 6; i++) ev(2, FINGER, 0, 1, 800, 2000 - 200 * i); ev(3, FINGER, 0, 1, 800, 800); pass(1000);
        }
        Page p = a.page; float end = p.strokes.get(11).maxY; assertTrue("" + end, end > 4000); assertEquals(12, p.strokes.size());
        shot("long");
        c.pause().stop().destroy(); settle(); start();
        assertEquals(12, a.page.strokes.size()); assertEquals(end, a.page.strokes.get(11).maxY, 0);
        assertTrue("opens at the newest line", a.page.viewTop > 3000);
        java.nio.file.Files.copy(f.toPath(), new File("/tmp/shots/long.pdf").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/long10.pdf")) { o.write(new Pdf().make(Arrays.asList(new Shelf.Note(1, "Long (one) \u00fc")), id -> longPage(3))); }
    }

    /** The files of app 1.x become notes. */
    @Test public void pagesOfTheFirstVersionBecomeNotes() throws Exception {
        start(); File d = a.store.dir; c.pause().stop().destroy(); settle();
        for (File f : d.listFiles()) f.delete();
        for (int n = 1; n < 3; n++) try (DataOutputStream o = new DataOutputStream(new FileOutputStream(new File(d, "page-" + n)))) {
            o.writeInt(1); o.writeLong(70 + n); o.writeInt(n);
            for (int s = 0; s < n; s++) { o.writeInt(0xffd02020); o.writeInt(3); for (int i = 0; i < 9; i++) o.writeFloat(100 + 10 * i + s); }
        }
        java.nio.file.Files.write(new File(d, "order").toPath(), "1\n2\n3\n".getBytes());
        start(); assertTrue(a.onDesk()); assertEquals("Page 2", a.shelf.notes.get(0).name); a.openNote(a.shelf.notes.get(0)); assertEquals(2, count()); assertEquals(181, a.page.strokes.get(1).pts[8], 0);
        line(PEN, 100, 300, 900, 300); pass(1000); line(PEN, 100, 500, 900, 500); pass(1000);
        c.pause().stop().destroy(); settle(); start(); assertEquals(4, count()); assertEquals(2, a.shelf.notes.size());
    }

    @Test public void updateIsFoundCheckedAndHandedOver() throws Exception {
        final byte[] apk = new byte[5000]; new Random(1).nextBytes(apk);
        StringBuilder sha = new StringBuilder(); for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(apk)) sha.append(String.format("%02x", b));
        final String[] latest = {"999\n9.9\n" + sha.toString().replace(sha.charAt(0), '0') + "x\nTest news\n"};
        com.sun.net.httpserver.HttpServer h = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        h.createContext("/latest.txt", x -> { byte[] b = latest[0].getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        h.createContext("/AutoInk-999.apk", x -> { x.sendResponseHeaders(200, apk.length); x.getResponseBody().write(apk); x.close(); });
        h.start();
        Updater.home = "http://127.0.0.1:" + h.getAddress().getPort() + "/";
        try {
            start(); online(); pass(300);
            assertEquals(View.VISIBLE, a.updateBar.getVisibility()); assertTrue(a.updateBar.getText().toString().contains("9.9"));
            shot("update");
            shadowOf(a.getPackageManager()).setCanRequestPackageInstalls(false); a.updateBar.performClick();
            assertEquals("android.settings.MANAGE_UNKNOWN_APP_SOURCES", shadowOf(a).getNextStartedActivity().getAction());
            shadowOf(a.getPackageManager()).setCanRequestPackageInstalls(true); a.updateBar.performClick(); online();
            assertTrue(a.updateBar.getText().toString().contains("damaged")); assertEquals(0, a.getPackageManager().getPackageInstaller().getMySessions().size());
            latest[0] = "999\n9.9\n" + sha; a.lookForUpdate(true); online(); a.updateBar.performClick(); online();
            assertFalse(a.updateBar.getText().toString(), a.updateBar.getText().toString().contains("not work"));
            assertEquals(1, a.getPackageManager().getPackageInstaller().getMySessions().size());
            Intent ask = new Intent("ask.user");
            new Updater.Answer().onReceive(a, new Intent().putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -1).putExtra(Intent.EXTRA_INTENT, ask));
            assertEquals("ask.user", shadowOf(a).getNextStartedActivity().getAction());
            c.pause().stop().destroy(); latest[0] = "0\n0\nx"; start(); a.lookForUpdate(true); online(); assertEquals(View.GONE, a.updateBar.getVisibility());
        } finally { h.stop(0); }
    }
    void circle(float x, float y, float r) {
        ev(0, PEN, 0, .5f, x + r, y);
        for (int i = 1; i <= 40; i++) ev(2, PEN, 0, .5f, x + r * (float) Math.cos(i * .155), y + r * (float) Math.sin(i * .155));
        ev(1, PEN, 0, 0, x + r, y);
    }

    @Test public void lassoMovesCopiesAndDeletes() throws Exception {
        start(); InkView.clipboard = new ArrayList<>();
        line(PEN, 300, 500, 500, 520); line(PEN, 300, 560, 500, 580); line(PEN, 1000, 1500, 1200, 1500);
        click("Lasso"); assertEquals(View.GONE, a.lassoBar.getVisibility());
        circle(400, 540, 200);
        assertTrue(a.ink.hasSelection()); assertEquals("the loop is no ink", 3, count()); assertEquals(View.VISIBLE, a.lassoBar.getVisibility());
        shot("lasso");
        Stroke before = a.page.strokes.get(0), far = a.page.strokes.get(2);
        // drag by 300, 400 pixels
        ev(0, PEN, 0, .5f, 400, 540); ev(2, PEN, 0, .5f, 600, 800); shot("lasso-drag"); ev(2, PEN, 0, .5f, 700, 940); ev(1, PEN, 0, 0, 700, 940);
        float k = a.ink.getWidth() / Page.W;
        List<Stroke> now = a.page.strokes;
        assertEquals(3, now.size()); assertSame(far, now.get(0));
        assertEquals(before.minX + 300 / k, now.get(1).minX, .1f); assertEquals(before.minY + 400 / k, now.get(1).minY, .1f);
        assertEquals("the original is untouched", 300 / k, before.pts[0], .5f);
        click("Undo"); assertSame(before, a.page.strokes.get(0)); assertFalse(a.ink.hasSelection());
        click("Redo"); assertEquals(3, count());
        // copy, then paste on another page
        circle(700, 940, 200); assertTrue(a.ink.hasSelection()); click("Copy"); click("Paste"); assertEquals(5, count());
        Shelf.Note first = a.note; a.newNote(null); assertFalse(a.ink.hasSelection()); assertEquals(View.VISIBLE, a.lassoBar.getVisibility());
        click("Paste"); assertEquals(2, count()); assertTrue(a.ink.hasSelection());
        ev(0, PEN, 0, .5f, a.ink.getWidth() / 2f, a.ink.getHeight() / 2f); ev(2, PEN, 0, .5f, 5000, a.ink.getHeight() / 2f); ev(1, PEN, 0, 0, 5000, 0);
        assertTrue("stays on the paper", a.page.strokes.get(0).maxX <= Page.W + .1f);
        click("Cut"); assertEquals(0, count()); click("Paste"); assertEquals(2, count()); click("Delete"); assertEquals(0, count()); click("Undo"); assertEquals(2, count());
        // a tap outside lets go, the side button still erases, a pen ends the lasso
        a.openNote(first); circle(1100, 1500, 200); assertTrue(a.ink.hasSelection()); ev(0, PEN, 0, .5f, 100, 100); ev(1, PEN, 0, 0, 100, 100); assertFalse(a.ink.hasSelection()); assertEquals(5, count());
        ev(211, PEN, 0, .5f, 1100, 1400); ev(213, PEN, 0, .5f, 1100, 1600); ev(212, PEN, 0, 0, 1100, 1600); assertEquals(4, count());
        a.pen(0); assertEquals(View.GONE, a.lassoBar.getVisibility()); line(PEN, 100, 100, 300, 100); assertEquals(5, count());
        c.pause().stop().destroy(); settle(); start(); assertEquals(5, count());
    }

    void drag(int tool, float x0, float y0, float x1, float y1) {
        ev(0, tool, 0, .5f, x0, y0); for (int i = 1; i <= 10; i++) ev(2, tool, 0, .5f, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10); ev(1, tool, 0, 0, x1, y1);
    }

    @Test public void aFingerMovesTheSelectionAndPastedWriting() throws Exception {
        start(); InkView.clipboard = new ArrayList<>(); float k = a.ink.getWidth() / Page.W;
        line(PEN, 300, 500, 500, 520); line(PEN, 300, 560, 500, 580); click("Lasso"); circle(400, 540, 200); assertTrue(a.ink.hasSelection());
        float x = sel(0).minX, y = sel(0).minY, top = a.page.viewTop;
        pass(200); drag(FINGER, 400, 540, 700, 940); // only 200 ms after the pen
        assertEquals(x + 300 / k, sel(0).minX, .2f); assertEquals(y + 400 / k, sel(0).minY, .2f); assertEquals("the page stays", top, a.page.viewTop, 0); assertTrue(a.ink.hasSelection());
        drag(FINGER, 700, 940, 700, 1040); assertEquals("again at once", y + 500 / k, sel(0).minY, .2f);
        click("Undo"); click("Undo"); assertEquals(x, a.page.strokes.get(0).minX, 0);
        circle(400, 540, 200); click("Copy"); click("Paste"); assertEquals(4, count());
        float cx = a.ink.getWidth() / 2f, cy = a.ink.getHeight() / 2f; x = sel(0).minX; pass(1000);
        drag(FINGER, cx, cy, cx - 300, cy + 200); assertEquals("pasted", x - 300 / k, sel(0).minX, .2f); assertEquals(4, count());
        drag(PEN, cx - 300, cy + 200, cx, cy); assertEquals("pen too", x, sel(0).minX, .2f);
        // beside it the finger moves the page
        pass(1000); drag(FINGER, 300, 2000, 300, 1500); pass(2000); assertTrue(a.page.viewTop > top + 50); assertTrue(a.ink.hasSelection()); assertEquals(4, count());
    }
    Stroke sel(int i) { List<Stroke> l = a.page.strokes; return l.get(l.size() - 2 + i); }

    @Test public void selectionResizesZoomsAndScrolls() throws Exception {
        start(); float k = a.ink.getWidth() / Page.W;
        line(PEN, 300, 500, 500, 520); line(PEN, 300, 700, 500, 720); click("Lasso"); circle(400, 610, 300); pass(300);
        float l = Math.min(sel(0).minX, sel(1).minX), t = sel(0).minY, r = Math.max(sel(0).maxX, sel(1).maxX), b = sel(1).maxY, w = sel(0).pts[2];
        float hx = r * k + 16, hy = (b - a.page.viewTop) * k + 16;
        ev(0, FINGER, 0, 1, hx, hy); for (int i = 1; i <= 10; i++) ev(2, FINGER, 0, 1, hx + (r - l) * k * i / 10, hy + (b - t) * k * i / 10); shot("resize"); ev(1, FINGER, 0, 0, 0, 0);
        assertEquals(l, Math.min(sel(0).minX, sel(1).minX), .1f); assertEquals(t, sel(0).minY, .1f); assertEquals(l + 2 * (r - l), Math.max(sel(0).maxX, sel(1).maxX), .5f); assertEquals(2 * w, sel(0).pts[2], .05f);
        // the first finger lands on it, the second makes it a zoom: nothing on the page changes
        List<Stroke> before = a.page.strokes; float v = a.page.viewTop;
        ev(0, FINGER, 0, 1, 500, 600); ev(5 | 1 << 8, FINGER, 0, 1, 500, 600, 900, 1000); ev(2, FINGER, 0, 1, 500, 600, 900, 1000); ev(2, FINGER, 0, 1, 300, 400, 1100, 1200); ev(6 | 1 << 8, FINGER, 0, 1, 300, 400, 1100, 1200); ev(1, FINGER, 0, 1, 300, 400); pass(1000);
        assertSame(before, a.page.strokes); assertNotEquals(v, a.page.viewTop, 1);
        // the resting hand: the pen comes near, the selection goes back
        c.pause().stop().destroy(); settle(); start(); click("Lasso"); a.page.viewTop = 0; a.ink.show(a.page); circle(500, 700, 480); assertTrue(a.ink.hasSelection()); pass(1000); before = a.page.strokes;
        ev(0, FINGER, 0, 1, 500, 600); ev(2, FINGER, 0, 1, 520, 700); hover(); ev(2, FINGER, 0, 1, 520, 800); ev(1, FINGER, 0, 1, 520, 800); assertSame(before, a.page.strokes);
        // held at the lower edge the page moves on
        pass(1000); Bitmap bm = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888); int h = a.ink.getHeight();
        ev(0, FINGER, 0, 1, 500, 600); ev(2, FINGER, 0, 1, 500, h - 20); for (int i = 0; i < 60; i++) a.ink.draw(new Canvas(bm)); ev(1, FINGER, 0, 1, 500, h - 20);
        assertTrue("" + a.page.viewTop, a.page.viewTop > 500); assertTrue("" + sel(0).minY, sel(0).minY > 1000);
        shot("far");
    }
    void hover() {
        long t = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.toolType = PEN;
        MotionEvent.PointerCoords q = new MotionEvent.PointerCoords(); q.x = 5; q.y = 5;
        a.ink.dispatchGenericMotionEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_HOVER_MOVE, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{q}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0));
    }

    ViewGroup sheet() { return (ViewGroup) org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView(); }

    /** Opens a menu (null: it is already open), taps the row and returns the small text under it. */
    String choose(String button, String row) {
        if (button != null) { click(button); shadowOf(Looper.getMainLooper()).idle(); }
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());
        List<View> l = new ArrayList<>(); walk(sheet(), l);
        for (View v : l) if (row.equals(v.getContentDescription() == null ? null : v.getContentDescription().toString())) {
            ViewGroup g = (ViewGroup) v;
            String detail = g.getChildCount() > 1 ? ((android.widget.TextView) g.getChildAt(1)).getText().toString() : null;
            v.performClick(); settle(); return detail;
        }
        fail(row); return null;
    }
    void type(String text) {
        List<View> l = new ArrayList<>(); walk(sheet(), l);
        for (View v : l) if (v instanceof android.widget.EditText) { ((android.widget.EditText) v).setText(text); return; }
        fail("no field");
    }
    /** The menu as it stands over the window. */
    void shotWithSheet(String name) throws Exception {
        View v = a.getWindow().getDecorView(), s = sheet();
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888); sharp(b); b.eraseColor(0);
        Canvas k = new Canvas(b); v.draw(k); k.drawColor(0x66000000);
        s.measure(View.MeasureSpec.makeMeasureSpec(v.getWidth(), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(v.getHeight(), View.MeasureSpec.AT_MOST));
        s.layout(0, 0, s.getMeasuredWidth(), s.getMeasuredHeight());
        k.translate((v.getWidth() - s.getWidth()) / 2f, (v.getHeight() - s.getHeight()) / 2f); s.draw(k);
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/" + name + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test public void settingsWork() throws Exception {
        start(); File pdf = File.createTempFile("drive", "pdf"); drive(pdf); pick(DRIVE); int n = opens;
        assertEquals("Squares", choose("Settings", "Paper")); assertTrue(a.ink.plain); assertEquals("Plain", choose("Settings", "Paper")); assertFalse(a.ink.plain);
        assertEquals("Off", choose("Settings", "Write with a finger")); assertTrue(a.ink.fingerDraws); assertEquals("On", choose("Settings", "Write with a finger")); assertFalse(a.ink.fingerDraws);
        String d = choose("Settings", "Send to Drive now"); assertTrue(d, d.startsWith("Up to date since")); assertEquals(n + 1, opens);
        assertEquals("This is version " + Updater.version(a), choose("Settings", "Look for an update"));
        shadowOf(a).clearNextStartedActivities();
        choose("Settings", "Change the Drive folder"); assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadowOf(a).getNextStartedActivity().getAction());
    }

    List<String> names() { List<String> l = new ArrayList<>(); for (Shelf.Note n : a.shelf.in(a.library.folder)) l.add(n.name); return l; }

    /** Something that looks like handwriting: one word per letter group. */
    void write(int seed, float x, float y, float size, int words) {
        Random r = new Random(seed);
        for (int w = 0; w < words; w++) {
            int letters = 3 + r.nextInt(6); float at = x; boolean first = true;
            float shape = r.nextFloat() * 6;
            for (float t = 0; t < letters * 6.28f; t += .4f) {
                float high = size * (.38f + .3f * (float) Math.max(0, Math.sin(Math.floor(t / 6.28f) * 2.3 + shape)));
                at = x + t * size * .085f;
                float px = at + size * .16f * (float) Math.sin(t), py = y - high * (.5f + .5f * (float) Math.cos(t + 2.6f));
                ev(first ? 0 : 2, PEN, 0, .35f + .25f * (float) Math.sin(t), px, py); first = false;
            }
            ev(1, PEN, 0, 0, at, y);
            x = at + size * .8f;
        }
    }

    @Test public void theDeskKeepsNotesInFolders() throws Exception {
        start(); File pdf = new File("/tmp/shots/notes.pdf"); pdf.delete(); drive(pdf); pick(DRIVE);
        assertEquals(1, a.shelf.notes.size()); assertFalse(a.onDesk());
        pass(300); shot("v2-paper");
        click("All notes"); assertTrue(a.onDesk()); assertEquals("nothing was written, so nothing stays", 0, a.shelf.notes.size());
        pass(300); assertEquals(View.VISIBLE, a.library.getVisibility()); shot("v2-empty");
        for (String f : new String[]{"Signals", "Networks", "Circuits"}) { click("New folder"); type(f); choose(null, "Create"); assertEquals(f, a.library.folder); }
        String[][] n = {{"Fourier series", "Signals"}, {"Smith chart", "Circuits"}, {"Shortest paths", "Networks"}, {"Questions for Friday", ""}, {"Matching", "Circuits"}};
        for (int i = 0; i < n.length; i++) {
            click("Folder " + (n[i][1].isEmpty() ? "All" : n[i][1])); click("New note"); assertFalse(a.onDesk()); assertEquals(n[i][1], a.note.folder);
            a.pen(1); write(i, 160, 420, 90, 3);
            a.pen(0); for (int row = 0; row < 3 + i; row++) write(10 * i + row, 160, 580 + 120 * row, 60, 4 + row % 3);
            if (i == 4) { a.pen(2); write(99, 160, 1440, 60, 3); a.pen(0); }
            a.pen(4); ev(0, PEN, 0, .5f, 150, 690); for (int k = 1; k < 30; k++) ev(2, PEN, 0, .5f, 150 + 28 * k, 690 + (float) Math.sin(k) * 2); ev(1, PEN, 0, 0, 960, 690);
            a.pen(0); a.noteMenu(a.note); if (i == 4) { pass(300); shotWithSheet("v2-note-menu"); } choose(null, "Rename"); type(n[i][0]); choose(null, "Rename"); assertEquals(n[i][0], a.note.name);
            if (i < 4) { SystemClock.sleep(2000); click("All notes"); }
        }
        assertEquals("Matching", a.noteName.getText().toString()); assertEquals("Circuits, " + Look.date(System.currentTimeMillis()), a.noteDate.getText().toString());
        pass(300); shot("v2-writing"); a.slips(true); pass(300); shot("v2-open");
        a.onBackPressed(); assertTrue(a.onDesk()); click("Folder All"); assertEquals(5, names().size());
        pass(300); for (int i = 0; i < 3; i++) settle(); shot("v2-desk");
        click("Folder Circuits"); assertEquals(new HashSet<>(Arrays.asList("Matching", "Smith chart")), new HashSet<>(names())); pass(300); shot("v2-folder");
        click("Settings"); pass(100); shotWithSheet("v2-settings"); choose(null, "Paper"); choose("Settings", "Paper");
        // move, rename and remove
        a.noteMenu(a.shelf.in("Circuits").get(0)); assertEquals("In Circuits now", choose(null, "Move to folder")); choose(null, "Signals"); assertEquals(1, names().size()); assertEquals(2, a.shelf.in("Signals").size());
        longClick("Folder Signals"); choose(null, "Rename"); type("Signals and systems"); choose(null, "Rename"); assertEquals("Signals and systems", a.library.folder); assertEquals(2, names().size());
        longClick("Folder Networks"); assertEquals("Its notes stay under All", choose(null, "Remove folder")); assertEquals(Arrays.asList("Signals and systems", "Circuits"), a.shelf.folders);
        click("Folder All"); assertEquals(5, names().size());
        choose("Options for Shortest paths", "Delete"); choose(null, "Keep"); assertEquals(5, names().size()); choose("Options for Shortest paths", "Delete"); choose(null, "Delete"); assertEquals(4, names().size());
        pass(4000); assertTrue(pdf.length() > 1000); assertFalse(a.prefs.getBoolean("dirty", true));
        c.pause().stop().destroy(); settle(); start(); assertTrue("the desk was open", a.onDesk()); assertEquals(4, names().size());
        click("Note Fourier series"); assertEquals("Fourier series", a.noteName.getText().toString()); assertTrue(count() > 10);
        a.onBackPressed(); assertTrue(a.onDesk());
    }
    void longClick(String what) { for (View v : views()) if (what.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())) { v.performLongClick(); settle(); return; } fail(what); }

    int blue(Bitmap b, int x, int y) { return b.getPixel(x, y) & 255; }
    void marked(String when, int y) throws Exception {
        Bitmap b = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888); sharp(b);
        int line = 255; for (int k = -12; k <= 12; k++) line = Math.min(line, blue(b, 600, y + k));
        assertTrue(when + ": writing stays black, " + line, line < 0x20);
        boolean yellow = false; for (int k = -16; k <= 16; k++) { int p = b.getPixel(600, y + k); if ((p & 255) < 0x80 && (p >> 16 & 255) > 0xe0) yellow = true; }
        assertTrue(when + ": yellow beside it", yellow);
    }
    @Test public void highlighterLiesUnderTheWriting() throws Exception {
        start(); a.ink.plain = true;
        ev(0, PEN, 0, .9f, 300, 600); ev(2, PEN, 0, .9f, 600, 600); ev(1, PEN, 0, 0, 900, 600);
        a.pen(4); ev(0, PEN, 0, .5f, 300, 600); ev(2, PEN, 0, .5f, 600, 600); ev(2, PEN, 0, .5f, 900, 600); marked("while marking", 600);
        ev(1, PEN, 0, 0, 900, 600); marked("marked", 600);
        ev(0, PEN, 0, .5f, 300, 900); ev(2, PEN, 0, .5f, 600, 900); ev(1, PEN, 0, 0, 900, 900);
        a.pen(0); ev(0, PEN, 0, .9f, 300, 900); ev(2, PEN, 0, .9f, 600, 900); ev(2, PEN, 0, .9f, 900, 900); marked("while writing over it", 900); ev(1, PEN, 0, 0, 900, 900); marked("written over", 900);
        click("Lasso"); circle(600, 600, 340); assertTrue(a.ink.hasSelection()); marked("selected", 600);
        ev(0, PEN, 0, .5f, 600, 600); ev(2, PEN, 0, .5f, 600, 700); marked("dragged", 700); ev(2, PEN, 0, .5f, 600, 600); ev(1, PEN, 0, 0, 600, 600);
        c.pause().stop().destroy(); settle(); start(); int m = 0; for (Stroke s : a.page.strokes) if (s.marker()) m++; assertEquals(2, m); assertEquals(4, count());
        click("Eraser"); ev(0, PEN, 0, .5f, 500, 850); ev(2, PEN, 0, .5f, 500, 950); ev(1, PEN, 0, 0, 500, 950); assertEquals(2, count());
    }

    void allTools() {
        for (String t : new String[]{"All notes", "This note", "Black pen", "Blue pen", "Red pen", "Green pen", "Highlighter", "Eraser", "Lasso", "Undo", "Redo", "Settings"}) {
            boolean there = false; for (View v : views()) if (t.equals(v.getContentDescription()) && v.isShown() && v.getAlpha() == 1) there = true;
            assertTrue(t + " is there", there);
        }
    }
    @Test public void toolsStayWhileWriting() throws Exception {
        start(); a.onWindowFocusChanged(true);
        int f = a.getWindow().getDecorView().getSystemUiVisibility();
        assertTrue((f & View.SYSTEM_UI_FLAG_FULLSCREEN) != 0 && (f & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0 && (f & View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) != 0);
        pass(300); int h = a.ink.getHeight(); assertEquals(View.VISIBLE, a.messages.getVisibility()); shot("21-start");
        ev(0, PEN, 0, .3f, 100, 600); ev(2, PEN, 0, .3f, 500, 650); pass(300); allTools(); assertEquals("messages leave", View.GONE, a.messages.getVisibility()); ev(1, PEN, 0, 0, 500, 650);
        for (String t : new String[]{"Blue pen", "Highlighter", "Eraser", "Lasso", "Green pen", "Black pen"}) { click(t); line(PEN, 100, 700, 900, 720); pass(300); allTools(); }
        shot("21-writing");
        click("Settings"); pass(300); assertEquals("and come back", View.VISIBLE, a.messages.getVisibility()); choose(null, "Paper");
        File pdf = File.createTempFile("drive", "pdf"); drive(pdf); pick(DRIVE); pass(300); assertEquals(h, a.ink.getHeight());
        assertTrue("paper reaches the bottom", a.page.height * a.ink.getWidth() / Page.W > h);
        click("Lasso"); circle(500, 650, 500); assertTrue(a.ink.hasSelection()); pass(300); allTools(); assertEquals(View.VISIBLE, a.lassoBar.getVisibility()); shot("21-lasso");
    }

    void shapes(String name) throws Exception {
        start(); pass(300); shot(name + "-start"); drive(File.createTempFile("drive", "pdf")); pick(DRIVE);
        for (String t : new String[]{"All notes", "Settings", "Black pen", "Highlighter", "Lasso", "Redo"}) for (View v : views()) if (t.equals(v.getContentDescription()) && v.isShown()) { Rect r = new Rect(); assertTrue(t, v.getGlobalVisibleRect(r)); assertEquals(t, v.getWidth(), r.width()); }
        a.pen(1); write(1, 100, 420, 80, 2); a.pen(0); for (int i = 0; i < 3; i++) write(i, 100, 560 + 110 * i, 60, 2);
        a.slips(true); pass(300); shot(name + "-paper"); click("All notes"); pass(300); settle(); pass(300); shot(name + "-desk");
    }
    @Test @Config(sdk = 34, qualifiers = "w1280dp-h800dp-land-xhdpi") public void lyingTablet() throws Exception { shapes("land"); }
    @Test @Config(sdk = 34, qualifiers = "w420dp-h800dp-port-xhdpi") public void halfTheScreen() throws Exception { shapes("half"); }

    static org.json.JSONObject json(String s) throws Exception { return Reply.read(s.replace('`', '"')); }
    Hand hand() throws Exception { return new Hand(a.getResources().openRawResource(R.raw.hand)); }

    @Test public void claudeWritesFormulas() throws Exception {
        start(); Hand h = hand(); float y = 40;
        for (String t : new String[]{"The quick brown fox jumps over the lazy dog, 0123456789 (a+b) [c] {d} ? ! % & / = \"x\" ' ; : # @",
                "Übung für Größe, schön: déjà vu à la façon ñ. 5 μm, 3 kΩ, 20 °C, x² + y³, a₁, −3 dB, ≤ ≥ ≠ ≈ → ⇒ ∞",
                "Resonance: $\\omega_0 = \\frac{1}{\\sqrt{LC}}$, so $f_0 = \\frac{\\omega_0}{2\\pi} \\approx 5.03\\,\\mathrm{MHz}$ and $Q = \\frac{\\omega_0 L}{R}$",
                "$X(j\\omega) = \\int_{-\\infty}^{\\infty} x(t)\\, e^{-j\\omega t}\\, dt$ and $x[n] = \\sum_{k=0}^{N-1} a_k e^{jk\\frac{2\\pi}{N}n}$",
                "$\\Gamma = \\frac{Z_L - Z_0}{Z_L + Z_0}$, $\\lvert \\Gamma \\rvert \\le 1$, $\\left(\\frac{a}{b}\\right)^2 \\cdot \\sqrt[3]{\\frac{x^2}{y}} \\pm \\overline{AB} \\parallel \\vec{E}$, $\\hat{x}$, $\\dot{q}$, $f'(x)$",
                "$\\alpha\\beta\\gamma\\delta\\varepsilon\\zeta\\eta\\theta\\kappa\\lambda\\mu\\nu\\xi\\pi\\rho\\sigma\\tau\\phi\\chi\\psi\\omega\\Gamma\\Delta\\Theta\\Lambda\\Sigma\\Phi\\Psi\\Omega$, $\\log_{10} 2$, $\\sin^2 x$, $\\text{if } x \\in A$, broken {formula $\\frac{1}{ $ and x_1 without signs"}) {
            Hand.Box b = h.write(t, 530 / Reply.SIZE, Reply.ROW / Reply.SIZE);
            ArrayList<Stroke> l = new ArrayList<>();
            for (float[] p : b.lines) { Stroke k = new Stroke(Look.CLAUDE); for (int i = 0; i < p.length; i += 2) k.add(30 + Reply.SIZE * p[i], y - Reply.SIZE * b.top + Reply.SIZE * p[i + 1], 1.1f); l.add(k); }
            l.addAll(0, a.page.strokes); a.ink.put(l); y += Reply.SIZE * (b.bottom - b.top) + 12;
        }
        pass(300); shot("hand");
    }

    @Test public void claudeWritesBesideAndNeverOver() throws Exception {
        start(); drive(new File("/tmp/shots/answered.pdf")); pick(DRIVE);
        a.pen(1); write(4, 160, 420, 90, 3); a.pen(0); for (int row = 0; row < 9; row++) write(40 + row, 160, 580 + 120 * row, 60, row == 2 ? 7 : 2 + row % 3);
        pass(500); int own = count(); long edited = a.note.edited; List<Stroke> mine = new ArrayList<>(a.page.strokes);
        float k = a.ink.getWidth() / Page.W, o = a.page.viewTop;
        // rough boxes, as somebody reads them off a picture
        String t = String.format(Locale.ROOT, "{`note`: %d, `marks`: [{`at`: [55, %f, 160, 22], `mark`: `wrong`, `say`: `The sign is wrong: $\\frac{Z_L - Z_0}{Z_L + Z_0}$`}, {`at`: [55, %f, 200, 24], `mark`: `right`}, "
                + "{`at`: [57, %f, 260, 24], `mark`: `wrong`, `say`: `Forgot the factor $2\\pi$ here. Then $f_0 = \\frac{1}{2\\pi\\sqrt{LC}}$ and the unit is Hz, not rad/s.`}, {`at`: [57, %f, 70, 20], `mark`: `circle`, `say`: `Unit?`}, {`say`: `Next step: write down the mesh equation for the left loop, with the directions you drew.`}]}",
                a.note.id, 535 / k + o, 660 / k + o, 775 / k + o, 1135 / k + o);
        org.json.JSONObject j = json(t);
        java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("answer", org.json.JSONObject.class); m.setAccessible(true); m.invoke(a, j);
        assertEquals("its own time stays", edited + 1, a.note.edited); assertEquals(mine, a.page.strokes.subList(0, own)); assertTrue(count() > own + 50);
        pass(4000); shot("answered");
        // text keeps away from the person's ink
        for (Stroke s : a.page.strokes.subList(own, count())) if (s.maxX - s.minX < 12 && s.maxY - s.minY < 12) for (Stroke q : mine)
            for (int i = 0; i < s.n; i++) for (int n = 0; n < q.n; n++) assertTrue("over the writing", Math.hypot(s.pts[3 * i] - q.pts[3 * n], s.pts[3 * i + 1] - q.pts[3 * n + 1]) > 1);
        // one touch of the eraser takes a whole remark, undo brings it back
        int all = count(); int[] g = Stroke.together(a.page.strokes, own + 5); assertTrue(g[1] - g[0] > 10); Stroke one = a.page.strokes.get(g[0] + 3);
        click("Eraser"); float ex = one.pts[0] * k, ey = (one.pts[1] - a.page.viewTop) * k; line(PEN, ex, ey, ex + 3, ey + 3); assertEquals(all - (g[1] - g[0]), count()); click("Undo"); assertEquals(all, count());
        click("Undo"); assertEquals(own, count()); click("Redo"); assertEquals(all, count());
        // the lasso takes a remark as one thing
        g = Stroke.together(a.page.strokes, count() - 1); float l = 1e9f, r = 0, u = 1e9f, d = 0; for (Stroke s : a.page.strokes.subList(g[0], g[1])) { l = Math.min(l, s.minX); r = Math.max(r, s.maxX); u = Math.min(u, s.minY); d = Math.max(d, s.maxY); }
        c.pause().stop().destroy(); settle(); start(); assertEquals(all, count()); assertTrue(a.page.strokes.get(count() - 1).claude());
    }

    static float[] around(List<Stroke> l) { float[] b = {1e9f, 1e9f, 0, 0}; for (Stroke s : l) { b[0] = Math.min(b[0], s.minX); b[1] = Math.min(b[1], s.minY); b[2] = Math.max(b[2], s.maxX); b[3] = Math.max(b[3], s.maxY); } return b; }
    void answer(String s) throws Exception { java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("answer", org.json.JSONObject.class); m.setAccessible(true); m.invoke(a, json(s)); }

    @Test public void claudeErasesOnlyItsOwn() throws Exception {
        start(); drive(new File("/tmp/shots/erased.pdf")); pick(DRIVE);
        a.pen(2); write(4, 160, 420, 90, 3); a.pen(0); write(40, 160, 600, 60, 5); pass(500);
        List<Stroke> mine = new ArrayList<>(a.page.strokes); int own = count(); float end = around(mine)[3]; long edited = a.note.edited;
        // a sketch close under the writing, and a remark in the same answer: the remark keeps clear of it
        StringBuilder d = new StringBuilder(); for (int i = 0; i < 12; i++) d.append(i == 0 ? "" : ",").append(String.format(Locale.ROOT, "[%d,%f,%d,%f]", 100 + 8 * i, end + 50, 104 + 8 * i, end + 60));
        for (int i = 0; i < 30; i++) d.append(String.format(Locale.ROOT, ",[60,%f,500,%f]", end + 100 + 4 * i, end + 100 + 4 * i));
        answer("{`marks`: [{`say`: `The 1 stops at $f_g$ because of the Tiefpass. So it is a rectangle, and in time that is $\\frac{\\sin(2\\pi f_g t)}{\\pi t}$. Without the stop it would be $\\delta(t)$.`}, {`draw`: [" + d + "]}]}");
        int[] g = Stroke.together(a.page.strokes, own), k = Stroke.together(a.page.strokes, g[1]); assertEquals(count(), k[1]); assertEquals(42, k[1] - k[0]); assertTrue(g[1] - g[0] > 40);
        float[] said = around(a.page.strokes.subList(g[0], g[1]));
        for (Stroke s : a.page.strokes.subList(k[0], k[1])) assertTrue("over the sketch", s.maxX < said[0] || s.minX > said[2] || s.maxY < said[1] || s.minY > said[3]);
        pass(300); shot("erase-before"); int all = count();
        // only the twelve short lines go, the rest of the sketch stays
        answer(String.format(Locale.ROOT, "{`erase`: [[95, %f, 102, 16]]}", end + 47)); assertEquals(all - 12, count()); assertEquals(View.GONE, a.answerBar.getVisibility()); click("Undo"); assertEquals(all, count()); click("Redo"); assertEquals(all - 12, count());
        // a box over everything: the person's ink stays, and it is the same as before
        answer("{`erase`: [[0, 0, 595, 5000]]}"); assertEquals(mine, a.page.strokes); click("Undo"); assertEquals(all - 12, count());
        // a box that misses the ends of a remark takes all of it, and the new one stands in its place, in one step for undo
        g = Stroke.together(a.page.strokes, own); float w = said[2] - said[0];
        answer(String.format(Locale.ROOT, "{`erase`: [%f, %f, %f, %f], `marks`: [{`say`: `Better.`}]}", said[0] + 0.06f * w, said[1], 0.88f * w, said[3] - said[1]));
        assertEquals(30, a.page.strokes.subList(own, own + 30).size()); for (Stroke s : a.page.strokes.subList(own, own + 30)) assertEquals(440, s.maxX - s.minX, 1); assertTrue(count() < own + 30 + 15); assertEquals(mine, a.page.strokes.subList(0, own));
        pass(300); shot("erase-after"); click("Undo"); assertEquals(all - 12, count()); click("Redo");
        assertEquals("its own time stays", true, a.note.edited >= edited);
        // an answer that cannot be read changes nothing
        int n = count(); try { answer("{`erase`: `all`, `marks`: [{`draw`: [`x`]}]}"); fail(); } catch (java.lang.reflect.InvocationTargetException e) { } assertEquals(n, count());
        // on a note that is closed
        long first = a.note.id; a.newNote(null); line(PEN, 200, 600, 900, 620); answer("{`note`: " + first + ", `erase`: `all`}"); assertEquals(1, count()); assertEquals(View.GONE, a.answerBar.getVisibility());
        a.openNote(a.shelf().find(first)); assertEquals(own, count()); for (Stroke s : a.page.strokes) assertFalse(s.claude());
        // three remarks: when the middle one goes, the others stay two
        answer("{`note`: " + first + ", `marks`: [{`say`: `one`}, {`say`: `two`}, {`say`: `three`}]}"); g = Stroke.together(a.page.strokes, own); k = Stroke.together(a.page.strokes, g[1]); float[] b = around(a.page.strokes.subList(k[0], k[1])); n = count();
        answer(String.format(Locale.ROOT, "{`note`: %d, `erase`: [[%f, %f, %f, %f]]}", first, b[0], b[1], b[2] - b[0], b[3] - b[1])); assertEquals(n - (k[1] - k[0]), count()); assertEquals(g[1], Stroke.together(a.page.strokes, own)[1]);
        assertTrue(new Stroke(0xfc7b3fb5).claude() && new Stroke(0xfd7b3fb5).claude() && !new Stroke(Look.HIGHLIGHT).claude() && !new Stroke(Look.PENS[1]).claude());
    }

    @Test public void answersArriveFromTheScript() throws Exception {
        final StringBuilder box = new StringBuilder(); final boolean[] closed = {true}; final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        com.sun.net.httpserver.HttpServer h = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        final String home = "http://127.0.0.1:" + h.getAddress().getPort();
        h.createContext("/exec", x -> { asked.add(x.getRequestURI().getQuery()); x.getResponseHeaders().add("Location", home + (closed[0] ? "/accounts.google.com" : "/echo")); x.sendResponseHeaders(302, -1); x.close(); });
        h.createContext("/accounts.google.com", x -> { byte[] b = "<html>https://accounts.google.com sign in".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        h.createContext("/echo", x -> { byte[] b = ("{\"autoink\":1,\"now\":" + System.currentTimeMillis() + ",\"answers\":[" + box + "]}").getBytes("UTF-8"); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        h.start(); Mailbox.only = home;
        try {
            start(); File sent = File.createTempFile("drive", "pdf"); drive(sent); pick(DRIVE); line(PEN, 200, 600, 900, 620); long first = a.note.id;
            // the button of the script's page asks before anything happens
            String g = "https://script.google.com/macros/s/AKfycbwAAAAAAAAAAAAAAAAAAAAAAAAAAA_-1/exec";
            a.onNewIntent(new Intent(Intent.ACTION_VIEW, Uri.parse("autoink://connect?to=" + Uri.encode("https://evil.example/" + g.substring(8))))); assertNull(a.prefs.getString("script", null));
            a.onNewIntent(new Intent(Intent.ACTION_VIEW, Uri.parse("autoink://connect?to=" + Uri.encode(g)))); choose(null, "Not now"); assertNull(a.prefs.getString("script", null));
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("", "look " + g + " there"));
            assertEquals("Not connected", choose("Settings", "Claude on the page")); choose(null, "Not now");
            a.meet(home + "/exec"); online(); assertNull(a.prefs.getString("script", null)); shotWithSheet("closed"); closed[0] = false; choose(null, "Try again"); online(); assertEquals(home + "/exec", a.prefs.getString("script", null)); pass(4000); java.nio.file.Files.copy(sent.toPath(), new File("/tmp/shots/how.pdf").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            // on the open note, while the pen is down: it waits
            long id = System.currentTimeMillis();
            box.append("{\"id\":\"one\",\"time\":" + id + ",\"text\":" + org.json.JSONObject.quote("{\"marks\":[{\"at\":[70,180,270,20],\"mark\":\"wrong\",\"say\":\"Try $\\frac{a}{b}$\"}]}") + "}");
            ev(0, PEN, 0, .5f, 200, 900); pass(9000); online(); assertEquals(1, count()); ev(2, PEN, 0, .5f, 600, 900); ev(1, PEN, 0, 0, 600, 900); pass(1500); int n = count(); assertTrue("" + n, n > 6); assertEquals(View.GONE, a.answerBar.getVisibility());
            pass(9000); online(); assertEquals("only once", n, count());
            // on a note that is closed, and out of sight
            a.newNote(null); line(PEN, 200, 600, 900, 620);
            box.append(",{\"id\":\"two\",\"time\":" + (id + 1) + ",\"text\":" + org.json.JSONObject.quote("{\"note\":" + first + ",\"marks\":[{\"at\":[70,2300],\"say\":\"Down here\"}]}") + "}");
            pass(9000); online(); assertEquals(View.VISIBLE, a.answerBar.getVisibility()); assertEquals(1, count()); pass(300); shot("answer-elsewhere");
            a.answerBar.performClick(); pass(1000); for (int i = 0; i < 40; i++) { a.ink.computeScroll(); a.ink.draw(new Canvas(Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888))); pass(20); }
            assertEquals(first, a.note.id); assertTrue(count() > n); assertTrue(a.ink.sees(2300, 2310)); assertEquals(View.GONE, a.answerBar.getVisibility()); shot("answer-there");
            // closing and opening the app neither loses nor repeats anything
            n = count(); c.pause().stop().destroy(); settle(); int before = asked.size(); online(); assertEquals("a closed app does not ask", before, asked.size()); start(); online(); assertEquals(n, count()); assertTrue(asked.size() > before);
            assertEquals("Connected", choose("Settings", "Claude on the page")); choose(null, "Disconnect"); assertNull(a.prefs.getString("script", null));
        } finally { h.stop(0); Mailbox.only = "https://script.google.com/"; }
    }

    @Test public void wrongBackslashesAreRepaired() throws Exception {
        assertEquals("a \\frac{1}{2} \\omega \\nu\nnew \"x\" ü \\, \\text{t} \\to", Reply.read("{\"say\":\"a \\frac{1}{2} \\omega \\nu\\nnew \\\"x\\\" \\u00fc \\, \\\\text{t} \\to\"}").getString("say"));
    }

    @Test public void leavingDuringADragKeepsTheInkAndBarsKeepTheZoom() throws Exception {
        start(); line(PEN, 300, 500, 500, 520); click("Lasso"); circle(400, 510, 200);
        ev(0, PEN, 0, .5f, 400, 510); ev(2, PEN, 0, .5f, 700, 900);
        c.pause().stop().destroy(); settle(); start(); assertEquals(1, count()); assertTrue(a.page.strokes.get(0).minY > 270);
        pass(1000); ev(0, FINGER, 0, 1, 700, 700); ev(5 | 1 << 8, FINGER, 0, 1, 700, 700, 900, 900); ev(2, FINGER, 0, 1, 500, 500, 1100, 1100); ev(6 | 1 << 8, FINGER, 0, 1, 500, 500, 1100, 1100); ev(1, FINGER, 0, 1, 500, 500); pass(1000);
        float top = a.page.viewTop; int h = a.ink.getHeight(); assertTrue(top > 10);
        a.ink.layout(0, 0, a.ink.getWidth(), h - 200); assertEquals(top, a.page.viewTop, .01f);
    }

    /** Asks the real repository. Runs only with AUTOINK_LIVE=1, because it needs the internet. */
    @Test public void theRealRepositoryAnswers() throws Exception {
        org.junit.Assume.assumeTrue("1".equals(System.getenv("AUTOINK_LIVE")));
        Updater.home = HOME; start(); a.lookForUpdate(true);
        for (int i = 0; i < 20 && a.update == null; i++) online();
        System.out.println("live: " + a.updateBar.getText());
        shadowOf(a.getPackageManager()).setCanRequestPackageInstalls(true); a.updateBar.performClick(); for (int i = 0; i < 5; i++) online();
        System.out.println("live after tap: " + a.updateBar.getText());
        assertEquals(1, a.getPackageManager().getPackageInstaller().getMySessions().size());
    }
    static final String HOME = Updater.home;

    void online() throws Exception { for (int i = 0; i < 60; i++) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle(); } }

    @Test public void look() throws Exception {
        start(); Random r = new Random(3);
        for (int row = 0; row < 3; row++) {
            float amp = new float[]{60, 25, 12}[row], y = 400 + 200 * row;
            int m = 0;
            for (float t = 0; t < 40; t += .35f, m++) {
                float x = 100 + t * amp * .55f + amp * .7f * (float) Math.sin(t) + r.nextFloat() * 1.5f, v = y - amp * (float) Math.cos(t * 1.0) + r.nextFloat() * 1.5f;
                ev(m == 0 ? 0 : 2, PEN, 0, .35f + .3f * (float) Math.sin(t * .7), x, v);
            }
            ev(1, PEN, 0, 0, 0, 0);
        }
        float[][] z = {{100, 1100}, {300, 900}, {320, 1100}, {500, 900}}; // sharp corners
        for (int i = 0; i < 4; i++) ev(i == 0 ? 0 : 2, PEN, 0, .8f, z[i]); ev(1, PEN, 0, 0, 0, 0);
        ev(0, PEN, 0, .8f, 600, 1000); ev(1, PEN, 0, 0, 600, 1000);
        shot("look");
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/look.pdf")) { o.write(new Pdf().make(a.shelf.notes, id -> a.page)); }
    }

    @Test public void penInkSurvivesCancelAndLeaving() {
        start();
        ev(0, PEN, 0, .5f, 100, 100); ev(2, PEN, 0, .5f, 300, 300); ev(3, PEN, 0, 0, 300, 300); assertEquals(1, count());
        ev(0, PEN, 0, .5f, 100, 400); ev(2, PEN, 0, .5f, 300, 600);
        c.pause().stop().destroy(); settle(); start(); assertEquals(2, count());
    }

    @Test public void driveFailureIsShownAndRetried() throws Exception {
        start(); final boolean[] ok = {false}; final File f = File.createTempFile("drive", "pdf");
        shadowOf(a.getContentResolver()).registerOutputStreamSupplier(DRIVE, () -> new OutputStream() {
            FileOutputStream o; { try { o = new FileOutputStream(f); } catch (IOException e) { throw new RuntimeException(e); } }
            public void write(int b) throws IOException { if (!ok[0]) throw new IOException("offline"); o.write(b); }
        });
        pick(DRIVE); assertEquals(View.VISIBLE, a.trouble.getVisibility()); assertEquals(0, f.length());
        ok[0] = true; pass(31000); assertTrue(f.length() > 100); assertEquals(View.GONE, a.trouble.getVisibility());
    }

    @Test public void placeOutsideDriveIsRefused() {
        start(); pick(Uri.parse("content://com.android.externalstorage.documents/document/primary%3Ax.pdf"));
        assertNull(a.prefs.getString("uri", null)); assertEquals(View.VISIBLE, a.banner.getVisibility());
    }

    @Test public void damagedNoteDoesNotTakeTheOthersDown() throws Exception {
        start(); line(PEN, 100, 100, 500, 500); long id = a.note.id; a.newNote(null); line(PEN, 100, 100, 500, 500); long other = a.note.id; pass(500);
        File d = a.store.dir;
        c.pause().stop().destroy(); settle();
        try (RandomAccessFile r = new RandomAccessFile(new File(d, "page-" + id), "rw")) { r.setLength(50); }
        start(); assertEquals(other, a.note.id); assertEquals(1, count()); a.openNote(a.shelf.find(id)); assertEquals(0, count());
        assertTrue(new File(d, "damaged-" + id).exists());
    }

    @Test public void fullPagesStayFast() throws Exception {
        ArrayList<Page> l = new ArrayList<>(); Random r = new Random(1);
        for (int p = 0; p < 40; p++) { Page q = new Page(p); q.edited = 1; l.add(q);
            for (int s = 0; s < 800; s++) { Stroke k = new Stroke(0xff000000); float x = r.nextInt(550) + 20, y = r.nextInt(780) + 30;
                for (int i = 0; i < 40; i++) k.add(x += r.nextFloat() * 2 - .8f, y += r.nextFloat() * 2 - 1, 1 + r.nextFloat()); q.strokes.add(k); } }
        ArrayList<Shelf.Note> many = new ArrayList<>(); for (Page q : l) many.add(new Shelf.Note(q.id, "n" + q.id)); Pdf book = new Pdf();
        long t = System.nanoTime(); byte[] b = book.make(many, id -> l.get((int) id));
        System.out.println("40 full pages: " + b.length / 1024 + " KB, " + (System.nanoTime() - t) / 1000000 + " ms");
        many.get(0).edited++; t = System.nanoTime(); b = book.make(many, id -> l.get((int) id)); System.out.println("after one change: " + (System.nanoTime() - t) / 1000000 + " ms");
        start(); a.page = l.get(0); a.ink.show(l.get(0));
        Bitmap bm = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888);
        for (int i = 0; i < 3; i++) { t = System.nanoTime(); a.ink.show(l.get(i)); sharp(bm); System.out.println("full page ready " + (System.nanoTime() - t) / 1000000 + " ms"); }
        t = System.nanoTime(); a.ink.draw(new Canvas(bm)); System.out.println("normal frame " + (System.nanoTime() - t) / 1000000 + " ms");
    }
}
