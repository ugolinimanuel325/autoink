package ch.autoink;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/** Asks the person's own Google script for new answers of Claude. The script and its text are in the folder answers. */
final class Mailbox {
    static String only = "https://script.google.com/"; // no other place is ever asked

    static final class Letter { String id, text; long time; }

    static final class Post { long now; final ArrayList<Letter> letters = new ArrayList<Letter>(); }

    /** The address of the script inside any text, or null. */
    static String address(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https://script\\.google\\.com/[A-Za-z0-9_./-]*macros/[A-Za-z0-9_./-]*s/[A-Za-z0-9_-]{20,}/exec").matcher(text);
        return m.find() ? m.group() : null;
    }

    static Post ask(String address, long since) throws Exception {
        if (!address.startsWith(only)) throw new IOException("this is not the address of a Google script");
        HttpURLConnection h = (HttpURLConnection) new URL(address + "?since=" + since).openConnection(); // Google sends us on once, Java follows
        h.setConnectTimeout(10000);
        h.setReadTimeout(30000);
        h.setUseCaches(false);
        try {
            int code = h.getResponseCode();
            if (code == 401 || code == 403) throw new IOException(CLOSED);
            if (code != 200) throw new IOException("Google answered " + code);
            InputStream in = h.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) {
                o.write(b, 0, n);
                if (o.size() > 8000000) throw new IOException("the answer is too large");
            }
            String text = new String(o.toByteArray(), "UTF-8").trim();
            if (!text.startsWith("{")) throw new IOException(h.getURL().getHost().startsWith("accounts.") || text.contains("accounts.google.com") ? CLOSED : "the script did not work");
            JSONObject j = new JSONObject(text);
            if (j.optInt("autoink") != 1) throw new IOException("this is another script");
            Post p = new Post();
            p.now = j.getLong("now");
            JSONArray l = j.getJSONArray("answers");
            for (int i = 0; i < l.length(); i++) {
                Letter x = new Letter();
                x.id = l.getJSONObject(i).getString("id");
                x.time = l.getJSONObject(i).getLong("time");
                x.text = l.getJSONObject(i).getString("text");
                p.letters.add(x);
            }
            return p;
        } finally { h.disconnect(); }
    }

    private static final String CLOSED = "the script asks for a sign-in. In its deployment, \"Who has access\" must be \"Anyone\"";
}
