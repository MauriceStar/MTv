package com.globaltv.app;

import java.util.ArrayDeque;

/**
 * Memoire conversationnelle courte, volatile et bornee.
 * Aucune donnee n'est ecrite sur disque et aucun historique personnel n'est conserve.
 */
public final class AssistantConversationMemory {
    private static final int MAX_TURNS = 6;
    private final ArrayDeque<String> turns = new ArrayDeque<>();
    private String lastSearch = "";

    public synchronized String resolve(String input) {
        String raw = input == null ? "" : input.trim();
        String q = AssistantIntentRouter.normalize(raw);
        if (lastSearch.isEmpty()) return raw;

        String[] contextualPrefixes = {
            "et en ", "et au ", "et aux ", "et dans ", "et pour ",
            "et depuis ", "et avec ", "plus precisement ", "plutot "
        };
        for (String prefix : contextualPrefixes) {
            if (q.startsWith(prefix)) {
                String suffix = q.substring(prefix.length()).trim();
                if (!suffix.isEmpty()) return lastSearch + " " + suffix;
            }
        }

        if (q.startsWith("et ")) {
            String continuation = q.substring(3).trim();
            if (continuation.startsWith("les chaines ")
                    || continuation.startsWith("les films ")
                    || continuation.startsWith("les series ")
                    || continuation.startsWith("les radios ")
                    || continuation.startsWith("les emissions ")) {
                return continuation;
            }
            if (!continuation.isEmpty()) return continuation;
        }
        return raw;
    }

    public synchronized void remember(String spoken, AssistantIntentRouter.Result result) {
        if (spoken == null || result == null) return;
        String clean = spoken.trim();
        if (clean.isEmpty()) return;
        if (result.type == AssistantIntentRouter.SEARCH) lastSearch = result.value;
        else if (result.type == AssistantIntentRouter.NAVIGATE) lastSearch = "";
        turns.addLast(clean);
        while (turns.size() > MAX_TURNS) turns.removeFirst();
    }

    public synchronized String getContextHint() {
        if (lastSearch.isEmpty()) return "Je démarre une nouvelle demande.";
        return "Contexte actuel : " + lastSearch
            + "\nTu peux préciser : « et en France », « et au Togo », « et en français ».";
    }

    public synchronized String getRecentTurns() {
        if (turns.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String turn : turns) {
            if (out.length() > 0) out.append("\n");
            out.append("• ").append(turn);
        }
        return out.toString();
    }

    public synchronized void clear() {
        turns.clear();
        lastSearch = "";
    }
}
