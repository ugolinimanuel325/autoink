package ch.autoink;

import java.util.*;
import org.json.*;

/**
 * Turns one answer of Claude into pen lines for a page:
 * {"note": 1767025300123, "marks": [{"at": [x, y, width, height], "mark": "wrong", "say": "text with $formulas$"}]}
 * Places are in the numbers of the rulers in the PDF. "mark" is wrong, right or circle, "draw" holds lines [x, y, x, y, ...].
 * What Claude says goes to the nearest free place, never over the writing.
 * "erase": [[x, y, width, height], ...] or "all" takes away what Claude wrote there earlier, before the marks are written.
 */
final class Reply {
    static final float SIZE = 9 / Hand.CAPITAL, ROW = 72 / 25.4f * 5; // capitals 9 points high, one row per 5 mm square
    private static final float PEN = 1.1f, EDGE = 10;

    private final Hand hand;
    private final ArrayList<Stroke> page, out = new ArrayList<Stroke>();
    private final Room room;
    private int color = Look.CLAUDE | 7, number;

    private Reply(Hand hand, ArrayList<Stroke> page, JSONArray marks) throws JSONException {
        this.hand = hand;
        this.page = page;
        for (Stroke s : page) if (s.claude()) color = s.color;
        next();
        // The sketches have a fixed place, so what is said has to keep clear of them, wherever they stand in the answer.
        ArrayList<Stroke> taken = new ArrayList<Stroke>(page);
        for (int i = 0; i < marks.length(); i++) sketch(marks.getJSONObject(i).optJSONArray("draw"), taken);
        room = new Room(taken);
    }

    /** Lines written together have the same colour value, the next ones a slightly different one: see Stroke.together. */
    private void next() { color = Look.CLAUDE | (color + 1 & 7); }

    /** Which note is meant, 0 for the newest. */
    static long note(JSONObject answer) { return answer.optLong("note", 0); }

    static JSONObject read(String text) throws JSONException { return new JSONObject(repair(text)); }

    static ArrayList<Stroke> write(Hand hand, JSONObject answer, ArrayList<Stroke> page) throws JSONException {
        JSONArray marks = answer.optJSONArray("marks");
        if (marks == null) return new ArrayList<Stroke>();
        Reply r = new Reply(hand, page, marks);
        for (int i = 0; i < Math.min(60, marks.length()); i++) {
            int before = r.out.size();
            r.mark(marks.getJSONObject(i));
            if (r.out.size() > before) r.next();
        }
        return r.out;
    }

    /** What stays on the page after "erase". The person's own ink always stays. */
    static ArrayList<Stroke> keep(JSONObject answer, ArrayList<Stroke> page) throws JSONException {
        JSONArray boxes = answer.optJSONArray("erase");
        boolean all = "all".equals(answer.optString("erase"));
        if (boxes != null && boxes.length() == 4 && boxes.optJSONArray(0) == null) boxes = new JSONArray().put(boxes); // a single box
        ArrayList<Stroke> left = new ArrayList<Stroke>(page.size());
        for (int i = 0; i < page.size(); ) {
            int[] g = Stroke.together(page, i);
            ArrayList<Stroke> stay = new ArrayList<Stroke>();
            for (Stroke s : page.subList(g[0], g[1])) if (!s.claude() || !all && !in(s, boxes)) stay.add(s);
            // A rough box may miss the ends of a remark. If nearly all of it goes, the rest goes as well.
            if (!page.get(i).claude() || 4 * stay.size() > g[1] - g[0]) left.addAll(stay);
            i = g[1];
        }
        return left;
    }

    /** The middle of the line lies in one of the boxes, and its ends at most a little outside. */
    private static boolean in(Stroke s, JSONArray boxes) throws JSONException {
        for (int i = 0; boxes != null && i < boxes.length(); i++) {
            JSONArray b = boxes.getJSONArray(i);
            float l = (float) b.getDouble(0), t = (float) b.getDouble(1), r = l + (float) b.getDouble(2), d = t + (float) b.getDouble(3);
            float x = (s.minX + s.maxX) / 2, y = (s.minY + s.maxY) / 2;
            if (x >= l && x <= r && y >= t && y <= d && s.minX > l - 12 && s.maxX < r + 12 && s.minY > t - 12 && s.maxY < d + 12) return true;
        }
        return false;
    }

    private void mark(JSONObject m) throws JSONException {
        JSONArray at = m.optJSONArray("at");
        String mark = m.optString("mark", ""), say = m.optString("say", "").trim();
        sketch(m.optJSONArray("draw"), out);
        float[] b;
        if (at != null && at.length() >= 2) {
            float x = (float) at.getDouble(0), y = (float) at.getDouble(1), w = (float) at.optDouble(2, 0), h = (float) at.optDouble(3, 0);
            b = snap(new float[]{x, y, x + w, y + h});
        } else {
            float end = 30;
            for (Stroke s : page) end = Math.max(end, s.maxY);
            b = new float[]{40, end, 40, end};
        }
        if (mark.equals("wrong")) underline(b);
        else if (mark.equals("circle")) circle(b);
        else if (mark.equals("right")) tick(b);
        if (!say.isEmpty()) say(say.length() > 1500 ? say.substring(0, 1500) : say, b, !mark.isEmpty() || (at != null && at.length() > 2));
    }

    /** A rough box becomes exactly as large as the writing in it. */
    private float[] snap(float[] b) {
        float[] s = {1e9f, 1e9f, -1e9f, -1e9f};
        for (Stroke k : page) {
            if (k.claude() || k.marker()) continue;
            float x = (k.minX + k.maxX) / 2, y = (k.minY + k.maxY) / 2;
            if (x < b[0] - 4 || x > b[2] + 4 || y < b[1] - 4 || y > b[3] + 4) continue;
            if (k.minX < b[0] - 40 || k.maxX > b[2] + 40 || k.minY < b[1] - 25 || k.maxY > b[3] + 25) continue;
            s[0] = Math.min(s[0], k.minX); s[1] = Math.min(s[1], k.minY); s[2] = Math.max(s[2], k.maxX); s[3] = Math.max(s[3], k.maxY);
        }
        return s[2] >= s[0] && b[2] > b[0] ? s : b;
    }

    // ---- what it writes

    private void sketch(JSONArray draw, ArrayList<Stroke> to) throws JSONException {
        for (int i = 0; draw != null && i < Math.min(1000, draw.length()); i++) {
            JSONArray l = draw.getJSONArray(i);
            float[] xy = new float[l.length() / 2 * 2];
            for (int k = 0; k < xy.length; k++) xy[k] = (float) l.getDouble(k);
            line(xy, 1, 0, 0, PEN, to);
        }
    }

    private void line(float[] xy, float k, float x, float y, float width) { line(xy, k, x, y, width, out); }

    private void line(float[] xy, float k, float x, float y, float width, ArrayList<Stroke> to) {
        Stroke s = new Stroke(color);
        for (int i = 0; i + 1 < xy.length; i += 2)
            s.add(Math.max(0, Math.min(Page.W, k * xy[i] + x)), Math.max(0, Math.min(100000, k * xy[i + 1] + y)), width);
        if (s.n > 0 && out.size() < 6000) to.add(s);
    }

    private void underline(float[] b) {
        float l = b[0] - 2, r = Math.max(b[2] + 2, b[0] + 12), y = b[3] + 3;
        float[] xy = new float[2 * 12];
        for (int i = 0; i < 12; i++) { xy[2 * i] = l + (r - l) * i / 11; xy[2 * i + 1] = y + 0.7f * (float) Math.sin(i * 1.3) - 0.8f * i / 11; }
        line(xy, 1, 0, 0, 1.6f);
        room.block(l, y - 2, r, y + 2);
    }

    private void circle(float[] b) {
        float x = (b[0] + b[2]) / 2, y = (b[1] + b[3]) / 2, w = (b[2] - b[0]) / 2 * 1.2f + 7, h = (b[3] - b[1]) / 2 * 1.25f + 6;
        float[] xy = new float[2 * 45];
        for (int i = 0; i < 45; i++) { // a little more than once round, like by hand
            double a = -2.2 + i * 0.15;
            float k = 1 + 0.05f * i / 44;
            xy[2 * i] = x + k * w * (float) Math.cos(a); xy[2 * i + 1] = y + k * h * (float) Math.sin(a);
        }
        line(xy, 1, 0, 0, 1.4f);
        for (int i = 0; i < 45; i++) room.block(xy[2 * i] - 2, xy[2 * i + 1] - 2, xy[2 * i] + 2, xy[2 * i + 1] + 2);
    }

    private void tick(float[] b) {
        float[] p = room.place(b, 14, 14, 1);
        line(new float[]{0, 8, 4.5f, 13, 13, 0}, 1, p[0], p[1], 1.7f);
        room.block(p[0], p[1], p[0] + 14, p[1] + 14);
    }

    private void say(String text, float[] b, boolean pointed) {
        float[] best = null;
        Hand.Box box = null;
        for (float width : new float[]{260, 180, 120, 400}) {
            Hand.Box t = hand.write(text, width / SIZE, ROW / SIZE);
            if (SIZE * t.w > Page.W - 2 * EDGE) continue;
            float[] p = room.place(b, SIZE * t.w, SIZE * (t.bottom - t.top), ROW);
            p[2] += 0.25f * SIZE * (t.bottom - t.top); // flat is easier to read than narrow and high
            if (best == null || p[2] < best[2]) { best = p; box = t; }
        }
        if (box == null) { // a formula wider than the page
            box = hand.write(text, 400 / SIZE, ROW / SIZE);
            best = room.place(b, Page.W - 2 * EDGE, SIZE * (box.bottom - box.top), ROW);
        }
        float k = Math.min(SIZE, (Page.W - 2 * EDGE) / box.w), w = k * box.w, h = k * (box.bottom - box.top), x = best[0], y = best[1];
        float dx = Math.max(0, Math.max(x - b[2], b[0] - x - w)), dy = Math.max(0, Math.max(y - b[3], b[1] - y - h));
        if (pointed && Math.hypot(dx, dy) > 34) { // too far away to see what it belongs to: the same number at both places
            number++;
            float[] p = room.place(b, 13, 13, 1);
            number(p[0], p[1]);
            room.block(p[0], p[1], p[0] + 13, p[1] + 13);
            if (x > 17 + 4) number(x - 17, y - 2); else { number(x, y - 2); x += 17; }
            room.block(x - 17, y, x, y + 13);
        }
        for (float[] l : box.lines) line(l, k, x, y - k * box.top, PEN);
        room.block(x, y, x + w, y + h);
    }

    private void number(float x, float y) {
        float[] ring = new float[2 * 21];
        for (int i = 0; i < 21; i++) { ring[2 * i] = x + 6.5f + 6 * (float) Math.cos(i * Math.PI / 10); ring[2 * i + 1] = y + 6.5f + 6 * (float) Math.sin(i * Math.PI / 10); }
        line(ring, 1, 0, 0, 1);
        Hand.Box n = hand.write(String.valueOf(number), 1000, 30);
        float k = 6.5f / Hand.CAPITAL;
        for (float[] l : n.lines) line(l, k, x + 6.5f - k * n.w / 2, y + 9.8f, 1);
    }

    // ---- free places

    /** Which parts of the page are taken, in cells of 3 points. */
    private static final class Room {
        private static final float CELL = 3;
        private final int columns = (int) Math.ceil(Page.W / CELL), rows;
        private final boolean[] taken;
        private int[] sum;

        Room(ArrayList<Stroke> page) {
            float end = 0;
            for (Stroke s : page) end = Math.max(end, s.maxY);
            rows = (int) ((end + 1500) / CELL);
            taken = new boolean[rows * columns];
            for (Stroke s : page) for (int i = 0; i < s.n; i++) {
                float x = s.pts[3 * i], y = s.pts[3 * i + 1], r = s.pts[3 * i + 2] / 2 + 3;
                float px = i == 0 ? x : s.pts[3 * i - 3], py = i == 0 ? y : s.pts[3 * i - 2];
                int parts = (int) Math.ceil(Math.hypot(x - px, y - py) / CELL) + 1;
                for (int k = 1; k <= parts; k++) {
                    float u = (float) k / parts, cx = px + u * (x - px), cy = py + u * (y - py);
                    block(cx - r, cy - r, cx + r, cy + r);
                }
            }
        }

        private int clamp(float v, int most) { return Math.max(0, Math.min(most, (int) Math.floor(v / CELL))); }

        void block(float l, float t, float r, float b) {
            sum = null;
            int x0 = clamp(l, columns - 1), x1 = clamp(r, columns - 1);
            for (int y = clamp(t, rows - 1), y1 = clamp(b, rows - 1); y <= y1; y++) Arrays.fill(taken, y * columns + x0, y * columns + x1 + 1, true);
        }

        private boolean free(float l, float t, float r, float b) {
            int x0 = clamp(l, columns), x1 = Math.min(columns, clamp(r, columns) + 1), y0 = clamp(t, rows), y1 = Math.min(rows, clamp(b, rows) + 1), w = columns + 1;
            return sum[y1 * w + x1] - sum[y0 * w + x1] - sum[y1 * w + x0] + sum[y0 * w + x0] == 0;
        }

        /** The best free place of this size near the box: x, y and how good it is (small is good). Below all writing there is always one. */
        float[] place(float[] b, float w, float h, float step) {
            if (sum == null) {
                sum = new int[(rows + 1) * (columns + 1)];
                for (int y = 0; y < rows; y++) for (int x = 0, line = 0; x < columns; x++) {
                    if (taken[y * columns + x]) line++;
                    sum[(y + 1) * (columns + 1) + x + 1] = sum[y * (columns + 1) + x + 1] + line;
                }
            }
            float[] best = {EDGE, rows * CELL - h - 1, 1e9f};
            boolean text = step > 1;
            float dy = text ? step / 4 : 2;
            // Text stands on the lines of the squares if it can: its first base line is 9 points below its upper edge.
            for (int i = 0; ; i++) {
                float y = text ? i * dy - 9 + step : i * dy;
                if (y + h > rows * CELL) break;
                if (y < 4) continue;
                float gy = Math.max(0, Math.max(y - b[3], b[1] - y - h));
                if (gy > best[2]) { if (y > b[3]) break; continue; }
                for (float x = EDGE; x + w <= Page.W - EDGE; x += 4) {
                    float gx = Math.max(0, Math.max(x - b[2], b[0] - x - w)), cost = (float) Math.hypot(gx, 1.4 * gy);
                    if (x + w < b[0]) cost += 25;                      // left of it
                    if (y + h < b[1]) cost += 30;                      // above it
                    if (y > b[3]) cost += 6 + 0.12f * Math.abs(x - b[0]); // below, best at its beginning
                    else cost += 0.5f * Math.abs(y + (text ? 4.5f : h / 2) - (b[1] + b[3]) / 2); // beside, best at its height
                    if (text && i % 4 != 0) cost += 3;
                    if (cost < best[2] && free(x - 4, y - 2, x + w + 4, y + h + 2)) { best[0] = x; best[1] = y; best[2] = cost; }
                }
            }
            return best;
        }
    }

    // ---- reading

    /** A formula in JSON needs two backslashes. One is an easy mistake, so single ones before a command are doubled. */
    static String repair(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c);
            if (c != '\\' || i + 1 >= s.length()) continue;
            int e = i + 1;
            while (e < s.length() && (s.charAt(e) >= 'a' && s.charAt(e) <= 'z' || s.charAt(e) >= 'A' && s.charAt(e) <= 'Z')) e++;
            String name = s.substring(i + 1, e);
            boolean code = s.startsWith("u", i + 1) && i + 6 <= s.length() && s.substring(i + 2, i + 6).matches("[0-9a-fA-F]{4}");
            boolean command = name.length() > 1 && !code && (name.charAt(0) != 'n' || name.matches("nu|ne|neq|nabla"));
            if (command || (name.isEmpty() && "\"\\/".indexOf(s.charAt(i + 1)) < 0)) b.append('\\');
            else b.append(s.charAt(++i));
        }
        return b.toString();
    }
}
