package com.globaltv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MTv Smart AdBlock: local, Pi-hole-inspired domain sinkhole for WebView requests.
 * No remote DNS, VPN, server, or runtime list download is required.
 */
public final class SmartAdBlockEngine {
    private static final String PREFS = "mtv_smart_adblock";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_MODE = "mode";
    private static final String KEY_ALLOW = "allow_domains";
    private static final String KEY_DENY = "deny_domains";
    private static final AtomicLong BLOCKED = new AtomicLong();
    private static final AtomicLong CHECKED = new AtomicLong();

    private static final Set<String> CORE = immutable(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googletagservices.com", "adservice.google.com", "adnxs.com",
        "adsrvr.org", "amazon-adsystem.com", "criteo.com", "taboola.com",
        "outbrain.com", "mgid.com", "smartadserver.com", "adroll.com",
        "media.net", "revcontent.com", "popads.net", "popcash.net",
        "propellerads.com", "exoclick.com", "trafficjunky.net", "adsterra.com",
        "hilltopads.com", "monetag.com", "onclicka.com", "juicyads.com",
        "ad-maven.com", "adcash.com", "adskeeper.co.uk", "pushground.com",
        "richpush.co", "evadav.com", "trafficstars.com", "plugrush.com",
        "bidgear.com", "adsco.re", "yllix.com", "a-ads.com", "adform.net",
        "zedo.com", "rubiconproject.com", "pubmatic.com", "openx.net",
        "sharethrough.com", "indexexchange.com", "lijit.com", "yieldmo.com",
        "undertone.com", "33across.com", "teads.tv", "themoneytizer.com",
        "ezoic.net", " adf.ly".trim(), "adfoc.us", "linkvertise.com",
        "shorte.st", "clk.sh", " ouo.io".trim(), "bc.vc", "exe.io",
        "adclick.g.doubleclick.net", "pagead2.googlesyndication.com",
        "securepubads.g.doubleclick.net", "popunder.net", "popads.org",
        "popcash.net", "onclick.com", "onclickads.net", " pop.bid".trim()
    );

    private static final Set<String> STRICT = immutable(
        "scorecardresearch.com", "quantserve.com", "bluekai.com",
        "demdex.net", "omtrdc.net", "everesttech.net", "moatads.com",
        "doubleverify.com", "adsafeprotected.com", "branch.io",
        "kochava.com", "singular.net", "tapad.com", "blueconic.net",
        "hotjar.com", "clarity.ms", "mixpanel.com", "segment.io",
        "segment.com", "amplitude.com", "newrelic.com", "mouseflow.com"
    );

    private static volatile RuleCache ruleCache;
    private static final class RuleCache {
        final String allowRaw;
        final String denyRaw;
        final Set<String> allow;
        final Set<String> deny;
        RuleCache(String allowRaw, String denyRaw) {
            this.allowRaw = allowRaw;
            this.denyRaw = denyRaw;
            this.allow = parseDomains(allowRaw);
            this.deny = parseDomains(denyRaw);
        }
    }

    private SmartAdBlockEngine() {}

    private static Set<String> immutable(String... values) {
        HashSet<String> set = new HashSet<>();
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                String domain = value.trim().toLowerCase(Locale.ROOT);
                if (validDomain(domain)) set.add(domain);
            }
        }
        return Collections.unmodifiableSet(set);
    }

    private static boolean validDomain(String domain) {
        return domain != null && domain.length() <= 253
            && domain.matches("(?i)(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static RuleCache rules(Context context) {
        SharedPreferences p = prefs(context);
        String allowRaw = p.getString(KEY_ALLOW, "");
        String denyRaw = p.getString(KEY_DENY, "");
        RuleCache cached = ruleCache;
        if (cached == null || !cached.allowRaw.equals(allowRaw) || !cached.denyRaw.equals(denyRaw)) {
            synchronized (SmartAdBlockEngine.class) {
                cached = ruleCache;
                if (cached == null || !cached.allowRaw.equals(allowRaw) || !cached.denyRaw.equals(denyRaw)) {
                    cached = new RuleCache(allowRaw, denyRaw);
                    ruleCache = cached;
                }
            }
        }
        return cached;
    }

    public static boolean isEnabled(Context context) {
        return context != null && prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        if (context != null) prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static String getMode(Context context) {
        return context == null ? "balanced" : prefs(context).getString(KEY_MODE, "balanced");
    }

    public static void setMode(Context context, String mode) {
        if (context != null) prefs(context).edit()
            .putString(KEY_MODE, "strict".equals(mode) ? "strict" : "balanced").apply();
    }

    /** Returns true only for a host on a local deny list; allow rules always take precedence. */
    public static boolean shouldBlock(Context context, String rawUrl) {
        if (context == null || rawUrl == null || !isEnabled(context)) return false;
        CHECKED.incrementAndGet();
        try {
            Uri uri = Uri.parse(rawUrl);
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (host.isEmpty()) return false;

            RuleCache cache = rules(context);
            if (matches(cache.allow, host)) return false;
            boolean blocked = matches(cache.deny, host) || matches(CORE, host);
            if (!blocked && "strict".equals(getMode(context))) blocked = matches(STRICT, host);
            if (blocked) BLOCKED.incrementAndGet();
            return blocked;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean matches(Set<String> domains, String host) {
        for (String domain : domains) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }

    private static Set<String> parseDomains(String value) {
        HashSet<String> result = new HashSet<>();
        if (value == null) return result;
        for (String item : value.split("[,;\\s]+")) {
            String domain = item.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("*.")) domain = domain.substring(2);
            if (validDomain(domain)) result.add(domain);
        }
        return result;
    }

    public static boolean addAllowedDomain(Context context, String domain) {
        return updateDomain(context, KEY_ALLOW, domain);
    }

    public static boolean addBlockedDomain(Context context, String domain) {
        return updateDomain(context, KEY_DENY, domain);
    }

    private static boolean updateDomain(Context context, String key, String raw) {
        if (context == null || raw == null) return false;
        String domain = raw.trim().toLowerCase(Locale.ROOT);
        if (domain.startsWith("https://")) domain = domain.substring(8);
        if (domain.startsWith("http://")) domain = domain.substring(7);
        int slash = domain.indexOf('/');
        if (slash >= 0) domain = domain.substring(0, slash);
        int colon = domain.indexOf(':');
        if (colon >= 0) domain = domain.substring(0, colon);
        if (domain.startsWith("*.")) domain = domain.substring(2);
        if (!validDomain(domain)) return false;
        SharedPreferences p = prefs(context);
        Set<String> values = new HashSet<>(parseDomains(p.getString(key, "")));
        values.add(domain);
        StringBuilder joined = new StringBuilder();
        for (String item : values) {
            if (joined.length() > 0) joined.append(',');
            joined.append(item);
        }
        p.edit().putString(key, joined.toString()).apply();
        ruleCache = null;
        return true;
    }

    public static long getBlockedCount() { return BLOCKED.get(); }
    public static long getCheckedCount() { return CHECKED.get(); }
    public static void resetSessionStats() { BLOCKED.set(0); CHECKED.set(0); }
}
