package ch.autoink;

import java.util.*;
import org.json.*;

/** What notes there are: names, folders and the time of the last change. The ink itself is in Page. */
final class Shelf {
    static final class Note {
        final long id;
        String name, folder = ""; // "" is no folder
        long edited;
        boolean fresh; // just made, not yet named or written on by anybody
        Note(long id, String name) { this.id = id; this.name = name; this.edited = id; }
        /** The number of a note is the moment it was made. */
        long created() { return id; }
        String title() { return folder.isEmpty() ? name : folder + " / " + name; }
        Note copy() { Note n = new Note(id, name); n.folder = folder; n.edited = edited; return n; }
    }

    final ArrayList<Note> notes = new ArrayList<Note>();
    final ArrayList<String> folders = new ArrayList<String>();

    /** The note changed last comes first. */
    void sort() {
        Collections.sort(notes, new Comparator<Note>() { public int compare(Note a, Note b) { return Long.compare(b.edited, a.edited); } });
    }

    ArrayList<Note> in(String folder) { // null: all
        ArrayList<Note> l = new ArrayList<Note>();
        for (Note n : notes) if (folder == null || n.folder.equals(folder)) l.add(n);
        return l;
    }

    Note find(long id) {
        for (Note n : notes) if (n.id == id) return n;
        return null;
    }

    Note add(String name, String folder) {
        long id = System.currentTimeMillis();
        for (Note n : notes) id = Math.max(id, n.id + 1);
        Note n = new Note(id, name);
        n.fresh = true;
        n.folder = folder == null ? "" : folder;
        notes.add(0, n);
        return n;
    }

    void addFolder(String f) { if (!f.isEmpty() && !folders.contains(f)) folders.add(f); }

    /** Renames a folder. With an empty name the folder goes, and its notes stay without one. */
    void renameFolder(String from, String to) {
        int i = folders.indexOf(from);
        if (i < 0 || from.equals(to)) return;
        if (to.isEmpty() || folders.contains(to)) folders.remove(i); else folders.set(i, to);
        for (Note n : notes) if (n.folder.equals(from)) n.folder = to;
    }

    String write() throws JSONException {
        JSONArray l = new JSONArray();
        for (Note n : notes) l.put(new JSONObject().put("id", n.id).put("name", n.name).put("folder", n.folder).put("edited", n.edited));
        return new JSONObject().put("folders", new JSONArray(folders)).put("notes", l).toString(1);
    }

    static Shelf read(String text) throws JSONException {
        JSONObject o = new JSONObject(text);
        Shelf s = new Shelf();
        JSONArray f = o.getJSONArray("folders"), l = o.getJSONArray("notes");
        for (int i = 0; i < f.length(); i++) s.folders.add(f.getString(i));
        for (int i = 0; i < l.length(); i++) {
            JSONObject j = l.getJSONObject(i);
            Note n = new Note(j.getLong("id"), j.getString("name"));
            n.folder = j.getString("folder");
            n.edited = j.getLong("edited");
            s.notes.add(n);
        }
        s.sort();
        return s;
    }
}
