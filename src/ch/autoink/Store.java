package ch.autoink;

import java.io.*;
import java.util.*;

/** The notes on the tablet's own storage: one file of ink per note, plus index.json. A file is replaced in one step or only added to. */
final class Store {
    final File dir;

    Store(File dir) { this.dir = dir; dir.mkdirs(); }

    private void write(String name, byte[] data) throws IOException {
        File tmp = new File(dir, name + ".tmp");
        FileOutputStream f = new FileOutputStream(tmp);
        try { f.write(data); f.getFD().sync(); } finally { f.close(); }
        if (!tmp.renameTo(new File(dir, name))) throw new IOException("Could not save " + name);
    }

    private final HashMap<Long, ArrayList<Stroke>> saved = new HashMap<Long, ArrayList<Stroke>>(); // what each file holds now

    /** New lines are added at the end of the file, so a very long page saves as fast as a short one. */
    void savePage(Page p) throws IOException {
        ArrayList<Stroke> old = saved.remove(p.id);
        saved.clear(); // only the open note is saved again and again
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(b);
        int n = old == null ? 0 : old.size();
        boolean added = old != null && p.strokes.size() >= n;
        for (int i = 0; added && i < n; i++) added = old.get(i) == p.strokes.get(i);
        if (!added) { n = 0; o.writeInt(2); o.writeLong(p.edited); }
        for (Stroke s : p.strokes.subList(n, p.strokes.size())) {
            o.writeLong(p.edited);
            o.writeInt(s.color);
            o.writeInt(s.n);
            for (int i = 0; i < 3 * s.n; i++) o.writeFloat(s.pts[i]);
        }
        if (added) {
            FileOutputStream f = new FileOutputStream(new File(dir, "page-" + p.id), true);
            try { f.write(b.toByteArray()); f.getFD().sync(); } finally { f.close(); }
        } else write("page-" + p.id, b.toByteArray());
        saved.put(p.id, p.strokes);
    }

    void saveShelf(String json) throws IOException { write("index.json", json.getBytes("UTF-8")); }

    Shelf loadShelf() throws Exception {
        File f = new File(dir, "index.json"), order = new File(dir, "order");
        if (f.exists()) return Shelf.read(text(f));
        Shelf s = new Shelf();
        int number = 0;
        if (order.exists()) for (String l : text(order).split("\n")) if (!l.trim().isEmpty()) { // app 1.x had pages in one row
            Shelf.Note n = new Shelf.Note(Long.parseLong(l.trim()), "Page " + ++number);
            Page p = load(n.id);
            n.edited = p.edited;
            if (!p.strokes.isEmpty()) s.notes.add(n);
        }
        s.sort();
        return s;
    }

    private static String text(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        DataInputStream in = new DataInputStream(new FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return new String(b, "UTF-8");
    }

    /** A page file that cannot be read to its end is kept aside under another name. The lines before the damage stay. */
    Page load(long id) throws IOException {
        Page p = new Page(id);
        File f = new File(dir, "page-" + id);
        if (f.exists()) try { read(p, f); } catch (IOException e) {
            f.renameTo(new File(dir, "damaged-" + id));
            savePage(p);
        }
        return p;
    }

    private static void read(Page p, File f) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)));
        try {
            int version = in.readInt();
            if (version != 1 && version != 2) throw new IOException("Unknown format");
            p.edited = in.readLong();
            // Version 1 (app 1.0) names the number of lines, version 2 runs to the end of the file.
            for (int k = version == 1 ? in.readInt() : -1; k != 0; k--) {
                if (version == 2) {
                    in.mark(1);
                    if (in.read() < 0) break;
                    in.reset();
                    p.edited = Math.max(p.edited, in.readLong());
                }
                Stroke s = new Stroke(in.readInt());
                int n = in.readInt();
                if (n < 0 || n > f.length() / 12) throw new IOException("Bad length");
                s.pts = new float[Math.max(3, 3 * n)];
                s.n = n;
                for (int i = 0; i < 3 * n; i++) s.pts[i] = in.readFloat();
                for (int i = 0; i < n; i++) {
                    s.minX = Math.min(s.minX, s.pts[3 * i]); s.maxX = Math.max(s.maxX, s.pts[3 * i]);
                    s.minY = Math.min(s.minY, s.pts[3 * i + 1]); s.maxY = Math.max(s.maxY, s.pts[3 * i + 1]);
                    s.pad = Math.max(s.pad, s.pts[3 * i + 2] / 2 + 1);
                }
                p.strokes.add(s);
            }
        } finally { in.close(); }
    }

    /** Removed notes stay on the tablet as trash-<id>. */
    void trash(long id) { new File(dir, "page-" + id).renameTo(new File(dir, "trash-" + id)); }
}
