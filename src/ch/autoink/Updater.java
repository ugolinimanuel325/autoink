package ch.autoink;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Finds a new version in the app's public GitHub repository and hands it to Android's own installer.
 * Android accepts it only if it is signed with the same key as the installed app.
 */
final class Updater {
    static String home = "https://raw.githubusercontent.com/ugolinimanuel325/autoink/main/release/";

    /** The file latest.txt: version code, version name, SHA-256 of the APK, then what is new, one per line. */
    static final class Release {
        int code;
        String name, sha, news;
    }

    static Release latest() throws Exception {
        String[] l = new String(get("latest.txt", 10000), "UTF-8").trim().split("\r?\n", 4);
        if (l.length < 3) throw new IOException("latest.txt is incomplete");
        Release r = new Release();
        r.code = Integer.parseInt(l[0].trim());
        r.name = l[1].trim();
        r.sha = l[2].trim();
        r.news = l.length > 3 ? l[3].trim() : "";
        return r;
    }

    static int installed(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    static String version(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** Downloads, checks the content and opens Android's question "Update this app?". */
    static void install(Context c, Release r) throws Exception {
        byte[] apk = get("AutoInk-" + r.code + ".apk", 50000000);
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(apk)) hex.append(String.format("%02x", b));
        if (!hex.toString().equalsIgnoreCase(r.sha)) throw new IOException("the download is damaged, try again");
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        int id = installer.createSession(p);
        PackageInstaller.Session s = installer.openSession(id);
        try {
            OutputStream o = s.openWrite("AutoInk", 0, apk.length);
            try { o.write(apk); s.fsync(o); } finally { o.close(); }
            int mutable = Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0; // PendingIntent.FLAG_MUTABLE: the installer adds its answer
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Answer.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | mutable).getIntentSender());
        } finally { s.close(); }
    }

    /** From Android 8 on, each app needs the user's permission once before it may install anything. */
    static boolean allowed(Context c) {
        try { return (Boolean) c.getPackageManager().getClass().getMethod("canRequestPackageInstalls").invoke(c.getPackageManager()); }
        catch (Exception e) { return true; } // then the installer itself asks
    }

    static Intent allow(Context c) {
        return new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + c.getPackageName()));
    }

    private static byte[] get(String file, int most) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(home + file).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setUseCaches(false);
        try {
            if (h.getResponseCode() != 200) throw new IOException("GitHub answered " + h.getResponseCode());
            InputStream in = h.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) {
                o.write(b, 0, n);
                if (o.size() > most) throw new IOException("the file is too large");
            }
            return o.toByteArray();
        } finally { h.disconnect(); }
    }

    /** What the installer reports back. */
    public static final class Answer extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                String why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                android.widget.Toast.makeText(c, "The update was not installed. If Samsung's Auto Blocker is on, turn it off and try again."
                        + (why == null ? "" : "\n" + why), android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }
}
