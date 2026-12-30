package ch.autoink;

import java.util.List;

/** One pen line in page points (A4, 595 x 842). pts holds x, y, width per sample. Never changed once finished. */
final class Stroke {
    final int color;
    float[] pts = new float[96];
    int n; // samples
    Object shape; // the finished outline, kept by the screen
    float minX = 1e9f, minY = 1e9f, maxX = -1e9f, maxY = -1e9f;
    float pad = 2; // how far the ink may reach beyond these limits

    Stroke(int color) { this.color = color; }

    void add(float x, float y, float w) {
        if (n > 0) {
            float dx = x - pts[3 * n - 3], dy = y - pts[3 * n - 2];
            if (dx * dx + dy * dy < 0.04f) return; // under 0.2 pt: noise
            w = 0.6f * pts[3 * n - 1] + 0.4f * w;  // smooth the pressure
        }
        if (3 * n + 3 > pts.length) pts = java.util.Arrays.copyOf(pts, pts.length * 2);
        pts[3 * n] = x; pts[3 * n + 1] = y; pts[3 * n + 2] = w;
        n++;
        pad = Math.max(pad, w / 2 + 1);
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
    }

    /** The same line in another place and size: every point p becomes k p + (dx, dy). */
    Stroke moved(float k, float dx, float dy) {
        Stroke s = new Stroke(color);
        s.pts = java.util.Arrays.copyOf(pts, 3 * n);
        s.n = n;
        for (int i = 0; i < n; i++) {
            s.pts[3 * i] = k * pts[3 * i] + dx;
            s.pts[3 * i + 1] = k * pts[3 * i + 1] + dy;
            s.pts[3 * i + 2] = k * pts[3 * i + 2];
        }
        s.minX = k * minX + dx; s.maxX = k * maxX + dx; s.minY = k * minY + dy; s.maxY = k * maxY + dy;
        s.pad = Math.max(2, k * pad);
        return s;
    }

    /** Highlighter: drawn under all writing. */
    boolean marker() { return color >>> 24 == 254; }

    /** Written by Claude. */
    boolean claude() { return (color | 0x01000007) == (Look.CLAUDE | 7); } // up to 2.2.1 the alpha was 252 at times

    /** Everything Claude wrote in one go with line i: from the first to behind the last. For the person's own ink only the line itself. */
    static int[] together(List<Stroke> l, int i) {
        int a = i, b = i + 1, c = l.get(i).color;
        if (l.get(i).claude()) {
            while (a > 0 && l.get(a - 1).color == c) a--;
            while (b < l.size() && l.get(b).color == c) b++;
        }
        return new int[]{a, b};
    }

    /** True if at least half of the line lies inside the closed loop. */
    boolean inside(Stroke loop) {
        if (maxX < loop.minX || minX > loop.maxX || maxY < loop.minY || minY > loop.maxY) return false;
        int in = 0;
        for (int i = 0; i < n; i++) if (loop.encloses(pts[3 * i], pts[3 * i + 1])) in++;
        return 2 * in >= n;
    }

    private boolean encloses(float x, float y) {
        boolean in = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float yi = pts[3 * i + 1], yj = pts[3 * j + 1];
            if ((yi > y) != (yj > y) && x < (pts[3 * j] - pts[3 * i]) * (y - yi) / (yj - yi) + pts[3 * i]) in = !in;
        }
        return in;
    }

    /** True if the eraser moving from a to b passes within r of this line. */
    boolean hit(float ax, float ay, float bx, float by, float r) {
        if (marker()) r += pad;
        if (Math.max(ax, bx) + r < minX || Math.min(ax, bx) - r > maxX
                || Math.max(ay, by) + r < minY || Math.min(ay, by) - r > maxY) return false;
        for (int i = 0; i < n; i++) {
            float cx = pts[3 * i], cy = pts[3 * i + 1];
            float px = i == 0 ? cx : pts[3 * i - 3], py = i == 0 ? cy : pts[3 * i - 2];
            if (cross(ax, ay, bx, by, px, py, cx, cy)) return true;
            float r2 = r * r;
            if (d2(ax, ay, px, py, cx, cy) < r2 || d2(bx, by, px, py, cx, cy) < r2
                    || d2(px, py, ax, ay, bx, by) < r2 || d2(cx, cy, ax, ay, bx, by) < r2) return true;
        }
        return false;
    }

    private static float side(float ax, float ay, float bx, float by, float x, float y) {
        return (bx - ax) * (y - ay) - (by - ay) * (x - ax);
    }

    private static boolean cross(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy) {
        return side(ax, ay, bx, by, cx, cy) * side(ax, ay, bx, by, dx, dy) < 0
                && side(cx, cy, dx, dy, ax, ay) * side(cx, cy, dx, dy, bx, by) < 0;
    }

    /** Squared distance from point p to segment a-b. */
    private static float d2(float px, float py, float ax, float ay, float bx, float by) {
        float vx = bx - ax, vy = by - ay, l = vx * vx + vy * vy;
        float t = l == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * vx + (py - ay) * vy) / l));
        float dx = ax + t * vx - px, dy = ay + t * vy - py;
        return dx * dx + dy * dy;
    }
}
