package ch.autoink;

import java.util.ArrayList;

final class Page {
    static final float W = 595, H = 842; // one A4 sheet; a page grows downwards past H without a limit
    final long id;
    long edited;
    static final float NEW = -1e6f;
    float height = H, viewTop = NEW; // how far it reaches now, and where it was last looked at
    ArrayList<Stroke> strokes = new ArrayList<Stroke>();
    // Undo keeps whole stroke lists; the strokes themselves are shared, so this is cheap.
    final ArrayList<ArrayList<Stroke>> undo = new ArrayList<ArrayList<Stroke>>(), redo = new ArrayList<ArrayList<Stroke>>();

    Page(long id) { this.id = id; }

    /** Always leaves most of a sheet free below the last line. Never shrinks while the page is open. */
    void grow() { for (Stroke s : strokes) height = Math.max(height, s.maxY + 600); }

    void change(ArrayList<Stroke> next) {
        undo.add(strokes);
        if (undo.size() > 100) undo.remove(0);
        redo.clear();
        strokes = next;
        edited = System.currentTimeMillis();
    }

    boolean step(ArrayList<ArrayList<Stroke>> from, ArrayList<ArrayList<Stroke>> to) {
        if (from.isEmpty()) return false;
        to.add(strokes);
        strokes = from.remove(from.size() - 1);
        edited = System.currentTimeMillis();
        return true;
    }

    /** A copy that a background thread can read while writing goes on. */
    Page snapshot() {
        Page p = new Page(id);
        p.edited = edited;
        p.strokes = new ArrayList<Stroke>(strokes);
        return p;
    }
}
