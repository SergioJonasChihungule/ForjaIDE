package pt.forja.builder

/** Classe incluída nas apps compiladas no telemóvel. Envia os registos da própria app para o IDE, se estiver aberto. */
object Registo {
    val SOURCE = """
package pt.forja.registo;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;

public final class Registo extends ContentProvider implements Runnable {
    private static final Uri IDE = Uri.parse("content://pt.forja.ide.registos");

    @Override public boolean onCreate() {
        final Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                StringWriter w = new StringWriter();
                e.printStackTrace(new PrintWriter(w));
                send("falha", w.toString());
                if (before != null) before.uncaughtException(t, e);
            }
        });
        Thread t = new Thread(this, "forja-registo");
        t.setDaemon(true);
        t.start();
        return true;
    }

    @Override public void run() {
        Process p = null;
        try {
            if (!send("inicio", "")) return;
            p = new ProcessBuilder("logcat", "-v", "threadtime", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder b = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) {
                b.append(l).append('\n');
                if (!r.ready() || b.length() > 30000) {
                    if (!send("linhas", b.toString())) return;
                    b.setLength(0);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (p != null) p.destroy();
        }
    }

    private boolean send(String kind, String text) {
        try {
            Bundle b = new Bundle();
            b.putString("texto", text);
            Bundle r = getContext().getContentResolver().call(IDE, kind, null, b);
            return r != null && r.getBoolean("aceite");
        } catch (Throwable e) {
            return false;
        }
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
"""
}
