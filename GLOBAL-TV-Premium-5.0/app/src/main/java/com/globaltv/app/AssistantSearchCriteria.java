package com.globaltv.app;

import java.util.Locale;

/** Extraction locale de filtres de recherche simples, sans service externe. */
public final class AssistantSearchCriteria {
    public final String query;
    public final boolean frenchOnly;
    public final boolean sportsOnly;
    public final boolean availableOnly;

    private AssistantSearchCriteria(String query, boolean frenchOnly, boolean sportsOnly, boolean availableOnly) {
        this.query = query;
        this.frenchOnly = frenchOnly;
        this.sportsOnly = sportsOnly;
        this.availableOnly = availableOnly;
    }

    public static AssistantSearchCriteria parse(String input) {
        String q = AssistantIntentRouter.normalize(input);
        boolean french = contains(q, "francais", "francaise", "francaises", "francais langue", "en francais");
        boolean sports = contains(q, "sport", "sportive", "sportives", "sportif", "sportifs", "football");
        boolean available = contains(q, "disponible", "disponibles", "fonctionnel", "fonctionnelle",
                "fonctionnelles", "qui marchent", "qui fonctionnent", "en ligne", "actives");

        q = q.replace("en francais", " ")
             .replace("francaises", " ").replace("francaise", " ")
             .replace("francais", " ").replace("francophone", " ")
             .replace("sportives", " ").replace("sportive", " ")
             .replace("sportifs", " ").replace("sportif", " ")
             .replace("sports", " ").replace("sport", " ")
             .replace("football", " ")
             .replace("disponibles", " ").replace("disponible", " ")
             .replace("fonctionnelles", " ").replace("fonctionnelle", " ")
             .replace("fonctionnels", " ").replace("fonctionnel", " ")
             .replace("qui marchent", " ").replace("qui fonctionnent", " ")
             .replace("en ligne", " ").replace("actives", " ")
             .replaceAll("\\s+", " ").trim();

        if (q.equals("chaines") || q.equals("chaine") || q.equals("trouve chaines")
                || q.equals("trouve chaine") || q.equals("cherche chaines") || q.equals("cherche chaine")) q = "";
        if (q.isEmpty() && (french || sports || available)) q = "__assistant_filters__";
        return new AssistantSearchCriteria(q, french, sports, available);
    }

    private static boolean contains(String value, String... terms) {
        for (String term : terms) if (value.contains(term)) return true;
        return false;
    }
}
