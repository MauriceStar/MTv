package com.globaltv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Debug;
import android.os.SystemClock;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Lightweight local performance telemetry; never stores stream URLs or credentials. */
public final class PerformanceDiagnostics {
    private static final String PREFS = "MainActivity";
    private static final String EVENTS = "smart_repair_performance_events";
    private static final int MAX_EVENTS = 20;
    private static volatile long lastMemorySampleAt;
    private PerformanceDiagnostics() { }

    public static void record(Context context, String operation, long durationMs, int queueDepth) {
        if (context == null || (durationMs < 120L && queueDepth < 3)) return;
        Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = operation == null ? "operation" : operation.replaceAll("[^A-Za-z0-9_]", "_");
        if (key.length() > 48) key = key.substring(0, 48);
        long pssMb = -1L;
        synchronized (PerformanceDiagnostics.class) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastMemorySampleAt >= 30000L) {
                lastMemorySampleAt = now;
                try { pssMb = Debug.getPss() / 1024L; } catch (RuntimeException ignored) { }
            }
        }
        String timestamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String event = timestamp + " • " + operation + " • " + durationMs + " ms • file IO " + Math.max(0, queueDepth)
            + (pssMb >= 0 ? " • PSS " + pssMb + " Mo" : "");
        ArrayList<String> events = new ArrayList<>();
        String old = prefs.getString(EVENTS, "");
        if (old != null && !old.isEmpty()) {
            for (String line : old.split("\\n")) if (!line.trim().isEmpty()) events.add(line);
        }
        events.add(0, event);
        while (events.size() > MAX_EVENTS) events.remove(events.size() - 1);
        StringBuilder joined = new StringBuilder();
        for (String line : events) { if (joined.length() > 0) joined.append('\n'); joined.append(line); }
        long previousMax = prefs.getLong("perf_max_" + key, 0L);
        SharedPreferences.Editor edit = prefs.edit()
            .putInt("perf_count_" + key, prefs.getInt("perf_count_" + key, 0) + 1)
            .putLong("perf_last_" + key, durationMs)
            .putLong("perf_max_" + key, Math.max(previousMax, durationMs))
            .putString(EVENTS, joined.toString())
            .putLong("smart_repair_perf_last_at", System.currentTimeMillis());
        if (pssMb >= 0) edit.putLong("smart_repair_perf_last_pss_mb", pssMb);
        edit.apply();
        android.util.Log.w("MTv-Performance", event);
    }

    public static void recordMemoryPressure(Context context, int trimLevel) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("smart_repair_perf_last_trim_level", trimLevel)
            .putLong("smart_repair_perf_last_trim_at", System.currentTimeMillis()).apply();
    }

    public static String buildReport(Context context) {
        if (context == null) return "Diagnostic de performance indisponible.";
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        StringBuilder out = new StringBuilder("PERFORMANCES • MESURES LOCALES\n");
        out.append("PSS du dernier échantillon : ").append(prefs.getLong("smart_repair_perf_last_pss_mb", 0L)).append(" Mo\n");
        out.append("Dernier niveau de pression mémoire Android : ").append(prefs.getInt("smart_repair_perf_last_trim_level", 0)).append("\n");
        out.append("Ralentissements mesurés (20 derniers maximum) :\n");
        String events = prefs.getString(EVENTS, "");
        out.append(events == null || events.isEmpty() ? "Aucun dépassement de seuil mesuré." : events);
        out.append("\n\nSeuils : opération ≥ 120 ms ou file IO ≥ 3 tâches.");
        out.append("\nDiagnostic local uniquement ; aucune URL de flux ni donnée personnelle n'est collectée.");
        return out.toString();
    }
}
