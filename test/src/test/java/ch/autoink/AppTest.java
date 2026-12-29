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
            try { MainActivity.worker.submit(new Callable<Void>() { public Void call() { return null; } }).get(); } catch (Exception e) { throw new RuntimeException(e); }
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
    int count() { return a.pages.get(a.at).strokes.size(); }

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
        line(PEN, 200, 300, 900, 320); a.eraserButton.performClick(); a.pens[2].performClick(); line(PEN, 200, 500, 1200, 800);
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
        assertTrue(a.status.getText().toString().startsWith("Given to Drive"));
        shot("2-connected");
        a.pages.size();
        // second page, then the window is destroyed without any pause for the timers
        a.newPage();
        line(PEN, 300, 300, 1000, 1500);
        c.pause().stop().destroy(); settle();
        assertEquals(before + 2, opens);
        start();
        assertEquals(2, a.pages.size()); assertEquals(1, a.at); assertEquals(1, count());
        assertEquals(3, a.pages.get(0).strokes.size());
        assertEquals(0xffd02020, a.pages.get(0).strokes.get(1).color);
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
        a.eraserButton.performClick(); line(PEN, 500, 600, 520, 800); assertEquals(0, count());
        click("Undo"); assertEquals(1, count());
        a.pens[0].performClick();
        ev(0, PEN, MotionEvent.BUTTON_STYLUS_PRIMARY, .5f, 500, 600); ev(2, PEN, MotionEvent.BUTTON_STYLUS_PRIMARY, .5f, 500, 800); ev(1, PEN, 0, 0, 500, 800);
        assertEquals("standard pen button erases", 0, count());
        pass(500); c.pause().stop().destroy(); settle(); start(); assertEquals(0, count());
    }
    void click(String d) { for (View v : views()) if (d.equals(v.getContentDescription())) { v.performClick(); return; } fail(d); }

    @Test public void fingersMoveAndDoNotDraw() throws Exception {
        start();
        line(PEN, 100, 300, 900, 300);
        pass(1000); line(FINGER, 100, 900, 500, 300);
        assertEquals(1, count());
        ev(0, FINGER, 0, 1, 700, 700); ev(5 | 1 << 8, FINGER, 0, 1, 700, 700, 900, 900);
        ev(2, FINGER, 0, 1, 500, 500, 1100, 1100); ev(6 | 1 << 8, FINGER, 0, 1, 500, 500, 1100, 1100); ev(1, FINGER, 0, 1, 500, 500);
        shot("3-zoomed");
        line(PEN, 100, 300, 900, 300); assertEquals(2, count());
        Stroke s = a.pages.get(0).strokes.get(1); // zoomed in, so the same hand movement is shorter on paper
        assertTrue("" + (s.maxX - s.minX), s.maxX - s.minX < 200);
        pass(1000); a.ink.fingerDraws = true; line(FINGER, 100, 500, 900, 500); assertEquals(3, count());
    }

    /** Screen position of the paper's corner, seen through where a pen dot lands. */
    float topOfPaper() { ev(0, PEN, 0, .5f, 400, 1000); ev(1, PEN, 0, 0, 400, 1000); float y = a.pages.get(a.at).strokes.get(count() - 1).minY; return y; }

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

    @Test public void movingNeverShowsAGapOnALongPage() throws Exception {
        start(); Page q = longPage(10); a.pages.set(0, q); q.viewTop = 0; a.ink.show(q);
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
        start(); Page q = longPage(1); q.viewTop = 0; a.pages.set(0, q); a.ink.plain = true; a.ink.show(q);
        line(PEN, 200, 300, 900, 900);                       // before any piece is ready
        Bitmap one = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888), two = one.copy(one.getConfig(), true);
        sharp(one); line(PEN, 1200, 300, 300, 1900); click("Undo"); click("Redo"); a.eraserButton.performClick(); line(PEN, 100, 1000, 1500, 1100); sharp(one);
        Canvas c = new Canvas(two); c.drawColor(-1); float k = two.getWidth() / Page.W; c.scale(k, k); Paint p = new Paint(1);
        for (Stroke s : a.pages.get(0).strokes) { p.setColor(s.color); c.drawPath(Tiles.path(s), p); }
        int bad = 0; for (int y = 0; y < one.getHeight(); y += 3) for (int x = 0; x < one.getWidth(); x += 3) if (Math.abs((one.getPixel(x, y) & 255) - (two.getPixel(x, y) & 255)) > 60) bad++;
        assertEquals(0, bad);
        assertTrue(a.pages.get(0).strokes.size() < 24 * 33);
    }

    @Test public void longPageGrowsSavesAndSplits() throws Exception {
        start(); File f = File.createTempFile("drive", "pdf"); drive(f); pick(DRIVE);
        for (int k = 0; k < 12; k++) {
            line(PEN, 200, 2000, 900, 2050); pass(1000);
            ev(0, FINGER, 0, 1, 800, 2000); for (int i = 1; i <= 6; i++) ev(2, FINGER, 0, 1, 800, 2000 - 200 * i); ev(3, FINGER, 0, 1, 800, 800); pass(1000);
        }
        Page p = a.pages.get(0); float end = p.strokes.get(11).maxY; assertTrue("" + end, end > 4000); assertEquals(12, p.strokes.size());
        shot("long");
        c.pause().stop().destroy(); settle(); start();
        assertEquals(12, a.pages.get(0).strokes.size()); assertEquals(end, a.pages.get(0).strokes.get(11).maxY, 0);
        assertTrue("opens at the newest line", a.pages.get(0).viewTop > 3000);
        java.nio.file.Files.copy(f.toPath(), new File("/tmp/shots/long.pdf").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/long10.pdf")) { o.write(Pdf.make(Arrays.asList(longPage(3)))); }
    }

    /** The file format of app 1.0, written the way 1.0 wrote it. */
    @Test public void pagesOfTheFirstVersionStay() throws Exception {
        start(); line(PEN, 1, 1, 9, 9); pass(1000); long id = a.pages.get(0).id; File d = a.store.dir; c.pause().stop().destroy(); settle();
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(new File(d, "page-" + id)))) {
            o.writeInt(1); o.writeLong(77); o.writeInt(2);
            for (int s = 0; s < 2; s++) { o.writeInt(0xffd02020); o.writeInt(3); for (int i = 0; i < 9; i++) o.writeFloat(100 + 10 * i + s); }
        }
        start(); assertEquals(2, count()); assertEquals(77, a.pages.get(0).edited); assertEquals(181, a.pages.get(0).strokes.get(1).pts[8], 0);
        line(PEN, 100, 300, 900, 300); pass(1000); line(PEN, 100, 500, 900, 500); pass(1000);
        c.pause().stop().destroy(); settle(); start(); assertEquals(4, count()); assertEquals(181, a.pages.get(0).strokes.get(1).pts[8], 0);
        assertEquals(0, d.listFiles((x, n) -> n.startsWith("damaged")).length);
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
            start(); online();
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
        Stroke before = a.pages.get(0).strokes.get(0), far = a.pages.get(0).strokes.get(2);
        // drag by 300, 400 pixels
        ev(0, PEN, 0, .5f, 400, 540); ev(2, PEN, 0, .5f, 600, 800); shot("lasso-drag"); ev(2, PEN, 0, .5f, 700, 940); ev(1, PEN, 0, 0, 700, 940);
        float k = a.ink.getWidth() / Page.W;
        List<Stroke> now = a.pages.get(0).strokes;
        assertEquals(3, now.size()); assertSame(far, now.get(0));
        assertEquals(before.minX + 300 / k, now.get(1).minX, .1f); assertEquals(before.minY + 400 / k, now.get(1).minY, .1f);
        assertEquals("the original is untouched", 300 / k, before.pts[0], .5f);
        click("Undo"); assertSame(before, a.pages.get(0).strokes.get(0)); assertFalse(a.ink.hasSelection());
        click("Redo"); assertEquals(3, count());
        // copy, then paste on another page
        circle(700, 940, 200); assertTrue(a.ink.hasSelection()); click("Copy"); click("Paste"); assertEquals(5, count());
        choose("Pages", "New page"); assertFalse(a.ink.hasSelection()); assertEquals(View.VISIBLE, a.lassoBar.getVisibility());
        click("Paste"); assertEquals(2, count()); assertTrue(a.ink.hasSelection());
        ev(0, PEN, 0, .5f, a.ink.getWidth() / 2f, a.ink.getHeight() / 2f); ev(2, PEN, 0, .5f, 5000, a.ink.getHeight() / 2f); ev(1, PEN, 0, 0, 5000, 0);
        assertTrue("stays on the paper", a.pages.get(1).strokes.get(0).maxX <= Page.W + .1f);
        click("Cut"); assertEquals(0, count()); click("Paste"); assertEquals(2, count()); click("Delete"); assertEquals(0, count()); click("Undo"); assertEquals(2, count());
        // a tap outside lets go, the side button still erases, a pen ends the lasso
        choose("Pages", "Previous page"); circle(1100, 1500, 200); assertTrue(a.ink.hasSelection()); ev(0, PEN, 0, .5f, 100, 100); ev(1, PEN, 0, 0, 100, 100); assertFalse(a.ink.hasSelection()); assertEquals(5, count());
        ev(211, PEN, 0, .5f, 1100, 1400); ev(213, PEN, 0, .5f, 1100, 1600); ev(212, PEN, 0, 0, 1100, 1600); assertEquals(4, count());
        a.pens[0].performClick(); assertEquals(View.GONE, a.lassoBar.getVisibility()); line(PEN, 100, 100, 300, 100); assertEquals(5, count());
        c.pause().stop().destroy(); settle(); start(); assertEquals(5, count());
    }

    void drag(int tool, float x0, float y0, float x1, float y1) {
        ev(0, tool, 0, .5f, x0, y0); for (int i = 1; i <= 10; i++) ev(2, tool, 0, .5f, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10); ev(1, tool, 0, 0, x1, y1);
    }

    @Test public void aFingerMovesTheSelectionAndPastedWriting() throws Exception {
        start(); InkView.clipboard = new ArrayList<>(); float k = a.ink.getWidth() / Page.W;
        line(PEN, 300, 500, 500, 520); line(PEN, 300, 560, 500, 580); click("Lasso"); circle(400, 540, 200); assertTrue(a.ink.hasSelection());
        float x = sel(0).minX, y = sel(0).minY, top = a.pages.get(0).viewTop;
        pass(200); drag(FINGER, 400, 540, 700, 940); // only 200 ms after the pen
        assertEquals(x + 300 / k, sel(0).minX, .2f); assertEquals(y + 400 / k, sel(0).minY, .2f); assertEquals("the page stays", top, a.pages.get(0).viewTop, 0); assertTrue(a.ink.hasSelection());
        drag(FINGER, 700, 940, 700, 1040); assertEquals("again at once", y + 500 / k, sel(0).minY, .2f);
        click("Undo"); click("Undo"); assertEquals(x, a.pages.get(0).strokes.get(0).minX, 0);
        circle(400, 540, 200); click("Copy"); click("Paste"); assertEquals(4, count());
        float cx = a.ink.getWidth() / 2f, cy = a.ink.getHeight() / 2f; x = sel(0).minX; pass(1000);
        drag(FINGER, cx, cy, cx - 300, cy + 200); assertEquals("pasted", x - 300 / k, sel(0).minX, .2f); assertEquals(4, count());
        drag(PEN, cx - 300, cy + 200, cx, cy); assertEquals("pen too", x, sel(0).minX, .2f);
        // beside it the finger moves the page
        pass(1000); drag(FINGER, 300, 2000, 300, 1500); pass(2000); assertTrue(a.pages.get(0).viewTop > top + 50); assertTrue(a.ink.hasSelection()); assertEquals(4, count());
    }
    Stroke sel(int i) { List<Stroke> l = a.pages.get(a.at).strokes; return l.get(l.size() - 2 + i); }

    @Test public void selectionResizesZoomsAndScrolls() throws Exception {
        start(); float k = a.ink.getWidth() / Page.W;
        line(PEN, 300, 500, 500, 520); line(PEN, 300, 700, 500, 720); click("Lasso"); circle(400, 610, 300); pass(300);
        float l = Math.min(sel(0).minX, sel(1).minX), t = sel(0).minY, r = Math.max(sel(0).maxX, sel(1).maxX), b = sel(1).maxY, w = sel(0).pts[2];
        float hx = r * k + 16, hy = b * k + 16;
        ev(0, FINGER, 0, 1, hx, hy); for (int i = 1; i <= 10; i++) ev(2, FINGER, 0, 1, hx + (r - l) * k * i / 10, hy + (b - t) * k * i / 10); shot("resize"); ev(1, FINGER, 0, 0, 0, 0);
        assertEquals(l, Math.min(sel(0).minX, sel(1).minX), .1f); assertEquals(t, sel(0).minY, .1f); assertEquals(l + 2 * (r - l), Math.max(sel(0).maxX, sel(1).maxX), .5f); assertEquals(2 * w, sel(0).pts[2], .05f);
        // the first finger lands on it, the second makes it a zoom: nothing on the page changes
        List<Stroke> before = a.pages.get(0).strokes; float v = a.pages.get(0).viewTop;
        ev(0, FINGER, 0, 1, 500, 600); ev(5 | 1 << 8, FINGER, 0, 1, 500, 600, 900, 1000); ev(2, FINGER, 0, 1, 500, 600, 900, 1000); ev(2, FINGER, 0, 1, 300, 400, 1100, 1200); ev(6 | 1 << 8, FINGER, 0, 1, 300, 400, 1100, 1200); ev(1, FINGER, 0, 1, 300, 400); pass(1000);
        assertSame(before, a.pages.get(0).strokes); assertNotEquals(v, a.pages.get(0).viewTop, 1);
        // the resting hand: the pen comes near, the selection goes back
        c.pause().stop().destroy(); settle(); start(); click("Lasso"); a.pages.get(0).viewTop = 0; a.ink.show(a.pages.get(0)); circle(500, 700, 480); assertTrue(a.ink.hasSelection()); pass(1000); before = a.pages.get(0).strokes;
        ev(0, FINGER, 0, 1, 500, 600); ev(2, FINGER, 0, 1, 520, 700); hover(); ev(2, FINGER, 0, 1, 520, 800); ev(1, FINGER, 0, 1, 520, 800); assertSame(before, a.pages.get(0).strokes);
        // held at the lower edge the page moves on
        pass(1000); Bitmap bm = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888); int h = a.ink.getHeight();
        ev(0, FINGER, 0, 1, 500, 600); ev(2, FINGER, 0, 1, 500, h - 20); for (int i = 0; i < 60; i++) a.ink.draw(new Canvas(bm)); ev(1, FINGER, 0, 1, 500, h - 20);
        assertTrue("" + a.pages.get(0).viewTop, a.pages.get(0).viewTop > 500); assertTrue("" + sel(0).minY, sel(0).minY > 1000);
        shot("far");
    }
    void hover() {
        long t = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.toolType = PEN;
        MotionEvent.PointerCoords q = new MotionEvent.PointerCoords(); q.x = 5; q.y = 5;
        a.ink.dispatchGenericMotionEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_HOVER_MOVE, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{q}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0));
    }

    /** Opens a menu and taps the entry that starts with the text. */
    void choose(String button, String entry) {
        click(button); shadowOf(Looper.getMainLooper()).idle();
        android.widget.ListView l = ((android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog()).getListView();
        for (int i = 0; i < l.getCount(); i++) if (l.getItemAtPosition(i).toString().startsWith(entry)) { l.performItemClick(l, i, i); settle(); return; }
        fail(entry);
    }

    @Test public void barIsShortAndTheMenusWork() throws Exception {
        start(); File pdf = File.createTempFile("drive", "pdf"); drive(pdf); pick(DRIVE); int n = opens;
        List<String> bar = new ArrayList<>(); for (View v : views()) if (v.getContentDescription() != null && v.isShown()) bar.add(v.getContentDescription().toString());
        assertEquals(Arrays.asList("Black pen", "Blue pen", "Red pen", "Green pen", "Eraser", "Lasso", "Undo", "Redo", "Pages", "Settings"), bar);
        assertEquals(View.GONE, a.status.getVisibility()); pass(100); shot("bar");
        choose("Settings", "Paper: squares"); assertTrue(a.ink.plain); choose("Settings", "Paper: plain"); assertFalse(a.ink.plain);
        choose("Settings", "Write with a finger: off"); assertTrue(a.ink.fingerDraws);
        choose("Settings", "Send to Drive now (Given to Drive"); assertEquals(n + 1, opens);
        choose("Settings", "Choose another"); assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadowOf(a).getNextStartedActivity().getAction());
        choose("Pages", "New page"); assertEquals(2, a.pages.size()); choose("Pages", "Previous"); assertEquals(0, a.at); choose("Pages", "Next"); assertEquals(1, a.at);
        choose("Pages", "Remove"); ((android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog()).getButton(-1).performClick(); settle(); assertEquals(1, a.pages.size());
    }

    @Test public void toolsHideWhileWriting() throws Exception {
        start(); a.onWindowFocusChanged(true);
        int f = a.getWindow().getDecorView().getSystemUiVisibility();
        assertTrue((f & View.SYSTEM_UI_FLAG_FULLSCREEN) != 0 && (f & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0 && (f & View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) != 0);
        pass(100); int h = a.ink.getHeight(); assertEquals(View.VISIBLE, a.panel.getVisibility()); assertTrue(a.dot.getText().toString().endsWith("!"));
        File pdf = File.createTempFile("drive", "pdf"); drive(pdf); pick(DRIVE);
        line(PEN, 100, 600, 900, 700); assertEquals(1, count());
        assertEquals(View.GONE, a.panel.getVisibility()); assertEquals(View.VISIBLE, a.dot.getVisibility()); assertFalse(a.dot.getText().toString().endsWith("!"));
        pass(100); assertEquals(h, a.ink.getHeight()); shot("full");
        assertTrue("paper reaches the bottom", a.pages.get(0).height * a.ink.getWidth() / Page.W > h);
        a.dot.performClick(); assertEquals(View.VISIBLE, a.panel.getVisibility()); click("Lasso"); pass(100); shot("full-open");
        circle(500, 650, 500); assertTrue(a.ink.hasSelection()); assertEquals("", a.dot.getText().toString()); assertNotNull(a.dot.getCompoundDrawables()[0]); assertEquals(View.GONE, a.panel.getVisibility()); pass(100); shot("full-lasso");
    }

    @Test public void leavingDuringADragKeepsTheInkAndBarsKeepTheZoom() throws Exception {
        start(); line(PEN, 300, 500, 500, 520); click("Lasso"); circle(400, 510, 200);
        ev(0, PEN, 0, .5f, 400, 510); ev(2, PEN, 0, .5f, 700, 900);
        c.pause().stop().destroy(); settle(); start(); assertEquals(1, count()); assertTrue(a.pages.get(0).strokes.get(0).minY > 300);
        pass(1000); ev(0, FINGER, 0, 1, 700, 700); ev(5 | 1 << 8, FINGER, 0, 1, 700, 700, 900, 900); ev(2, FINGER, 0, 1, 500, 500, 1100, 1100); ev(6 | 1 << 8, FINGER, 0, 1, 500, 500, 1100, 1100); ev(1, FINGER, 0, 1, 500, 500); pass(1000);
        float top = a.pages.get(0).viewTop; int h = a.ink.getHeight(); assertTrue(top > 10);
        a.ink.layout(0, 0, a.ink.getWidth(), h - 200); assertEquals(top, a.pages.get(0).viewTop, .01f);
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
        try (FileOutputStream o = new FileOutputStream("/tmp/shots/look.pdf")) { o.write(Pdf.make(a.pages)); }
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
        pick(DRIVE); assertEquals("Drive failed, trying again", a.status.getText().toString()); assertEquals(0, f.length());
        ok[0] = true; pass(31000); assertTrue(f.length() > 100); assertTrue(a.status.getText().toString().startsWith("Given"));
    }

    @Test public void placeOutsideDriveIsRefused() {
        start(); pick(Uri.parse("content://com.android.externalstorage.documents/document/primary%3Ax.pdf"));
        assertNull(a.prefs.getString("uri", null)); assertEquals(View.VISIBLE, a.banner.getVisibility());
    }

    @Test public void damagedPageDoesNotTakeTheOthersDown() throws Exception {
        start(); line(PEN, 100, 100, 500, 500); choose("Pages", "New page"); line(PEN, 100, 100, 500, 500); pass(500);
        File d = a.store.dir; long id = a.pages.get(0).id;
        c.pause().stop().destroy(); settle();
        try (RandomAccessFile r = new RandomAccessFile(new File(d, "page-" + id), "rw")) { r.setLength(50); }
        start(); assertEquals(2, a.pages.size()); assertEquals(1, a.pages.get(1).strokes.size());
        assertTrue(new File(d, "damaged-" + id).exists());
    }

    @Test public void fullPagesStayFast() throws Exception {
        ArrayList<Page> l = new ArrayList<>(); Random r = new Random(1);
        for (int p = 0; p < 40; p++) { Page q = new Page(p); q.edited = 1; l.add(q);
            for (int s = 0; s < 800; s++) { Stroke k = new Stroke(0xff000000); float x = r.nextInt(550) + 20, y = r.nextInt(780) + 30;
                for (int i = 0; i < 40; i++) k.add(x += r.nextFloat() * 2 - .8f, y += r.nextFloat() * 2 - 1, 1 + r.nextFloat()); q.strokes.add(k); } }
        long t = System.nanoTime(); byte[] b = Pdf.make(l);
        System.out.println("40 full pages: " + b.length / 1024 + " KB, " + (System.nanoTime() - t) / 1000000 + " ms");
        start(); a.pages.set(0, l.get(0)); a.ink.show(l.get(0));
        Bitmap bm = Bitmap.createBitmap(a.ink.getWidth(), a.ink.getHeight(), Bitmap.Config.ARGB_8888);
        for (int i = 0; i < 3; i++) { t = System.nanoTime(); a.ink.show(l.get(i)); sharp(bm); System.out.println("full page ready " + (System.nanoTime() - t) / 1000000 + " ms"); }
        t = System.nanoTime(); a.ink.draw(new Canvas(bm)); System.out.println("normal frame " + (System.nanoTime() - t) / 1000000 + " ms");
    }
}
