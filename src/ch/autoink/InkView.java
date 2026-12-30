package ch.autoink;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;
import java.util.*;

/** The paper. The pen writes, fingers move and zoom. */
final class InkView extends View {
    interface Listener { void changed(); void penDown(); void selection(); void erased(); }

    Listener listener;
    int color = Look.PENS[0];
    boolean eraser, lasso, fingerDraws, plain;
    boolean wiped;                           // the eraser has taken something since it was chosen

    private Page page = new Page(0);
    private float scale, tx, ty;             // page points to screen pixels
    private float base;                      // the scale at which the paper is as wide as the screen
    final Tiles tiles = new Tiles(new Runnable() { public void run() { invalidate(); } });
    private final OverScroller glide;
    private VelocityTracker speed;
    private Stroke live;
    private ArrayList<Stroke> erased;        // strokes left while the eraser is down
    /** The lasso: the loop being drawn, the lines it caught, and how far they are being dragged. */
    private Stroke loop;
    private ArrayList<Stroke> selected = new ArrayList<Stroke>();
    private final RectF box = new RectF();
    private boolean dragging, resizing, byFinger;
    private float zoom = 1, moveX, moveY;    // while it is held, every point p of the selection shows at zoom p + move
    private float grabX, grabY, handX, handY; // where it was taken on the paper, where the hand is on the screen
    private float downX, downY;
    private boolean away;                    // the hand has really moved, this is no tap
    static ArrayList<Stroke> clipboard = new ArrayList<Stroke>();
    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean drawing, erasing, gesture;
    private float lastX, lastY, fx, fy, fd;
    private int fingers;
    private long penSeen = -10000;           // last time the pen touched or hovered
    private boolean palm;                    // this touch may be the hand that holds the pen
    private long accepted;                   // since when this touch counts as a finger
    private final float[] restX = new float[32], restY = new float[32]; // where each touch lay when the pen was last near
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG);

    InkView(Context c) {
        super(c);
        glide = new OverScroller(c);
        ink.setStyle(Paint.Style.FILL);
        grid.setColor(Look.SQUARES);
        dash.setColor(Look.BLUE);
        dash.setStyle(Paint.Style.STROKE);
    }

    void show(Page p) {
        finish(false);
        select(new ArrayList<Stroke>());
        glide.forceFinished(true);
        page = p;
        page.grow();
        if (page.viewTop == Page.NEW) { // first look: go to the newest line
            Stroke last = page.strokes.isEmpty() ? null : page.strokes.get(page.strokes.size() - 1);
            page.viewTop = last == null || last.maxY < Page.H * 0.8f ? 0 : last.minY - 250;
        }
        fit();
    }

    /** After undo and redo. */
    void refresh() { select(new ArrayList<Stroke>()); page.grow(); tiles.update(page.strokes); invalidate(); }

    /** Ends a line that is still being written, so that nothing is lost when the app goes away. */
    void finish(boolean cancelled) {
        if (drawing && live != null && live.n > 0 && !cancelled) {
            ArrayList<Stroke> next = new ArrayList<Stroke>(page.strokes);
            next.add(live);
            page.change(next);
            page.grow();
            tiles.update(next);
            listener.changed();
        } else if (erasing) {
            if (erased != null) {
                page.change(erased);
                wiped = true;
                listener.changed();
            }
            if (wiped) listener.erased();
        } else if (loop != null) {
            ArrayList<Stroke> caught = new ArrayList<Stroke>();
            boolean tap = loop.n < 3 || Math.max(loop.maxX - loop.minX, loop.maxY - loop.minY) * scale < 30;
            if (!cancelled && !tap) for (int i = 0; i < page.strokes.size(); ) {
                int[] g = Stroke.together(page.strokes, i);
                int in = 0;
                for (int k = g[0]; k < g[1]; k++) if (page.strokes.get(k).inside(loop)) in++;
                if (2 * in >= g[1] - g[0]) caught.addAll(page.strokes.subList(g[0], g[1]));
                i = g[1];
            }
            select(caught);
        } else if (dragging) {
            float k = zoom, x = moveX, y = moveY;
            zoom = 1; moveX = moveY = 0;
            if (cancelled || !away) tiles.update(page.strokes);
            else replaceSelected(moved(selected, k, x, y));
        }
        drawing = erasing = dragging = resizing = byFinger = false;
        live = null; erased = null; loop = null;
        if (hasSelection()) listener.selection();
        invalidate();
    }

    /** Claude wrote or erased something. One step for undo, and the time of the person's last change stays. */
    void put(ArrayList<Stroke> next) {
        long edited = page.edited;
        if (!new HashSet<Stroke>(next).containsAll(selected)) unselect();
        page.change(next);
        page.edited = edited + 1;
        page.grow();
        tiles.update(next);
        listener.changed();
        invalidate();
    }

    /** True if this part of the page is on the screen. */
    boolean sees(float top, float bottom) { return ty + bottom * scale > 0 && ty + top * scale < getHeight(); }

    /** Glides to this height of the page. */
    void look(float y) {
        float to = Math.max(Math.min(0, getHeight() - page.height * scale), Math.min(gap(), getHeight() / 4f - y * scale));
        glide.forceFinished(true);
        glide.startScroll(Math.round(tx), Math.round(ty), 0, Math.round(to - ty), 400);
        postInvalidateOnAnimation();
    }

    // ---- the lasso

    boolean busy() { return drawing || erasing || dragging || loop != null; }

    boolean held() { return dragging; }

    boolean hasSelection() { return !selected.isEmpty(); }

    private void select(ArrayList<Stroke> s) {
        if (s.isEmpty() && selected.isEmpty()) return;
        selected = s;
        zoom = 1; moveX = moveY = 0;
        measure(s, box);
        listener.selection();
        invalidate();
    }

    void unselect() { select(new ArrayList<Stroke>()); }

    private static void measure(ArrayList<Stroke> s, RectF r) {
        r.set(1e9f, 1e9f, -1e9f, -1e9f);
        for (Stroke k : s) r.set(Math.min(r.left, k.minX), Math.min(r.top, k.minY), Math.max(r.right, k.maxX), Math.max(r.bottom, k.maxY));
    }

    private static ArrayList<Stroke> moved(ArrayList<Stroke> from, float k, float dx, float dy) {
        ArrayList<Stroke> to = new ArrayList<Stroke>(from.size());
        for (Stroke s : from) to.add(s.moved(k, dx, dy));
        return to;
    }

    private ArrayList<Stroke> withoutSelected() {
        Set<Stroke> gone = Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>());
        gone.addAll(selected);
        ArrayList<Stroke> rest = new ArrayList<Stroke>(page.strokes.size());
        for (Stroke s : page.strokes) if (!gone.contains(s)) rest.add(s);
        return rest;
    }

    /** One step for undo: the selected lines go, the given ones come and are selected. */
    private void replaceSelected(ArrayList<Stroke> with) {
        ArrayList<Stroke> next = withoutSelected();
        next.addAll(with);
        page.change(next);
        page.grow();
        tiles.update(next);
        select(with);
        listener.changed();
    }

    void copy() { if (hasSelection()) { clipboard = selected; listener.selection(); } }

    void delete() { finish(false); if (hasSelection()) replaceSelected(new ArrayList<Stroke>()); }

    /** Puts the copied lines into the middle of what is visible, selected, so that they can be dragged on. */
    void paste() {
        finish(false);
        if (clipboard.isEmpty()) return;
        RectF r = new RectF();
        measure(clipboard, r);
        float x = (getWidth() / 2f - tx) / scale - r.centerX(), y = (getHeight() / 2f - ty) / scale - r.centerY();
        selected = new ArrayList<Stroke>(); // what was selected stays where it is
        replaceSelected(moved(clipboard, 1, Math.max(-r.left, Math.min(Page.W - r.right, x)), Math.max(-r.top, y)));
    }

    private float handle() { return 11 * getResources().getDisplayMetrics().density; }

    /** 0: beside the selection, 1: on it, 2: on the round handle at its lower right corner. */
    private int touched(float sx, float sy) {
        if (selected.isEmpty()) return 0;
        float l = tx + box.left * scale - 16, t = ty + box.top * scale - 16, r = tx + box.right * scale + 16, b = ty + box.bottom * scale + 16;
        if (Math.hypot(sx - r, sy - b) < 2.2f * handle()) return 2;
        float edge = handle(); // small things are easier to take
        return sx > l - edge && sx < r + edge && sy > t - edge && sy < b + edge ? 1 : 0;
    }

    /** Pen or finger takes the selection. It leaves the page and is drawn under the hand until it is put down. */
    private void take(MotionEvent e, boolean corner, boolean finger) {
        glide.forceFinished(true);
        gesture = false;
        dragging = true; resizing = corner; byFinger = finger; away = false;
        zoom = 1; moveX = moveY = 0;
        downX = handX = e.getX(); downY = handY = e.getY();
        grabX = (handX - tx) / scale; grabY = (handY - ty) / scale;
        requestUnbufferedDispatch(e);
        tiles.update(withoutSelected());
        listener.selection();
        invalidate();
    }

    private void hold(float sx, float sy) {
        handX = sx; handY = sy;
        if (!away && Math.hypot(sx - downX, sy - downY) < 8) return;
        away = true;
        float x = (sx - tx) / scale, y = (sy - ty) / scale;
        if (resizing) { // the upper left corner stays, the lower right one follows the hand
            float w = Math.max(1, box.width()), h = Math.max(1, box.height());
            zoom = ((x - grabX + w) * w + (y - grabY + h) * h) / (w * w + h * h);
            zoom = Math.max(Math.max(0.2f, 6 / Math.max(w, h)), Math.min(Math.min(6, (Page.W - box.left) / w), zoom));
            moveX = box.left * (1 - zoom); moveY = box.top * (1 - zoom);
        } else {
            moveX = Math.max(-box.left, Math.min(Page.W - box.right, x - grabX));
            moveY = Math.max(-box.top, y - grabY);
        }
        page.height = Math.max(page.height, zoom * box.bottom + moveY + 600);
        invalidate();
    }

    /** With the selection held at the upper or lower edge, the page moves on underneath. */
    private void scrollWhileHeld() {
        float zone = 7 * handle(), v = 0;
        if (Math.abs(handY - downY) < 3 * handle()) return;
        if (handY < zone) v = (zone - handY) / zone; else if (handY > getHeight() - zone) v = (getHeight() - zone - handY) / zone;
        if (v == 0) return;
        float before = ty;
        ty += Math.max(-1, Math.min(1, v)) * 2 * handle();
        clamp();
        if (ty != before) { hold(handX, handY); postInvalidateOnAnimation(); }
    }

    /** What is held and what is being written lies in two layers around the finished ink: highlighter below, writing above. */
    private void drawHeld(Canvas c, boolean marker) {
        if (!dragging) return;
        c.save();
        c.translate(tx, ty); c.scale(scale, scale); c.translate(moveX, moveY); c.scale(zoom, zoom);
        for (Stroke s : selected) if (s.marker() == marker) { ink.setColor(s.color); c.drawPath(Tiles.shape(s), ink); }
        c.restore();
    }

    private void drawLive(Canvas c, boolean marker) {
        if (live == null || live.marker() != marker) return;
        c.save();
        c.translate(tx, ty); c.scale(scale, scale);
        ink.setColor(live.color);
        c.drawPath(Tiles.path(live), ink);
        c.restore();
    }

    private void drawLasso(Canvas c) {
        dash.setStrokeWidth(4);
        dash.setPathEffect(new DashPathEffect(new float[]{16, 12}, 0));
        if (loop != null && loop.n > 1) {
            Path p = new Path();
            for (int i = 0; i < loop.n; i++) {
                float x = tx + loop.pts[3 * i] * scale, y = ty + loop.pts[3 * i + 1] * scale;
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            }
            c.drawPath(p, dash);
        }
        if (selected.isEmpty()) return;
        float l = tx + (zoom * box.left + moveX) * scale - 16, t = ty + (zoom * box.top + moveY) * scale - 16;
        float r = tx + (zoom * box.right + moveX) * scale + 16, b = ty + (zoom * box.bottom + moveY) * scale + 16;
        ink.setColor(Look.BLUE_WASH);
        c.drawRoundRect(l, t, r, b, 12, 12, ink);
        c.drawRoundRect(l, t, r, b, 12, 12, dash);
        ink.setColor(Color.WHITE);
        c.drawCircle(r, b, handle(), ink);
        ink.setColor(Look.BLUE);
        c.drawCircle(r, b, handle() * 0.75f, ink);
    }

    private void fit() {
        if (getWidth() == 0) return;
        scale = base = getWidth() / Page.W;
        page.height = Math.max(page.height, 1.5f * getHeight() / base); // paper to the edge of the screen and beyond
        tx = 0; ty = page.viewTop <= 0 ? gap() : -page.viewTop * scale; // the top of the page starts below the bar
        tiles.reset(page.strokes, base);
        clamp();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        finish(false);
        if (w != ow || base == 0) { fit(); return; }
        clamp(); // a bar came or went: the page stays where it is
        invalidate();
    }

    private float gap() { return 56 * getResources().getDisplayMetrics().density; }

    private void clamp() {
        float min = Math.min(base, getHeight() / Page.H);
        scale = Math.max(min, Math.min(scale, 8 * base));
        float w = Page.W * scale, h = page.height * scale;
        tx = w <= getWidth() ? (getWidth() - w) / 2 : Math.max(getWidth() - w, Math.min(0, tx));
        // The page may be pulled down a little, so that nothing on it stays under the floating buttons.
        ty = Math.max(Math.min(0, getHeight() - h), Math.min(gap(), ty));
        page.viewTop = -ty / scale;
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(Look.DESK);
        if (getWidth() == 0) return;
        boolean gliding = glide.computeScrollOffset();
        if (dragging && !resizing && away) scrollWhileHeld();
        if (gliding) { tx = glide.getCurrX(); ty = glide.getCurrY(); clamp(); }
        c.save();
        c.clipRect(tx, ty, tx + Page.W * scale, ty + page.height * scale);
        c.drawColor(Color.WHITE);
        c.restore();
        if (!plain) squares(c);
        drawHeld(c, true);
        drawLive(c, true);
        tiles.draw(c, scale, tx, ty, getWidth(), getHeight(), page.height);
        drawHeld(c, false);
        drawLive(c, false);
        drawLasso(c);
        float h = page.height * scale;
        if ((gesture || gliding) && h > getHeight() * 1.05f) { // where we are on a long page
            float v = getHeight(), bar = Math.max(60, v * v / h), top = Math.max(0, -ty) / (h - v) * (v - bar);
            ink.setColor(Look.INK_WASH);
            c.drawRoundRect(getWidth() - 12, top, getWidth() - 4, top + bar, 4, 4, ink);
        }
        if (gliding) postInvalidateOnAnimation();
    }

    /** 5 mm squares, on the screen only, one pixel wide at every zoom. */
    private void squares(Canvas c) {
        float step = 72 / 25.4f * 5 * scale, w = Page.W * scale, h = page.height * scale;
        float top = Math.max(0, ty), bottom = Math.min(getHeight(), ty + h), left = Math.max(0, tx), right = Math.min(getWidth(), tx + w);
        grid.setStrokeWidth(1);
        for (float x = tx + step * Math.max(1, (float) Math.ceil(-tx / step)); x < right; x += step) c.drawLine(x, top, x, bottom, grid);
        for (float y = ty + step * Math.max(1, (float) Math.ceil(-ty / step)); y < bottom; y += step) c.drawLine(left, y, right, y, grid);
    }

    @Override public boolean onHoverEvent(MotionEvent e) {
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) penSeen = e.getEventTime();
        return super.onHoverEvent(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        // Samsung sends its own action codes while the S Pen button is held.
        boolean button = (e.getButtonState() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0;
        if (a == 211) { a = MotionEvent.ACTION_DOWN; button = true; }
        else if (a == 212) a = MotionEvent.ACTION_UP;
        else if (a == 213) { a = MotionEvent.ACTION_MOVE; button = true; }
        else if (a == 214) a = MotionEvent.ACTION_CANCEL;

        int tool = e.getToolType(0);
        boolean pen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER;
        if (pen) penSeen = e.getEventTime();
        else {
            boolean penNear = e.getEventTime() - penSeen < 150;
            // A finger on the selection moves it. Beside it, fingers move and zoom the page as always.
            int on = a == MotionEvent.ACTION_DOWN && !penNear ? touched(e.getX(), e.getY()) : 0;
            if (on > 0) {
                finish(false);
                palm = false;
                take(e, on == 2, true);
                return true;
            }
            if (byFinger) {
                if (a == MotionEvent.ACTION_MOVE && penNear) { finish(true); palm = true; } // it was the hand of the pen
                else if (a == MotionEvent.ACTION_MOVE) { hold(e.getX(), e.getY()); return true; }
                else if (a == MotionEvent.ACTION_POINTER_DOWN) { finish(false); penSeen = -10000; accepted = e.getEventTime(); } // a second finger: from here on it is a zoom
                else { finish(a == MotionEvent.ACTION_CANCEL); return true; }
            }
            // A touch right after the pen, or one during which the pen comes, may be the resting hand.
            // It counts as a finger only once it moves on purpose while the pen is away.
            long now = e.getEventTime();
            if (a == MotionEvent.ACTION_DOWN) { palm = now - penSeen < 700; accepted = now; }
            else if (penSeen > accepted && !(busy() && fingerDraws)) palm = true;
            if (palm) {
                if (gesture) { gesture = false; invalidate(); }
                if (!onPurpose(e, a)) return true;
                palm = false; accepted = now;
                glide.forceFinished(true);
                on = e.getPointerCount() == 1 ? touched(restX[e.getPointerId(0)], restY[e.getPointerId(0)]) : 0;
                if (on > 0) { finish(false); take(e, on == 2, true); return true; }
            }
        }
        if (!pen && tool != MotionEvent.TOOL_TYPE_MOUSE && !(fingerDraws && e.getPointerCount() == 1 && !gesture)) {
            fingers(e, a);
            return true;
        }
        if (a == MotionEvent.ACTION_DOWN) {
            finish(false);
            gesture = false;
            glide.forceFinished(true);
            listener.penDown();
            requestUnbufferedDispatch(e);
            erasing = eraser || button || tool == MotionEvent.TOOL_TYPE_ERASER;
            lastX = (e.getX() - tx) / scale; lastY = (e.getY() - ty) / scale;
            int on = touched(e.getX(), e.getY());
            if (erasing) unselect();
            else if (!lasso) { drawing = true; live = new Stroke(color); }
            else if (on > 0) {
                take(e, on == 2, false);
            } else {
                unselect();
                loop = new Stroke(color);
            }
            sample(e.getX(), e.getY(), e.getPressure(), pen);
        } else if (a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP) {
            for (int i = 0; i < e.getHistorySize(); i++)
                sample(e.getHistoricalX(i), e.getHistoricalY(i), e.getHistoricalPressure(i), pen);
            if (a == MotionEvent.ACTION_MOVE) sample(e.getX(), e.getY(), e.getPressure(), pen);
            else { gesture = false; finish(false); }
        } else if (a == MotionEvent.ACTION_CANCEL) {
            gesture = false;
            finish(!pen); // a cancelled finger was the palm or a system gesture; pen ink is kept
        }
        invalidate();
        return true;
    }

    /** A resting hand lies still or is broad. A finger that travels while the pen has been away for a moment means it. */
    private boolean onPurpose(MotionEvent e, int a) {
        boolean near = a != MotionEvent.ACTION_MOVE || e.getEventTime() - penSeen < 200, moved = false;
        float dp = getResources().getDisplayMetrics().density;
        for (int i = 0; i < e.getPointerCount(); i++) {
            int id = e.getPointerId(i);
            if (id >= restX.length || fingerDraws || e.getTouchMajor(i) > 90 * dp) return false;
            if (near) { restX[id] = e.getX(i); restY[id] = e.getY(i); }
            else if (Math.hypot(e.getX(i) - restX[id], e.getY(i) - restY[id]) > 10 * dp) moved = true;
        }
        return moved;
    }

    private void sample(float sx, float sy, float pressure, boolean pen) {
        float x = (sx - tx) / scale, y = (sy - ty) / scale;
        if (drawing) {
            x = Math.max(0, Math.min(Page.W, x)); y = Math.max(0, Math.min(page.height, y));
            live.add(x, y, live.marker() ? 14 : pen ? 0.6f + 1.3f * Math.max(0, Math.min(1, pressure)) : 1.3f);
        } else if (erasing) {
            ArrayList<Stroke> from = erased != null ? erased : page.strokes, keep = new ArrayList<Stroke>(from.size());
            float r = Math.max(3, 12 / scale);
            for (int i = 0; i < from.size(); ) {
                int[] g = Stroke.together(from, i);
                boolean hit = false;
                for (int k = g[0]; k < g[1] && !hit; k++) hit = from.get(k).hit(lastX, lastY, x, y, r);
                if (!hit) keep.addAll(from.subList(g[0], g[1]));
                i = g[1];
            }
            if (keep.size() != from.size()) { erased = keep; tiles.update(keep); }
            lastX = x; lastY = y;
        } else if (dragging) hold(sx, sy);
        else if (loop != null) loop.add(x, y, 1);
    }

    private void fingers(MotionEvent e, int a) {
        if (busy()) {
            if (e.getPointerCount() < 2) return;
            finish(true); // second finger while a finger was drawing: it is a zoom
        }
        if (speed == null) speed = VelocityTracker.obtain();
        if (a == MotionEvent.ACTION_DOWN) { glide.forceFinished(true); speed.clear(); }
        int up = a == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1;
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            if (a == MotionEvent.ACTION_UP && gesture && fingers == 1) {
                speed.addMovement(e);
                speed.computeCurrentVelocity(1000, 12000);
                float vx = speed.getXVelocity(), vy = speed.getYVelocity();
                if (Math.hypot(vx, vy) > 150) glide.fling(Math.round(tx), Math.round(ty), Math.round(vx), Math.round(vy),
                        Math.min(Math.round(tx), Math.round(getWidth() - Page.W * scale)), Math.max(0, Math.round(tx)),
                        Math.min(Math.round(ty), Math.round(getHeight() - page.height * scale)), Math.round(gap()));
            }
            gesture = false; fingers = 0;
            invalidate();
            return;
        }
        float x = 0, y = 0, d = 0;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) if (i != up) { x += e.getX(i); y += e.getY(i); n++; }
        x /= n; y /= n;
        for (int i = 0; i < e.getPointerCount(); i++) if (i != up) d += Math.hypot(e.getX(i) - x, e.getY(i) - y) / n;
        if (fingers != n) speed.clear();
        if (n == 1 && up < 0) speed.addMovement(e);
        if (gesture && fingers == n && a == MotionEvent.ACTION_MOVE) {
            float px = (fx - tx) / scale, py = (fy - ty) / scale;
            if (n >= 2 && fd > 20 && d > 20) scale *= d / fd;
            clamp();
            tx = x - px * scale; ty = y - py * scale;
            clamp();
            invalidate();
        }
        gesture = true; fingers = n; fx = x; fy = y; fd = d;
    }
}
