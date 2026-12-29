package ch.autoink;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;
import java.util.ArrayList;

/** The paper. The pen writes, fingers move and zoom. */
final class InkView extends View {
    interface Listener { void changed(); void penDown(); }

    Listener listener;
    int color = 0xff111111;
    boolean eraser, fingerDraws, plain;

    private Page page = new Page(0);
    private float scale, tx, ty;             // page points to screen pixels
    private float base;                      // the scale at which the paper is as wide as the screen
    final Tiles tiles = new Tiles(new Runnable() { public void run() { invalidate(); } });
    private final OverScroller glide;
    private VelocityTracker speed;
    private Stroke live;
    private ArrayList<Stroke> erased;        // strokes left while the eraser is down
    private boolean drawing, erasing, gesture;
    private float lastX, lastY, fx, fy, fd;
    private int fingers;
    private long penSeen = -10000;           // last time the pen touched or hovered
    private boolean palm;                    // this touch is the hand that holds the pen
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG);

    InkView(Context c) {
        super(c);
        glide = new OverScroller(c);
        ink.setStyle(Paint.Style.FILL);
        grid.setColor(0xffe9eef4);
    }

    void show(Page p) {
        finish(false);
        glide.forceFinished(true);
        page = p;
        page.grow();
        if (page.viewTop < 0) { // first look: go to the newest line
            Stroke last = page.strokes.isEmpty() ? null : page.strokes.get(page.strokes.size() - 1);
            page.viewTop = last == null || last.maxY < Page.H * 0.8f ? 0 : last.minY - 250;
        }
        fit();
    }

    /** After undo and redo. */
    void refresh() { page.grow(); tiles.update(page.strokes); invalidate(); }

    /** Ends a line that is still being written, so that nothing is lost when the app goes away. */
    void finish(boolean cancelled) {
        if (drawing && live != null && live.n > 0 && !cancelled) {
            ArrayList<Stroke> next = new ArrayList<Stroke>(page.strokes);
            next.add(live);
            page.change(next);
            page.grow();
            tiles.update(next);
            listener.changed();
        } else if (erasing && erased != null) {
            page.change(erased);
            listener.changed();
        }
        drawing = erasing = false;
        live = null; erased = null;
        invalidate();
    }

    private void fit() {
        if (getWidth() == 0) return;
        scale = base = getWidth() / Page.W;
        tx = 0; ty = -page.viewTop * scale;
        tiles.reset(page.strokes, base);
        clamp();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { finish(false); fit(); }

    private void clamp() {
        float min = Math.min(base, getHeight() / Page.H);
        scale = Math.max(min, Math.min(scale, 8 * base));
        float w = Page.W * scale, h = page.height * scale;
        tx = w <= getWidth() ? (getWidth() - w) / 2 : Math.max(getWidth() - w, Math.min(0, tx));
        ty = h <= getHeight() ? 0 : Math.max(getHeight() - h, Math.min(0, ty));
        page.viewTop = -ty / scale;
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xffc9ced6);
        if (getWidth() == 0) return;
        boolean gliding = glide.computeScrollOffset();
        if (gliding) { tx = glide.getCurrX(); ty = glide.getCurrY(); clamp(); }
        c.save();
        c.clipRect(tx, ty, tx + Page.W * scale, ty + page.height * scale);
        c.drawColor(Color.WHITE);
        c.restore();
        if (!plain) squares(c);
        tiles.draw(c, scale, tx, ty, getWidth(), getHeight(), page.height);
        if (live != null) {
            c.save();
            c.translate(tx, ty); c.scale(scale, scale);
            ink.setColor(live.color);
            c.drawPath(Tiles.path(live), ink);
            c.restore();
        }
        float h = page.height * scale;
        if ((gesture || gliding) && h > getHeight() * 1.05f) { // where we are on a long page
            float v = getHeight(), bar = Math.max(60, v * v / h), top = -ty / (h - v) * (v - bar);
            ink.setColor(0x60405060);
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
            // While the pen is near the screen, a touch is the resting hand. It stays ignored until it lifts.
            if (a == MotionEvent.ACTION_DOWN) palm = false;
            if (e.getEventTime() - penSeen < 700 && !(drawing && fingerDraws)) palm = true;
            if (palm) {
                if (gesture) { gesture = false; invalidate(); }
                return true;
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
            drawing = !erasing;
            if (drawing) live = new Stroke(color);
            lastX = (e.getX() - tx) / scale; lastY = (e.getY() - ty) / scale;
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

    private void sample(float sx, float sy, float pressure, boolean pen) {
        float x = (sx - tx) / scale, y = (sy - ty) / scale;
        if (drawing) {
            x = Math.max(0, Math.min(Page.W, x)); y = Math.max(0, Math.min(page.height, y));
            live.add(x, y, pen ? 0.6f + 1.3f * Math.max(0, Math.min(1, pressure)) : 1.3f);
        } else if (erasing) {
            ArrayList<Stroke> from = erased != null ? erased : page.strokes, keep = new ArrayList<Stroke>(from.size());
            float r = Math.max(3, 12 / scale);
            for (Stroke s : from) if (!s.hit(lastX, lastY, x, y, r)) keep.add(s);
            if (keep.size() != from.size()) { erased = keep; tiles.update(keep); }
            lastX = x; lastY = y;
        }
    }

    private void fingers(MotionEvent e, int a) {
        if (drawing || erasing) {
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
                        Math.min(Math.round(ty), Math.round(getHeight() - page.height * scale)), 0);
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
