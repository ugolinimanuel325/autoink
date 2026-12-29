package ch.autoink;

/** Turns the raw pen samples into one smooth filled shape. Screen and PDF use the same shape. */
final class Outline {
    interface Sink { void move(float x, float y); void line(float x, float y); void close(); }

    private static final int ROUND = 16;

    static void make(Stroke s, float step, Sink out) {
        if (s.n == 0) return;
        if (s.n == 1) { dot(out, s.pts[0], s.pts[1], s.pts[2] * 0.6f); return; }
        float[] p = curve(calm(s.pts, s.n), s.n, step);
        int n = p.length / 3;
        float[] dx = new float[n], dy = new float[n];
        for (int i = 0; i + 1 < n; i++) {
            float x = p[3 * i + 3] - p[3 * i], y = p[3 * i + 4] - p[3 * i + 1], l = (float) Math.hypot(x, y);
            if (l > 1e-4f) { dx[i] = x / l; dy[i] = y / l; }
            else if (i > 0) { dx[i] = dx[i - 1]; dy[i] = dy[i - 1]; }
            else dx[i] = 1;
        }
        dot(out, p[0], p[1], p[2] / 2);
        dot(out, p[3 * n - 3], p[3 * n - 2], p[3 * n - 1] / 2);
        float[] back = new float[2 * n];
        int k = 0;
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), b = Math.min(i, n - 2);
            float x = p[3 * i], y = p[3 * i + 1], r = p[3 * i + 2] / 2;
            boolean turn = i > 0 && i < n - 1 && dx[a] * dx[b] + dy[a] * dy[b] < 0.9f;
            float nx = -(turn ? dy[a] : dy[a] + dy[b]), ny = turn ? dx[a] : dx[a] + dx[b], l = (float) Math.hypot(nx, ny);
            nx *= r / l; ny *= r / l;
            if (k == 0) out.move(x + nx, y + ny); else out.line(x + nx, y + ny);
            back[2 * k] = x - nx; back[2 * k + 1] = y - ny; k++;
            if (turn || i == n - 1) {
                while (k > 0) { k--; out.line(back[2 * k], back[2 * k + 1]); }
                out.close();
            }
            if (turn) { // a sharp corner: round joint, then a new piece in the new direction
                dot(out, x, y, r);
                nx = -dy[b] * r; ny = dx[b] * r;
                out.move(x + nx, y + ny);
                back[0] = x - nx; back[1] = y - ny; k = 1;
            }
        }
    }

    /** Same turning sense as the pieces above, so overlaps add up and never cut holes. */
    private static void dot(Sink out, float x, float y, float r) {
        for (int i = 0; i < ROUND; i++) {
            double a = -2 * Math.PI * i / ROUND;
            float px = x + r * (float) Math.cos(a), py = y + r * (float) Math.sin(a);
            if (i == 0) out.move(px, py); else out.line(px, py);
        }
        out.close();
    }

    /** Removes the shake between samples that lie close together. Samples far apart (fast writing, corners) stay. */
    static float[] calm(float[] raw, int n) {
        float[] a = java.util.Arrays.copyOf(raw, 3 * n);
        for (int pass = 0; pass < 2; pass++) {
            float[] b = a.clone();
            for (int i = 1; i + 1 < n; i++) {
                int j = 3 * i;
                float d = Math.max(sq(a[j] - a[j - 3], a[j + 1] - a[j - 2]), sq(a[j] - a[j + 3], a[j + 1] - a[j + 4]));
                float k = 0.25f * (float) Math.exp(-d / 0.8f);
                for (int c = 0; c < 2; c++) b[j + c] = a[j + c] + k * (a[j + c - 3] + a[j + c + 3] - 2 * a[j + c]);
                b[j + 2] = (a[j - 1] + 2 * a[j + 2] + a[j + 5]) / 4;
            }
            a = b;
        }
        return a;
    }

    private static float sq(float x, float y) { return x * x + y * y; }

    /** A smooth curve through all samples, cut into pieces of at most the given length. */
    private static float[] curve(float[] p, int n, float step) {
        float[] d = new float[n];
        int total = 1;
        for (int i = 0; i + 1 < n; i++) {
            d[i] = Math.max(1e-3f, (float) Math.sqrt(sq(p[3 * i + 3] - p[3 * i], p[3 * i + 4] - p[3 * i + 1])));
            total += parts(d[i], step);
        }
        float[] o = new float[3 * total];
        int k = 0;
        for (int i = 0; i + 1 < n; i++) {
            int a = 3 * i, b = a + 3, m = parts(d[i], step);
            // At a corner (more than about 80 degrees) the curve does not swing round, it runs straight into it.
            boolean ca = i > 0 && corner(p, a), cb = i + 2 < n && corner(p, b);
            for (int t = 0; t < m; t++) {
                float u = (float) t / m, u2 = u * u, u3 = u2 * u;
                for (int c = 0; c < 2; c++) {
                    float ta = i == 0 || ca ? (p[b + c] - p[a + c]) : (p[b + c] - p[a + c - 3]) / (d[i - 1] + d[i]) * d[i];
                    float tb = i + 2 == n || cb ? (p[b + c] - p[a + c]) : (p[b + c + 3] - p[a + c]) / (d[i] + d[i + 1]) * d[i];
                    o[k + c] = (2 * u3 - 3 * u2 + 1) * p[a + c] + (u3 - 2 * u2 + u) * ta + (3 * u2 - 2 * u3) * p[b + c] + (u3 - u2) * tb;
                }
                o[k + 2] = p[a + 2] + u * (p[b + 2] - p[a + 2]);
                k += 3;
            }
        }
        for (int c = 0; c < 3; c++) o[k + c] = p[3 * n - 3 + c];
        return o;
    }

    private static boolean corner(float[] p, int j) {
        float ax = p[j] - p[j - 3], ay = p[j + 1] - p[j - 2], bx = p[j + 3] - p[j], by = p[j + 4] - p[j + 1];
        return ax * bx + ay * by < 0.17f * (float) Math.sqrt(sq(ax, ay) * sq(bx, by));
    }

    private static int parts(float d, float step) { return Math.max(1, Math.min(12, (int) Math.ceil(d / step))); }
}
