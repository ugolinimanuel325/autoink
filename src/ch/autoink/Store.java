package ch.autoink;

import java.io.*;
import java.util.*;

/** Pages on the tablet's own storage: one file per page, plus the page order. Each file is replaced in one step. */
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

    void saveOrder(List<Long> ids) throws IOException {
        StringBuilder s = new StringBuilder();
        for (long id : ids) s.append(id).append('\n');
        write("order", s.toString().getBytes("UTF-8"));
    }

    /** A page file that cannot be read to its end is kept aside under another name. The lines before the damage stay. */
    ArrayList<Page> load() throws IOException {
        ArrayList<Page> out = new ArrayList<Page>();
        File order = new File(dir, "order");
        if (!order.exists()) return out;
        BufferedReader r = new BufferedReader(new FileReader(order));
        try {
            for (String l; (l = r.readLine()) != null; ) {
                Page p = new Page(Long.parseLong(l.trim()));
                File f = new File(dir, "page-" + p.id);
                if (f.exists()) {
                    try { read(p, f); } catch (IOException e) {
                        f.renameTo(new File(dir, "damaged-" + p.id));
                        savePage(p);
                    }
                }
                out.add(p);
            }
        } finally { r.close(); }
        return out;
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
                }
                p.strokes.add(s);
            }
        } finally { in.close(); }
    }

    /** Removed pages stay on the tablet as trash-<id>. */
    void trash(long id) { new File(dir, "page-" + id).renameTo(new File(dir, "trash-" + id)); }
}
