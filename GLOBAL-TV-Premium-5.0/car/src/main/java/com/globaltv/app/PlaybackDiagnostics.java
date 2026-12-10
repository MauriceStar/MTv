package com.globaltv.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Small, privacy-conscious playback diagnostic history.
 * Stores only error category, numeric code, host and exception type; never a full URL.
 */
public final class PlaybackDiagnostics {
    private static final String PREFS = "MainActivity";
    private static final String EVENTS = "smart_repair_recent_events";
    private static final int MAX_EVENTS = 12;

    private PlaybackDiagnostics() { }

    public static void record(Context context, int code, String host, String exceptionType) {
        record(context, code, host, exceptionType, "");
    }

    public static void record(Context context, int code, String host, String exceptionType, String detail) {
        if (context == null) return;
        SharedPreferences prefs = context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String category = categoryFor(code);
        String safeHost = clean(host, 80);
        String safeType = clean(exceptionType, 80);
        String safeDetail = clean(detail, 120);
        String timestamp = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
            .format(new Date());
        String event = timestamp + " • " + category + " • code " + code
            + " • " + (safeHost.isEmpty() ? "hôte inconnu" : safeHost)
            + " • " + (safeType.isEmpty() ? "erreur inconnue" : safeType)
            + (safeDetail.isEmpty() ? "" : " • " + safeDetail);

        ArrayList<String> events = new ArrayList<>();
        String previous = prefs.getString(EVENTS, "");
        if (previous != null && !previous.isEmpty()) {
            for (String line : previous.split("\n")) {
                if (!line.trim().isEmpty()) events.add(line);
            }
        }
        events.add(0, event);
        while (events.size() > MAX_EVENTS) events.remove(events.size() - 1);

        StringBuilder joined = new StringBuilder();
        for (String line : events) {
            if (joined.length() > 0) joined.append('\n');
            joined.append(line);
        }
        SharedPreferences.Editor edit = prefs.edit()
            .putString(EVENTS, joined.toString())
            .putString("smart_repair_last_category", category)
            .putString("smart_repair_last_event", event)
            .putString("smart_repair_last_error_detail", safeDetail)
            .putLong("smart_repair_last_at", System.currentTimeMillis());
        String countKey = "smart_repair_count_" + category.toLowerCase(Locale.ROOT)
            .replace(' ', '_').replace('/', '_');
        edit.putInt(countKey, prefs.getInt(countKey, 0) + 1).apply();
    }

    /** Captures the active codec context at the exact moment a video codec fails. */
    public static void recordCodecFailure(Context context, String errorType) {
        if (context == null) return;
        SharedPreferences prefs = context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit()
            .putString("smart_repair_last_codec_error_type", clean(errorType, 80))
            .putString("smart_repair_last_codec_error_decoder", clean(prefs.getString("smart_repair_last_video_decoder", "Non détecté"), 100))
            .putString("smart_repair_last_codec_error_format", clean(prefs.getString("smart_repair_last_video_format", "Non détecté"), 100))
            .putLong("smart_repair_last_codec_error_at", System.currentTimeMillis())
            .apply();
    }

    public static String categoryFor(int code) {
        if (code >= 2000 && code < 3000) return "RÉSEAU";
        if (code >= 3000 && code < 4000) return "FORMAT / CONTENEUR";
        if (code >= 4000 && code < 5000) return "DÉCODEUR";
        if (code < 0) return "INITIALISATION";
        return "LECTURE";
    }

    public static String buildReport(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long lastAt = prefs.getLong("smart_repair_last_at", 0L);
        if (lastAt == 0L) {
            StringBuilder emptyReport = new StringBuilder("Aucun incident de lecture enregistré pour le moment.\n\n")
                .append("Smart Repair observe les erreurs sans modifier les playlists, favoris, profils, historiques ou reprises.")
                .append("\n\nFermetures anormales détectées : ").append(prefs.getInt("crash_guard_total", 0))
                .append(" • relances après incident : ").append(prefs.getInt("crash_guard_recoveries", 0)).append('\n')
                .append("Dernière exception : ").append(prefs.getString("crash_guard_last_type", "Aucune connue"))
                .append(" • thread : ").append(prefs.getString("crash_guard_last_thread", "inconnu")).append('\n')
                .append("Dernier point signalé : ").append(prefs.getString("crash_guard_last_frame", "Non disponible")).append('\n')
                .append("Récupération en attente : ").append(prefs.getBoolean("crash_guard_pending", false) ? "oui" : "non")
                .append(" • mode prudent : ").append(prefs.getBoolean("crash_guard_safe_mode", false) ? "actif" : "inactif").append('\n')
                .append("Note : un arrêt forcé par Android ou une pression mémoire système peut ne pas déclencher l’exception Java.");
            return emptyReport.toString();
        }
        String when = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
            .format(new Date(lastAt));
        StringBuilder report = new StringBuilder();
        report.append("Dernier incident : ").append(when).append('\n');
        report.append("Catégorie : ").append(prefs.getString("smart_repair_last_category", "Inconnue")).append('\n');
        String errorDetail=prefs.getString("smart_repair_last_error_detail","");
        if(errorDetail!=null&&!errorDetail.isEmpty())report.append("Détail technique : ").append(errorDetail).append('\n');
        report.append("Appareil : ").append(prefs.getString("smart_repair_device", "Non renseigné")).append('\n');
        report.append("Carte / matériel : ").append(prefs.getString("smart_repair_device_hardware", "Non renseigné")).append('\n');
        report.append("ABI processeur : ").append(prefs.getString("smart_repair_device_abis", "Non renseignées")).append('\n');
        report.append("Mode Android TV : ").append(prefs.getBoolean("smart_repair_is_tv", false) ? "oui" : "non / non détecté").append('\n');
        report.append("RAM disponible au dernier diagnostic : ").append(prefs.getLong("smart_repair_available_ram_mb", 0L)).append(" Mo / ")
            .append(prefs.getLong("smart_repair_total_ram_mb", 0L)).append(" Mo").append('\n');
        report.append("Dernier décodeur vidéo : ").append(prefs.getString("smart_repair_last_video_decoder", "Non détecté")).append(" (").append(prefs.getString("smart_repair_last_decoder_kind", "type inconnu")).append(") • initialisation ")
            .append(prefs.getLong("smart_repair_last_decoder_init_ms", 0L)).append(" ms").append('\n');
        report.append("Format vidéo observé : ").append(prefs.getString("smart_repair_last_video_format", "Non détecté")).append('\n');
        long networkAt=prefs.getLong("smart_repair_last_network_load_at",0L);
        if(networkAt>0L){
            report.append("Dernier chargement réseau : ").append(prefs.getString("smart_repair_last_network_result","inconnu"))
                .append(" • hôte : ").append(prefs.getString("smart_repair_last_network_host","inconnu"))
                .append(" • durée : ").append(prefs.getLong("smart_repair_last_network_load_ms",0L)).append(" ms")
                .append(" • données : ").append(prefs.getLong("smart_repair_last_network_bytes",0L)).append(" octets")
                .append(" • type Media3 : ").append(prefs.getInt("smart_repair_last_network_data_type",0)).append('\n');
        }
        long codecErrorAt = prefs.getLong("smart_repair_last_codec_error_at", 0L);
        if (codecErrorAt > 0L) {
            report.append("Dernière erreur codec : ").append(new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(new Date(codecErrorAt)))
                .append(" • ").append(prefs.getString("smart_repair_last_codec_error_type", "inconnue"))
                .append(" • décodeur : ").append(prefs.getString("smart_repair_last_codec_error_decoder", "Non détecté"))
                .append(" • format : ").append(prefs.getString("smart_repair_last_codec_error_format", "Non détecté")).append('\n');
        }
        report.append("Images vidéo perdues cumulées : ").append(prefs.getInt("smart_repair_dropped_video_frames", 0)).append('\n');

        report.append("Événements réseau : ").append(count(prefs, "réseau")).append('\n');
        report.append("Événements format/conteneur : ").append(count(prefs, "format___conteneur")).append('\n');
        report.append("Événements décodeur : ").append(count(prefs, "décodeur")).append('\n');
        report.append("Événements lecture : ").append(count(prefs, "lecture")).append('\n');
        report.append("Événements initialisation : ").append(count(prefs, "initialisation")).append("\n\n");
        report.append("Fermetures anormales détectées : ").append(prefs.getInt("crash_guard_total", 0)).append(" • relances après incident : ").append(prefs.getInt("crash_guard_recoveries", 0)).append('\n');
        report.append("Dernière fermeture : ").append(prefs.getString("crash_guard_last_type", "Aucune connue")).append(" • thread : ").append(prefs.getString("crash_guard_last_thread", "inconnu")).append('\n');
        report.append("Dernier point signalé : ").append(prefs.getString("crash_guard_last_frame", "Non disponible")).append("\n\n");
        report.append("Incidents récents (12 maximum) :\n");
        report.append(prefs.getString(EVENTS, "Aucun détail disponible."));
        report.append("\n\nDiagnostic uniquement : aucune réparation destructive ni modification des données.");
        return report.toString();
    }

    private static int count(SharedPreferences prefs, String suffix) {
        String key = "smart_repair_count_" + suffix.replace(' ', '_').replace('/', '_');
        return prefs.getInt(key, 0);
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        String safe = value.replaceAll("[\\r\n\\t]", " ").trim();
        return safe.length() > max ? safe.substring(0, max) : safe;
    }
}
