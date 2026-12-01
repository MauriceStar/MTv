package com.globaltv.app;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Bounded, read-only AutoPilot health scan. It never edits playlists or playback state.
 * A run checks at most 8 playlist endpoints, one XMLTV endpoint and 3 cached stream URLs.
 */
public final class AutoPilotWorker extends Worker {
    private static final int MAX_SOURCES_PER_RUN = 8;
    private static final int MAX_STREAM_SAMPLES = 3;
    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int READ_TIMEOUT_MS = 3500;

    public AutoPilotWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull @Override public Result doWork() {
        Context context = getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        boolean manualRun = getInputData().getBoolean("manual_run", false);
        if (!prefs.getBoolean("autopilot_enabled", false) && !manualRun) return Result.success();

        List<String> sources = new ArrayList<>();
        Set<String> configured = prefs.getStringSet("m3u_sources", Collections.emptySet());
        if (configured != null) for (String value : configured) {
            if (isHttp(value)) sources.add(value.trim());
        }
        Collections.sort(sources);
        int cursor = sources.isEmpty() ? 0 : Math.floorMod(prefs.getInt("autopilot_source_cursor", 0), sources.size());
        int sourceCount = Math.min(MAX_SOURCES_PER_RUN, sources.size());
        int sourceOk = 0;
        List<String> details = new ArrayList<>();
        for (int i = 0; i < sourceCount && !isStopped(); i++) {
            String address = sources.get((cursor + i) % sources.size());
            Probe result = probe(address);
            if (result.ok) sourceOk++;
            details.add("Playlist " + safeHost(address) + " : " + result.label);
        }
        if (!sources.isEmpty()) prefs.edit().putInt("autopilot_source_cursor",
            (cursor + sourceCount) % sources.size()).apply();

        int streamChecked = 0;
        int streamOk = 0;
        if (!isStopped() && "auto".equals(prefs.getString("autopilot_mode", "assist"))) {
            try {
                CatalogDao dao = CatalogDatabase.getInstance(context).catalogDao();
                int catalogSize = dao.count();
                if (catalogSize > 0) {
                    int offset = Math.floorMod(prefs.getInt("autopilot_stream_cursor", 0), catalogSize);
                    List<CatalogEntryEntity> sample = dao.page(120, offset);
                    if (sample.isEmpty() && offset != 0) {
                        offset = 0;
                        sample = dao.page(120, 0);
                    }
                    // Rotate through catalog pages so long runs gradually cover the full catalogue.
                    int step = Math.max(1, sample.size() / MAX_STREAM_SAMPLES);
                    for (int i = 0; i < sample.size() && streamChecked < MAX_STREAM_SAMPLES && !isStopped(); i += step) {
                        CatalogEntryEntity entry = sample.get(i);
                        if (entry == null || !isHttp(entry.url)) continue;
                        Probe result = probe(entry.url);
                        streamChecked++;
                        if (result.ok) streamOk++;
                    }
                    prefs.edit().putInt("autopilot_stream_cursor",
                        (offset + Math.max(1, sample.size())) % catalogSize).apply();
                }
            } catch (Exception error) {
                details.add("Échantillon de chaînes : base locale indisponible");
            }
        }

        String epgUrl = prefs.getString("epg_url", "");
        String epgStatus = "Non configuré";
        if (isHttp(epgUrl) && !isStopped()) {
            Probe epg = probe(epgUrl);
            epgStatus = epg.label;
            details.add("Guide XMLTV " + safeHost(epgUrl) + " : " + epg.label);
        }

        int usedMb = (int) ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L));
        int maxMb = (int) (Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        String report = String.format(Locale.getDefault(),
            "%d/%d playlist(s) accessibles • %d/%d flux échantillonnés accessibles • XMLTV : %s • mémoire Java : %d/%d Mo",
            sourceOk, sourceCount, streamOk, streamChecked, epgStatus, usedMb, maxMb);
        StringBuilder detailText = new StringBuilder();
        for (String line : details) {
            if (detailText.length() > 0) detailText.append('\n');
            detailText.append(line);
        }
        long now = System.currentTimeMillis();
        String oldHistory = prefs.getString("autopilot_history", "");
        String history = now + " | " + report + (oldHistory.isEmpty() ? "" : "\n" + oldHistory);
        String[] historyLines = history.split("\n");
        StringBuilder boundedHistory = new StringBuilder();
        for (int i = 0; i < historyLines.length && i < 5; i++) {
            if (i > 0) boundedHistory.append('\n');
            boundedHistory.append(historyLines[i]);
        }
        prefs.edit()
            .putLong("autopilot_last_check", now)
            .putString("autopilot_last_report", report)
            .putString("autopilot_last_details", detailText.toString())
            .putInt("autopilot_last_checked", sourceCount)
            .putInt("autopilot_last_available", sourceOk)
            .putInt("autopilot_last_stream_checked", streamChecked)
            .putInt("autopilot_last_stream_available", streamOk)
            .putString("autopilot_last_epg_status", epgStatus)
            .putInt("autopilot_last_memory_used_mb", usedMb)
            .putInt("autopilot_last_memory_max_mb", maxMb)
            .putString("autopilot_history", boundedHistory.toString())
            .apply();
        return isStopped() ? Result.retry() : Result.success();
    }

    private static boolean isHttp(String value) {
        return value != null && (value.startsWith("https://") || value.startsWith("http://"));
    }

    private static String safeHost(String address) {
        try { return new URL(address).getHost(); }
        catch (Exception ignored) { return "source"; }
    }

    private static Probe probe(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Range", "bytes=0-0");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "MTv-AutoPilot/2.0");
            int code = connection.getResponseCode();
            if (code >= 200 && code < 400) {
                InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                if (stream != null) {
                    try { stream.read(); } finally { stream.close(); }
                }
            }
            return new Probe(code >= 200 && code < 400, "HTTP " + code);
        } catch (Exception error) {
            String reason = error.getClass().getSimpleName();
            return new Probe(false, reason);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static final class Probe {
        final boolean ok;
        final String label;
        Probe(boolean ok, String label) { this.ok = ok; this.label = label; }
    }
}
