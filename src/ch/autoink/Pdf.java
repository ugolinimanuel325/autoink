package ch.autoink;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.DeflaterOutputStream;

/**
 * Writes the pages as a small vector PDF of A4 sheets. A long page becomes several sheets, cut where no line is.
 * A strip above the paper names the page, the part and the time of the last change.
 */
final class Pdf {
    private static final class Sheet { Page page; int number, part, parts; float top, bottom; boolean newest; }

    static byte[] make(List<Page> pages) throws IOException {
        long newest = 0;
        for (Page p : pages) newest = Math.max(newest, p.edited);
        ArrayList<Sheet> sheets = new ArrayList<Sheet>();
        for (int i = 0; i < pages.size(); i++) cut(sheets, pages.get(i), i + 1, newest);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ArrayList<Integer> at = new ArrayList<Integer>();
        put(out, "%PDF-1.4\n");
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < sheets.size(); i++) kids.append(4 + 2 * i).append(" 0 R ");
        obj(out, at, "<</Type/Catalog/Pages 2 0 R>>");
        obj(out, at, "<</Type/Pages/Count " + sheets.size() + "/Kids[" + kids + "]>>");
        obj(out, at, "<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>");
        SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (int i = 0; i < sheets.size(); i++) {
            Sheet h = sheets.get(i);
            obj(out, at, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 856]/Resources<</Font<</F 3 0 R>>>>/Contents "
                    + (5 + 2 * i) + " 0 R>>");
            StringBuilder c = new StringBuilder();
            c.append("BT /F 7 Tf 0.5 g 20 846 Td (Page ").append(h.number).append(" of ").append(pages.size());
            if (h.parts > 1) c.append(", part ").append(h.part).append(" of ").append(h.parts);
            if (h.page.edited > 0) c.append(", last change ").append(time.format(new Date(h.page.edited)));
            if (h.newest) c.append(h.parts > 1 ? ", NEWEST PART" : ", NEWEST PAGE");
            c.append(") Tj ET\n0 0 595 842 re W n\n1 J 1 j\n");
            for (Stroke s : h.page.strokes) if (s.maxY + 1 >= h.top && s.minY - 1 <= h.bottom) stroke(c, s, h.top);
            ByteArrayOutputStream z = new ByteArrayOutputStream();
            DeflaterOutputStream d = new DeflaterOutputStream(z);
            d.write(c.toString().getBytes("ISO-8859-1"));
            d.close();
            at.add(out.size());
            put(out, at.size() + " 0 obj\n<</Length " + z.size() + "/Filter/FlateDecode>>stream\n");
            z.writeTo(out);
            put(out, "\nendstream\nendobj\n");
        }
        int xref = out.size();
        put(out, "xref\n0 " + (at.size() + 1) + "\n0000000000 65535 f \n");
        for (int a : at) put(out, String.format(Locale.ROOT, "%010d 00000 n \n", a));
        put(out, "trailer\n<</Size " + (at.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** Cuts at the lowest free row of a sheet. Without one, two neighbouring sheets share a strip of 40 points. */
    private static void cut(List<Sheet> out, Page p, int number, long newest) {
        float end = 0;
        for (Stroke s : p.strokes) end = Math.max(end, s.maxY + 1);
        int rows = (int) Math.ceil(end) + 2, first = out.size();
        int[] ink = new int[rows + 1];
        for (Stroke s : p.strokes) { ink[Math.max(0, (int) (s.minY - 1))]++; ink[(int) (s.maxY + 1) + 1]--; }
        for (int i = 1; i <= rows; i++) ink[i] += ink[i - 1];
        Stroke last = p.strokes.isEmpty() ? null : p.strokes.get(p.strokes.size() - 1);
        for (float top = 0; ; ) {
            Sheet h = new Sheet();
            h.page = p; h.number = number; h.top = top; h.bottom = top + Page.H;
            float next = h.bottom - 40;
            if (h.bottom < end) for (int y = (int) h.bottom - 1; y > top + 400; y--) if (ink[y] == 0) { h.bottom = next = y; break; }
            out.add(h);
            h.part = out.size() - first;
            if (h.bottom >= end) break;
            top = next;
        }
        for (Sheet h : out.subList(first, out.size())) h.parts = out.size() - first;
        if (p.edited > 0 && p.edited == newest) for (int i = first; i < out.size(); i++) {
            Sheet h = out.get(i);
            if (last == null || (last.minY >= h.top && last.minY < h.bottom) || i == out.size() - 1) { h.newest = true; break; }
        }
    }

    private static void stroke(StringBuilder c, Stroke s, float top) {
        num(c, (s.color >> 16 & 255) / 255f); num(c, (s.color >> 8 & 255) / 255f); num(c, (s.color & 255) / 255f);
        c.append("RG\n");
        float[] p = s.n > 2 ? Outline.calm(s.pts, s.n) : s.pts;
        float last = -1;
        for (int i = s.n > 1 ? 1 : 0; i < s.n; i++) { // a single sample is a dot
            int a = 3 * Math.max(0, i - 1), b = 3 * i;
            float w = Math.round(p[b + 2] * 5) / 5f;
            if (w != last) {
                if (last >= 0) c.append("S\n");
                num(c, w); c.append("w ");
                num(c, p[a]); num(c, Page.H + top - p[a + 1]); c.append("m ");
                last = w;
            }
            num(c, p[b]); num(c, Page.H + top - p[b + 1]); c.append("l\n");
        }
        if (last >= 0) c.append("S\n");
    }

    /** One decimal (0.04 mm), always with a dot, without the cost of String.format. */
    private static void num(StringBuilder c, float v) {
        int h = Math.round(v * 10);
        if (h < 0) { c.append('-'); h = -h; }
        c.append(h / 10).append('.').append(h % 10).append(' ');
    }

    private static void obj(ByteArrayOutputStream o, List<Integer> at, String body) throws IOException {
        at.add(o.size());
        put(o, at.size() + " 0 obj\n" + body + "\nendobj\n");
    }

    private static void put(ByteArrayOutputStream o, String s) throws IOException { o.write(s.getBytes("ISO-8859-1")); }
}
