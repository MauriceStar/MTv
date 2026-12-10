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
        String lastReport = prefs.getString("autopilot_last_report", "");
        java.util.regex.Matcher repairMatcher = java.util.regex.Pattern
            .compile("réparations automatiques : (\\d+) • échecs non rétablis : (\\d+)")
            .matcher(lastReport);
        int recovered = 0;
        int failuresAfterRetry = 0;
        if (repairMatcher.find()) {
            try {
                recovered = Integer.parseInt(repairMatcher.group(1));
                failuresAfterRetry = Integer.parseInt(repairMatcher.group(2));
            } catch (NumberFormatException ignored) { }
        }
        out.append("\n\nAUTORÉPARATION PRUDENTE\n");
        out.append("• Les erreurs réseau temporaires (délais, HTTP 408/425/429 et erreurs serveur 5xx) sont retentées une fois automatiquement.\n");
        if (recovered > 0) out.append("• ").append(recovered).append(" contrôle(s) ont réussi après une nouvelle tentative.\n");
        if (failuresAfterRetry > 0) out.append("• ").append(failuresAfterRetry).append(" contrôle(s) restent inaccessibles après la tentative de récupération, ou présentent une erreur définitive : vérifie le serveur, l'URL ou les accès.\n");
        if (recovered == 0 && failuresAfterRetry == 0) out.append("• Aucun échec nécessitant une nouvelle tentative n'a été relevé lors du dernier contrôle.\n");
        out.append("• Les erreurs HTTP d'accès ou d'adresse (ex. 401, 403, 404) ne sont pas modifiées automatiquement.\n");
        out.append("\nCONSEILS\n");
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
        out.append("\nAucune playlist, chaîne, URL, position de lecture ou donnée utilisateur n'a été modifiée automatiquement.");
        return out.toString();
    }
}
