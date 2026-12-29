package ch.autoink;

import java.io.*;
import java.util.*;

/**
 * Claude's handwriting: text and formulas as single pen lines, like everything else on the paper.
 * Formulas stand between dollar signs in a small part of LaTeX. The letters come from res/raw/hand.txt.
 */
final class Hand {
    /** A piece of writing. The base line of its first row is y = 0. */
    static final class Box {
        float w, top, bottom;
        final ArrayList<float[]> lines = new ArrayList<float[]>();

        void put(Box b, float k, float x, float y) {
            for (float[] l : b.lines) {
                float[] m = new float[l.length];
                for (int i = 0; i < l.length; i += 2) { m[i] = k * l[i] + x; m[i + 1] = k * l[i + 1] + y; }
                lines.add(m);
            }
            top = Math.min(top, k * b.top + y);
            bottom = Math.max(bottom, k * b.bottom + y);
        }

        /** Puts it to the right of what is there. */
        void add(Box b) { put(b, 1, w, 0); w += b.w; }

        void line(float... xy) {
            lines.add(xy);
            for (int i = 1; i < xy.length; i += 2) { top = Math.min(top, xy[i]); bottom = Math.max(bottom, xy[i]); }
        }
    }

    static final float CAPITAL = 21, MIDDLE = -9; // in units of the letters

    private final HashMap<Integer, Box> letters = new HashMap<Integer, Box>();

    Hand(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        try {
            for (String s; (s = r.readLine()) != null; ) {
                String[] p = s.split(" ");
                Box b = new Box();
                b.w = Float.parseFloat(p[1]);
                for (int i = 2; i < p.length; i++) {
                    String[] n = p[i].split(",");
                    float[] l = new float[n.length];
                    for (int k = 0; k < l.length; k++) l[k] = Float.parseFloat(n[k]);
                    b.line(l);
                }
                letters.put(Integer.parseInt(p[0]), b);
            }
        } finally { r.close(); }
    }

    // ---- text

    /** Breaks the text into rows of at most this width. One row of a formula is never broken. */
    Box write(String text, float width, float pitch) {
        Box all = new Box(), row = new Box();
        float y = 0, below = 0, space = letters.get(32).w * 0.8f;
        boolean first = true;
        for (String part : text.trim().split("\n")) {
            ArrayList<Box> words = words(part);
            for (int i = 0; i <= words.size(); i++) {
                Box word = i < words.size() ? words.get(i) : null;
                if (word != null && (row.w == 0 || row.w + space + word.w <= width)) {
                    if (row.w > 0) row.w += space;
                    row.add(word);
                    continue;
                }
                if (!first) y += Math.max(pitch, below - Math.min(row.top, -CAPITAL) + 5);
                first = false;
                below = Math.max(0, row.bottom);
                all.put(row, 1, 0, y);
                all.w = Math.max(all.w, row.w);
                row = new Box();
                if (word != null) i--;
            }
        }
        all.top = Math.min(all.top, -CAPITAL);
        return all;
    }

    private ArrayList<Box> words(String s) {
        ArrayList<Box> out = new ArrayList<Box>();
        Box word = new Box();
        String[] parts = s.split("\\$+");
        for (int i = 0; i < parts.length; i++) {
            if (i % 2 == 1) { word.add(formula(parts[i])); continue; }
            String[] w = parts[i].split(" ", -1);
            for (int k = 0; k < w.length; k++) {
                if (k > 0 && word.w > 0) { out.add(word); word = new Box(); }
                // A formula without its dollar signs is still a formula.
                if (w[k].matches(".*[\\\\^_].*") && w[k].length() > 1) word.add(formula(w[k]));
                else plain(word, w[k]);
            }
        }
        if (word.w > 0) out.add(word);
        return out;
    }

    private void plain(Box to, String s) {
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            to.add(letter(c));
        }
    }

    private Box letter(int c) {
        Box b = letters.get(c);
        if (b != null) return b;
        String n = java.text.Normalizer.normalize(new String(Character.toChars(c)), java.text.Normalizer.Form.NFKD);
        if (n.length() == 1 && letters.containsKey((int) n.charAt(0))) { // small raised or lowered letters such as a square
            boolean low = c >= 0x2080 && c <= 0x209c, high = c == 0xb2 || c == 0xb3 || c == 0xb9 || (c >= 0x2070 && c < 0x2080);
            Box small = new Box(), full = letters.get((int) n.charAt(0));
            float k = low || high ? SMALL : 1;
            small.put(full, k, 0, low ? 6 : high ? -11 : 0);
            small.w = k * full.w;
            return small;
        }
        if (n.length() > 1 && letters.containsKey((int) n.charAt(0))) return letters.get((int) n.charAt(0));
        Box empty = new Box(); // a sign it cannot write
        empty.w = 14;
        empty.line(3, 0, 11, 0, 11, -14, 3, -14, 3, 0);
        return empty;
    }

    // ---- formulas

    private static final float SMALL = 0.68f;
    private static final HashMap<String, String> SIGNS = new HashMap<String, String>();
    static {
        String[] s = ("alpha α beta β gamma γ delta δ epsilon ε varepsilon ε zeta ζ eta η theta θ vartheta θ iota ι kappa κ lambda λ mu μ nu ν xi ξ pi π rho ρ "
                + "sigma σ tau τ upsilon υ phi φ varphi φ chi χ psi ψ omega ω Gamma Γ Delta Δ Theta Θ Lambda Λ Xi Ξ Pi Π Sigma Σ Phi Φ Psi Ψ Omega Ω "
                + "pm ± mp ∓ times × cdot · cdots ... ldots ... dots ... div ÷ le ≤ leq ≤ ge ≥ geq ≥ ne ≠ neq ≠ equiv ≡ approx ≈ sim ~ propto ∝ infty ∞ "
                + "degree ° circ ° in ∈ subset ⊂ supset ⊃ cup ∪ cap ∩ to → rightarrow → leftarrow ← uparrow ↑ downarrow ↓ Rightarrow ⇒ implies ⇒ iff ⇔ "
                + "Leftrightarrow ⇔ partial ∂ nabla ∇ int ∫ sum ∑ prod ∏ exists ∃ parallel ∥ perp ⊥ angle ∠ therefore ∴ ell ℓ hbar h Re Re Im Im "
                + "lvert | rvert | vert | mid | langle < rangle > lbrack [ rbrack ] lbrace { rbrace } ast * star * prime ' "
                + "{ { } } % % $ $ & & # # _ _ | ∥").split(" ");
        for (int i = 0; i < s.length; i += 2) SIGNS.put(s[i], s[i + 1]);
    }

    private String f; // the formula being read
    private int at;

    Box formula(String s) {
        f = s; at = 0;
        Box b = new Box();
        while (at < f.length()) {
            b.add(row());
            if (at < f.length()) at++; // a closing brace too many
        }
        return b;
    }

    private Box row() {
        Box out = new Box();
        while (at < f.length() && f.charAt(at) != '}' && !f.startsWith("\\right", at)) {
            char c = f.charAt(at);
            if (c == ' ' || c == '&') { at++; continue; }
            boolean tall = f.startsWith("\\int", at) || f.startsWith("\\sum", at) || f.startsWith("\\prod", at) || "∫∑∏".indexOf(c) >= 0;
            Box b = c == '^' || c == '_' ? new Box() : atom();
            if (tall) { Box big = new Box(); big.put(b, 1.35f, 0, 3); big.w = 1.35f * b.w; b = big; }
            Box up = null, low = null;
            while (at < f.length() && ("^_'".indexOf(f.charAt(at)) >= 0)) {
                char k = f.charAt(at++);
                if (k == '\'') { up = letter('\''); continue; }
                while (at < f.length() && f.charAt(at) == ' ') at++;
                Box script = at < f.length() ? atom() : new Box();
                if (k == '^') up = script; else low = script;
            }
            float w = b.w - (up != null || low != null ? 1.5f : 0), more = 0;
            if (up != null) { b = copy(b); b.put(up, SMALL, w, Math.min(-10, b.top + 9) - SMALL * Math.max(0, up.bottom)); more = SMALL * up.w; }
            if (low != null) { b = copy(b); b.put(low, SMALL, w, Math.max(6, b.bottom + 2)); more = Math.max(more, SMALL * low.w); }
            if (more > 0) b.w = w + more + 1;
            out.add(b);
        }
        return out;
    }

    private static Box copy(Box b) { Box c = new Box(); c.put(b, 1, 0, 0); c.w = b.w; return c; }

    private static Box wide(Box b, float by) { Box c = new Box(); c.put(b, 1, by, 0); c.w = b.w + 2 * by; return c; }

    private static Box gap(float w) { Box b = new Box(); b.w = w; return b; }

    /** One letter, one command with what belongs to it, or one group in braces. */
    private Box atom() {
        while (at < f.length() && f.charAt(at) == ' ') at++;
        if (at >= f.length()) return new Box();
        char c = f.charAt(at);
        if (c == '{') {
            at++;
            Box b = row();
            if (at < f.length() && f.charAt(at) == '}') at++;
            return b;
        }
        if (c != '\\') {
            int p = f.codePointAt(at);
            at += Character.charCount(p);
            return sign(p == '-' ? '−' : p);
        }
        int start = ++at;
        while (at < f.length() && Character.isLetter(f.charAt(at)) && f.charAt(at) < 128) at++;
        if (at == start && at < f.length()) at++;
        String name = f.substring(start, at);
        if (name.equals("frac") || name.equals("dfrac") || name.equals("tfrac")) return fraction(atom(), atom());
        if (name.equals("sqrt")) {
            Box n = null;
            if (at < f.length() && f.charAt(at) == '[') {
                int end = f.indexOf(']', at);
                if (end > 0) { String whole = f; int back = end + 1; n = formula(f.substring(at + 1, end)); f = whole; at = back; }
            }
            return root(atom(), n);
        }
        if (name.equals("left")) {
            Box l = delimiter(), in = row(), r = new Box();
            if (f.startsWith("\\right", at)) { at += 6; r = delimiter(); }
            Box out = new Box();
            out.add(stretch(l, in)); out.add(in); out.add(stretch(r, in));
            return out;
        }
        if (name.equals("text") || name.equals("mathrm") || name.equals("textrm") || name.equals("mathbf") || name.equals("operatorname") || name.equals("textbf")) {
            while (at < f.length() && f.charAt(at) == ' ') at++;
            if (at >= f.length() || f.charAt(at) != '{') return atom();
            int end = f.indexOf('}', at);
            if (end < 0) end = f.length();
            String inside = f.substring(at + 1, end);
            if (inside.indexOf('{') >= 0 || inside.indexOf('\\') >= 0 || inside.indexOf('_') >= 0) return atom();
            Box b = new Box();
            plain(b, inside);
            at = Math.min(f.length(), end + 1);
            return b;
        }
        if (name.equals("overline") || name.equals("bar") || name.equals("hat") || name.equals("vec") || name.equals("dot") || name.equals("tilde") || name.equals("underline")) {
            Box b = copy(atom());
            float t = b.top - 4, w = b.w;
            if (name.equals("hat")) b.line(w / 2 - 4, t, w / 2, t - 4, w / 2 + 4, t);
            else if (name.equals("vec")) { b.line(2, t, w - 1, t); b.line(w - 5, t - 3, w - 1, t, w - 5, t + 3); }
            else if (name.equals("dot")) b.line(w / 2, t, w / 2, t - 1);
            else if (name.equals("tilde")) b.line(w / 2 - 5, t, w / 2 - 2, t - 2, w / 2 + 2, t, w / 2 + 5, t - 2);
            else if (name.equals("underline")) b.line(1, b.bottom + 4, w - 1, b.bottom + 4);
            else b.line(2, t, w - 2, t);
            return b;
        }
        if (name.equals("quad") || name.equals("qquad")) return gap(name.length() == 4 ? 21 : 42);
        if (name.equals(",") || name.equals(";") || name.equals(":") || name.equals(" ")) return gap(6);
        if (name.equals("!") || name.equals("displaystyle") || name.equals("limits") || name.equals("\\") || name.equals("big") || name.equals("Big")) return new Box();
        String s = SIGNS.get(name);
        if (s != null && s.codePointCount(0, s.length()) == 1) return sign(s.codePointAt(0));
        Box b = new Box(); // sin, log, max and everything unknown by its name
        plain(b, s != null ? s : name);
        b.w += 3;
        return b;
    }

    private Box sign(int c) {
        Box b = letter(c);
        if ("=<>≤≥≠≈≡→←⇒⇔∝∈⊂⊃~".indexOf(c) >= 0) return wide(b, 4);
        if ("+−±∓×÷·∪∩∥⊥".indexOf(c) >= 0) return wide(b, 1.5f);
        return b;
    }

    private Box delimiter() {
        while (at < f.length() && f.charAt(at) == ' ') at++;
        if (at < f.length() && f.charAt(at) == '.') { at++; return new Box(); }
        return at < f.length() ? atom() : new Box();
    }

    /** Brackets as high as what they enclose. */
    private static Box stretch(Box b, Box in) {
        float have = b.bottom - b.top, need = in.bottom - in.top + 6;
        if (b.lines.isEmpty() || need <= have) return b;
        Box out = new Box();
        float k = need / have, y = in.top - 3 - k * b.top;
        for (float[] l : b.lines) {
            float[] m = l.clone();
            for (int i = 1; i < m.length; i += 2) m[i] = k * m[i] + y;
            out.line(m);
        }
        out.w = b.w;
        return out;
    }

    private static Box fraction(Box above, Box below) {
        Box b = new Box();
        float k = 0.85f, w = k * Math.max(above.w, below.w) + 6;
        b.put(above, k, (w - k * above.w) / 2 + 2, MIDDLE - 5 - k * above.bottom);
        b.put(below, k, (w - k * below.w) / 2 + 2, MIDDLE + 5 - k * below.top);
        b.line(2, MIDDLE, w + 2, MIDDLE);
        b.w = w + 4;
        return b;
    }

    private static Box root(Box in, Box n) {
        Box b = new Box();
        float t = in.top - 5, low = Math.max(0, in.bottom) + 1, x = n == null ? 0 : Math.max(0, 0.55f * n.w - 4);
        b.line(x + 1, low - 8, x + 4, low - 10, x + 8, low, x + 14, t, x + 16 + in.w, t);
        if (n != null) b.put(n, 0.55f, 0, low - 12);
        b.put(in, 1, x + 14, 0);
        b.w = x + 17 + in.w;
        return b;
    }
}
