package com.globaltv.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Read-only guidance based on AutoPilot's last bounded health scan. */
public final class AutoPilotAdvisor {
    private AutoPilotAdvisor() { }

    public static String buildReport(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        long checkedAt = prefs.getLong("autopilot_last_check", 0L);
        if (checkedAt == 0L) {
            return "AUTOPILOT\nAucun diagnostic automatique enregistré. Lance un contrôle depuis Paramètres > MTv AutoPilot.";
        }
        int sourceTotal = prefs.getInt("autopilot_last_checked", 0);
        int sourceOk = prefs.getInt("autopilot_last_available", 0);
        int streamTotal = prefs.getInt("autopilot_last_stream_checked", 0);
        int streamOk = prefs.getInt("autopilot_last_stream_available", 0);
        String epg = prefs.getString("autopilot_last_epg_status", "Non contrôlé");
        StringBuilder out = new StringBuilder("AUTOPILOT • DIAGNOSTIC EN LECTURE SEULE\n");
        out.append(prefs.getString("autopilot_last_report", "Aucun rapport"));
        out.append("\n\nCONSEILS\n");
        if (sourceTotal > 0 && sourceOk < sourceTotal) {
            out.append("• Certaines playlists répondent mal. Vérifie leurs URL et leur disponibilité avant de les supprimer.\n");
        } else if (sourceTotal > 0) {
            out.append("• Les endpoints de playlists testés répondent. Cela ne garantit pas que chaque chaîne fonctionne.\n");
        }
        if (streamTotal > 0 && streamOk < streamTotal) {
            out.append("• Certains flux échantillonnés sont inaccessibles. Reteste-les dans le lecteur avant toute correction.\n");
        } else if (streamTotal > 0) {
            out.append("• Les flux échantillonnés répondent, mais un échantillon ne valide pas tout le catalogue.\n");
        } else {
            out.append("• Le contrôle des flux individuels s'effectue en mode Automatique.\n");
        }
        if (!"HTTP 200".equals(epg) && !"HTTP 206".equals(epg) && !"Non configuré".equals(epg)) {
            out.append("• Le guide XMLTV nécessite une vérification de son URL ou de son serveur.\n");
        }
        out.append("\nAucune playlist, chaîne, position de lecture ou donnée utilisateur n'a été modifiée automatiquement.");
        return out.toString();
    }
}
