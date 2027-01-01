package pt.forja.builder

/**
 * Classes incluídas nas apps compiladas para testar no telemóvel. [SOURCE] envia os registos ao IDE, aplica código novo sem
 * reinstalar e ouve ordens; [DEBUG] para nos pontos de paragem e conta recomposições. Falam com `AppLogProvider`.
 */
object Registo {
    val SOURCE = """
package pt.forja.registo;

import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;

public final class Registo extends ContentProvider implements Runnable {
    private static final Uri IDE = Uri.parse("content://pt.forja.ide.registos");
    private static final Binder VIDA = new Binder();

    @Override public boolean onCreate() {
        Depurador.context = getContext();
        Bundle start = call(getContext(), "arranque", new Bundle());
        if (start != null) {
            Depurador.points(start.getString("pontos"));
            if (start.getString("pontos", "").length() > 0) Depurador.watch(getContext());
            int n = start.getInt("remendo");
            if (n > 0) try { patch(n); } catch (Throwable e) { send("linhas", "E Forja: o código novo não pôde ser aplicado: " + e); }
        }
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
        Thread o = new Thread(new Runnable() { @Override public void run() { orders(); } }, "forja-ordens");
        o.setDaemon(true);
        o.start();
        return true;
    }

    /** Põe o código novo à frente do que veio no APK. Só funciona antes de as classes da app serem usadas. */
    private void patch(int n) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 27) return;
        ByteBuffer[] dex = new ByteBuffer[n];
        for (int i = 0; i < n; i++) {
            InputStream s = getContext().getContentResolver().openInputStream(Uri.withAppendedPath(IDE, "remendo/" + i));
            ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int r;
            while ((r = s.read(buf)) > 0) b.write(buf, 0, r);
            s.close(); dex[i] = ByteBuffer.wrap(b.toByteArray());
        }
        ClassLoader app = getClass().getClassLoader();
        ClassLoader more = new dalvik.system.InMemoryDexClassLoader(dex, app);
        Field path = Class.forName("dalvik.system.BaseDexClassLoader").getDeclaredField("pathList"); path.setAccessible(true);
        Object to = path.get(app), from = path.get(more);
        Field list = to.getClass().getDeclaredField("dexElements"); list.setAccessible(true);
        Object a = list.get(from), b = list.get(to);
        Object all = Array.newInstance(a.getClass().getComponentType(), Array.getLength(a) + Array.getLength(b));
        System.arraycopy(a, 0, all, 0, Array.getLength(a)); System.arraycopy(b, 0, all, Array.getLength(a), Array.getLength(b));
        list.set(to, all);
    }

    /** Fica à espera do IDE: novos pontos de paragem ou recomeçar com código novo. */
    private void orders() {
        while (true) {
            Bundle b = new Bundle(); b.putBinder("vida", VIDA);
            Bundle r = call(getContext(), "espera", b);
            if (r == null) return;
            if (r.containsKey("pontos")) Depurador.points(r.getString("pontos"));
            if ("reiniciar".equals(r.getString("ordem"))) android.os.Process.killProcess(android.os.Process.myPid());
            if (!r.getBoolean("aceite")) return;
        }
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
        Bundle b = new Bundle(); b.putString("texto", text);
        Bundle r = call(getContext(), kind, b);
        return r != null && r.getBoolean("aceite");
    }

    /** Ligação instável: se o IDE fechar a meio, o Android não fecha também esta app. */
    static Bundle call(Context c, String kind, Bundle b) {
        ContentProviderClient p = null;
        try {
            p = c.getContentResolver().acquireUnstableContentProviderClient(IDE);
            return p == null ? null : p.call(kind, null, b);
        } catch (Throwable e) {
            return null;
        } finally {
            if (p != null) p.release();
        }
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
"""

    val DEBUG = """
package pt.forja.registo;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.MessageQueue;
import android.view.MotionEvent;
import android.view.Window;
import java.util.HashMap;
import java.util.Map;

/** As chamadas a esta classe são postas no código compilado por pt.forja.builder.Instrument. */
public final class Depurador {
    static Context context;
    private static final class Points { final String[] files; final int[] lines; Points(String[] f, int[] l) { files = f; lines = l; } }
    private static volatile Points points = new Points(new String[0], new int[0]);
    private static volatile boolean on;
    /** 0 continua, 1 entra, 2 passa à linha seguinte, 3 sai da função. */
    private static volatile int step;
    private static volatile Thread thread, busy;
    private static volatile int depth;
    private static final Object ONE = new Object();

    static void points(String s) {
        if (s == null) return;
        String[] l = s.isEmpty() ? new String[0] : s.split(",");
        String[] f = new String[l.length]; int[] n = new int[l.length];
        for (int i = 0; i < l.length; i++) { int k = l[i].lastIndexOf(':'); f[i] = l[i].substring(0, k); n[i] = Integer.parseInt(l[i].substring(k + 1)); }
        points = new Points(f, n);
        on = l.length > 0 || step != 0;
    }

    /** Chamado em cada linha: tem de ser rápido quando não há nada para fazer. */
    public static boolean para(String file, int line) {
        if (!on) return false;
        Thread t = Thread.currentThread();
        if (t == busy) return false;
        if (step != 0 && t == thread) { if (step == 1) return true; int d = new Throwable().getStackTrace().length; if (step == 2 ? d <= depth : d < depth) return true; }
        Points p = points;
        for (int i = 0; i < p.lines.length; i++) if (p.lines[i] == line && p.files[i].equals(file)) return true;
        return false;
    }

    public static void parou(String file, int line, String names, Object[] values) {
        Thread t = Thread.currentThread();
        if (t == busy) return;
        synchronized (ONE) {
            busy = t;
            try {
                StackTraceElement[] st = new Throwable().getStackTrace();
                StringBuilder vars = new StringBuilder(), stack = new StringBuilder();
                String[] n = names.isEmpty() ? new String[0] : names.split(",");
                for (int i = 0; i < n.length; i++) vars.append(n[i]).append('\t').append(type(values[i])).append('\t').append(text(values[i])).append('\n');
                for (int i = 1; i < st.length && i < 40; i++) stack.append(st[i]).append('\n');
                Bundle b = new Bundle();
                b.putString("ficheiro", file); b.putInt("linha", line); b.putString("variaveis", vars.toString()); b.putString("pilha", stack.toString()); b.putString("fio", t.getName());
                if (step == 0) try { context.startActivity(context.getPackageManager().getLaunchIntentForPackage("pt.forja.ide").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) { }
                Bundle r = Looper.myLooper() == Looper.getMainLooper() ? waitAlive(b) : Registo.call(context, "parou", b);
                String o = r == null ? "" : r.getString("ordem", "");
                step = o.equals("entrar") ? 1 : o.equals("seguinte") ? 2 : o.equals("sair") ? 3 : 0;
                thread = t; depth = st.length;
                if (r == null) { points("" ); step = 0; on = false; } else points(r.getString("pontos"));
            } finally { busy = null; }
        }
    }
    /**
     * Parar o fio principal mais de 5 segundos faz o Android fechar a app. Enquanto espera, continua a receber do sistema o que
     * chega à fila, para este saber que a app está viva, mas guarda tudo para tratar depois, pela mesma ordem.
     */
    private static Bundle waitAlive(final Bundle b) {
        final Bundle[] out = new Bundle[1];
        final Handler h = new Handler(Looper.getMainLooper());
        java.util.ArrayList<Message> kept = new java.util.ArrayList<Message>();
        java.lang.reflect.Method next;
        try { next = MessageQueue.class.getDeclaredMethod("next"); next.setAccessible(true); } catch (Throwable e) { return Registo.call(context, "parou", b); }
        final Object done = new Object();
        Thread t = new Thread(new Runnable() { @Override public void run() {
            out[0] = Registo.call(context, "parou", b);
            Message m = Message.obtain(h); m.obj = done; m.setAsynchronous(true); h.sendMessageAtFrontOfQueue(m);
        } }, "forja-paragem");
        t.start();
        try {
            while (true) {
                Message m = (Message) next.invoke(Looper.myQueue());
                if (m == null || m.obj == done) break;
                Message c = Message.obtain(m); c.setAsynchronous(m.isAsynchronous()); kept.add(c);
            }
        } catch (Throwable e) { }
        try { t.join(); } catch (InterruptedException e) { }
        for (int i = kept.size() - 1; i >= 0; i--) { Message m = kept.get(i); Handler g = m.getTarget(); if (g != null) g.sendMessageAtFrontOfQueue(m); }
        return out[0];
    }

    /** Um toque só conta como tratado quando a app acaba de o tratar; a depurar, fica tratado logo e é processado a seguir. */
    static void watch(Context c) {
        if (!(c.getApplicationContext() instanceof Application)) return;
        ((Application) c.getApplicationContext()).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) {
                final Window.Callback own = a.getWindow().getCallback();
                if (own == null || java.lang.reflect.Proxy.isProxyClass(own.getClass())) return;
                final Handler h = new Handler(Looper.getMainLooper());
                a.getWindow().setCallback((Window.Callback) java.lang.reflect.Proxy.newProxyInstance(Window.Callback.class.getClassLoader(), new Class[]{Window.Callback.class}, new java.lang.reflect.InvocationHandler() {
                    @Override public Object invoke(Object p, java.lang.reflect.Method m, Object[] v) throws Throwable {
                        if (on && m.getName().equals("dispatchTouchEvent")) {
                            final MotionEvent e = MotionEvent.obtain((MotionEvent) v[0]);
                            h.post(new Runnable() { @Override public void run() { own.dispatchTouchEvent(e); e.recycle(); } });
                            return true;
                        }
                        try { return m.invoke(own, v); } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                    }
                }));
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    private static String type(Object v) { if (v == null) return ""; String n = v.getClass().getName(); return n.substring(n.lastIndexOf('.') + 1); }
    private static String text(Object v) {
        String s;
        try { s = v instanceof Object[] ? java.util.Arrays.deepToString((Object[]) v) : v instanceof int[] ? java.util.Arrays.toString((int[]) v) : v instanceof CharSequence ? "\"" + v + "\"" : String.valueOf(v); } catch (Throwable e) { s = "(" + e + ")"; }
        if (s.length() > 400) s = s.substring(0, 400) + "…";
        return s.replace('\n', ' ').replace('\t', ' ');
    }

    // ---- recomposições ----

    private static final HashMap<String, int[]> counts = new HashMap<String, int[]>();
    private static Handler handler;
    /** [composta] passa a contar quando a função corre; o Compose avisa se afinal a saltou. */
    public static void compor(String name) { count(name, 0); }
    public static void saltar(String name) { count(name, 1); }
    private static void count(String name, int i) {
        synchronized (counts) {
            int[] c = counts.get(name); if (c == null) counts.put(name, c = new int[2]);
            c[i]++;
            if (handler == null) { HandlerThread h = new HandlerThread("forja-contagem"); h.start(); handler = new Handler(h.getLooper()); }
            if (!handler.hasMessages(1)) { android.os.Message m = android.os.Message.obtain(handler, new Runnable() { @Override public void run() { report(); } }); m.what = 1; handler.sendMessageDelayed(m, 500); }
        }
    }
    private static void report() {
        StringBuilder s = new StringBuilder();
        synchronized (counts) { for (Map.Entry<String, int[]> e : counts.entrySet()) s.append(e.getKey()).append('\t').append(e.getValue()[0] - e.getValue()[1]).append('\t').append(e.getValue()[1]).append('\n'); }
        Bundle b = new Bundle(); b.putString("texto", s.toString());
        Registo.call(context, "recomposicoes", b);
    }
}
"""
}
