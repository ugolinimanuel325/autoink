package ch.autoink;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.DeflaterOutputStream;

/**
 * Writes the notes as one small vector PDF of A4 sheets, the note changed last first, a list of all notes at the end.
 * A long note becomes several sheets, cut where no line is. A strip above the paper names the folder, the note,
 * the part and the time of the last change. Finished notes are kept ready, so only the changed one costs time.
 */
final class Pdf {
    /** Older notes are left out beyond this. The newest one is always complete. */
    static int SHEETS = 40, BYTES = 4000000;

    interface Source { Page load(long id) throws Exception; }

    private static final class Ink { long edited; final ArrayList<byte[]> sheets = new ArrayList<byte[]>(); int newest; }

    private final HashMap<Long, Ink> ready = new HashMap<Long, Ink>();

    /** The notes in the order of their last change, newest first. */
    byte[] make(List<Shelf.Note> notes, Source source) throws Exception {
        SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        ArrayList<byte[]> sheets = new ArrayList<byte[]>();
        ArrayList<String> heads = new ArrayList<String>(), list = new ArrayList<String>();
        HashSet<Long> used = new HashSet<Long>();
        int bytes = 0;
        for (Shelf.Note n : notes) {
            Ink ink = ready.get(n.id);
            String where = "not in this PDF, open the note and write something to bring it back";
            if (sheets.size() < SHEETS && bytes < BYTES) {
                if (ink == null || ink.edited != n.edited) {
                    ink = cut(source.load(n.id));
                    ink.edited = n.edited;
                    ready.put(n.id, ink);
                }
                int count = ink.sheets.size(), size = 0;
                for (byte[] b : ink.sheets) size += b.length;
                if (count == 0) where = "empty";
                else if (sheets.isEmpty() || (sheets.size() + count <= SHEETS && bytes + size <= BYTES)) {
                    where = "sheet " + (sheets.size() + 1) + (count > 1 ? " to " + (sheets.size() + count) : "");
                    for (int i = 0; i < count; i++)
                        heads.add(n.title() + (count > 1 ? ", part " + (i + 1) + " of " + count : "") + ", created " + time.format(new Date(n.created())) + ", last change " + time.format(new Date(n.edited))
                                + (!used.isEmpty() ? "" : count == 1 ? ", NEWEST NOTE" : i == ink.newest ? ", NEWEST NOTE, NEWEST PART" : ", NEWEST NOTE"));
                    sheets.addAll(ink.sheets);
                    used.add(n.id);
                    bytes += size;
                }
            }
            list.add(n.title() + ", created " + time.format(new Date(n.created())) + ", last change " + time.format(new Date(n.edited)) + ", " + where);
        }
        ready.keySet().retainAll(used);
        for (int i = 0; i == 0 || i < list.size(); i += 55) {
            StringBuilder c = new StringBuilder("BT /F 10 Tf 0.1 g 14 TL 40 800 Td\n");
            for (String l : list.subList(i, Math.min(list.size(), i + 55))) text(c, l).append(" Tj T*\n");
            sheets.add(squeeze(c.append("ET\n")));
            heads.add("All notes, newest first");
        }
        return file(heads, sheets);
    }

    private static byte[] file(List<String> heads, List<byte[]> sheets) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ArrayList<Integer> at = new ArrayList<Integer>();
        put(out, "%PDF-1.4\n");
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < sheets.size(); i++) kids.append(4 + 3 * i).append(" 0 R ");
        obj(out, at, "<</Type/Catalog/Pages 2 0 R>>");
        obj(out, at, "<</Type/Pages/Count " + sheets.size() + "/Kids[" + kids + "]>>");
        obj(out, at, "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        for (int i = 0; i < sheets.size(); i++) {
            int me = 4 + 3 * i;
            obj(out, at, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 856]/Resources<</Font<</F 3 0 R>>>>/Contents[" + (me + 1) + " 0 R " + (me + 2) + " 0 R]>>");
            String head = text(new StringBuilder("BT /F 7 Tf 0.4 g 20 846 Td "), heads.get(i)).append(" Tj ET\n").toString();
            obj(out, at, "<</Length " + head.length() + ">>stream\n" + head + "\nendstream");
            at.add(out.size());
            put(out, at.size() + " 0 obj\n<</Length " + sheets.get(i).length + "/Filter/FlateDecode>>stream\n");
            out.write(sheets.get(i));
            put(out, "\nendstream\nendobj\n");
        }
        int xref = out.size();
        put(out, "xref\n0 " + (at.size() + 1) + "\n0000000000 65535 f \n");
        for (int a : at) put(out, String.format(Locale.ROOT, "%010d 00000 n \n", a));
        put(out, "trailer\n<</Size " + (at.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** Cuts at the lowest free row of a sheet. Without one, two neighbouring sheets share a strip of 40 points. */
    private static Ink cut(Page p) throws IOException {
        Ink out = new Ink();
        if (p.strokes.isEmpty()) return out;
        float end = 0;
        for (Stroke s : p.strokes) end = Math.max(end, s.maxY + 1);
        int rows = (int) Math.ceil(end) + 2;
        int[] ink = new int[rows + 1];
        for (Stroke s : p.strokes) { ink[Math.max(0, (int) (s.minY - 1))]++; ink[(int) (s.maxY + 1) + 1]--; }
        for (int i = 1; i <= rows; i++) ink[i] += ink[i - 1];
        Stroke last = p.strokes.get(p.strokes.size() - 1);
        for (float top = 0; ; ) {
            float bottom = top + Page.H, next = bottom - 40;
            if (bottom < end) for (int y = (int) bottom - 1; y > top + 400; y--) if (ink[y] == 0) { bottom = next = y; break; }
            if (last.minY >= top) out.newest = out.sheets.size();
            StringBuilder c = new StringBuilder("0 0 595 842 re W n\n1 J 1 j\n");
            for (int layer = 0; layer < 2; layer++) // the highlighter first, so that it lies under the writing
                for (Stroke s : p.strokes) if (s.marker() == (layer == 0) && s.maxY + s.pad >= top && s.minY - s.pad <= bottom) stroke(c, s, top);
            out.sheets.add(squeeze(c));
            if (bottom >= end) return out;
            top = next;
        }
    }

    private static void stroke(StringBuilder c, Stroke s, float top) {
        num(c, (s.color >> 16 & 255) / 255f); num(c, (s.color >> 8 & 255) / 255f); num(c, (s.color & 255) / 255f);
        c.append("RG\n");
        float[] p = s.n > 2 ? Outline.calm(s.pts, s.n) : s.pts;
        boolean[] keep = needed(p, s.n);
        float last = -1;
        for (int i = s.n > 1 ? 1 : 0, a = 0; i < s.n; i++) { // a single sample is a dot
            if (!keep[i]) continue;
            int b = 3 * i;
            float w = Math.round(p[b + 2] * 5) / 5f;
            if (w != last) {
                if (last >= 0) c.append("S\n");
                num(c, w); c.append("w ");
                num(c, p[a]); num(c, Page.H + top - p[a + 1]); c.append("m ");
                last = w;
            }
            num(c, p[b]); num(c, Page.H + top - p[b + 1]); c.append("l\n");
            a = b;
        }
        if (last >= 0) c.append("S\n");
    }

    /** Leaves out samples that lie less than 0.07 points beside the line between their neighbours. */
    private static boolean[] needed(float[] p, int n) {
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        ArrayDeque<int[]> open = new ArrayDeque<int[]>();
        open.push(new int[]{0, n - 1});
        while (!open.isEmpty()) {
            int[] r = open.pop();
            float ax = p[3 * r[0]], ay = p[3 * r[0] + 1], vx = p[3 * r[1]] - ax, vy = p[3 * r[1] + 1] - ay, l = vx * vx + vy * vy, worst = 0.07f * 0.07f;
            int at = -1;
            for (int i = r[0] + 1; i < r[1]; i++) {
                float t = l == 0 ? 0 : Math.max(0, Math.min(1, ((p[3 * i] - ax) * vx + (p[3 * i + 1] - ay) * vy) / l));
                float dx = ax + t * vx - p[3 * i], dy = ay + t * vy - p[3 * i + 1], d = dx * dx + dy * dy;
                if (d > worst) { worst = d; at = i; }
            }
            if (at >= 0) { keep[at] = true; open.push(new int[]{r[0], at}); open.push(new int[]{at, r[1]}); }
        }
        return keep;
    }

    /** One decimal (0.04 mm), always with a dot, without the cost of String.format. */
    private static void num(StringBuilder c, float v) {
        int h = Math.round(v * 10);
        if (h < 0) { c.append('-'); h = -h; }
        c.append(h / 10).append('.').append(h % 10).append(' ');
    }

    /** A PDF string. Letters outside Latin-1 become question marks. */
    private static StringBuilder text(StringBuilder c, String s) {
        c.append('(');
        for (char x : s.toCharArray()) {
            if (x == '(' || x == ')' || x == '\\') c.append('\\');
            c.append(x < 32 || (x > 126 && x < 160) || x > 255 ? '?' : x);
        }
        return c.append(')');
    }

    private static byte[] squeeze(StringBuilder c) throws IOException {
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        DeflaterOutputStream d = new DeflaterOutputStream(z);
        d.write(c.toString().getBytes("ISO-8859-1"));
        d.close();
        return z.toByteArray();
    }

    private static void obj(ByteArrayOutputStream o, List<Integer> at, String body) throws IOException {
        at.add(o.size());
        put(o, at.size() + " 0 obj\n" + body + "\nendobj\n");
    }

    private static void put(ByteArrayOutputStream o, String s) throws IOException { o.write(s.getBytes("ISO-8859-1")); }
}
