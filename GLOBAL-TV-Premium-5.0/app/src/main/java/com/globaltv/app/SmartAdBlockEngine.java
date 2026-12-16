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
 * Local Pi-hole-inspired WebView filter.
 * Uses embedded domain lists and per-install allow/deny overrides; no DNS server or VPN required.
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
        "doubleclick.net","googlesyndication.com","googleadservices.com","googletagservices.com",
        "adservice.google.com","adnxs.com","adsrvr.org","amazon-adsystem.com","criteo.com",
        "taboola.com","outbrain.com","mgid.com","smartadserver.com","adroll.com","media.net",
        "revcontent.com","inmobi.com","appsflyer.com","adjust.com"," Branch.io".trim(),
        "popads.net","popcash.net","propellerads.com","exoclick.com","trafficjunky.net",
        "adsterra.com","hilltopads.com","monetag.com","onclicka.com","juicyads.com",
        "ad-maven.com","adcash.com","adskeeper.co.uk","pushground.com","richpush.co",
        "evadav.com","trafficstars.com","plugrush.com","bidgear.com","adsco.re",
        "yllix.com","a-ads.com","adform.net","zedo.com","rubiconproject.com","pubmatic.com",
        "openx.net","指数.com","sharethrough.com","indexexchange.com","lijit.com",
        "yieldmo.com","undertone.com","33across.com","quantserve.com","scorecardresearch.com",
        "bluekai.com"," demdex.net".trim(),"omtrdc.net","everesttech.net","moatads.com",
        "doubleverify.com","adsafeprotected.com","branch.io","kochava.com","singular.net",
        "tapad.com","blueconic.net","teads.tv","themoneytizer.com","ezoic.net"
    );

    private static final Set<String> STRICT = immutable(
        "adserver.com","adserver.net","advertising.com","advertising.net","bannerconnect.net",
        "popunder.net","popcash.com","adnetwork.com","adtracking.com","tracking202.com",
        "analytics.yahoo.com","scorecardresearch.com","hotjar.com","clarity.ms"
    );

    private SmartAdBlockEngine() {}

    private static Set<String> immutable(String... values) {
        HashSet<String> set = new HashSet<>();
        for (String value : values) if (value != null && !value.trim().isEmpty())
            set.add(value.trim().toLowerCase(Locale.ROOT));
        return Collections.unmodifiableSet(set);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static String getMode(Context context) {
        return prefs(context).getString(KEY_MODE, "balanced");
    }

    public static void setMode(Context context, String mode) {
        prefs(context).edit().putString(KEY_MODE, "strict".equals(mode) ? "strict" : "balanced").apply();
    }

    public static boolean shouldBlock(Context context, String rawUrl) {
        if (context == null || rawUrl == null || !isEnabled(context)) return false;
        CHECKED.incrementAndGet();
        try {
            Uri uri = Uri.parse(rawUrl);
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            SharedPreferences p = prefs(context);
            if (matches(parseDomains(p.getString(KEY_ALLOW, "")), host)) return false;
            if (matches(parseDomains(p.getString(KEY_DENY, "")), host)) {
                BLOCKED.incrementAndGet();
                return true;
            }
            if (matches(CORE, host) || ("strict".equals(getMode(context)) && matches(STRICT, host))) {
                BLOCKED.incrementAndGet();
                return true;
            }
            String prefix = host.split("\\.")[0];
            if (prefix.equals("adserver") || prefix.equals("adservice") || prefix.equals("popads")) {
                BLOCKED.incrementAndGet();
                return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static boolean matches(Set<String> domains, String host) {
        for (String domain : domains) if (host.equals(domain) || host.endsWith("." + domain)) return true;
        return false;
    }

    private static Set<String> parseDomains(String value) {
        HashSet<String> result = new HashSet<>();
        if (value == null) return result;
        for (String item : value.split("[,;\\s]+")) {
            String domain = item.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("*.")) domain = domain.substring(2);
            if (domain.matches("[a-z0-9.-]+") && domain.contains(".")) result.add(domain);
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
        if (raw == null) return false;
        String domain = raw.trim().toLowerCase(Locale.ROOT);
        if (domain.startsWith("https://")) domain = domain.substring(8);
        if (domain.startsWith("http://")) domain = domain.substring(7);
        int slash = domain.indexOf('/');
        if (slash >= 0) domain = domain.substring(0, slash);
        if (domain.startsWith("*.")) domain = domain.substring(2);
        if (!domain.matches("[a-z0-9.-]+") || !domain.contains(".")) return false;
        SharedPreferences p = prefs(context);
        Set<String> values = new HashSet<>(parseDomains(p.getString(key, "")));
        values.add(domain);
        StringBuilder joined = new StringBuilder();
        for (String item : values) { if (joined.length() > 0) joined.append(','); joined.append(item); }
        p.edit().putString(key, joined.toString()).apply();
        return true;
    }

    public static long getBlockedCount() { return BLOCKED.get(); }
    public static long getCheckedCount() { return CHECKED.get(); }
    public static void resetSessionStats() { BLOCKED.set(0); CHECKED.set(0); }
}
