package com.globaltv.app;

import android.app.*;
import android.os.*;
import android.content.*;
import android.Manifest;
import android.speech.RecognizerIntent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.animation.ValueAnimator;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import android.util.TypedValue;
import android.text.*;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.text.Normalizer;
import java.util.Date;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.AspectRatioFrameLayout;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;

/** GLOBAL TV Premium - Android TV / Google TV. */
public class MainActivity extends AppCompatActivity {
    private static volatile boolean crashBreadcrumbHandlerInstalled=false;
    private static final String DEFAULT_PLAYLIST="https://iptv-org.github.io/iptv/index.m3u";
    private static final String[] BUILT_IN_PLAYLISTS={
        "https://iptv-org.github.io/iptv/countries/fr.m3u",
        "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/fr.m3u",
        "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
        "https://raw.githubusercontent.com/reklamalinir/M3U-1/master/m3u%20playlists/3-%20Africa%20African%20Iptv%20Channels.m3u"
    };
    private static final String APP_DEFAULT_THEME="obsidian";
    private int BG=0xFF080706, PANEL=0xFF17130F, CARD=0xFF241C15, MUTED=0xFFB5A18B, ACCENT=0xFFB98532, CYAN=0xFFE3B45B, FOCUS_GOLD=0xFFFFC84A, FOCUS_RED=0xFFFF5A36;
    // Pool borne pour eviter une file de taches sans limite sur les box peu puissantes.
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(2,2,30L,TimeUnit.SECONDS,
        new ArrayBlockingQueue<Runnable>(12),
        r->{Thread t=new Thread(r,"globaltv-io");t.setPriority(Thread.NORM_PRIORITY-1);return t;},
        new ThreadPoolExecutor.AbortPolicy());
    private final Handler mainHandler=new Handler(Looper.getMainLooper());
    private Runnable pendingSearch;
    // Cache les termes normalisés : ils ne doivent pas être recalculés pour chaque élément du catalogue.
    private String cachedSearchQuery=null;
    private String[] cachedSearchTokens=new String[0];
    // Résultats Room associés à la dernière requête de recherche.
    private volatile int databaseSearchRequestId=0;
    private String databaseSearchQuery="";
    private final ArrayList<MediaEntry> databaseSearchResults=new ArrayList<>();
private volatile int progressiveSearchRequestId=0;
private final LinkedHashSet<String> incompleteM3uSources=new LinkedHashSet<>();
private String progressiveSearchCacheQuery="";
private long progressiveSearchCacheAt=0L;
private final ArrayList<MediaEntry> progressiveSearchResults=new ArrayList<>();
private volatile boolean progressiveSearchInFlight=false;
private String[] progressiveSearchTokens=new String[0];

    // Index léger des champs statiques : évite de normaliser les mêmes noms à chaque recherche.
    private final Map<String,String> normalizedSearchIndex=new ConcurrentHashMap<>();
    private final Map<String,String> normalizedSectionTextCache=new ConcurrentHashMap<>();
    // Cache borné des mots-clés fixes de classement : évite de normaliser les mêmes alias à chaque chaîne.
    private final Map<String,String> normalizedCategoryTermCache=new ConcurrentHashMap<>();
    // Les vignettes de la page d’accueil sont calculées une seule fois par catalogue.
    private ArrayList<MediaEntry> homeFeaturedCache=null;

    private final ArrayList<View> homeRailFocusCards = new ArrayList<>();
    private volatile boolean homeWeatherFetchInFlight=false;
    private volatile long homeWeatherLastFetchAt=0L;
    private volatile String homeWeatherCachedText="🌤️  --°";
    private String lastRenderedCatalogKey="";
    private List<MediaEntry> lastRenderedSourceSnapshot=null;
    private int lastRenderedPlayableHash=0;
    private String lastRenderedOptionsKey="";
    // Petit cache LRU des rubriques calculées : strictement borné pour les TV Box.
    private final java.util.LinkedHashMap<String,List<MediaEntry>> catalogResultCache=new java.util.LinkedHashMap<>(4,0.75f,true);
    private int catalogResultCacheItems=0;
    // Pression mémoire observée : n'affecte jamais les données persistantes du profil.
    private volatile int lastMemoryTrimLevel=0;
    private volatile long memoryInfoLastCheckAt=0L;
    private volatile boolean memoryConstrainedCached=false;
    private static final int MAX_NORMALIZED_SEARCH_CACHE=2500;

    private final Set<String> countedWatchUrls = new HashSet<>();

    private ArrayList<MediaEntry> getHomeHistoryEntries(int limit){
        ArrayList<MediaEntry> result=new ArrayList<>();
        if(all==null||prefs==null)return result;
        Map<String,?> saved=prefs.getAll();
        int scanned=0;
        for(MediaEntry entry:all){
            if(++scanned>2500)break;
            if(entry==null||entry.url==null||entry.url.isEmpty())continue;
            if(!saved.containsKey("history_"+key(entry.url)))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            result.add(entry);
        }
        Collections.sort(result,(a,b)->{
            Object av=saved.get("history_time_"+key(a.url)),bv=saved.get("history_time_"+key(b.url));
            long at=av instanceof Number?((Number)av).longValue():0L;
            long bt=bv instanceof Number?((Number)bv).longValue():0L;
            return Long.compare(bt,at);
        });
        if(result.size()>limit)return new ArrayList<>(result.subList(0,limit));
        return result;
    }

    private ArrayList<MediaEntry> getHomeFavoriteEntries(int limit){
        ArrayList<MediaEntry> result=new ArrayList<>();
        if(all==null||favorites.isEmpty())return result;
        int scanned=0;
        for(MediaEntry entry:all){
            if(++scanned>2500)break;
            if(entry==null||entry.url==null||!favorites.contains(entry.url))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            result.add(entry);
            if(result.size()>=limit)break;
        }
        return result;
    }

    private ArrayList<MediaEntry> getHomeMostWatchedEntries(int limit){
        ArrayList<MediaEntry> result=new ArrayList<>();
        if(all==null||prefs==null)return result;
        final Map<String,?> saved=prefs.getAll();
        final Map<String,Integer> counts=new HashMap<>();
        int scanned=0;
        for(MediaEntry entry:all){
            if(++scanned>2500)break;
            if(entry==null||entry.url==null||entry.url.isEmpty())continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            Object stored=saved.get("watch_count_"+key(entry.url));
            int count=stored instanceof Number?((Number)stored).intValue():0;
            if(count>0){result.add(entry);counts.put(entry.url,count);}
        }
        Collections.sort(result,(a,b)->{boolean af=isFrenchLanguageEntry(a),bf=isFrenchLanguageEntry(b);if(af!=bf)return af?-1:1;return Integer.compare(counts.get(b.url),counts.get(a.url));});
        if(result.size()>limit)return new ArrayList<>(result.subList(0,limit));
        return result;
    }

    private void recordManualWatch(MediaEntry entry){
        if(entry==null||entry.url==null||entry.url.isEmpty()||prefs==null)return;
        String countKey="watch_count_"+key(entry.url);
        int count=prefs.getInt(countKey,0);
        prefs.edit().putInt(countKey,Math.min(100000,count+1)).putLong("watch_last_"+key(entry.url),System.currentTimeMillis()).apply();
    }

    private void addHomeRail(String title,List<MediaEntry> entries,int accent){
        if(entries==null||entries.isEmpty())return;
        TextView heading=text(title,12,accent,true);
        heading.setId(View.generateViewId());heading.setLetterSpacing(0.07f);heading.setFocusable(false);
        heading.setPadding(dp(2),dp(5),dp(2),dp(3));
        ArrayList<View> previousSectionCards=new ArrayList<>(homeRailFocusCards);
        LinearLayout.LayoutParams headingParams=new LinearLayout.LayoutParams(-1,dp(35));headingParams.topMargin=dp(8);
        list.addView(heading,headingParams);
        HorizontalScrollView scroller=new HorizontalScrollView(this);scroller.setHorizontalScrollBarEnabled(false);scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout rail=row();scroller.addView(rail);list.addView(scroller,new LinearLayout.LayoutParams(-1,dp(154)));
        ArrayList<View> currentCards=new ArrayList<>();View previous=null;int count=0;
        for(MediaEntry entry:entries){
            if(entry==null||count>=8)continue;
            LinearLayout card=column();card.setId(View.generateViewId());card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(dp(7),dp(7),dp(7),dp(6));card.setBackground(bg(PANEL,11));card.setFocusable(true);card.setClickable(true);
            if(previous==null){if(!previousSectionCards.isEmpty())card.setNextFocusUpId(previousSectionCards.get(0).getId());}
            else{previous.setNextFocusRightId(card.getId());card.setNextFocusLeftId(previous.getId());}
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(dp(148),dp(142));cardParams.rightMargin=dp(9);rail.addView(card,cardParams);
            ImageView artwork=new ImageView(this);artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);artwork.setBackground(bg(CARD,7));
            card.addView(artwork,new LinearLayout.LayoutParams(dp(132),dp(82)));
            if(entry.logo!=null&&!entry.logo.isEmpty())com.bumptech.glide.Glide.with(this).load(entry.logo).override(dp(132),dp(82)).fitCenter().dontAnimate().placeholder(bg(CARD,7)).error(bg(CARD,7)).into(artwork);
            TextView name=text(entry.name==null?"Contenu":entry.name,11,Color.WHITE,true);name.setGravity(Gravity.CENTER);name.setMaxLines(1);card.addView(name,new LinearLayout.LayoutParams(-1,dp(25)));
            String kind=("live".equals(entry.type)||"m3u".equals(entry.type))?"EN DIRECT":(entry.group==null||entry.group.isEmpty()?"À DÉCOUVRIR":entry.group);
            TextView detail=text(kind,9,MUTED,true);detail.setGravity(Gravity.CENTER);detail.setMaxLines(1);card.addView(detail,new LinearLayout.LayoutParams(-1,dp(18)));
            card.setOnFocusChangeListener((v,focused)->{if(focused){GradientDrawable selected=bg(PANEL,11);selected.setStroke(dp(2),accent);v.setBackground(selected);v.animate().scaleX(1.035f).scaleY(1.035f).setDuration(100).start();}else{v.setBackground(bg(PANEL,11));v.animate().scaleX(1f).scaleY(1f).setDuration(100).start();}});
            card.setOnClickListener(v->openContent(entry));
            currentCards.add(card);previous=card;count++;
        }
        if(!previousSectionCards.isEmpty()&&!currentCards.isEmpty())for(View previousCard:previousSectionCards)previousCard.setNextFocusDownId(currentCards.get(0).getId());
        homeRailFocusCards.clear();homeRailFocusCards.addAll(currentCards);
    }

    private void addHomeWorldRegions(int accent){
        TextView heading=text("EXPLORER LES CHAÎNES DU MONDE",12,accent,true);
        heading.setId(View.generateViewId());heading.setFocusable(false);heading.setLetterSpacing(0.07f);
        ArrayList<View> previousRegionCards=new ArrayList<>(homeRailFocusCards);
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,dp(34));hp.topMargin=dp(10);list.addView(heading,hp);
        HorizontalScrollView scroller=new HorizontalScrollView(this);scroller.setHorizontalScrollBarEnabled(false);LinearLayout regions=row();scroller.addView(regions);list.addView(scroller,new LinearLayout.LayoutParams(-1,dp(48)));
        String[] names={"Afrique","Europe","Asie","Amérique du Nord","Amérique du Sud","Océanie"};
        ArrayList<View> pills=new ArrayList<>();View previous=null;
        for(String region:names){
            TextView pill=text(region,11,Color.WHITE,true);pill.setId(View.generateViewId());pill.setGravity(Gravity.CENTER);pill.setPadding(dp(15),0,dp(15),0);pill.setBackground(bg(CARD,18));pill.setFocusable(true);pill.setClickable(true);
            if(previous==null){if(!previousRegionCards.isEmpty())pill.setNextFocusUpId(previousRegionCards.get(0).getId());}
            else{previous.setNextFocusRightId(pill.getId());pill.setNextFocusLeftId(previous.getId());}
            pill.setOnFocusChangeListener((v,focused)->{if(focused){GradientDrawable d=bg(accent,18);d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);((TextView)v).setTextColor(Color.BLACK);}else{v.setBackground(bg(CARD,18));((TextView)v).setTextColor(Color.WHITE);}});
            pill.setOnClickListener(v->{navigateTo("TV EN DIRECT");activeFilter=region;updateChips();renderList();});
            LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-2,dp(38));pp.rightMargin=dp(8);regions.addView(pill,pp);pills.add(pill);previous=pill;
        }
        if(!previousRegionCards.isEmpty()&&!pills.isEmpty())for(View previousCard:previousRegionCards)previousCard.setNextFocusDownId(pills.get(0).getId());
        homeRailFocusCards.clear();homeRailFocusCards.addAll(pills);
    }

    private LinearLayout homeActionTile(String glyph,String title,String subtitle,int accent,String target){
        LinearLayout tile=column();tile.setId(View.generateViewId());tile.setGravity(Gravity.CENTER_VERTICAL);tile.setPadding(dp(13),dp(8),dp(10),dp(8));tile.setBackground(bg(CARD,13));tile.setFocusable(true);tile.setClickable(true);
        TextView icon=text(glyph,23,accent,true);icon.setGravity(Gravity.CENTER);tile.addView(icon,new LinearLayout.LayoutParams(-1,dp(31)));
        TextView label=text(title,12,Color.WHITE,true);label.setGravity(Gravity.CENTER);tile.addView(label,new LinearLayout.LayoutParams(-1,dp(22)));
        TextView hint=text(subtitle,9,MUTED,false);hint.setGravity(Gravity.CENTER);hint.setMaxLines(1);tile.addView(hint,new LinearLayout.LayoutParams(-1,dp(17)));
        tile.setOnFocusChangeListener((v,focused)->{if(focused){GradientDrawable d=bg(PANEL,13);d.setStroke(dp(2),accent);v.setBackground(d);v.animate().scaleX(1.035f).scaleY(1.035f).setDuration(100).start();}else{v.setBackground(bg(CARD,13));v.animate().scaleX(1f).scaleY(1f).setDuration(100).start();}});
        tile.setOnClickListener(v->{if("FAVORIS".equals(target)&&favorites.isEmpty()){Toast.makeText(this,"Ajoute d’abord des chaînes à tes favoris.",Toast.LENGTH_SHORT).show();return;}navigateTo(target);});
        return tile;
    }

    private volatile boolean destroyed=false;
    private volatile int catalogRequestId=0;
    private volatile int m3uLoadRequestId=0;
    private volatile int mtvPlaylistRequestId=0;
    private volatile int epgRequestId=0;
    private String parentalAuthorizedTarget="";
    private boolean parentalSettingsAccessGranted=false;
    private boolean resumePlaybackOnStart=false;
    // Si une reprise réseau était différée, la reporter au retour au premier plan.
    private boolean resumePlaybackNeedsPrepare=false;
    private BrandSplash brandSplash;
    private long splashStartedAt=0L;
    private boolean splashLoadFinished=false;
    private Runnable splashTimeoutRunnable;
    private static final int MAX_CATALOG_ITEMS=30000;
    private static final int M3U_INITIAL_CATALOG_ITEMS=27000;
    private static final int MAX_PROGRESSIVE_CATEGORY_BATCH=24;
    private volatile boolean progressiveCategoryScanInFlight=false;
    private volatile String pendingProgressiveCategorySection="";
    private volatile int progressiveCategoryScanGeneration=0;
    private volatile boolean m3uCatalogLoading=false;
    private int maxRenderItems=120;
    private int renderedCatalogItems=0;
    private boolean appendCatalogPage=false;
    private final HashSet<String> renderedCatalogKeys=new HashSet<>();
    private String activeProfile="Adulte";
    private static final String PROFILE_ADULT="Adulte", PROFILE_CHILD="Enfant";
    private final ArrayList<MediaEntry> all=new ArrayList<>();
    // Snapshot immuable publié uniquement lors d'un changement réel du catalogue.
    private volatile List<MediaEntry> catalogSnapshot=Collections.emptyList();
    private volatile List<MediaEntry> localDatabaseSnapshot=Collections.emptyList();
    private volatile boolean localDatabaseLoaded=false;
    // Catalogue isolé réservé aux sources MTV que l'utilisateur est autorisé à utiliser.
    private final ArrayList<MediaEntry> mtvItems=new ArrayList<>();
    private volatile List<MediaEntry> mtvCatalogSnapshot=Collections.emptyList();
    private String mtvPlaylistUrl="";
    private final Set<String> favorites=new HashSet<>();
    private final Set<String> historyKeysCache=new HashSet<>();
    private final LinkedHashSet<String> recentlyPlayable=new LinkedHashSet<>();
    private final Map<String,String> epgNow=new ConcurrentHashMap<>();
    private final LinkedHashMap<String,Set<String>> favoriteGroups=new LinkedHashMap<>();
    private final Map<String,String> epgNext=new ConcurrentHashMap<>();
    private final Map<String,Long> epgNowStart=new ConcurrentHashMap<>();
    private final Map<String,Long> epgNowStop=new ConcurrentHashMap<>();
    private final Map<String,Long> epgNextStart=new ConcurrentHashMap<>();
    private boolean showOnlyEpgChannels=false;
    private SharedPreferences prefs;
    private String epgUrl="";
    private final LinkedHashSet<String> playlistSources=new LinkedHashSet<>();
    private String lastPlayedUrl="";
    private long pendingResumePosition=0L;
    private Runnable playbackSaveRunnable;
    private LinearLayout root,sidebar,content,list,chips,playerToolbar,playerArea,webContainer,sidebarShell;
    private final Map<String,TextView> navViews=new LinkedHashMap<>();
    private View webCustomView;
    private WebChromeClient.CustomViewCallback webCustomViewCallback;
    private FrameLayout webFullscreenContainer;
    private int webOriginalSystemUiVisibility=0;
    private ScrollView sidebarScroll,catalogScroll;
    private FrameLayout catalogContainer;
    private RecyclerView catalogRecycler;
    private TextView catalogEmpty;
    private CatalogRecyclerAdapter catalogAdapter;
    private HorizontalScrollView chipScroll;
    private WebView mtvWebView;
    private final Set<WebView> webPopupViews=new HashSet<>();
    private String activeWebUrl="";
    private boolean webRendererRecoveryPending;
    private long webPageLoadStartedAt=0L;
    private long playerPrepareStartedAt=0L,playerBufferingStartedAt=0L;
    private long lastWebBackAt=0L;
    private static final long WEB_BACK_DOUBLE_TAP_MS=450L;
    private boolean playerExpanded=false;
    private boolean playerFullscreen=false;
    private boolean webSectionFullscreen=false;
    private View playerFullscreenTop,playerFullscreenChips,playerFullscreenStatus,playerFullscreenFooter;
    private MediaEntry currentEntry;
    private final Set<String> failedInCurrentRun=new HashSet<>();
    // Limite les changements automatiques de chaîne après des flux consécutivement défectueux.
    private int consecutiveAutoSkipFailures=0;
    // Reprises réseau bornées par flux pour éviter les boucles de préparation.
    private final Map<String,Integer> transientRetryAttempts=new HashMap<>();
    private Runnable pendingPlaybackRetry;
    // Surveillance légère des images réellement rendues (pas seulement de la position audio).
    private Runnable videoFreezeWatchdog;
    private boolean activityStarted=false;
    private int videoFreezeLastRenderedFrames=-1;
    private long videoFreezeLastPositionMs=-1L;
    private long videoFreezeNoFrameSinceMs=0L;
    private boolean videoFreezeRecoveryUsed=false;
    private boolean videoFreezeFailureReported=false;
    private EditText search;
    private boolean suppressSearchWatcher=false;
    private TextView status,heading,sourceLabel;
    private PlayerView playerView;
    private ExoPlayer player;
    private int playerResizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
    private String section="ACCUEIL",activeFilter="Tout",sourceMode="M3U",xtreamBase="",xtreamUser="",xtreamPass="";

    static class MediaEntry {
        String name,url,group,logo,type,id,container,tvgId,tvgLanguage,sourceId;
        String plot="",rating="",year="",duration="",genre="",cast="",director="";
        int seasonNumber=-1,episodeNumber=-1;
        String seriesTitle="";
        private String sourceName,sourceGroup,sourceTvgId,sourceLanguage;
        String normalizedName="",normalizedGroup="",normalizedTvgId="",normalizedLanguage="";
        private boolean frenchLanguageCacheValid=false,cachedFrenchLanguage=false;
        private String frenchCacheName,frenchCacheGroup,frenchCacheTvgId,frenchCacheLanguage;
        void refreshNormalizedFields(){
            if(sourceName!=name){sourceName=name;normalizedName=name==null?"":name.toLowerCase(Locale.ROOT);}
            if(sourceGroup!=group){sourceGroup=group;normalizedGroup=group==null?"":group.toLowerCase(Locale.ROOT);}
            if(sourceTvgId!=tvgId){sourceTvgId=tvgId;normalizedTvgId=tvgId==null?"":tvgId.toLowerCase(Locale.ROOT);}
            if(sourceLanguage!=tvgLanguage){sourceLanguage=tvgLanguage;normalizedLanguage=tvgLanguage==null?"":tvgLanguage.trim().toLowerCase(Locale.ROOT);}
        }
        MediaEntry(String n,String u,String g,String l,String t){name=n;url=u;group=g;logo=l;type=t;id="";container="m3u8";tvgId="";sourceId="";}
    }
    static class CountingPlaylistInputStream extends BufferedInputStream {
        long bytesRead=0L;
        CountingPlaylistInputStream(InputStream input){super(input,8192);}
        @Override public synchronized int read()throws IOException{int value=super.read();if(value!=-1)bytesRead++;return value;}
        @Override public synchronized long skip(long count)throws IOException{long skipped=super.skip(count);bytesRead+=skipped;return skipped;}
    }
    static class M3uAppendResult {
        final int count;
        final boolean truncated;
        final long linesRead;
        final long bytesRead;
        M3uAppendResult(int count,boolean truncated,long linesRead,long bytesRead){this.count=count;this.truncated=truncated;this.linesRead=linesRead;this.bytesRead=bytesRead;}
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);prefs=getPreferences(0);applySavedAppearanceTheme();getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);installCrashBreadcrumbHandler();Set<String> savedIncompleteSources=prefs.getStringSet("incomplete_m3u_sources",new LinkedHashSet<>());if(savedIncompleteSources!=null)incompleteM3uSources.addAll(savedIncompleteSources);AutoPilotScheduler.sync(this);
        activeProfile=prefs.getString("active_profile",PROFILE_ADULT);
        configureMemoryBudget();
        applyCrashSafeMode();recordDevicePlaybackSnapshot();
        loadProfileFavoriteData();Set<String> priorPlayable=prefs.getStringSet("recently_playable",new LinkedHashSet<>());if(priorPlayable!=null)recentlyPlayable.addAll(priorPlayable);while(recentlyPlayable.size()>250)recentlyPlayable.remove(recentlyPlayable.iterator().next());Set<String> savedPlaylistSources=prefs.getStringSet("m3u_sources",new LinkedHashSet<>());
        playlistSources.add(DEFAULT_PLAYLIST);
        playlistSources.addAll(Arrays.asList(BUILT_IN_PLAYLISTS));
        if(savedPlaylistSources!=null)for(String savedSource:savedPlaylistSources)if(savedSource!=null&&!savedSource.trim().isEmpty())playlistSources.add(savedSource);
        prefs.edit().putStringSet("m3u_sources",new LinkedHashSet<>(playlistSources)).apply();
        epgUrl=prefs.getString("epg_url","");mtvPlaylistUrl=prefs.getString("mtv_playlist_url","");lastPlayedUrl=prefs.getString("last_url","");buildUi();showBrandSplash();loadCachedCatalogThenRefresh();if(!epgUrl.isEmpty())loadEpg(epgUrl);}
    private void installCrashBreadcrumbHandler(){
        if(crashBreadcrumbHandlerInstalled)return;
        synchronized(MainActivity.class){
            if(crashBreadcrumbHandlerInstalled)return;
            final android.content.Context app=getApplicationContext();
            final Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
                try{
                    android.content.SharedPreferences crashPrefs=app.getSharedPreferences("MainActivity",MODE_PRIVATE);
                    String type=error==null?"Unknown":error.getClass().getSimpleName();
                    String top="inconnue";
                    if(error!=null&&error.getStackTrace()!=null&&error.getStackTrace().length>0){StackTraceElement frame=error.getStackTrace()[0];top=frame.getClassName()+"."+frame.getMethodName()+":"+frame.getLineNumber();}
                    if(top.length()>180)top=top.substring(0,180);
                    crashPrefs.edit().putBoolean("crash_guard_pending",true).putLong("crash_guard_last_at",System.currentTimeMillis()).putString("crash_guard_last_type",type).putString("crash_guard_last_thread",thread==null?"inconnue":thread.getName()).putString("crash_guard_last_frame",top).putInt("crash_guard_total",crashPrefs.getInt("crash_guard_total",0)+1).commit();
                }catch(Throwable breadcrumbError){android.util.Log.e("MTv-CrashGuard","Unable to persist crash breadcrumb",breadcrumbError);}
                if(previous!=null)previous.uncaughtException(thread,error);
            });
            crashBreadcrumbHandlerInstalled=true;
        }
    }
    private void applyCrashSafeMode(){
        if(prefs==null||!prefs.getBoolean("crash_guard_pending",false))return;
        maxRenderItems=Math.min(maxRenderItems,60);
        prefs.edit().putBoolean("crash_guard_safe_mode",true).putInt("crash_guard_recoveries",prefs.getInt("crash_guard_recoveries",0)+1).apply();
        android.util.Log.w("MTv-CrashGuard","Previous abnormal exit detected; temporary conservative catalog rendering enabled");
        mainHandler.postDelayed(()->{if(!destroyed&&prefs!=null){prefs.edit().putBoolean("crash_guard_pending",false).putBoolean("crash_guard_safe_mode",false).apply();android.util.Log.i("MTv-CrashGuard","Stable launch window reached; normal rendering budget restored on next render");}},120000L);
    }
    // Adapte le nombre de cartes rendues à la classe mémoire réelle de l'appareil.
    // Le catalogue reste complet en mémoire (plafonné), seule la vue est limitée.
    private void configureMemoryBudget(){
        ActivityManager am=(ActivityManager)getSystemService(ACTIVITY_SERVICE);
        int memoryClass=am!=null?am.getMemoryClass():128;
        boolean lowRam=am!=null && am.isLowRamDevice();
        if(lowRam || memoryClass<=128) maxRenderItems=45;
        else if(memoryClass<=256) maxRenderItems=80;
        else if(memoryClass<=384) maxRenderItems=120;
        else maxRenderItems=180;
        // Les TV Box ont souvent un CPU/IO plus lent que les téléphones malgré une RAM élevée : limiter le premier rendu, pas le catalogue complet.
        if(isTelevisionDevice())maxRenderItems=Math.min(maxRenderItems,64);
    }
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);t.setGravity(Gravity.CENTER_VERTICAL);return t;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}

    // Splash MTv : le nom s'illumine dans le téléviseur, puis la parabole rejoint le logo.
    private void showBrandSplash(){
        ViewGroup decor=(ViewGroup)getWindow().getDecorView();
        splashLoadFinished=false;
        splashStartedAt=android.os.SystemClock.uptimeMillis();
        BrandSplash splash=new BrandSplash(this);
        brandSplash=splash;
        decor.addView(splash,new ViewGroup.LayoutParams(-1,-1));
        splash.start();
        splashTimeoutRunnable=()->{if(brandSplash==null||destroyed)return;if(!splashLoadFinished){catalogRequestId++;m3uLoadRequestId++;m3uCatalogLoading=false;progressiveCategoryScanGeneration++;pendingProgressiveCategorySection="";splashLoadFinished=true;if(status!=null)status.setText("Délai de connexion dépassé. Vérifie Internet ou tes sources.");renderList();brandSplash.setMessage("CONNEXION LENTE • VÉRIFIE TES SOURCES");brandSplash.setProgressComplete();}finishBrandSplash();};
        mainHandler.postDelayed(splashTimeoutRunnable,120000L);
    }
    private void onStartupPlaylistLoadFinished(boolean success,String message){if(brandSplash==null)return;splashLoadFinished=true;brandSplash.setMessage(message);brandSplash.setProgressComplete();long elapsed=android.os.SystemClock.uptimeMillis()-splashStartedAt;long remaining=Math.max(0L,1200L-elapsed);mainHandler.postDelayed(()->{if(splashLoadFinished)finishBrandSplash();},remaining);}
    private void finishBrandSplash(){if(brandSplash==null)return;if(splashTimeoutRunnable!=null)mainHandler.removeCallbacks(splashTimeoutRunnable);BrandSplash splash=brandSplash;brandSplash=null;splash.animate().alpha(0f).setDuration(500L).withEndAction(()->{if(splash.getParent() instanceof ViewGroup)((ViewGroup)splash.getParent()).removeView(splash);}).start();}
    private final class BrandSplash extends FrameLayout {
        private final TextView messageView;
        private final ProgressBar progressBar;
        private boolean completed = false;
        private final long startedAt = android.os.SystemClock.uptimeMillis();
        private final Runnable progressTicker = new Runnable() {
            @Override public void run() {
                if (completed || brandSplash != BrandSplash.this) return;
                long elapsed = android.os.SystemClock.uptimeMillis() - startedAt;
                progressBar.setProgress((int)Math.min(900L, elapsed * 900L / 15000L));
                postDelayed(this, 100L);
            }
        };

        void start() { post(progressTicker); }
        void setMessage(String value) {
            messageView.setText(value == null ? "CHARGEMENT DU CATALOGUE…" : value);
        }
        void setProgressComplete() {
            completed = true;
            removeCallbacks(progressTicker);
            progressBar.setProgress(1000, true);
        }

        BrandSplash(Context context) {
            super(context);
            setBackgroundColor(Color.BLACK);
            setFocusable(true);
            setClickable(true);

            // Single splash artwork: fill the entire display without a duplicate backdrop.
            ImageView artwork = new ImageView(context);
            artwork.setImageResource(R.drawable.splash_mtv);
            artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(artwork, new FrameLayout.LayoutParams(-1, -1));

            LinearLayout loading = new LinearLayout(context);
            loading.setOrientation(LinearLayout.VERTICAL);
            loading.setGravity(Gravity.CENTER_HORIZONTAL);
            loading.setPadding(dp(22), dp(12), dp(22), dp(12));
            GradientDrawable panel = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00101830, 0xD9000716, 0xF0000614}
            );
            panel.setCornerRadius(dp(14));
            loading.setBackground(panel);

            messageView = new TextView(context);
            messageView.setText("PRÉPARATION DES CHAÎNES TV…");
            messageView.setTextColor(Color.WHITE);
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            messageView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            messageView.setGravity(Gravity.CENTER);
            messageView.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
            loading.addView(messageView, new LinearLayout.LayoutParams(-1, -2));

            progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setIndeterminate(false);
            progressBar.setMax(1000);
            progressBar.setProgress(0);
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFC84A));
                progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66FFFFFF));
            }
            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(9));
            barParams.topMargin = dp(12);
            loading.addView(progressBar, barParams);

            FrameLayout.LayoutParams loadingParams = new FrameLayout.LayoutParams(
                -1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
            );
            loadingParams.leftMargin = dp(22);
            loadingParams.rightMargin = dp(22);
            loadingParams.bottomMargin = dp(18);
            addView(loading, loadingParams);
        }
    }

    private void buildUi(){
        root=row();root.setBackgroundColor(BG);setContentView(root);
        sidebarShell=column();sidebarShell.setBackgroundColor(PANEL);root.addView(sidebarShell,new LinearLayout.LayoutParams(dp(220),-1));
        LinearLayout brand=row();brand.setGravity(Gravity.CENTER);brand.setPadding(dp(2),dp(2),dp(2),dp(2));GradientDrawable brandBg=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{PANEL,CARD,BG});brandBg.setCornerRadius(dp(14));brand.setBackground(brandBg);android.widget.ImageView brandLogo=new android.widget.ImageView(this);// Keep the approved logo as a single bitmap asset; no custom drawing or text recoloring.
        brandLogo.setImageResource(R.drawable.mtv_brand_logo);brandLogo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);brandLogo.setAdjustViewBounds(true);brandLogo.setContentDescription("Logo MTv avec parabole et satellite");brand.addView(brandLogo,new LinearLayout.LayoutParams(-1,dp(78)));LinearLayout.LayoutParams brandParams=new LinearLayout.LayoutParams(-1,dp(86));brandParams.setMargins(dp(10),dp(10),dp(10),dp(9));sidebarShell.addView(brand,brandParams);
        sidebarScroll=new ScrollView(this);sidebarScroll.setFillViewport(true);sidebarScroll.setVerticalScrollBarEnabled(true);sidebarScroll.setScrollbarFadingEnabled(false);sidebarScroll.setSmoothScrollingEnabled(true);sidebarScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);sidebarShell.addView(sidebarScroll,new LinearLayout.LayoutParams(-1,0,1f));
        sidebar=column();sidebar.setPadding(dp(18),dp(8),dp(12),dp(14));sidebar.setBackgroundColor(PANEL);sidebarScroll.addView(sidebar,new ScrollView.LayoutParams(-1,-2));
        addNavSectionLabel("ACCUEIL");addNav("⌂   Accueil","ACCUEIL");addNav("▣   TV en direct","TV EN DIRECT");
        addNavSectionLabel("SPORT & AUDIO");addNav("⚽   Sports","SPORTS");addNav("📻   Radio","RADIO");addNav("♫   Musique","MUSIQUE");
        addNavSectionLabel("CINÉMA & SÉRIES");addNav("▶   Films","FILMS");addNav("🎬   Cinéma","CINÉMA");addNav("▤   Séries","SÉRIES");addNav("💃   Novelas","NOVELAS");addNav("✦   Animés","ANIMÉS");
        addNavSectionLabel("CULTURE & SAVOIR");addNav("🎭   Divertissement","DIVERTISSEMENT");addNav("▤   Actualités","INFOS");addNav("🎥   Documentaire","DOCUMENTAIRE");addNav("📰   Magazine","MAGAZINE");addNav("🧒   Jeunesse","JEUNESSE");addNav("🎓   Éducation","ÉDUCATION");addNav("🔬   Scientifique","SCIENCE & TECHNOLOGIE");addNav("✝   Religion","RELIGION");
        addNavSectionLabel("MA BIBLIOTHÈQUE");addNav("♡   Mes favoris","FAVORIS");addNav("◷   Historique","HISTORIQUE");addNav("▦   Guide TV","GUIDE TV");
        addNavSectionLabel("SERVICES");addNav("🌐   MiTv","MITV");addNav("🌐   AOXTv","MTV");addNav("🌐   WiTv","WITV");addNav("🌐   FrSTv","FRSTV");addNav("🌐   EpiXtv","EPI XTV");addNav("🌐   Braflix","BRAFLIX");
        View spacer=new View(this);sidebar.addView(spacer,new LinearLayout.LayoutParams(1,dp(12)));
        sourceLabel=text("SOURCE : M3U",10,CYAN,true);sourceLabel.setVisibility(View.GONE);sidebar.addView(sourceLabel,new LinearLayout.LayoutParams(-1,dp(28)));
                addNavSectionLabel("CONFIGURATION");
        addNav("⚙   Sources & paramètres","PARAMÈTRES");
        content=column();content.setPadding(dp(25),dp(18),dp(25),dp(14));root.addView(content,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout top=row();content.addView(top,new LinearLayout.LayoutParams(-1,dp(58)));
        heading=text("",1,Color.TRANSPARENT,false);heading.setVisibility(View.GONE);top.addView(heading,new LinearLayout.LayoutParams(0,0));
        search=new EditText(this);search.setId(View.generateViewId());search.setSingleLine(true);search.setTextSize(14);search.setHintTextColor(MUTED);search.setTextColor(Color.WHITE);search.setHint("⌕  Rechercher un contenu…");search.setPadding(dp(14),0,dp(14),0);search.setBackground(bg(CARD,12));top.addView(search,new LinearLayout.LayoutParams(0,dp(44),1f));
        TextView voiceButton=text("🎙",22,Color.WHITE,true);voiceButton.setGravity(Gravity.CENTER);voiceButton.setContentDescription("Recherche vocale et assistant MTv");voiceButton.setFocusable(true);voiceButton.setClickable(true);voiceButton.setId(View.generateViewId());voiceButton.setBackground(bg(CARD,12));LinearLayout.LayoutParams voiceParams=new LinearLayout.LayoutParams(dp(48),dp(44));voiceParams.leftMargin=dp(8);top.addView(voiceButton,voiceParams);voiceButton.setNextFocusLeftId(search.getId());search.setNextFocusRightId(voiceButton.getId());voiceButton.setOnClickListener(v->requestVoiceSearch());voiceButton.setOnFocusChangeListener((v,focused)->{GradientDrawable d=bg(focused?PANEL:CARD,12);if(focused)d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);});
        // Configure le focus D-pad uniquement après la création du champ de recherche.
        for(int i=0;i<sidebar.getChildCount();i++){
            View v=sidebar.getChildAt(i);
            if(v.isFocusable()) v.setNextFocusRightId(search.getId());
        }
        search.setNextFocusLeftId(navViews.get("ACCUEIL").getId());
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c,int a){}
            public void onTextChanged(CharSequence s,int st,int before,int count){
                if(suppressSearchWatcher)return;
                if(!assistantApplyingQuery){assistantFrenchOnly=false;assistantSportsOnly=false;assistantAvailableOnly=false;}
                if(pendingSearch!=null)mainHandler.removeCallbacks(pendingSearch);
                pendingSearch=()->{if(!destroyed){maxRenderItems=preferredRenderBatchSize();renderList();}};
                mainHandler.postDelayed(pendingSearch,300);
            }
            public void afterTextChanged(Editable e){}
        });
        chipScroll=new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(true);
        chipScroll.setScrollbarFadingEnabled(false);
        chipScroll.setSmoothScrollingEnabled(true);
        chipScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        chipScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        chips=row();chips.setPadding(0,dp(12),0,dp(9));
        chipScroll.addView(chips,new HorizontalScrollView.LayoutParams(-2,-1));
        content.addView(chipScroll,new LinearLayout.LayoutParams(-1,dp(54)));
        status=text("",12,MUTED,false);status.setVisibility(View.GONE);content.addView(status,new LinearLayout.LayoutParams(-1,dp(0)));
        playerArea=row();playerArea.setGravity(Gravity.TOP);content.addView(playerArea,new LinearLayout.LayoutParams(-1,0,1));
        catalogContainer=new FrameLayout(this);
        playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(-1,-1));
        catalogScroll=new ScrollView(this);
        catalogScroll.setFillViewport(true);
        catalogScroll.setVerticalScrollBarEnabled(true);
        catalogScroll.setScrollbarFadingEnabled(false);
        catalogScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        catalogScroll.setSmoothScrollingEnabled(true);
        catalogScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        catalogContainer.addView(catalogScroll,new FrameLayout.LayoutParams(-1,-1));
        list=column();list.setPadding(0,dp(4),0,dp(12));catalogScroll.addView(list);
        catalogRecycler=new RecyclerView(this);
        catalogRecycler.setId(View.generateViewId());
        catalogRecycler.setFocusable(true);
        catalogRecycler.setLayoutManager(new GridLayoutManager(this,2,GridLayoutManager.VERTICAL,false));
        catalogRecycler.setHasFixedSize(true);
        catalogRecycler.setPreserveFocusAfterLayout(true);
        catalogRecycler.setItemAnimator(null);
        catalogRecycler.setItemViewCacheSize(8);
        catalogRecycler.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        catalogRecycler.setVerticalScrollBarEnabled(true);
        catalogRecycler.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        catalogRecycler.setVisibility(View.GONE);
        catalogAdapter=new CatalogRecyclerAdapter(this,ACCENT,
            entry->openContent(entry),
            entry->{
                boolean added;
                boolean editingGroup="FAVORIS".equals(section)&&activeFilter!=null&&!"Tout".equals(activeFilter)&&favoriteGroups.containsKey(activeFilter);
                if(editingGroup){
                    LinkedHashSet<String> urls=new LinkedHashSet<>(favoriteGroups.get(activeFilter));
                    if(urls.remove(entry.url)){
                        added=false;
                        boolean usedElsewhere=false;
                        for(Set<String> values:favoriteGroups.values())if(values.contains(entry.url)){usedElsewhere=true;break;}
                        if(!usedElsewhere)favorites.remove(entry.url);
                    }else{
                        urls.add(entry.url);favorites.add(entry.url);added=true;
                    }
                    favoriteGroups.put(activeFilter,urls);
                }else if(favorites.contains(entry.url)){
                    favorites.remove(entry.url);added=false;
                    for(Set<String> values:favoriteGroups.values())values.remove(entry.url);
                }else{
                    favorites.add(entry.url);added=true;
                }
                persistProfileFavoriteData();
                return added;
            },
            entry->showAssignFavoriteGroup(entry),
            entry->{String detail=(entry.group==null?"":entry.group)+"  •  "+("live".equals(entry.type)||"m3u".equals(entry.type)?"En direct":"series".equals(entry.type)?"Série":"VOD");String now=findEpgProgram(epgNow,entry),next=findEpgProgram(epgNext,entry);if(!now.isEmpty())detail+="  •  En cours : "+now;if(!next.isEmpty())detail+="  •  Ensuite : "+next;return detail;});
        catalogAdapter.setFavoriteStateProvider(entry->favorites.contains(entry.url));
        catalogRecycler.setAdapter(catalogAdapter);
        catalogRecycler.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView recyclerView,int dx,int dy){
                super.onScrolled(recyclerView,dx,dy);
                if(dy<=0||databaseSearchQuery==null||databaseSearchQuery.isEmpty()||progressiveSearchInFlight)return;
                RecyclerView.LayoutManager manager=recyclerView.getLayoutManager();
                if(manager instanceof GridLayoutManager){
                    GridLayoutManager grid=(GridLayoutManager)manager;
                    int total=grid.getItemCount(),last=grid.findLastVisibleItemPosition();
                    if(total>0&&last>=total-4&&progressiveSearchTokens.length>0)
                        requestProgressiveM3uSearch(databaseSearchQuery,progressiveSearchTokens,databaseSearchRequestId);
                }
            }
        });
        catalogContainer.addView(catalogRecycler,new FrameLayout.LayoutParams(-1,-1));
        catalogEmpty=text("Aucun résultat dans cette rubrique.",14,MUTED,false);
        catalogEmpty.setGravity(Gravity.CENTER);
        catalogEmpty.setVisibility(View.GONE);
        catalogContainer.addView(catalogEmpty,new FrameLayout.LayoutParams(-1,-1));
        TextView foot=text("GLOBAL TV • Les flux et catalogues dépendent des droits, de la disponibilité et des régions.",10,0xFF65738D,false);foot.setId(View.generateViewId());foot.setVisibility(View.GONE);content.addView(foot,new LinearLayout.LayoutParams(-1,dp(26)));
        updateChips();
    }
    private View activeCatalogSurface(){return catalogContainer==null?catalogScroll:catalogContainer;}
    private void showLinearCatalog(){if(catalogScroll!=null)catalogScroll.setVisibility(View.VISIBLE);if(catalogRecycler!=null)catalogRecycler.setVisibility(View.GONE);if(catalogEmpty!=null)catalogEmpty.setVisibility(View.GONE);}
    private void showVirtualCatalog(){if(catalogScroll!=null)catalogScroll.setVisibility(View.GONE);if(catalogRecycler!=null)catalogRecycler.setVisibility(View.VISIBLE);if(catalogEmpty!=null)catalogEmpty.setVisibility(catalogAdapter!=null&&catalogAdapter.getItemCount()>0?View.GONE:View.VISIBLE);}
    private void showCatalogLoading(){
        if(catalogScroll!=null)catalogScroll.setVisibility(View.GONE);
        if(catalogRecycler!=null)catalogRecycler.setVisibility(View.GONE);
        if(catalogEmpty!=null){catalogEmpty.setText("Chargement des chaînes…");catalogEmpty.setVisibility(View.VISIBLE);}
    }
    private void focusFirstCatalogItem(){
        if(catalogRecycler!=null&&catalogRecycler.getVisibility()==View.VISIBLE&&catalogAdapter!=null&&catalogAdapter.getItemCount()>0){
            RecyclerView.LayoutManager manager=catalogRecycler.getLayoutManager();
            int position=0;
            if(manager instanceof GridLayoutManager){
                int visible=((GridLayoutManager)manager).findFirstVisibleItemPosition();
                if(visible!=RecyclerView.NO_POSITION)position=visible;
            }else if(manager instanceof LinearLayoutManager){
                int visible=((LinearLayoutManager)manager).findFirstVisibleItemPosition();
                if(visible!=RecyclerView.NO_POSITION)position=visible;
            }
            final int target=Math.max(0,Math.min(position,catalogAdapter.getItemCount()-1));
            RecyclerView.ViewHolder holder=catalogRecycler.findViewHolderForAdapterPosition(target);
            if(holder!=null){
                holder.itemView.requestFocus();
            }else{
                catalogRecycler.post(()->{
                    if(catalogRecycler==null||catalogRecycler.getVisibility()!=View.VISIBLE||catalogAdapter==null||target>=catalogAdapter.getItemCount())return;
                    RecyclerView.ViewHolder visibleHolder=catalogRecycler.findViewHolderForAdapterPosition(target);
                    if(visibleHolder!=null)visibleHolder.itemView.requestFocus();
                });
            }
        }else if(list!=null&&list.getChildCount()>0){
            View firstVisible=null;
            for(int i=0;i<list.getChildCount();i++){
                View child=list.getChildAt(i);
                if(child.getVisibility()==View.VISIBLE&&child.isFocusable()){firstVisible=child;break;}
            }
            if(firstVisible!=null)firstVisible.requestFocus();
        }
    }
    private void addNavSectionLabel(String title){TextView label=text(title,9,0xFFD0B58E,true);label.setLetterSpacing(.16f);label.setPadding(dp(14),dp(13),dp(8),dp(4));label.setFocusable(false);sidebar.addView(label,new LinearLayout.LayoutParams(-1,dp(35)));}
    private void addNav(String label,String target){
        TextView v=text(label,13,0xFFE5DED3,true);v.setPadding(dp(14),0,dp(8),0);v.setGravity(Gravity.CENTER_VERTICAL);v.setId(View.generateViewId());v.setFocusable(true);v.setClickable(true);v.setBackground(bg(Color.TRANSPARENT,12));navViews.put(target,v);
        v.setOnFocusChangeListener((view,hasFocus)->refreshNavStyle(target,hasFocus));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(44));p.bottomMargin=dp(3);sidebar.addView(v,p);v.setOnClickListener(w->navigateTo(target));refreshNavStyle(target,v.hasFocus());
    }
    private void refreshNavStyle(String target,boolean focused){
        TextView v=navViews.get(target);if(v==null)return;boolean selected=section.equals(target);
        if(focused){GradientDrawable d=bg(0xFF3A2B1B,12);d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);v.setTextColor(0xFFFFDFA8);}
        else if(selected){GradientDrawable d=bg(0xFF292117,12);d.setStroke(dp(1),ACCENT);v.setBackground(d);v.setTextColor(0xFFFFDFA8);}
        else{v.setBackground(bg(Color.TRANSPARENT,12));v.setTextColor(0xFFD4CEC4);}
    }
    private void refreshAllNavStyles(){for(String target:navViews.keySet())refreshNavStyle(target,navViews.get(target).hasFocus());}
    private void navigateTo(String target){
 if(PROFILE_CHILD.equals(activeProfile)&&isAdultWebSection(target)){Toast.makeText(this,"Cette rubrique est réservée au profil Adulte.",Toast.LENGTH_LONG).show();return;}
 String pinHash=prefs.getString("parental_pin_hash","");
 if(isProtectedSection(target)&&!pinHash.isEmpty()&&!target.equals(parentalAuthorizedTarget)){requestParentalAccess(target);return;}
 if(target.equals(parentalAuthorizedTarget))parentalAuthorizedTarget="";
 if(playerFullscreen)togglePlayerExpanded();
 // Ne pas conserver le lecteur sur les écrans qui ne présentent pas de catalogue de chaînes.
 if(player!=null&&("ACCUEIL".equals(target)||"PARAMÈTRES".equals(target)||"GUIDE TV".equals(target)||isWebSection(target))){savePlaybackPosition();releasePlayer();resumePlaybackOnStart=false;}
 if(webSectionFullscreen)setWebSectionFullscreen(false);
 section=target;refreshAllNavStyles();activeFilter="Tout";maxRenderItems=preferredRenderBatchSize();
 if(pendingSearch!=null){mainHandler.removeCallbacks(pendingSearch);pendingSearch=null;}
 suppressSearchWatcher=true;try{search.setText("");search.setHint("⌕  Rechercher…");search.clearFocus();}finally{suppressSearchWatcher=false;}updateChips();TextView targetNav=navViews.get(target);if(targetNav!=null)search.setNextFocusLeftId(targetNav.getId());
 if(catalogScroll!=null)catalogScroll.scrollTo(0,0);
 if(isWebSection(target)){showSiteWebView(webUrlFor(target));return;}
        hideMtvWebView();
 if(chipScroll!=null)chipScroll.setVisibility("ACCUEIL".equals(target)?View.GONE:View.VISIBLE);
 if(target.equals("PARAMÈTRES")){
     if(list!=null)list.removeAllViews();
     if(catalogScroll!=null)catalogScroll.setVisibility(View.GONE);
     if(catalogRecycler!=null)catalogRecycler.setVisibility(View.GONE);
     if(catalogEmpty!=null)catalogEmpty.setVisibility(View.GONE);
     if(playerArea!=null)playerArea.setVisibility(View.GONE);
     showSettings();
     return;
 }
 renderList();
 {TextView selectedNav=navViews.get(target);if(selectedNav!=null)selectedNav.requestFocus();}
}
    private void updateChips(){if(chips==null)return;chips.removeAllViews();if(chipScroll!=null)chipScroll.setVisibility(section.equals("ACCUEIL")?View.GONE:View.VISIBLE);String[] opts;if(section.equals("FAVORIS")){ArrayList<String> values=new ArrayList<>();values.add("Tout");values.addAll(favoriteGroups.keySet());values.add("＋ Créer une liste");opts=values.toArray(new String[0]);}else opts=new String[]{"Tout","Afrique","Europe","Asie","Amérique du Nord","Amérique du Sud","Océanie","France","Togo","Bénin","Côte d’Ivoire","Ghana","Nigeria","Sénégal","Cameroun","Congo","RDC","Afrique du Sud","Maroc","Algérie","Tunisie","Égypte","Kenya","Ouganda","Tanzanie","Éthiopie","Rwanda","Zambie","Royaume-Uni","Allemagne","Espagne","Italie","Portugal","Belgique","Pays-Bas","Suisse","Autriche","Suède","Norvège","Danemark","Grèce","Pologne","Russie","USA","Canada","Mexique","Brésil","Argentine","Colombie","Chili","Pérou","Uruguay","Équateur","Inde","Chine","Japon","Corée du Sud","Pakistan","Bangladesh","Indonésie","Philippines","Thaïlande","Vietnam","Malaisie","Singapour","Turquie","Arabie saoudite","Émirats arabes unis","Australie","Nouvelle-Zélande","Fidji","Papouasie-Nouvelle-Guinée"};int previousId=View.NO_ID;for(String value:opts){final String filter=value;TextView c=text(value,12,activeFilter.equals(value)?Color.WHITE:0xFFB8C4D8,true);c.setGravity(Gravity.CENTER);c.setPadding(dp(15),0,dp(15),0);c.setBackground(bg(activeFilter.equals(value)?ACCENT:CARD,18));c.setFocusable(true);c.setFocusableInTouchMode(true);c.setClickable(true);c.setId(View.generateViewId());c.setNextFocusUpId(search.getId());if(previousId!=View.NO_ID)c.setNextFocusLeftId(previousId);if(previousId!=View.NO_ID)chips.getChildAt(chips.getChildCount()-1).setNextFocusRightId(c.getId());previousId=c.getId();c.setOnFocusChangeListener((v,focus)->{if(focus){if(filter.equals(activeFilter)){GradientDrawable d=bg(ACCENT,18);d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);((TextView)v).setTextColor(Color.WHITE);}else{GradientDrawable d=bg(FOCUS_GOLD,18);d.setStroke(dp(2),FOCUS_RED);v.setBackground(d);((TextView)v).setTextColor(0xFF21180D);}Rect rect=new Rect();v.getDrawingRect(rect);chipScroll.requestChildRectangleOnScreen(v,rect,true);}else{v.setBackground(bg(filter.equals(activeFilter)?ACCENT:CARD,18));((TextView)v).setTextColor(filter.equals(activeFilter)?Color.WHITE:0xFFB8C4D8);}});c.setOnKeyListener((v,keyCode,event)->{if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;if(keyCode==KeyEvent.KEYCODE_DPAD_CENTER||keyCode==KeyEvent.KEYCODE_ENTER){v.performClick();return true;}if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT||keyCode==KeyEvent.KEYCODE_DPAD_LEFT){int idx=chips.indexOfChild(v),next=idx+(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT?1:-1);if(next>=0&&next<chips.getChildCount()){chips.getChildAt(next).requestFocus();return true;}}if(keyCode==KeyEvent.KEYCODE_DPAD_DOWN){focusFirstCatalogItem();return true;}return false;});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(38));p.rightMargin=dp(8);chips.addView(c,p);c.setOnClickListener(v->{if(section.equals("FAVORIS")&&filter.equals("＋ Créer une liste")){showCreateFavoriteGroup();return;}activeFilter=filter;maxRenderItems=preferredRenderBatchSize();updateChips();renderList();for(int i=0;i<chips.getChildCount();i++){View selected=chips.getChildAt(i);if(selected instanceof TextView&&filter.equals(((TextView)selected).getText().toString())){selected.requestFocus();break;}}});}search.setNextFocusDownId(chips.getChildAt(0).getId());}



    private final AssistantConversationMemory assistantMemory=new AssistantConversationMemory();
    private volatile boolean assistantFrenchOnly=false,assistantSportsOnly=false,assistantAvailableOnly=false;
    private boolean assistantApplyingQuery=false;

    private void showAssistantDialog(){
        final EditText commandInput=new EditText(this);
        commandInput.setSingleLine(true);
        commandInput.setTextColor(Color.WHITE);
        commandInput.setHintTextColor(MUTED);
        commandInput.setHint("Ex. : cherche France 24");
        commandInput.setTextSize(16);
        commandInput.setPadding(dp(14),dp(10),dp(14),dp(10));
        commandInput.setBackground(bg(CARD,12));
        TextView guidance=text("Je peux rechercher une chaîne ou un contenu, ouvrir une rubrique et consulter le diagnostic AutoPilot.\n\n"+assistantMemory.getContextHint()+"\n\nDernières demandes :\n"+assistantMemory.getRecentTurns(),13,MUTED,false);
        guidance.setPadding(0,0,0,dp(12));
        LinearLayout panel=column();
        panel.setPadding(dp(20),dp(8),dp(20),dp(4));
        panel.addView(guidance,new LinearLayout.LayoutParams(-1,-2));
        panel.addView(commandInput,new LinearLayout.LayoutParams(-1,dp(52)));
        new AlertDialog.Builder(this)
            .setTitle("Assistant intelligent MTv")
            .setView(panel)
            .setNeutralButton("🎙 Parler",(dialog,which)->requestVoiceSearch())
            .setNegativeButton("Fermer",null)
            .setPositiveButton("Envoyer",(dialog,which)->{
                String value=commandInput.getText()==null?"":commandInput.getText().toString().trim();
                if(!value.isEmpty())handleAssistantInput(value);
            }).show();
    }

    private static final int REQUEST_MT_VOICE_PERMISSION=7421;
    private static final int REQUEST_MT_VOICE_INPUT=7422;
    private void requestVoiceSearch(){
        if(android.os.Build.VERSION.SDK_INT>=23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},REQUEST_MT_VOICE_PERMISSION);return;
        }
        launchVoiceRecognizer();
    }
    private void launchVoiceRecognizer(){
        try{
            Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"fr-FR");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"fr-FR");
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT,"Parlez : chaîne, film, rubrique ou programme");
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3);
            startActivityForResult(intent,REQUEST_MT_VOICE_INPUT);
        }catch(android.content.ActivityNotFoundException error){
            Toast.makeText(this,"Aucun service de reconnaissance vocale n'est disponible sur cet appareil.",Toast.LENGTH_LONG).show();
        }catch(Exception error){
            android.util.Log.w("MTv-Voice","Voice recognizer unavailable",error);
            Toast.makeText(this,"La recherche vocale est momentanément indisponible.",Toast.LENGTH_SHORT).show();
        }
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==REQUEST_MT_VOICE_PERMISSION){
            if(grantResults.length>0&&grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)launchVoiceRecognizer();
            else Toast.makeText(this,"Autorise le microphone pour utiliser la recherche vocale.",Toast.LENGTH_SHORT).show();
        }
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_MT_VOICE_INPUT&&resultCode==RESULT_OK&&data!=null){
            ArrayList<String> matches=data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if(matches!=null&&!matches.isEmpty())handleAssistantInput(matches.get(0));
        }
    }
    private void handleAssistantInput(String spoken){
        String resolved=assistantMemory.resolve(spoken);
        AssistantIntentRouter.Result result=AssistantIntentRouter.interpret(resolved);
        assistantMemory.remember(spoken,result);
        if(result.type==AssistantIntentRouter.SEARCH){
            AssistantSearchCriteria criteria=AssistantSearchCriteria.parse(result.value);
            assistantFrenchOnly=criteria.frenchOnly;
            assistantSportsOnly=criteria.sportsOnly;
            assistantAvailableOnly=criteria.availableOnly;
            assistantApplyingQuery=true;
            search.setText(criteria.query.isEmpty()?result.value:criteria.query);
            assistantApplyingQuery=false;
            search.setSelection(search.length());maxRenderItems=preferredRenderBatchSize();renderList();
        }else if(result.type==AssistantIntentRouter.NAVIGATE){
            navigateTo(result.value);Toast.makeText(this,"Rubrique : "+result.value,Toast.LENGTH_SHORT).show();
        }else if(result.type==AssistantIntentRouter.DIAGNOSTIC){
            new AlertDialog.Builder(this).setTitle("Assistant MTv • Diagnostic")
                .setMessage(AutoPilotAdvisor.buildReport(this)).setPositiveButton("Fermer",null).show();
        }else if(result.type==AssistantIntentRouter.INFO){
            new AlertDialog.Builder(this).setTitle("Assistant MTv").setMessage(result.value).setPositiveButton("Compris",null).show();
        }else{
            new AlertDialog.Builder(this).setTitle("Assistant MTv").setMessage(AssistantIntentRouter.helpText()).setPositiveButton("Fermer",null).show();
        }
    }

    private void executeIo(Runnable task){executeIo(task,0);}
     private void executeIo(Runnable task,int retry){
         if(destroyed||task==null||io.isShutdown())return;
         final long queuedAt=SystemClock.elapsedRealtime();
         try{io.execute(()->{
             long startedAt=SystemClock.elapsedRealtime();
             PerformanceDiagnostics.record(this,"Attente file IO",startedAt-queuedAt,io.getQueue().size());
             try{task.run();}
             finally{PerformanceDiagnostics.record(this,"Traitement arrière-plan",SystemClock.elapsedRealtime()-startedAt,io.getQueue().size());}
         });}catch(RejectedExecutionException ex){
             PerformanceDiagnostics.record(this,"Saturation file IO",0L,io.getQueue().size()+1);
             if(!destroyed&&!io.isShutdown()&&retry<3){
                 long delay=250L*(retry+1);
                 android.util.Log.w("MTv-IO","Background queue saturated; retry "+(retry+1)+"/3 in "+delay+" ms");
                 mainHandler.postDelayed(()->executeIo(task,retry+1),delay);
             }else android.util.Log.w("MTv-IO","Background task skipped after bounded retries",ex);
         }
     }
     private void postUi(Runnable task){
        if(task==null||destroyed)return;
        mainHandler.post(()->{
            if(destroyed||isFinishing())return;
            long uiStartedAt=SystemClock.elapsedRealtime();
            try{task.run();}
            catch(Exception uiError){android.util.Log.e("MTv-UI","UI task failed",uiError);}
            finally{PerformanceDiagnostics.record(this,"Bloc UI principal",SystemClock.elapsedRealtime()-uiStartedAt,io.getQueue().size());}
        });
    }
    private void resetVideoFreezeWatchState(){videoFreezeLastRenderedFrames=-1;videoFreezeLastPositionMs=-1L;videoFreezeNoFrameSinceMs=0L;videoFreezeRecoveryUsed=false;videoFreezeFailureReported=false;}
    private void stopVideoFreezeWatchdog(){if(videoFreezeWatchdog!=null){mainHandler.removeCallbacks(videoFreezeWatchdog);videoFreezeWatchdog=null;}resetVideoFreezeWatchState();}
    private void startVideoFreezeWatchdog(ExoPlayer target){
        stopVideoFreezeWatchdog();
        if(!activityStarted||target==null||player!=target||destroyed)return;
        videoFreezeWatchdog=()->{
            if(!activityStarted||destroyed||player!=target){stopVideoFreezeWatchdog();return;}
            try{checkVideoFreeze(target);}catch(RuntimeException monitorError){android.util.Log.w("MTv-Player","Video freeze monitor skipped safely",monitorError);}
            if(videoFreezeWatchdog!=null&&player==target&&activityStarted&&!destroyed)mainHandler.postDelayed(videoFreezeWatchdog,5000L);
        };
        mainHandler.postDelayed(videoFreezeWatchdog,5000L);
    }
    @androidx.media3.common.util.UnstableApi
    private void checkVideoFreeze(ExoPlayer target){
        if(player!=target||target.getPlaybackState()!=Player.STATE_READY||!target.getPlayWhenReady()||!target.isPlaying()){
            videoFreezeLastRenderedFrames=-1;videoFreezeLastPositionMs=-1L;videoFreezeNoFrameSinceMs=0L;return;
        }
        if(target.getVideoFormat()==null){videoFreezeLastRenderedFrames=-1;videoFreezeLastPositionMs=-1L;videoFreezeNoFrameSinceMs=0L;return;}
        androidx.media3.exoplayer.DecoderCounters counters=target.getVideoDecoderCounters();
        if(counters==null){videoFreezeLastRenderedFrames=-1;videoFreezeLastPositionMs=-1L;videoFreezeNoFrameSinceMs=0L;return;}
        counters.ensureUpdated();
        int rendered=counters.renderedOutputBufferCount;
        long position=target.getCurrentPosition();
        long now=android.os.SystemClock.elapsedRealtime();
        if(videoFreezeLastRenderedFrames<0||rendered>videoFreezeLastRenderedFrames||rendered<videoFreezeLastRenderedFrames){
            videoFreezeNoFrameSinceMs=0L;
        }else if(videoFreezeLastPositionMs>=0L&&position>videoFreezeLastPositionMs+1000L){
            if(videoFreezeNoFrameSinceMs==0L)videoFreezeNoFrameSinceMs=now;
            if(now-videoFreezeNoFrameSinceMs>=18000L){
                MediaEntry entry=currentEntry;
                String freezeUrl=entry!=null&&entry.url!=null?entry.url:lastPlayedUrl;
                if(prefs!=null)prefs.edit().putLong("smart_repair_last_video_freeze_at",System.currentTimeMillis()).apply();
                if(!videoFreezeRecoveryUsed){
                    videoFreezeRecoveryUsed=true;
                    PlaybackDiagnostics.record(this,4002,safeHost(freezeUrl),"VideoFreezeRecovery");
                    if(prefs!=null)prefs.edit().putInt("smart_repair_video_freeze_recoveries",prefs.getInt("smart_repair_video_freeze_recoveries",0)+1).apply();
                    int index=target.getCurrentMediaItemIndex();
                    try{
                        // Repositionnement court pour forcer Media3 à réaligner le décodeur sans recréer toute l'application.
                        if(entry!=null&&("live".equals(entry.type)||"m3u".equals(entry.type)))target.seekToDefaultPosition(index);
                        else target.seekTo(index,Math.max(0L,position-2000L));
                        target.play();
                        videoFreezeNoFrameSinceMs=now;
                        videoFreezeLastRenderedFrames=-1;
                        videoFreezeLastPositionMs=-1L;
                        android.util.Log.w("MTv-Player","Video frames stalled while playback position advanced; one bounded recovery requested for host="+safeHost(freezeUrl));
                        if(status!=null)status.setText("Image bloquée détectée • récupération du lecteur en cours…");
                    }catch(RuntimeException recoveryError){android.util.Log.w("MTv-Player","Video freeze recovery failed safely",recoveryError);}
                }else if(!videoFreezeFailureReported){
                    videoFreezeFailureReported=true;
                    PlaybackDiagnostics.record(this,4003,safeHost(freezeUrl),"VideoFreezePersistedAfterRecovery");
                    android.util.Log.e("MTv-Player","Video frames did not resume after the single recovery attempt; automatic retries stopped for this channel");
                    if(status!=null)status.setText("Image toujours bloquée • change de chaîne pour relancer le décodeur.");
                }
            }
        }else if(videoFreezeLastPositionMs>=0L&&position<=videoFreezeLastPositionMs){videoFreezeNoFrameSinceMs=0L;}
        videoFreezeLastRenderedFrames=rendered;
        videoFreezeLastPositionMs=position;
    }
    private void releasePlayer(){
        stopVideoFreezeWatchdog();
        if(pendingPlaybackRetry!=null){mainHandler.removeCallbacks(pendingPlaybackRetry);pendingPlaybackRetry=null;}
        if(playbackSaveRunnable!=null){mainHandler.removeCallbacks(playbackSaveRunnable);playbackSaveRunnable=null;}
        transientRetryAttempts.clear();failedInCurrentRun.clear();currentEntry=null;
        ExoPlayer oldPlayer=player;
        PlayerView oldView=playerView;
        LinearLayout oldToolbar=playerToolbar;
        try{if(playerFullscreen&&oldView!=null)togglePlayerExpanded();}catch(Exception e){android.util.Log.w("MTv-Player","Unable to leave fullscreen cleanly",e);}
        player=null;playerView=null;playerToolbar=null;
        playerFullscreen=false;playerExpanded=false;
        try{if(sidebarShell!=null)sidebarShell.setVisibility(View.VISIBLE);if(sidebarScroll!=null)sidebarScroll.setVisibility(View.VISIBLE);if(sidebar!=null)sidebar.setVisibility(View.VISIBLE);if(content!=null)for(int i=0;i<content.getChildCount();i++)content.getChildAt(i).setVisibility(View.VISIBLE);}catch(Exception e){android.util.Log.w("MTv-Player","Unable to restore layout",e);}
        try{if(oldView!=null){oldView.setPlayer(null);if(oldView.getParent() instanceof ViewGroup)((ViewGroup)oldView.getParent()).removeView(oldView);}}catch(Exception e){android.util.Log.w("MTv-Player","Unable to detach player view",e);}
        try{if(playerArea!=null)playerArea.setOrientation(LinearLayout.HORIZONTAL);if(catalogContainer!=null&&playerArea!=null&&catalogContainer.getParent()!=playerArea)playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(-1,-1));}catch(Exception e){android.util.Log.w("MTv-Player","Unable to restore catalogue",e);}
        try{if(oldToolbar!=null&&oldToolbar.getParent() instanceof ViewGroup)((ViewGroup)oldToolbar.getParent()).removeView(oldToolbar);if(playerArea!=null)for(int i=playerArea.getChildCount()-1;i>=0;i--){View child=playerArea.getChildAt(i);if(child instanceof LinearLayout&&child!=catalogContainer&&((LinearLayout)child).getChildCount()==0)playerArea.removeViewAt(i);}}catch(Exception e){android.util.Log.w("MTv-Player","Unable to clean player controls",e);}
        try{if(oldPlayer!=null)oldPlayer.release();}catch(Exception e){android.util.Log.w("MTv-Player","Player release failed",e);}
    }
    private HttpURLConnection open(String address)throws Exception{URL u=new URL(address);HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setConnectTimeout(10000);c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent","GLOBAL-TV-Android/5.0");
        c.setRequestProperty("Accept","*/*");
        c.setInstanceFollowRedirects(true);
        return c;}
    private String get(String address)throws Exception{HttpURLConnection c=open(address);try{int code=c.getResponseCode();InputStream in=code>=200&&code<300?c.getInputStream():c.getErrorStream();if(code<200||code>=300)throw new IOException("Serveur HTTP "+code);if(in==null)throw new IOException("Réponse vide du serveur");
            try(InputStream stream=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n,total=0;
                while((n=stream.read(b))!=-1){total+=n;if(total>15*1024*1024)throw new IOException("Réponse trop volumineuse (limite 15 Mo)");out.write(b,0,n);}
                return out.toString("UTF-8");
            }}finally{c.disconnect();}}
    private void requestDatabaseSearch(String query){
    String key=query==null?"":query.trim().toLowerCase(Locale.ROOT);
    if(key.isEmpty()){
        databaseSearchRequestId++;
        databaseSearchQuery="";
        databaseSearchResults.clear();
        progressiveSearchRequestId++;
        return;
    }
    if(key.equals(databaseSearchQuery))return;
    progressiveSearchRequestId++;
    progressiveSearchInFlight=false;
    databaseSearchQuery=key;
    final int request=++databaseSearchRequestId;
    databaseSearchResults.clear();
    ArrayList<String> tokenList=new ArrayList<>();
    for(String token:key.split("\\s+")){
        String normalized=epgLookupKey(token);
        if(!normalized.isEmpty()&&!tokenList.contains(normalized))tokenList.add(normalized);
    }
    if(tokenList.isEmpty())return;
    final String[] tokens=tokenList.toArray(new String[0]);
    progressiveSearchTokens=tokens.clone();
    executeIo(()->{
        ArrayList<MediaEntry> found=new ArrayList<>();
        try{
            CatalogDao dao=CatalogDatabase.getInstance(getApplicationContext()).catalogDao();
            LinkedHashMap<String,CatalogEntryEntity> candidates=new LinkedHashMap<>();
            for(String token:tokens){
                for(CatalogEntryEntity row:dao.searchToken(token,MAX_CATALOG_ITEMS)){
                    if(row!=null&&row.id!=null)candidates.put(row.id,row);
                }
            }
            for(CatalogEntryEntity row:candidates.values()){
                StringBuilder fields=new StringBuilder(192);
                String[] values={row.normalizedName,row.normalizedGroup,epgLookupKey(row.type),epgLookupKey(row.tvgId),
                    epgLookupKey(row.plot),epgLookupKey(row.rating),epgLookupKey(row.year),epgLookupKey(row.duration),epgLookupKey(row.tvgLanguage),
                    epgLookupKey(row.genre),epgLookupKey(row.cast),epgLookupKey(row.director),epgLookupKey(row.seriesTitle)};
                for(String value:values)if(value!=null&&!value.isEmpty())fields.append(value).append(' ');
                String haystack=fields.toString();
                boolean matches=true;
                for(String token:tokens)if(!haystack.contains(token)){matches=false;break;}
                if(!matches)continue;
                MediaEntry entry=new MediaEntry(row.name,row.url,row.groupName,row.logo,row.type);
                entry.id=row.entryId;entry.container=row.container;entry.tvgId=row.tvgId;entry.tvgLanguage=row.tvgLanguage;entry.sourceId=row.sourceId;
                entry.plot=row.plot;entry.rating=row.rating;entry.year=row.year;entry.duration=row.duration;
                entry.genre=row.genre;entry.cast=row.cast;entry.director=row.director;
                entry.seasonNumber=row.seasonNumber;entry.episodeNumber=row.episodeNumber;entry.seriesTitle=row.seriesTitle;
                found.add(entry);
            }
        }catch(Exception error){
            android.util.Log.w("MTv-Catalog","Room search failed",error);
        }
        final ArrayList<MediaEntry> results=found;
        postUi(()->{
            if(request!=databaseSearchRequestId||!key.equals(databaseSearchQuery))return;
            databaseSearchResults.clear();
            databaseSearchResults.addAll(results);
            normalizedSearchIndex.clear();normalizedSectionTextCache.clear();
            requestProgressiveM3uSearch(key,tokens,request);
            renderList();
        });
    });
}
private void mergeProgressiveSearchResults(List<MediaEntry> results){
 HashSet<String> identities=new HashSet<>();
 for(MediaEntry entry:all)if(entry!=null)identities.add(catalogSearchIdentity(entry));
 for(MediaEntry entry:databaseSearchResults)if(entry!=null)identities.add(catalogSearchIdentity(entry));
 if(results!=null)for(MediaEntry entry:results)if(entry!=null&&identities.add(catalogSearchIdentity(entry)))databaseSearchResults.add(entry);
}
private String progressiveCursorPreferenceKey(String address,String query){return "progressive_m3u_cursor_"+key(address+"\\u001f"+epgLookupKey(query));}
private String progressiveVersionPreferenceKey(String address,String query){return "progressive_m3u_version_"+key(address+"\\u001f"+epgLookupKey(query));}
private void requestProgressiveM3uSearch(String query,String[] tokens,int databaseRequest){
 if(query==null||query.trim().length()<2||tokens==null||tokens.length==0)return;
 final ArrayList<String> sources;
 synchronized(incompleteM3uSources){if(incompleteM3uSources.isEmpty())return;sources=new ArrayList<>(incompleteM3uSources);}
 final HashSet<String> existingIdentities=new HashSet<>();
 for(MediaEntry entry:all)if(entry!=null)existingIdentities.add(catalogSearchIdentity(entry));
 for(MediaEntry entry:databaseSearchResults)if(entry!=null)existingIdentities.add(catalogSearchIdentity(entry));
 if(progressiveSearchInFlight)return;
 progressiveSearchInFlight=true;
 final int request=++progressiveSearchRequestId;
 executeIo(()->{
  ArrayList<MediaEntry> found=new ArrayList<>();
  HashSet<String> identities=new HashSet<>(existingIdentities);
  long totalChars=0L;
  for(String address:sources){
   if(request!=progressiveSearchRequestId||databaseRequest!=databaseSearchRequestId||destroyed||found.size()>=120||totalChars>=24L*1024L*1024L)break;
   HttpURLConnection connection=null;
   String cursorKey=progressiveCursorPreferenceKey(address,query);
   long cursorLines=prefs.getLong(cursorKey,0L);
   long safeCursorLines=cursorLines;
   boolean reachedEnd=false;
   try{
    connection=open(address);
    int code=connection.getResponseCode();
    if(code<200||code>=300)continue;
    String etag=connection.getHeaderField("ETag");
    String lastModified=connection.getHeaderField("Last-Modified");
    String contentLength=connection.getHeaderField("Content-Length");
    String sourceVersion=(etag==null?"":etag)+"|"+(lastModified==null?"":lastModified)+"|"+(contentLength==null?"":contentLength);
    String versionKey=progressiveVersionPreferenceKey(address,query);
    String previousVersion=prefs.getString(versionKey,"");
    if(!previousVersion.isEmpty()&&!sourceVersion.equals("||")&&!previousVersion.equals(sourceVersion)){
     cursorLines=0L;safeCursorLines=0L;prefs.edit().remove(cursorKey).apply();
    }
    if(!sourceVersion.equals("||"))prefs.edit().putString(versionKey,sourceVersion).apply();
    if(cursorLines<0L)continue;
    InputStream input=connection.getInputStream();
    if(input==null)continue;
    try(BufferedReader reader=new BufferedReader(new InputStreamReader(input,"UTF-8"))){
     long lineNumber=0L;
     while(lineNumber<cursorLines){
      String skipped=readBoundedPlaylistLine(reader);
      if(skipped==null){reachedEnd=true;break;}
      lineNumber++;
     }
     String line,name=null,group="Autres",logo="",tvgId="",tvgLanguage="";
     long sourceChars=0L;
     while(!reachedEnd&&found.size()<120){
      if(request!=progressiveSearchRequestId||databaseRequest!=databaseSearchRequestId||destroyed)break;
      line=readBoundedPlaylistLine(reader);
      if(line==null){reachedEnd=true;break;}
      lineNumber++;
      sourceChars+=line.length()+1L;totalChars+=line.length()+1L;
      if(sourceChars>12L*1024L*1024L||totalChars>24L*1024L*1024L)break;
      line=line.trim();if(line.startsWith("\uFEFF"))line=line.substring(1);
      if(line.startsWith("#EXTINF:")){
       name=line.substring(line.lastIndexOf(',')+1).trim();group="Autres";logo="";tvgId="";tvgLanguage="";
       int g=line.indexOf("group-title=\"");
       if(g>=0){int e=line.indexOf('"',g+13);if(e>g)group=line.substring(g+13,e);}
       int tid=line.indexOf("tvg-id=\"");
       if(tid>=0){int e=line.indexOf('"',tid+8);if(e>tid)tvgId=line.substring(tid+8,e);}
       int l=line.indexOf("tvg-logo=\"");
       if(l>=0){int e=line.indexOf('"',l+10);if(e>l)logo=line.substring(l+10,e);}
      }else if(!line.isEmpty()&&!line.startsWith("#")&&name!=null){
       if(line.startsWith("http://")||line.startsWith("https://")){
        String searchable=epgLookupKey(name+" "+group+" "+tvgId);
        boolean matches=true;for(String token:tokens)if(!searchable.contains(token)){matches=false;break;}
        if(matches){
         MediaEntry candidate=new MediaEntry(name,line,group,logo,"m3u");candidate.tvgId=tvgId;candidate.tvgLanguage=tvgLanguage;
         String host=Uri.parse(address).getHost();candidate.sourceId=host==null?"M3U":host;
         String identity=catalogSearchIdentity(candidate);
         if(identities.add(identity))found.add(candidate);
        }
       }
       safeCursorLines=lineNumber;
       name=null;tvgId="";
      }
     }
    }
    if(reachedEnd){
     prefs.edit().putLong(cursorKey,-1L).apply();
    }else if(safeCursorLines>cursorLines){
     prefs.edit().putLong(cursorKey,safeCursorLines).apply();
    }
   }catch(Exception error){android.util.Log.w("MTv-Search","Progressive playlist search failed",error);}
   finally{if(connection!=null)connection.disconnect();}
  }
  synchronized(incompleteM3uSources){
   prefs.edit().putStringSet("incomplete_m3u_sources",new HashSet<>(incompleteM3uSources)).apply();
  }
  final ArrayList<MediaEntry> results=found;
  postUi(()->{
   if(request==progressiveSearchRequestId)progressiveSearchInFlight=false;
   if(request!=progressiveSearchRequestId||databaseRequest!=databaseSearchRequestId||!query.equals(databaseSearchQuery))return;
   progressiveSearchCacheQuery=query;progressiveSearchCacheAt=SystemClock.elapsedRealtime();
   progressiveSearchResults.clear();progressiveSearchResults.addAll(results);
   mergeProgressiveSearchResults(results);
   normalizedSearchIndex.clear();normalizedSectionTextCache.clear();renderList();
  });
 });
}


    private boolean isProgressiveCategorySection(String value){
        return "TV EN DIRECT".equals(value)||"FILMS".equals(value)||"SÉRIES".equals(value)||"ANIMÉS".equals(value)
            ||"SPORTS".equals(value)||"CINÉMA".equals(value)||"DIVERTISSEMENT".equals(value)||"JEUNESSE".equals(value)
            ||"MAGAZINE".equals(value)||"DOCUMENTAIRE".equals(value)||"INFOS".equals(value)||"MUSIQUE".equals(value)||"ÉDUCATION".equals(value)||"RELIGION".equals(value)
            ||"SCIENCE & TECHNOLOGIE".equals(value)||"NOVELAS".equals(value)||"RADIO".equals(value);
    }
    private String progressiveCategoryCursorKey(String address,String targetSection){return "progressive_category_cursor_"+key(address+"|"+targetSection);}
    private String progressiveCategoryVersionKey(String address,String targetSection){return "progressive_category_version_"+key(address+"|"+targetSection);}
    private void scheduleProgressiveCategoryContinuation(String targetSection,int scanGeneration){
        mainHandler.postDelayed(()->{
            if(destroyed||scanGeneration!=progressiveCategoryScanGeneration||!targetSection.equals(section)||!hasWindowFocus()
                    ||(search!=null&&!search.getText().toString().trim().isEmpty()))return;
            if(player!=null&&player.isPlaying()){
                scheduleProgressiveCategoryContinuation(targetSection,scanGeneration);
                return;
            }
            requestProgressiveCategoryScan(targetSection);
        },30000L);
    }

    private void requestProgressiveCategoryScan(String targetSection){
        if(destroyed||prefs==null||m3uCatalogLoading||!"M3U".equals(sourceMode)||!isProgressiveCategorySection(targetSection)||progressiveSearchInFlight)return;
        if(progressiveCategoryScanInFlight){pendingProgressiveCategorySection=targetSection;return;}
        if(player!=null&&player.isPlaying())return;
        long now=System.currentTimeMillis();String cooldownKey="progressive_category_last_"+key(targetSection);
        long last=prefs.getLong(cooldownKey,0L);if(last>0L&&now>=last&&now-last<20000L)return;
        final ArrayList<String> sources;
        synchronized(incompleteM3uSources){if(incompleteM3uSources.isEmpty())return;sources=new ArrayList<>(incompleteM3uSources);}
        String orderKey="progressive_category_next_source_"+key(targetSection);int startIndex=prefs.getInt(orderKey,0)%sources.size();if(startIndex<0)startIndex+=sources.size();
        ArrayList<String> orderedSources=new ArrayList<>(sources.size());for(int i=0;i<sources.size();i++)orderedSources.add(sources.get((startIndex+i)%sources.size()));
        prefs.edit().putInt(orderKey,(startIndex+1)%sources.size()).apply();
        final List<MediaEntry> scanSnapshot=catalogSnapshot;
        progressiveCategoryScanInFlight=true;prefs.edit().putLong(cooldownKey,now).apply();
        final int scanGeneration=progressiveCategoryScanGeneration;
        try{io.execute(()->{
            HashSet<String> existingUrls=new HashSet<>();
            for(MediaEntry entry:scanSnapshot)if(entry!=null&&entry.url!=null&&!entry.url.isEmpty())existingUrls.add(entry.url);
            final int remainingCapacity=MAX_CATALOG_ITEMS-existingUrls.size();
            if(remainingCapacity<=0){progressiveCategoryScanInFlight=false;return;}
            ArrayList<MediaEntry> found=new ArrayList<>();HashSet<String> knownUrls=new HashSet<>(existingUrls);long totalChars=0L;long scanStartedAt=SystemClock.elapsedRealtime();
            try{
                for(String address:orderedSources){
                    if(player!=null&&player.isPlaying())break;
                    if(destroyed||scanGeneration!=progressiveCategoryScanGeneration||SystemClock.elapsedRealtime()-scanStartedAt>4500L||found.size()>=Math.min(MAX_PROGRESSIVE_CATEGORY_BATCH,remainingCapacity)||totalChars>=1536L*1024L)break;
                    HttpURLConnection connection=null;String cursorKey=progressiveCategoryCursorKey(address,targetSection);
                    long initialCursor=prefs.getLong("m3u_initial_cursor_"+key(address),0L);
                    long initialByteCursor=prefs.getLong("m3u_initial_byte_cursor_"+key(address),0L);
                    long cursorLines=prefs.getLong(cursorKey,initialCursor);if(cursorLines<0L)continue;
                    String byteCursorKey=cursorKey+"_bytes";long cursorBytes=prefs.getLong(byteCursorKey,initialByteCursor);
                    long safeCursorLines=cursorLines,safeCursorBytes=cursorBytes;boolean reachedEnd=false;int foundBeforeSource=found.size();
                    try{
                        long requestedCursorBytes=cursorBytes;
                        connection=open(address);connection.setConnectTimeout(3500);connection.setReadTimeout(1400);
                        if(cursorBytes>0L)connection.setRequestProperty("Range","bytes="+cursorBytes+"-");
                        int code=connection.getResponseCode();
                        if(code==416){if(cursorBytes>initialByteCursor||cursorLines>initialCursor){prefs.edit().putLong(cursorKey,initialCursor).putLong(byteCursorKey,initialByteCursor).remove(progressiveCategoryVersionKey(address,targetSection)).apply();}else if(cursorBytes>0L||cursorLines>0L){prefs.edit().putLong(cursorKey,0L).putLong(byteCursorKey,0L).remove(progressiveCategoryVersionKey(address,targetSection)).apply();}else{prefs.edit().putLong(cursorKey,-1L).putLong(byteCursorKey,-1L).apply();}continue;}
                        if(code!=200&&code!=206)continue;boolean rangeAccepted=code==206;
                        String etag=connection.getHeaderField("ETag"),lastModified=connection.getHeaderField("Last-Modified"),contentLength=connection.getHeaderField("Content-Length");
                        String contentRange=connection.getHeaderField("Content-Range");if(rangeAccepted){contentLength=contentRange!=null&&contentRange.contains("/")?contentRange.substring(contentRange.lastIndexOf('/')+1):"";}
                        String sourceVersion=(etag==null?"":etag)+"|"+(lastModified==null?"":lastModified)+"|"+(contentLength==null?"":contentLength);
                        String versionKey=progressiveCategoryVersionKey(address,targetSection),previousVersion=prefs.getString(versionKey,"");
                        if(!previousVersion.isEmpty()&&!sourceVersion.equals("||")&&!previousVersion.equals(sourceVersion)){
                            cursorLines=initialCursor;cursorBytes=initialByteCursor;safeCursorLines=initialCursor;safeCursorBytes=initialByteCursor;
                            prefs.edit().putLong(cursorKey,cursorLines).putLong(byteCursorKey,cursorBytes).putString(versionKey,sourceVersion).apply();
                            if(cursorBytes!=requestedCursorBytes)continue;
                        }else if(!sourceVersion.equals("||"))prefs.edit().putString(versionKey,sourceVersion).apply();
                        InputStream input=connection.getInputStream();if(input==null)continue;
                        try(CountingPlaylistInputStream reader=new CountingPlaylistInputStream(input)){
                            long baseByteOffset=rangeAccepted?cursorBytes:0L;
                            if(!rangeAccepted&&cursorBytes>0L){
                                while(reader.bytesRead<cursorBytes&&SystemClock.elapsedRealtime()-scanStartedAt<=4500L){long skipped=reader.skip(cursorBytes-reader.bytesRead);if(skipped<=0L){if(reader.read()==-1){reachedEnd=true;break;}}}
                                if(reader.bytesRead<cursorBytes&&!reachedEnd)continue;
                                if(reachedEnd){prefs.edit().putLong(cursorKey,-1L).putLong(byteCursorKey,-1L).apply();continue;}
                            }else if(!rangeAccepted&&cursorLines>0L){
                                long skippedLines=0L;
                                while(skippedLines<cursorLines&&SystemClock.elapsedRealtime()-scanStartedAt<=4500L){String skipped=readBoundedPlaylistLine(reader);if(skipped==null){reachedEnd=true;break;}skippedLines++;}
                                if(skippedLines<cursorLines&&!reachedEnd)continue;
                                if(reachedEnd){prefs.edit().putLong(cursorKey,-1L).putLong(byteCursorKey,-1L).apply();continue;}
                            }
                            long lineNumber=cursorLines;
                            String line,name=null,group="Autres",logo="",tvgId="",tvgLanguage="";long sourceChars=0L;
                            while(!reachedEnd&&scanGeneration==progressiveCategoryScanGeneration&&(player==null||!player.isPlaying())&&SystemClock.elapsedRealtime()-scanStartedAt<=4500L&&found.size()-foundBeforeSource<20&&found.size()<Math.min(MAX_PROGRESSIVE_CATEGORY_BATCH,remainingCapacity)){
                                if(destroyed)break;line=readBoundedPlaylistLine(reader);if(line==null){reachedEnd=true;break;}
                                lineNumber++;long lineSize=line.length()+1L;sourceChars+=lineSize;totalChars+=lineSize;
                                if(sourceChars>512L*1024L||totalChars>1536L*1024L)break;
                                line=line.trim();if(line.startsWith("\uFEFF"))line=line.substring(1);
                                if(line.startsWith("#EXTINF:")){
                                    name=line.substring(line.lastIndexOf(',')+1).trim();group="Autres";logo="";tvgId="";tvgLanguage="";
                                    int g=line.indexOf("group-title=\"");if(g>=0){int e=line.indexOf('"',g+13);if(e>g)group=line.substring(g+13,e);}
                                    int tid=line.indexOf("tvg-id=\"");if(tid>=0){int e=line.indexOf('"',tid+8);if(e>tid)tvgId=line.substring(tid+8,e);}
                                    int l=line.indexOf("tvg-logo=\"");if(l>=0){int e=line.indexOf('"',l+10);if(e>l)logo=line.substring(l+10,e);}tvgLanguage=m3uAttributeValue(line,"tvg-language");
                                }else if(!line.isEmpty()&&!line.startsWith("#")&&name!=null){
                                    if(line.startsWith("http://")||line.startsWith("https://")){
                                        MediaEntry candidate=new MediaEntry(name,line,group,logo,"m3u");candidate.tvgId=tvgId;candidate.tvgLanguage=tvgLanguage;
                                        String host=Uri.parse(address).getHost();candidate.sourceId=host==null?"M3U":host;
                                        if(matchSection(candidate,targetSection)&&knownUrls.add(candidate.url))found.add(candidate);
                                    }
                                    safeCursorLines=lineNumber;safeCursorBytes=baseByteOffset+reader.bytesRead;name=null;tvgId="";
                                }
                            }
                        }
                        if(reachedEnd)prefs.edit().putLong(cursorKey,-1L).putLong(byteCursorKey,-1L).apply();
                        else if(safeCursorLines>cursorLines||safeCursorBytes>cursorBytes)prefs.edit().putLong(cursorKey,safeCursorLines).putLong(byteCursorKey,safeCursorBytes).apply();
                    }catch(Exception error){android.util.Log.w("MTv-Catalog","Progressive category scan failed for "+targetSection,error);}
                    finally{if(connection!=null)connection.disconnect();}
                }
                if(scanGeneration==progressiveCategoryScanGeneration&&!destroyed&&!m3uCatalogLoading&&"M3U".equals(sourceMode)&&!found.isEmpty())persistAdditionalCatalogEntries(found,scanGeneration);
            }finally{
                progressiveCategoryScanInFlight=false;
                String queuedSection=pendingProgressiveCategorySection;pendingProgressiveCategorySection="";
                if(!queuedSection.isEmpty())mainHandler.postDelayed(()->{if(!destroyed&&!m3uCatalogLoading&&queuedSection.equals(section))requestProgressiveCategoryScan(queuedSection);},1200L);
            }
            if(scanGeneration!=progressiveCategoryScanGeneration)return;
            boolean hasMoreSources=false;
            for(String address:sources){long initial=prefs.getLong("m3u_initial_cursor_"+key(address),0L);long cursor=prefs.getLong(progressiveCategoryCursorKey(address,targetSection),initial);if(cursor>=0L){hasMoreSources=true;break;}}
            if(hasMoreSources&&!destroyed&&existingUrls.size()+found.size()<MAX_CATALOG_ITEMS){
                scheduleProgressiveCategoryContinuation(targetSection,scanGeneration);
            }
            if(found.isEmpty()||destroyed)return;
            final ArrayList<MediaEntry> additions=found;
            postUi(()->{
                if(destroyed||scanGeneration!=progressiveCategoryScanGeneration)return;HashSet<String> currentUrls=new HashSet<>();
                for(MediaEntry entry:all)if(entry!=null&&entry.url!=null)currentUrls.add(entry.url);
                int added=0;for(MediaEntry entry:additions){if(all.size()>=MAX_CATALOG_ITEMS)break;if(entry!=null&&entry.url!=null&&currentUrls.add(entry.url)){all.add(entry);added++;}}
                if(added>0){publishCatalogSnapshot();homeFeaturedCache=null;normalizedSearchIndex.clear();normalizedSectionTextCache.clear();if(targetSection.equals(section)&&(search==null||search.getText().toString().trim().isEmpty()))renderList();}
            });
        });}catch(RejectedExecutionException rejected){progressiveCategoryScanInFlight=false;android.util.Log.w("MTv-Catalog","Category scan deferred: background queue is full",rejected);}
    }
    private void persistAdditionalCatalogEntries(List<MediaEntry> entries,int scanGeneration){
        if(entries==null||entries.isEmpty()||destroyed||m3uCatalogLoading||!"M3U".equals(sourceMode)||scanGeneration!=progressiveCategoryScanGeneration)return;
        try{
            CatalogDao dao=CatalogDatabase.getInstance(getApplicationContext()).catalogDao();ArrayList<CatalogEntryEntity> batch=new ArrayList<>(100);
            for(MediaEntry entry:entries){
                if(destroyed||m3uCatalogLoading||scanGeneration!=progressiveCategoryScanGeneration||!"M3U".equals(sourceMode))break;if(entry==null||entry.url==null||entry.url.isEmpty())continue;
                CatalogEntryEntity row=new CatalogEntryEntity();
                String identity=entry.url+"\\u001F"+(entry.name==null?"":entry.name)+"\\u001F"+(entry.group==null?"":entry.group)+"\\u001F"+(entry.tvgId==null?"":entry.tvgId)+"\\u001F"+(entry.type==null?"":entry.type);
                row.id=key(identity);row.url=entry.url;row.name=entry.name==null?"":entry.name;row.normalizedName=epgLookupKey(row.name);
                row.groupName=entry.group==null?"":entry.group;row.normalizedGroup=epgLookupKey(row.groupName);row.type=entry.type==null?"":entry.type;
                row.sourceId=entry.sourceId==null?"":entry.sourceId;row.logo=entry.logo==null?"":entry.logo;row.tvgId=entry.tvgId==null?"":entry.tvgId;row.tvgLanguage=entry.tvgLanguage==null?"":entry.tvgLanguage;
                row.container=entry.container==null?"":entry.container;row.entryId=entry.id==null?"":entry.id;row.plot=entry.plot==null?"":entry.plot;
                row.rating=entry.rating==null?"":entry.rating;row.year=entry.year==null?"":entry.year;row.duration=entry.duration==null?"":entry.duration;
                row.genre=entry.genre==null?"":entry.genre;row.cast=entry.cast==null?"":entry.cast;row.director=entry.director==null?"":entry.director;
                row.seasonNumber=entry.seasonNumber;row.episodeNumber=entry.episodeNumber;row.seriesTitle=entry.seriesTitle==null?"":entry.seriesTitle;
                row.updatedAt=System.currentTimeMillis();batch.add(row);
            }
            if(!batch.isEmpty()&&!destroyed&&!m3uCatalogLoading&&"M3U".equals(sourceMode)&&scanGeneration==progressiveCategoryScanGeneration){dao.upsertAll(batch);if(!destroyed&&scanGeneration==progressiveCategoryScanGeneration){dao.pruneToLimit(MAX_CATALOG_ITEMS);localDatabaseLoaded=false;localDatabaseSnapshot=Collections.emptyList();}}
        }catch(Exception error){android.util.Log.w("MTv-Catalog","Unable to persist progressive category entries",error);}
    }

    private MediaEntry fromCatalogRow(CatalogEntryEntity row){
 if(row==null||row.url==null||row.url.isEmpty())return null;
 MediaEntry entry=new MediaEntry(row.name,row.url,row.groupName,row.logo,row.type);
 entry.id=row.entryId;entry.container=row.container;entry.tvgId=row.tvgId;entry.tvgLanguage=row.tvgLanguage;entry.sourceId=row.sourceId;
 entry.plot=row.plot;entry.rating=row.rating;entry.year=row.year;entry.duration=row.duration;
 entry.genre=row.genre;entry.cast=row.cast;entry.director=row.director;
 entry.seasonNumber=row.seasonNumber;entry.episodeNumber=row.episodeNumber;entry.seriesTitle=row.seriesTitle;
 return entry;
}
private void loadCachedCatalogThenRefresh(){
 executeIo(()->{
  ArrayList<MediaEntry> cached=new ArrayList<>();
  try{
   CatalogDao dao=CatalogDatabase.getInstance(getApplicationContext()).catalogDao();
   int total=Math.min(MAX_CATALOG_ITEMS,Math.max(0,dao.count()));
   for(int offset=0;offset<total;offset+=500){
    if(destroyed)return;
    List<CatalogEntryEntity> page=dao.page(Math.min(500,total-offset),offset);
    if(page==null||page.isEmpty())break;
    for(CatalogEntryEntity row:page){MediaEntry entry=fromCatalogRow(row);if(entry!=null)cached.add(entry);}
   }
  }catch(Exception cacheError){android.util.Log.w("MTv-Catalog","Local cache unavailable; falling back to network",cacheError);}
  final ArrayList<MediaEntry> snapshot=cached;
  postUi(()->{
   if(destroyed)return;
   if(!snapshot.isEmpty()){
    all.clear();all.addAll(snapshot);publishCatalogSnapshot();homeFeaturedCache=null;normalizedSearchIndex.clear();normalizedSectionTextCache.clear();
    sourceMode="M3U";sourceLabel.setText("CATALOGUE LOCAL");
    status.setText(snapshot.size()+" chaînes disponibles • actualisation en arrière-plan");
    renderList();
    if(!splashLoadFinished){splashLoadFinished=true;if(brandSplash!=null){brandSplash.setMessage("CATALOGUE LOCAL DISPONIBLE");brandSplash.setProgressComplete();}mainHandler.postDelayed(()->finishBrandSplash(),1800L);}
   }
   loadAllPlaylists(false);
  });
 });
}
private boolean persistCatalogToDatabase(List<MediaEntry> entries,String fallbackSource,int request){return persistCatalogToDatabase(entries,fallbackSource,request,false);}
 private boolean persistCatalogToDatabase(List<MediaEntry> entries,String fallbackSource,int request,boolean m3uLoad){
 if(entries==null||entries.isEmpty()||(m3uLoad?request!=m3uLoadRequestId:request!=catalogRequestId)||destroyed)return false;
 int persistedRows=0;
 try{
  CatalogDao dao=CatalogDatabase.getInstance(getApplicationContext()).catalogDao();
  ArrayList<CatalogEntryEntity> batch=new ArrayList<>(400);
  long catalogUpdatedAt=System.currentTimeMillis();
  for(MediaEntry entry:entries){
   if((m3uLoad?request!=m3uLoadRequestId:request!=catalogRequestId)||destroyed)return false;
   if(entry==null||entry.url==null||entry.url.isEmpty())continue;
   CatalogEntryEntity row=new CatalogEntryEntity();
   String identity=entry.url+"\\u001F"+(entry.name==null?"":entry.name)+"\\u001F"+(entry.group==null?"":entry.group)+"\\u001F"+(entry.tvgId==null?"":entry.tvgId)+"\\u001F"+(entry.type==null?"":entry.type);
   row.id=key(identity);row.url=entry.url;row.name=entry.name==null?"":entry.name;
   row.normalizedName=epgLookupKey(row.name);row.groupName=entry.group==null?"":entry.group;
   row.normalizedGroup=epgLookupKey(row.groupName);row.type=entry.type==null?"":entry.type;
   row.sourceId=entry.sourceId==null||entry.sourceId.isEmpty()?fallbackSource:entry.sourceId;
   row.logo=entry.logo==null?"":entry.logo;row.tvgId=entry.tvgId==null?"":entry.tvgId;row.tvgLanguage=entry.tvgLanguage==null?"":entry.tvgLanguage;
   row.container=entry.container==null?"":entry.container;row.entryId=entry.id==null?"":entry.id;
   row.plot=entry.plot==null?"":entry.plot;row.rating=entry.rating==null?"":entry.rating;
   row.year=entry.year==null?"":entry.year;row.duration=entry.duration==null?"":entry.duration;
   row.genre=entry.genre==null?"":entry.genre;row.cast=entry.cast==null?"":entry.cast;
   row.director=entry.director==null?"":entry.director;row.seasonNumber=entry.seasonNumber;
   row.episodeNumber=entry.episodeNumber;row.seriesTitle=entry.seriesTitle==null?"":entry.seriesTitle;
   row.updatedAt=catalogUpdatedAt;batch.add(row);
   if(batch.size()>=400){dao.upsertAll(batch);persistedRows+=batch.size();batch.clear();}
  }
  if(!batch.isEmpty()){
   if((m3uLoad?request!=m3uLoadRequestId:request!=catalogRequestId)||destroyed)return false;
   dao.upsertAll(batch);persistedRows+=batch.size();
  }
  if(persistedRows>0){if("M3U".equals(fallbackSource))dao.pruneToLimit(M3U_INITIAL_CATALOG_ITEMS);else dao.pruneToLimit(MAX_CATALOG_ITEMS);localDatabaseLoaded=false;localDatabaseSnapshot=Collections.emptyList();}
  return persistedRows>0&&(m3uLoad?request==m3uLoadRequestId:request==catalogRequestId)&&!destroyed;
 }catch(Exception e){android.util.Log.w("MTv-Catalog","Local catalog persistence failed",e);return false;}
}
private void loadPlaylist(String url){if(url!=null&&(url.startsWith("http://")||url.startsWith("https://"))){playlistSources.add(url);prefs.edit().putStringSet("m3u_sources",new HashSet<>(playlistSources)).apply();}loadAllPlaylists();}
    private String readBoundedPlaylistLine(BufferedReader reader)throws IOException{
  StringBuilder line=new StringBuilder(256);
  int ch;
  while((ch=reader.read())!=-1){
   if(ch=='\n')break;
   if(ch!='\r'){
    if(line.length()>=1024*1024)throw new IOException("Ligne de playlist trop longue (limite 1 Mo)");
    line.append((char)ch);
   }
  }
  if(ch==-1&&line.length()==0)return null;
  return line.toString();
 }
private String readBoundedPlaylistLine(CountingPlaylistInputStream reader)throws IOException{
  ByteArrayOutputStream line=new ByteArrayOutputStream(256);int ch;
  while((ch=reader.read())!=-1){
   if(ch=='\n')break;
   if(ch!='\r'){if(line.size()>=1024*1024)throw new IOException("Ligne de playlist trop longue (limite 1 Mo)");line.write(ch);}
  }
  if(ch==-1&&line.size()==0)return null;
  return line.toString("UTF-8");
 }
   private String m3uAttributeValue(String line,String attribute){
  if(line==null||attribute==null||attribute.isEmpty())return "";
  String marker=attribute+"=\"";int start=line.indexOf(marker);if(start<0)return "";
  int valueStart=start+marker.length(),end=line.indexOf('"',valueStart);
  return end>valueStart?line.substring(valueStart,end).trim():"";
 }
private M3uAppendResult appendM3uPlaylist(String address,ArrayList<MediaEntry> merged,HashSet<String> seenStreamEntries,int request,int sourceLimit)throws Exception{
 HttpURLConnection connection=open(address);connection.setConnectTimeout(6000);connection.setReadTimeout(10000);
 try{
  int code=connection.getResponseCode();if(code<200||code>=300)throw new IOException("Serveur HTTP "+code);
  InputStream input=connection.getInputStream();if(input==null)throw new IOException("Réponse vide du serveur");
  int count=0;long chars=0L;long linesRead=0L;long bytesRead=0L;boolean truncated=false;
  try(CountingPlaylistInputStream reader=new CountingPlaylistInputStream(input)){
   String line,name=null,group="Autres",logo="",tvgId="",tvgLanguage="";
   while((line=readBoundedPlaylistLine(reader))!=null&&merged.size()<M3U_INITIAL_CATALOG_ITEMS&&count<sourceLimit){
    linesRead++;
    if(request!=m3uLoadRequestId||destroyed)throw new IOException("Chargement M3U annulé");
    chars+=line.length();if(chars>64L*1024L*1024L){truncated=true;break;}
    line=line.trim();if(line.startsWith("\uFEFF"))line=line.substring(1);
    if(line.startsWith("#EXTINF:")){
     name=line.substring(line.lastIndexOf(',')+1).trim();group="Autres";logo="";tvgId="";tvgLanguage="";
     int g=line.indexOf("group-title=\"");
     if(g>=0){int e=line.indexOf('"',g+13);if(e>g)group=line.substring(g+13,e);}
     int tid=line.indexOf("tvg-id=\"");
     if(tid>=0){int te=line.indexOf('"',tid+8);if(te>tid)tvgId=line.substring(tid+8,te);}
     int l=line.indexOf("tvg-logo=\"");
     if(l>=0){int e=line.indexOf('"',l+10);if(e>l)logo=line.substring(l+10,e);}
     tvgLanguage=m3uAttributeValue(line,"tvg-language");
    }else if(!line.isEmpty()&&!line.startsWith("#")&&name!=null){
     if(line.startsWith("https://")||line.startsWith("http://")){String identity=line+"\u001F"+name.trim().toLowerCase(Locale.ROOT)+"\u001F"+group.trim().toLowerCase(Locale.ROOT)+"\u001F"+tvgId.trim().toLowerCase(Locale.ROOT);if(seenStreamEntries.add(identity)){MediaEntry entry=new MediaEntry(name,line,group,logo,"m3u");entry.tvgId=tvgId;entry.tvgLanguage=tvgLanguage;entry.sourceId=Uri.parse(address).getHost();merged.add(entry);count++;if(merged.size()==250||(merged.size()>250&&merged.size()%3000==0)){ArrayList<MediaEntry> partial=new ArrayList<>(merged);postUi(()->{if(request!=m3uLoadRequestId||destroyed)return;all.clear();all.addAll(partial);publishCatalogSnapshot();homeFeaturedCache=null;if(!splashLoadFinished){status.setText("Catalogue disponible • chargement en arrière-plan");renderList();onStartupPlaylistLoadFinished(true,"CATALOGUE DISPONIBLE • CHARGEMENT EN COURS");}else if(!section.equals("ACCUEIL"))renderList();});}}}
     name=null;tvgId="";
    }
   }
   if(merged.size()>=M3U_INITIAL_CATALOG_ITEMS||count>=sourceLimit)truncated=true;
   bytesRead=reader.bytesRead;
  }
  return new M3uAppendResult(count,truncated,linesRead,bytesRead);
 }finally{connection.disconnect();}
}
private void loadAllPlaylists(){loadAllPlaylists(true);}
private void loadAllPlaylists(boolean force){
 if(!force&&!all.isEmpty()&&prefs.getInt("progressive_category_catalog_version",0)>=1){
  long lastRefresh=prefs.getLong("catalog_last_refresh",0L);
  if(lastRefresh>0L&&System.currentTimeMillis()-lastRefresh<6L*60L*60L*1000L){
   status.setText(all.size()+" chaînes disponibles • catalogue local à jour");
   if(!splashLoadFinished)onStartupPlaylistLoadFinished(true,"CATALOGUE LOCAL À JOUR");
   return;
  }
 }
 m3uCatalogLoading=true;progressiveCategoryScanGeneration++;pendingProgressiveCategorySection="";
 SharedPreferences.Editor categoryCursorReset=prefs.edit();for(String storedKey:prefs.getAll().keySet())if(storedKey.startsWith("progressive_category_cursor_")||storedKey.startsWith("progressive_category_version_")||storedKey.startsWith("m3u_initial_cursor_")||storedKey.startsWith("m3u_initial_byte_cursor_"))categoryCursorReset.remove(storedKey);categoryCursorReset.apply();
 final int request=++m3uLoadRequestId;catalogRequestId++;progressiveSearchRequestId++;progressiveSearchCacheQuery="";progressiveSearchCacheAt=0L;progressiveSearchResults.clear();databaseSearchRequestId++;databaseSearchQuery="";databaseSearchResults.clear();ArrayList<String> urls=new ArrayList<>();
 for(String prioritySource:BUILT_IN_PLAYLISTS)if(playlistSources.contains(prioritySource))urls.add(prioritySource);
 for(String savedSource:playlistSources)if(!DEFAULT_PLAYLIST.equals(savedSource)&&!Arrays.asList(BUILT_IN_PLAYLISTS).contains(savedSource))urls.add(savedSource);
 if(playlistSources.contains(DEFAULT_PLAYLIST)||urls.isEmpty())urls.add(DEFAULT_PLAYLIST);
 status.setText("Chargement de "+urls.size()+" source(s) M3U…");
 executeIo(()->{
  ArrayList<MediaEntry> merged=new ArrayList<>();HashSet<String> seenStreamEntries=new HashSet<>();ArrayList<String> errors=new ArrayList<>();ArrayList<String> sourceResults=new ArrayList<>();
  int completedSources=0;
  LinkedHashSet<String> incompleteThisLoad=new LinkedHashSet<>();
  ArrayList<String> truncatedSources=new ArrayList<>();
  HashMap<String,Long> initialLineCursors=new HashMap<>();
  HashMap<String,Long> initialByteCursors=new HashMap<>();
  for(int sourceIndex=0;sourceIndex<urls.size();sourceIndex++){
   String address=urls.get(sourceIndex);
   if(request!=m3uLoadRequestId||destroyed)break;
   if(merged.size()>=M3U_INITIAL_CATALOG_ITEMS){for(int remaining=sourceIndex;remaining<urls.size();remaining++)incompleteThisLoad.add(urls.get(remaining));break;}
   String host=Uri.parse(address).getHost();if(host==null||host.isEmpty())host="Source "+(sourceIndex+1);
   final String progressHost=host;final int progressIndex=sourceIndex+1;final int progressTotal=urls.size();
   postUi(()->{if(request==m3uLoadRequestId&&status!=null)status.setText("Chargement M3U "+progressIndex+"/"+progressTotal+" • "+progressHost);});
   long startedAt=SystemClock.elapsedRealtime();int sourceCount=0;String outcome="OK";
   try{int sourceLimit=Math.max(1,M3U_INITIAL_CATALOG_ITEMS/urls.size());M3uAppendResult append=appendM3uPlaylist(address,merged,seenStreamEntries,request,sourceLimit);sourceCount=append.count;initialLineCursors.put(address,append.linesRead);initialByteCursors.put(address,append.bytesRead);if(append.truncated){incompleteThisLoad.add(address);truncatedSources.add(address);}}
   catch(Exception ex){outcome="ÉCHEC";incompleteThisLoad.add(address);String reason=ex.getMessage();if(reason==null||reason.trim().isEmpty())reason=ex.getClass().getSimpleName();errors.add(host+": "+reason);}
   if(merged.size()>=M3U_INITIAL_CATALOG_ITEMS){for(int remaining=sourceIndex;remaining<urls.size();remaining++)incompleteThisLoad.add(urls.get(remaining));}
   long elapsed=Math.max(0L,SystemClock.elapsedRealtime()-startedAt);completedSources++;
   sourceResults.add(host+" : "+sourceCount+" élément(s), "+(elapsed/1000.0)+" s"+("OK".equals(outcome)?"":" • "+outcome));
  }
  // Redistribue les places inutilisées par les playlists courtes aux sources tronquées.
  // Chaque reprise repart du début, mais les identifiants déjà vus sont ignorés.
  for(int retryIndex=0;retryIndex<truncatedSources.size()&&merged.size()<M3U_INITIAL_CATALOG_ITEMS;retryIndex++){
   if(request!=m3uLoadRequestId||destroyed)return;
   int remainingSlots=M3U_INITIAL_CATALOG_ITEMS-merged.size();
   int remainingSources=truncatedSources.size()-retryIndex;
   int retryLimit=Math.max(1,(remainingSlots+remainingSources-1)/remainingSources);
   String retryAddress=truncatedSources.get(retryIndex);
   try{
    M3uAppendResult retry=appendM3uPlaylist(retryAddress,merged,seenStreamEntries,request,retryLimit);
    long previousCursor=initialLineCursors.containsKey(retryAddress)?initialLineCursors.get(retryAddress):0L;
    initialLineCursors.put(retryAddress,Math.max(previousCursor,retry.linesRead));
    long previousBytes=initialByteCursors.containsKey(retryAddress)?initialByteCursors.get(retryAddress):0L;
    initialByteCursors.put(retryAddress,Math.max(previousBytes,retry.bytesRead));
    if(!retry.truncated)incompleteThisLoad.remove(retryAddress);
   }catch(Exception retryError){
    android.util.Log.w("MTv-Catalog","Unable to continue truncated source: "+retryAddress,retryError);
   }
  }
  if(request!=m3uLoadRequestId||destroyed)return;
  synchronized(incompleteM3uSources){incompleteM3uSources.clear();incompleteM3uSources.addAll(incompleteThisLoad);}
  prefs.edit().putStringSet("incomplete_m3u_sources",new HashSet<>(incompleteThisLoad)).apply();
  SharedPreferences.Editor cursorEditor=prefs.edit();for(Map.Entry<String,Long> cursor:initialLineCursors.entrySet())cursorEditor.putLong("m3u_initial_cursor_"+key(cursor.getKey()),cursor.getValue());for(Map.Entry<String,Long> cursor:initialByteCursors.entrySet())cursorEditor.putLong("m3u_initial_byte_cursor_"+key(cursor.getKey()),cursor.getValue());cursorEditor.apply();
  prefs.edit().remove("catalog_last_refresh").commit();final boolean catalogPersisted=persistCatalogToDatabase(merged,"M3U",request,true);seenStreamEntries.clear();final int loaded=merged.size();final int checkedSources=completedSources;final boolean capped=loaded>=M3U_INITIAL_CATALOG_ITEMS;
  StringBuilder summary=new StringBuilder().append(loaded).append(" éléments • ").append(checkedSources).append("/").append(urls.size()).append(" sources analysées");
  if(!errors.isEmpty())summary.append(" • ").append(errors.size()).append(" échec(s)");
  if(capped)summary.append(" • plafond initial atteint, 3 000 places réservées à l'enrichissement progressif des rubriques");
  if(!sourceResults.isEmpty()){summary.append(" • ");int shown=Math.min(4,sourceResults.size());for(int i=0;i<shown;i++){if(i>0)summary.append(" | ");summary.append(sourceResults.get(i));}if(sourceResults.size()>shown)summary.append(" | +").append(sourceResults.size()-shown).append(" autre(s)");}
  final String firstError=errors.isEmpty()?null:errors.get(0);final String finalSummary=summary.toString();errors.clear();sourceResults.clear();
  if(catalogPersisted&&loaded>0)prefs.edit().putLong("catalog_last_refresh",System.currentTimeMillis()).putInt("progressive_category_catalog_version",1).apply();
  postUi(()->{if(request!=m3uLoadRequestId)return;m3uCatalogLoading=false;homeFeaturedCache=null;normalizedSearchIndex.clear();normalizedSectionTextCache.clear();all.clear();all.addAll(merged);publishCatalogSnapshot();merged.clear();sourceMode="M3U";sourceLabel.setText("SOURCES : "+urls.size()+" M3U");
   if(loaded==0){String problem=firstError==null?"Aucune chaîne reçue. Vérifie tes sources.":"Erreur M3U : "+firstError;status.setText(problem+" • "+finalSummary);renderList();onStartupPlaylistLoadFinished(false,"AUCUNE PLAYLIST DISPONIBLE • VÉRIFIE TES SOURCES");return;}
   status.setText(finalSummary);renderList();onStartupPlaylistLoadFinished(true,loaded+" CHAÎNES CHARGÉES • PRÊT À REGARDER");
  });
 });
}

    private String api(String action,String extra){String base=xtreamBase;if(!base.endsWith("/"))base+="/";return base+"player_api.php?username="+enc(xtreamUser)+"&password="+enc(xtreamPass)+"&action="+action+(extra==null?"":extra);}
    private String enc(String s){try{return java.net.URLEncoder.encode(s,"UTF-8");}catch(Exception e){return s;}}
    private void loadXtream(){
 m3uLoadRequestId++;m3uCatalogLoading=false;progressiveCategoryScanGeneration++;pendingProgressiveCategorySection="";
 final int request=++catalogRequestId;status.setText("Connexion au serveur Xtream Codes…");
 executeIo(()->{
  ArrayList<MediaEntry> parsed=new ArrayList<>();ArrayList<String> endpointErrors=new ArrayList<>(),endpointReports=new ArrayList<>();String err=null;
  try{
   String auth=get(xtreamBase+(xtreamBase.endsWith("/")?"":"/")+"player_api.php?username="+enc(xtreamUser)+"&password="+enc(xtreamPass));
   JSONObject root=new JSONObject(auth);JSONObject user=root.optJSONObject("user_info");if(user!=null&&!user.optString("auth","1").equals("1"))throw new IOException("Identifiants refusés par le serveur");
   ArrayList<String> categoryWarnings=new ArrayList<>();
   Map<String,String> liveCats=safeCategories("get_live_categories",categoryWarnings,"catégories TV"),vodCats=safeCategories("get_vod_categories",categoryWarnings,"catégories Films"),seriesCats=safeCategories("get_series_categories",categoryWarnings,"catégories Séries");
   String streamBase=xtreamBase+(xtreamBase.endsWith("/")?"":"/");String credentialsPath=enc(xtreamUser)+"/"+enc(xtreamPass)+"/";
   long endpointStarted=System.currentTimeMillis();int endpointBefore=parsed.size();
   try{parseXtreamArray(parsed,get(api("get_live_streams","")),"live","m3u8",streamBase+"live/"+credentialsPath,liveCats);endpointReports.add("TV "+(parsed.size()-endpointBefore)+" ("+((System.currentTimeMillis()-endpointStarted)/1000)+" s)");}catch(Exception e){endpointErrors.add("TV indisponible ("+e.getClass().getSimpleName()+")");}
   endpointStarted=System.currentTimeMillis();endpointBefore=parsed.size();
   if(parsed.size()<MAX_CATALOG_ITEMS){try{parseXtreamArray(parsed,get(api("get_vod_streams","")),"movie","mp4",streamBase+"movie/"+credentialsPath,vodCats);endpointReports.add("Films "+(parsed.size()-endpointBefore)+" ("+((System.currentTimeMillis()-endpointStarted)/1000)+" s)");}catch(Exception e){endpointErrors.add("Films indisponibles ("+e.getClass().getSimpleName()+")");}}else endpointReports.add("Films ignorés (limite atteinte)");
   endpointStarted=System.currentTimeMillis();endpointBefore=parsed.size();
   if(parsed.size()<MAX_CATALOG_ITEMS){try{parseXtreamArray(parsed,get(api("get_series","")),"series","mp4",streamBase+"series/"+credentialsPath,seriesCats);endpointReports.add("Séries "+(parsed.size()-endpointBefore)+" ("+((System.currentTimeMillis()-endpointStarted)/1000)+" s)");}catch(Exception e){endpointErrors.add("Séries indisponibles ("+e.getClass().getSimpleName()+")");}}else endpointReports.add("Séries ignorées (limite atteinte)");
   if(parsed.size()>=MAX_CATALOG_ITEMS)endpointErrors.add("Limite du catalogue atteinte ("+MAX_CATALOG_ITEMS+" éléments) : certaines rubriques peuvent être incomplètes");
   endpointErrors.addAll(categoryWarnings);
   if(parsed.isEmpty()&&!endpointErrors.isEmpty())throw new IOException(android.text.TextUtils.join(" • ",endpointErrors));
   if(parsed.isEmpty())throw new IOException("Le serveur n’a renvoyé aucun contenu TV, Films ou Séries. Vérifie les droits et les rubriques de ton compte.");
  }catch(Exception e){err=e.getMessage();}
  final String error=err;final ArrayList<String> failures=endpointErrors;if(error==null)persistCatalogToDatabase(parsed,"XTREAM",request);if(request!=catalogRequestId||destroyed)return;
  postUi(()->{if(request!=catalogRequestId)return;if(error!=null){status.setText("Connexion Xtream impossible : "+error);return;}
   homeFeaturedCache=null;normalizedSearchIndex.clear();normalizedSectionTextCache.clear();all.clear();all.addAll(parsed);publishCatalogSnapshot();sourceMode="XTREAM";sourceLabel.setText("SOURCE : XTREAM");
   StringBuilder summary=new StringBuilder().append(parsed.size()).append(" éléments • Xtream");if(!endpointReports.isEmpty())summary.append(" • ").append(android.text.TextUtils.join(" | ",endpointReports));if(!failures.isEmpty())summary.append(" • Alertes : ").append(android.text.TextUtils.join(", ",failures));status.setText(summary.toString());renderList();
  });
 });
}
    private Map<String,String> safeCategories(String action,ArrayList<String> warnings,String label){try{return parseCategories(get(api(action,"")));}catch(Exception e){warnings.add(label+" indisponibles ("+e.getClass().getSimpleName()+")");return new HashMap<>();}}
    private Map<String,String> parseCategories(String json)throws JSONException{Map<String,String> map=new HashMap<>();JSONArray a=new JSONArray(json);for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o!=null){String id=o.optString("category_id","");if(!id.isEmpty())map.put(id,o.optString("category_name","Autres"));}}return map;}
    private void parseXtreamArray(ArrayList<MediaEntry> out,String json,String type,String fallback,String streamPrefix,Map<String,String> categories)throws JSONException{JSONArray a=new JSONArray(json);String fallbackCategory=type.equals("live")?"TV en direct":type.equals("movie")?"Films":"Séries";for(int i=0;i<a.length()&&out.size()<MAX_CATALOG_ITEMS;i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;String id=o.optString(type.equals("series")?"series_id":"stream_id",o.optString("id",""));if(id.isEmpty())continue;String name=o.optString("name",type.equals("series")?"Série":"Contenu");String categoryId=o.optString("category_id");String cat=o.optString("category_name",categories.containsKey(categoryId)?categories.get(categoryId):fallbackCategory);String logo=o.optString("stream_icon",o.optString("cover",""));String ext=o.optString("container_extension",fallback);String path=streamPrefix+id+"."+ext;MediaEntry m=new MediaEntry(name,path,cat,logo,type);m.id=id;m.container=ext;m.tvgId=o.optString("epg_channel_id","");m.tvgLanguage=o.optString("language",o.optString("tvg_language",o.optString("audio_language","")));m.sourceId="XTREAM:"+Uri.parse(xtreamBase).getHost();m.rating=o.optString("rating","");m.year=o.optString("year",o.optString("releaseDate",""));m.duration=o.optString("duration","");m.genre=o.optString("genre","");m.plot=o.optString("plot","");m.cast=o.optString("cast","");m.director=o.optString("director","");out.add(m);}}

    private void recordSuccessfulStream(String url){
        if(url==null||url.isEmpty()||prefs==null)return;
        if(recentlyPlayable.contains(url))return;
        recentlyPlayable.add(url);
        while(recentlyPlayable.size()>250)recentlyPlayable.remove(recentlyPlayable.iterator().next());
        prefs.edit().putStringSet("recently_playable",new HashSet<>(recentlyPlayable)).apply();
    }
    private void maybeRefreshPlaylistAfterUnavailableStream(Throwable error){
        if(error==null||prefs==null||!"M3U".equals(sourceMode))return;
        boolean unavailable=false;
        Throwable cause=error;
        int depth=0;
        while(cause!=null&&depth++<12){
            if(cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException){
                int response=((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                unavailable=response==401||response==403||response==404||response==410;
                break;
            }
            cause=cause.getCause();
        }
        if(!unavailable)return;
        long now=System.currentTimeMillis();
        long last=prefs.getLong("catalog_failure_refresh_last",0L);
        // Une seule actualisation automatique toutes les 15 minutes au maximum.
        if(last>0L&&now>=last&&now-last<15L*60L*1000L)return;
        prefs.edit().putLong("catalog_failure_refresh_last",now).apply();
        mainHandler.postDelayed(()->{
            if(destroyed||isFinishing()||m3uCatalogLoading||!"M3U".equals(sourceMode))return;
            if(status!=null)status.setText("Flux indisponible • actualisation des sources M3U…");
            loadAllPlaylists(true);
        },1200L);
    }
    private void recordFailedStream(String url){
        if(url==null||url.isEmpty()||prefs==null)return;
        if(recentlyPlayable.remove(url))prefs.edit().putStringSet("recently_playable",new HashSet<>(recentlyPlayable)).apply();
    }
    private boolean hasHistory(MediaEntry c){if(c==null||c.url==null||c.url.isEmpty())return false;try{return historyKeysCache.contains("history_"+key(c.url));}catch(Exception ex){return false;}}
    private long historyPosition(MediaEntry c){if(c==null||c.url==null||prefs==null)return 0L;try{Object value=prefs.getAll().get("position_"+key(c.url));return value instanceof Number?Math.max(0L,((Number)value).longValue()):0L;}catch(Exception ex){return 0L;}}
    private boolean matchesCategoryTerms(String value,String... terms){
        if(value==null||value.isEmpty())return false;
        String text=value.toLowerCase(Locale.ROOT).replace('_',' ').replace('-',' ').replace('|',' ');
        for(String term:terms){String needle=term.toLowerCase(Locale.ROOT);int from=0;while((from=text.indexOf(needle,from))>=0){int end=from+needle.length();boolean left=from==0||!Character.isLetterOrDigit(text.charAt(from-1));boolean right=end>=text.length()||!Character.isLetterOrDigit(text.charAt(end));if(left&&right)return true;from++;}}
        return false;
    }
    private boolean matchSection(MediaEntry c){return matchSection(c,section);}
    private boolean matchSection(MediaEntry c,String targetSection){
        if(c==null||c.url==null||c.url.isEmpty())return false;
        if(targetSection.equals("MTV")) return mtvItems.contains(c);
        if(targetSection.equals("RADIO"))return isRadioEntry(c);
        if(targetSection.equals("MUSIQUE"))return isMusicEntry(c)&&!isRadioEntry(c);
        if(targetSection.equals("INFOS"))return isNewsEntry(c);
        c.refreshNormalizedFields();String g=c.normalizedGroup,n=c.normalizedName;if(targetSection.equals("FAVORIS")){if(!favorites.contains(c.url))return false;if(activeFilter!=null&&!activeFilter.equals("Tout")){Set<String> group=favoriteGroups.get(activeFilter);return group!=null&&group.contains(c.url);}return true;}if(targetSection.equals("HISTORIQUE"))return hasHistory(c);if(targetSection.equals("GUIDE TV"))return (c.type.equals("live")||c.type.equals("m3u"))&&!c.tvgId.isEmpty()&&!isRadioEntry(c);String type=c.type==null?"":c.type;if(targetSection.equals("TV EN DIRECT"))return (type.equals("live")||type.equals("m3u"))&&!isRadioEntry(c);if(targetSection.equals("FILMS"))return type.equals("movie")||g.contains("movie")||g.contains("film")||g.contains("vod");if(targetSection.equals("SÉRIES"))return type.equals("series")||g.contains("series");String categoryText=g+" "+n+" "+(c.genre==null?"":c.genre);
        if(targetSection.equals("ANIMÉS"))return matchesAny(categoryText,"anime","animé","animes","animés","anime tv","anime series","anime movies","animation","animations","animated series","animated movies","cartoon","cartoons","manga","mangas","toon","toons","otaku","shonen","shounen","shojo","shoujo","seinen","isekai","animax","crunchyroll","japanese animation","japanimation","anime japan","dessin animé","dessins animés","dessin anime","animation japonaise","kids animation","children animation");
        if(targetSection.equals("SPORTS")){
            if(isNewsEntry(c))return false;
            String sportMetadata=g+" "+n+" "+(c.genre==null?"":c.genre);
            return matchesCategoryTerms(sportMetadata,"sport","sports","football","soccer","basketball","basket","tennis","rugby","cricket","formula 1","f1","motogp","moto gp","volleyball","volley","boxing","wrestling","handball","golf","athletics","athlétisme","combat","ufc","mma","nascar","motorsport","sport tv","sports tv","eurosport","bein sports","skysports","sky sports","canal+ sport","canal sport");
        }
        if(targetSection.equals("CINÉMA"))return c.type.equals("movie")||matchesAny(categoryText,"cinema","cinéma","movie","film","vod");
        if(targetSection.equals("DIVERTISSEMENT"))return matchesAny(categoryText,"entertainment","divertissement","variety","variete","reality","show","talk show","comedy","humour","game show");
        if(targetSection.equals("JEUNESSE"))return matchesAny(categoryText,"kids","children","jeunesse","junior","cartoon","child","preschool","family");
        if(targetSection.equals("MAGAZINE"))return matchesAny(categoryText,"magazine","lifestyle","fashion","people","actualité magazine","current affairs");
        if(targetSection.equals("DOCUMENTAIRE"))return matchesAny(categoryText,"documentary","documentaire","discovery","history","nature","wildlife","science doc");
        if(targetSection.equals("ÉDUCATION"))return matchesAny(categoryText,"education","éducation","educational","learning","school","university","formation","cours");
        if(targetSection.equals("RELIGION"))return matchesAny(categoryText,"religion","religious","gospel","church","islam","christ","faith","coran","bible");
        if(targetSection.equals("SCIENCE & TECHNOLOGIE"))return matchesAny(categoryText,"science","technology","technologie","tech","innovation","engineering","informatique","space","astronomy");
        if(targetSection.equals("NOVELAS"))return matchesAny(categoryText,"novela","novelas","telenovela","telenovelas","tele novela","tele-novela","soap","soap opera","soap operas","drama series","latin drama","latino drama","series latina","series latinas","novela tv","novela mexicana","novelas mexicanas","novela colombiana","novelas colombianas","novela brasileña","novelas brasileñas","novela turca","novelas turcas","turkish drama","turkish series","serie turca","series turcas","drama turco","dramas turcos","dizi","diziler","dorama","doramas","k-drama","kdrama","korean drama","korean series","drama coreano","dramas coreanos","televisa","univision","las estrellas","caracol novelas","azteca novelas","mexican drama","spanish drama","drama latino","melodrama");
        return true;}
    private String normalizedSectionText(String group,String name){
        String raw=(group==null?"":group)+" "+(name==null?"":name);
        String cached=normalizedSectionTextCache.get(raw);
        if(cached!=null)return cached;
        String normalized=raw.toLowerCase(Locale.ROOT);
        if(!isMemoryConstrained()){
            normalizedSectionTextCache.put(raw,normalized);
            if(normalizedSectionTextCache.size()>MAX_NORMALIZED_SEARCH_CACHE){java.util.Iterator<String> keys=normalizedSectionTextCache.keySet().iterator();int removed=0;while(keys.hasNext()&&removed<500){keys.next();keys.remove();removed++;}}
        }
        return normalized;
    }
        // Immutable shared aliases: avoid allocating dozens of arrays for every channel filtered.
    private static final String[][] CATEGORY_FILTER_ALIASES={
            {"afrique","africa","african","west africa","east africa","north africa","south africa","central africa","togo","benin","bénin","côte d’ivoire","cote d’ivoire","ivory coast","ghana","nigeria","senegal","sénégal","cameroon","cameroun","congo","rdc","dr congo","morocco","maroc","algeria","algérie","tunisia","tunisie","egypt","égypte","kenya","ouganda","uganda","tanzanie","tanzania","éthiopie","ethiopia","rwanda","zambie","zambia"},
            {"europe","european","france","french","français","royaume-uni","united kingdom","britain","england","uk","allemagne","germany","deutschland","espagne","spain","italie","italy","portugal","belgique","belgium","pays-bas","netherlands","suisse","switzerland","autriche","austria","suède","sweden","norvège","norway","danemark","denmark","grèce","greece","pologne","poland","russie","russia"},
            {"asie","asia","asian","middle east","moyen-orient","inde","india","chine","china","japon","japan","corée du sud","south korea","korea","turquie","turkey","arabie saoudite","saudi arabia","émirats arabes unis","uae","pakistan","bangladesh","indonésie","indonesia","philippines","thaïlande","thailand","vietnam","malaisie","malaysia","singapour","singapore"},
            {"amérique du nord","north america","north-america","nord-améric","usa","united states","canada","mexique","mexico"},
            {"amérique du sud","south america","latin america","latino","sud-améric","brésil","brazil","argentine","argentina","chili","chile","colombie","colombia","pérou","peru","uruguay","équateur","ecuador"},
            {"océanie","oceania","australia","new zealand","pacific","australie","nouvelle-zélande","fidji","fiji","papouasie-nouvelle-guinée","papua new guinea"},
            {"france","french","français","française"},
            {"togo","togolese"},
            {"bénin","benin","beninese"},
            {"côte d’ivoire","cote d'ivoire","ivory coast","ivoir"},
            {"ghana","ghanaian"},
            {"nigeria","nigerian"},
            {"sénégal","senegal","senegalese"},
            {"cameroun","cameroon","cameroonian"},
            {"congo","republic of the congo"},
            {"rdc","dr congo","drc","democratic republic of the congo"},
            {"afrique du sud","south africa","south african"},
            {"maroc","morocco","moroccan"},
            {"algérie","algeria","algerian"},
            {"tunisie","tunisia","tunisian"},
            {"égypte","egypt","egyptian"},
            {"royaume-uni","united kingdom","britain","british","england","uk"},
            {"allemagne","germany","deutschland","german"},
            {"espagne","spain","españa","spanish"},
            {"italie","italy","italian"},
            {"portugal","portuguese"},
            {"belgique","belgium","belgian"},
            {"pays-bas","netherlands","dutch","holland"},
            {"suisse","switzerland","swiss"},
            {"usa","united states","u.s.","america","american"},
            {"canada","canadian"},
            {"mexique","mexico","mexican"},
            {"brésil","brazil","brazilian"},
            {"argentine","argentina"},
            {"chili","chile","chilean"},
            {"inde","india","indian"},
            {"chine","china","chinese"},
            {"japon","japan","japanese"},
            {"corée du sud","south korea","korea","korean"},
            {"turquie","turkey","turkish"},
            {"arabie saoudite","saudi arabia","saudi"},
            {"émirats arabes unis","united arab emirates","uae","emirates"},
            {"australie","australia","australian"},
            {"nouvelle-zélande","new zealand"},
            {"kenya","kenyan"},
            {"ouganda","uganda","ugandan"},
            {"tanzanie","tanzania","tanzanian"},
            {"éthiopie","ethiopia","ethiopian"},
            {"rwanda","rwandan"},
            {"zambie","zambia","zambian"},
            {"autriche","austria","austrian"},
            {"suède","sweden","swedish"},
            {"norvège","norway","norwegian"},
            {"danemark","denmark","danish"},
            {"grèce","greece","greek"},
            {"pologne","poland","polish"},
            {"russie","russia","russian"},
            {"pakistan","pakistani"},
            {"bangladesh","bangladeshi"},
            {"indonésie","indonesia","indonesian"},
            {"philippines","philippine"},
            {"thaïlande","thailand","thai"},
            {"vietnam","vietnamese"},
            {"malaisie","malaysia","malaysian"},
            {"singapour","singapore"},
            {"colombie","colombia","colombian"},
            {"pérou","peru","peruvian"},
            {"uruguay","uruguayan"},
            {"équateur","ecuador","ecuadorian"},
            {"fidji","fiji","fijian"},
            {"papouasie-nouvelle-guinée","papua new guinea"}
        };

    private boolean filterMatches(String filter,String group,String name){
        if(filter==null||filter.equals("Tout"))return true;
        String value=" "+epgLookupKey(normalizedSectionText(group,name))+" ";
        for(String[] groupAliases:CATEGORY_FILTER_ALIASES)if(groupAliases[0].equalsIgnoreCase(filter)){
            for(String alias:groupAliases){String needle=normalizedCategoryTerm(alias);if(!needle.isEmpty()&&value.contains(" "+needle+" "))return true;}
            return false;
        }
        String needle=normalizedCategoryTerm(filter);
        return !needle.isEmpty()&&value.contains(" "+needle+" ");
    }
private boolean isFrenchLanguageEntry(MediaEntry entry){
         if(entry==null)return false;
         entry.refreshNormalizedFields();
         if(entry.frenchLanguageCacheValid&&entry.frenchCacheName==entry.name
             &&entry.frenchCacheGroup==entry.group&&entry.frenchCacheTvgId==entry.tvgId
             &&entry.frenchCacheLanguage==entry.tvgLanguage)return entry.cachedFrenchLanguage;
         boolean result=computeFrenchLanguageEntry(entry);
         entry.frenchCacheName=entry.name;entry.frenchCacheGroup=entry.group;
         entry.frenchCacheTvgId=entry.tvgId;entry.frenchCacheLanguage=entry.tvgLanguage;
         entry.cachedFrenchLanguage=result;entry.frenchLanguageCacheValid=true;
         return result;
     }
     private boolean computeFrenchLanguageEntry(MediaEntry entry){
         String language=entry.normalizedLanguage;
         if(!language.isEmpty()){
             if(language.equals("fr")||language.equals("fra")||language.equals("fre")||matchesAnyLower(language,"french","français","francais","francophone"))return true;
             if(matchesAnyLower(language,"english","anglais","spanish","español","espanol","arabic","arabe","portuguese","português","portugues","german","deutsch","italian","italiano","turkish","russian","русский","hindi"))return false;
         }
         String name=entry.normalizedName,group=entry.normalizedGroup,id=entry.normalizedTvgId;
         String metadata=name+" "+group+" "+id;
         if(matchesAnyLower(metadata,"francophone","français","francais","french language","langue française","langue francaise","version française","version francaise","en français","en francais"))return true;
         if(matchesAnyLower(name,"english","anglais","español","espanol","spanish","arabic","arabe","português","portugues","portuguese","deutsch","german","italiano","italian","turkish","russian","hindi"))return false;
         return matchesAnyLower(metadata,"tv5 monde","tv5monde","france 24","france 2","france 3","france 4","france 5","franceinfo","france info","tf1","m6","arte france","cnews","bfm tv","bfmtv","lci","w9","tfx","canal+","canal plus","rtbf","rtp","radio canada","radio-canada","tva","tele quebec","télé québec","ortb","rti","tvt togo","tv togolaise","nci côte","nci cote");
     }
         private String normalizedCategoryTerm(String term){
        if(term==null||term.isEmpty())return "";
        String cached=normalizedCategoryTermCache.get(term);
        if(cached!=null)return cached;
        String normalized=epgLookupKey(term);
        if(normalizedCategoryTermCache.size()<512)normalizedCategoryTermCache.putIfAbsent(term,normalized);
        return normalized;
    }
    private boolean containsCategoryPhrase(String value,String term){
        if(value==null||term==null)return false;
        String needle=normalizedCategoryTerm(term);
        return !needle.isEmpty()&&(" "+epgLookupKey(value)+" ").contains(" "+needle+" ");
    }
    private boolean matchesAnyLower(String value,String... terms){
        if(value==null||value.isEmpty())return false;
        String haystack=" "+epgLookupKey(value)+" ";
        for(String term:terms){String needle=normalizedCategoryTerm(term);if(!needle.isEmpty()&&haystack.contains(" "+needle+" "))return true;}
        return false;
    }
    private boolean matchesAny(String value,String... terms){
        if(value==null||value.isEmpty())return false;
        String haystack=" "+epgLookupKey(value)+" ";
        for(String term:terms){String needle=normalizedCategoryTerm(term);if(!needle.isEmpty()&&haystack.contains(" "+needle+" "))return true;}
        return false;
    }
private void stylePlayerButton(TextView button,boolean focused){
        if(focused){GradientDrawable d=bg(FOCUS_GOLD,10);d.setStroke(dp(2),FOCUS_RED);button.setBackground(d);button.setTextColor(0xFF21180D);button.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).start();}
        else{button.setBackground(bg(CARD,10));button.setTextColor(Color.WHITE);button.animate().scaleX(1f).scaleY(1f).setDuration(110).start();}
    }
    private TextView playerControl(String glyph,String description,Runnable action){
        TextView button=text(glyph,19,Color.WHITE,true);button.setGravity(Gravity.CENTER);button.setContentDescription(description);button.setFocusable(true);button.setClickable(true);button.setBackground(bg(CARD,10));
        button.setOnFocusChangeListener((v,focused)->stylePlayerButton((TextView)v,focused));button.setOnClickListener(v->{if(action==null||destroyed||player==null)return;try{action.run();}catch(RuntimeException controlError){android.util.Log.w("MTv-Player","Player control ignored after a lifecycle change: "+description,controlError);try{savePlaybackPosition();}catch(RuntimeException saveError){android.util.Log.w("MTv-Player","Unable to save after player-control error",saveError);}try{releasePlayer();}catch(RuntimeException releaseError){android.util.Log.w("MTv-Player","Unable to recover after player-control error",releaseError);}if(!isFinishing())Toast.makeText(this,"Le lecteur a été réinitialisé pour protéger l’application.",Toast.LENGTH_SHORT).show();}});return button;
    }
    private String homeCategoriesKey(){return PROFILE_CHILD.equals(activeProfile)?"home_categories_child":"home_categories_adult";}
    private String[][] homeQuickCategories(){
        return new String[][]{{"▶","TV EN DIRECT","TV EN DIRECT","0xFF176B91"},{"📻","RADIO","RADIO","0xFF397C8C"},{"⚽","SPORTS","SPORTS","0xFF187B65"},{"♫","MUSIQUE","MUSIQUE","0xFF5A4BA5"},{"🎬","CINÉMA","CINÉMA","0xFF813B8E"},{"🎭","DIVERTISSEMENT","DIVERTISSEMENT","0xFFB64E4E"},{"🎥","FILMS","FILMS","0xFF3456A1"},{"▤","SÉRIES","SÉRIES","0xFF9A5A24"},{"🧒","JEUNESSE","JEUNESSE","0xFFB35C87"},{"▧","DOCUMENTAIRE","DOCUMENTAIRE","0xFF397A82"},{"▦","GUIDE TV","GUIDE TV","0xFF586A32"}};
    }
    private Set<String> getHomeCategories(){
        Set<String> defaults=new LinkedHashSet<>();
        for(String[] item:homeQuickCategories())defaults.add(item[2]);
        Set<String> stored=prefs==null?null:prefs.getStringSet(homeCategoriesKey(),null);
        if(stored==null)return defaults;
        Set<String> valid=new LinkedHashSet<>();
        for(String[] item:homeQuickCategories())if(stored.contains(item[2]))valid.add(item[2]);
        return valid.isEmpty()?defaults:valid;
    }
    private void showHomePersonalizationDialog(){
        String[][] items=homeQuickCategories();
        String[] labels=new String[items.length];boolean[] checked=new boolean[items.length];
        Set<String> selected=getHomeCategories();
        for(int i=0;i<items.length;i++){labels[i]=items[i][1];checked[i]=selected.contains(items[i][2]);}
        new AlertDialog.Builder(this).setTitle("Personnaliser mon accueil")
            .setMessage("Choisis les rubriques affichées dans les raccourcis de ce profil. Les choix Adulte et Enfant sont indépendants.")
            .setMultiChoiceItems(labels,checked,(dialog,which,isChecked)->checked[which]=isChecked)
            .setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",(dialog,which)->{
                Set<String> chosen=new LinkedHashSet<>();
                for(int i=0;i<items.length;i++)if(checked[i])chosen.add(items[i][2]);
                if(chosen.isEmpty()){Toast.makeText(this,"Sélectionne au moins une rubrique.",Toast.LENGTH_LONG).show();return;}
                prefs.edit().putStringSet(homeCategoriesKey(),chosen).apply();
                renderList();
            }).show();
    }

    private android.net.NetworkCapabilities getActiveNetworkCapabilities(){
        try{
            android.net.ConnectivityManager manager=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            android.net.Network active=manager==null?null:manager.getActiveNetwork();
            return active==null||manager==null?null:manager.getNetworkCapabilities(active);
        }catch(Exception ignored){return null;}
    }
    private boolean isNetworkConnected(){
        android.net.NetworkCapabilities caps=getActiveNetworkCapabilities();
        return caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            &&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
    private int getWifiSignalPercent(){
        try{
            android.net.NetworkCapabilities caps=getActiveNetworkCapabilities();
            if(caps==null||!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ||!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED))return -2;
            if(caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)){
                android.net.wifi.WifiManager wifi=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
                android.net.wifi.WifiInfo info=wifi==null?null:wifi.getConnectionInfo();
                if(info!=null){
                    int rssi=info.getRssi();
                    if(rssi>-127&&rssi<=0)return Math.max(0,Math.min(100,(rssi+100)*2));
                }
            }
            // Pour Ethernet ou réseau mobile, utiliser le débit descendant annoncé
            // par Android comme estimation, sans lancer de test de débit coûteux.
            int downstream=caps.getLinkDownstreamBandwidthKbps();
            if(downstream<=0)return -1;
            if(downstream<1000)return 15;
            if(downstream<3000)return 30;
            if(downstream<8000)return 50;
            if(downstream<20000)return 70;
            return 90;
        }catch(Exception ignored){return -1;}
    }
    private String networkQualityLabel(int percent){
        if(percent>=80)return "EXCELLENTE";
        if(percent>=60)return "TRÈS BONNE";
        if(percent>=40)return "BONNE";
        if(percent>=20)return "FAIBLE";
        return "TRÈS FAIBLE";
    }
    private int networkQualityColor(int percent,int accent){
        if(percent>=60)return 0xFF54D889;
        if(percent>=40)return 0xFFFFD34E;
        if(percent>=20)return 0xFFFF983D;
        return 0xFFFF5555;
    }
    private void addSignalMeter(LinearLayout panel,int accent){
        LinearLayout meter=row();meter.setGravity(Gravity.CENTER);panel.addView(meter,new LinearLayout.LayoutParams(-1,dp(48)));
        ArrayList<View> bars=new ArrayList<>();
        for(int i=0;i<5;i++){
            View bar=new View(this);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(7),dp(9+i*5));
            params.leftMargin=dp(3);params.rightMargin=dp(3);params.gravity=Gravity.CENTER_VERTICAL;meter.addView(bar,params);bars.add(bar);
        }
        LinearLayout statusRow=row();statusRow.setGravity(Gravity.CENTER);panel.addView(statusRow,new LinearLayout.LayoutParams(-1,dp(22)));
        TextView pulse=text("●",9,0xFF54D889,true);statusRow.addView(pulse,new LinearLayout.LayoutParams(dp(13),-1));
        TextView label=text("MESURE DU RÉSEAU…",8,0xFF9AA4AE,true);label.setGravity(Gravity.CENTER);label.setLetterSpacing(0.02f);
        statusRow.addView(label,new LinearLayout.LayoutParams(-2,-1));
        ValueAnimator pulseAnimator=ValueAnimator.ofFloat(0.35f,1f);pulseAnimator.setDuration(850L);pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.addUpdateListener(a->pulse.setAlpha((Float)a.getAnimatedValue()));
        Runnable refresh=new Runnable(){@Override public void run(){
            if(!panel.isAttachedToWindow())return;
            boolean connected=isNetworkConnected();int percent=getWifiSignalPercent();
            int filled=percent>=0?Math.max(1,Math.min(5,(percent+19)/20)):0;
            int color=percent>=0?networkQualityColor(percent,accent):connected?0xFF8794A5:0xFF65717D;
            for(int i=0;i<bars.size();i++)bars.get(i).setBackground(bg(i<filled?color:0xFF344052,4));
            if(!connected){label.setText("HORS LIGNE");pulse.setTextColor(0xFFFF5555);pulseAnimator.cancel();pulse.setAlpha(1f);}
            else{if(percent>=0)label.setText(networkQualityLabel(percent)+" • "+percent+"%");else label.setText("CONNECTÉ");pulse.setTextColor(0xFF54D889);if(!pulseAnimator.isStarted())pulseAnimator.start();}
            label.setTextColor(percent>=0?color:connected?0xFFB7C3D4:0xFF9AA4AE);
            mainHandler.postDelayed(this,10000L);
        }};
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View view){mainHandler.removeCallbacks(refresh);refresh.run();}
            public void onViewDetachedFromWindow(View view){mainHandler.removeCallbacks(refresh);pulseAnimator.cancel();}
        });
        if(panel.isAttachedToWindow())refresh.run();
    }


    private void addHomeNetworkPanel(LinearLayout panel,int accent){
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(7),dp(5),dp(7),dp(5));
        GradientDrawable panelBg=bg(PANEL,14);panelBg.setStroke(dp(1),accent);panel.setBackground(panelBg);
        TextView title=text("RÉSEAU EN DIRECT",9,MUTED,true);title.setLetterSpacing(.07f);title.setGravity(Gravity.CENTER);
        panel.addView(title,new LinearLayout.LayoutParams(-1,dp(15)));
        LinearLayout meter=row();meter.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams meterParams=new LinearLayout.LayoutParams(-1,dp(27));panel.addView(meter,meterParams);
        ArrayList<View> bars=new ArrayList<>();
        for(int i=0;i<5;i++){View bar=new View(this);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(dp(6),dp(6+i*4));bp.rightMargin=dp(3);bp.gravity=Gravity.BOTTOM;meter.addView(bar,bp);bars.add(bar);}
        TextView percent=text("--%",13,Color.WHITE,true);percent.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams percentParams=new LinearLayout.LayoutParams(-2,-1);percentParams.leftMargin=dp(5);meter.addView(percent,percentParams);
        LinearLayout stateRow=row();stateRow.setGravity(Gravity.CENTER);
        TextView dot=text("●",8,0xFF54D889,true);stateRow.addView(dot,new LinearLayout.LayoutParams(dp(12),dp(16)));
        TextView quality=text("MESURE DU RÉSEAU…",8,MUTED,true);quality.setSingleLine(true);quality.setGravity(Gravity.CENTER_VERTICAL);stateRow.addView(quality,new LinearLayout.LayoutParams(-2,dp(16)));
        panel.addView(stateRow,new LinearLayout.LayoutParams(-1,dp(16)));
        LinearLayout rateRow=row();rateRow.setGravity(Gravity.CENTER);
        TextView flow=text("↓ FLUX APP",7,MUTED,true);rateRow.addView(flow,new LinearLayout.LayoutParams(0,dp(15),1f));
        TextView rate=text("0,00 Mb/s",9,Color.WHITE,true);rate.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);rateRow.addView(rate,new LinearLayout.LayoutParams(-2,dp(15)));
        panel.addView(rateRow,new LinearLayout.LayoutParams(-1,dp(15)));
        final long[] previousRx={android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid())};
        final long[] previousAt={SystemClock.elapsedRealtime()};
        Runnable refresh=new Runnable(){@Override public void run(){
            if(!panel.isAttachedToWindow())return;
            boolean connected=isNetworkConnected();int signal=getWifiSignalPercent();
            long now=SystemClock.elapsedRealtime(),rx=android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid());
            boolean supported=rx!=android.net.TrafficStats.UNSUPPORTED&&previousRx[0]!=android.net.TrafficStats.UNSUPPORTED;
            long delta=0L;float mbps=0f;
            if(supported&&previousRx[0]>=0L&&rx>=previousRx[0]&&previousAt[0]>0L&&now>previousAt[0]){
                delta=rx-previousRx[0];mbps=(delta*8f/(now-previousAt[0]))/1000f;
            }
            previousRx[0]=rx;previousAt[0]=now;
            int color=!connected?0xFFFF5555:(signal>=0?networkQualityColor(signal,accent):0xFF54D889);
            int filled=signal>=0?Math.max(0,Math.min(5,(signal+19)/20)):0;
            for(int i=0;i<bars.size();i++)bars.get(i).setBackground(bg(connected&&i<filled?color:0xFF41464F,4));
            percent.setText(signal>=0?signal+"%":"--%");
            quality.setText(!connected?"HORS LIGNE":(signal>=0?networkQualityLabel(signal):"CONNECTÉ"));
            quality.setTextColor(color);dot.setTextColor(color);
            flow.setText(!connected?"FLUX INACTIF":(delta>0L?"RÉCEPTION ACTIVE":"EN ATTENTE"));
            rate.setText(!supported?"N/D":String.format(Locale.FRANCE,"%.2f Mb/s",mbps));
            mainHandler.postDelayed(this,1000L);
        }};
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View view){previousRx[0]=android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid());previousAt[0]=SystemClock.elapsedRealtime();mainHandler.removeCallbacks(refresh);refresh.run();}
            public void onViewDetachedFromWindow(View view){mainHandler.removeCallbacks(refresh);}
        });
        if(panel.isAttachedToWindow())refresh.run();
    }

    private String weatherCodeEmoji(int code){
        if(code==0)return "☀️";
        if(code<=3)return "🌤️";
        if(code==45||code==48)return "🌫️";
        if(code>=51&&code<=57)return "🌦️";
        if(code>=61&&code<=67)return "🌧️";
        if(code>=71&&code<=77)return "❄️";
        if(code>=80&&code<=82)return "🌦️";
        if(code>=85&&code<=86)return "🌨️";
        if(code>=95)return "⛈️";
        return "🌥️";
    }
    private void refreshHomeWeather(TextView weather){
        long now=System.currentTimeMillis();
        if(homeWeatherFetchInFlight||now-homeWeatherLastFetchAt<30L*60L*1000L)return;
        homeWeatherFetchInFlight=true;homeWeatherLastFetchAt=now;
        executeIo(()->{
            HttpURLConnection geo=null,forecast=null;
            String result="🌤️  --°";
            try{
                geo=(HttpURLConnection)new URL("https://ipwho.is/").openConnection();
                geo.setConnectTimeout(4500);geo.setReadTimeout(4500);geo.setRequestProperty("Accept","application/json");
                JSONObject location=new JSONObject(new String(geo.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                if(!location.optBoolean("success",false))throw new IOException("IP geolocation unavailable");
                double lat=location.optDouble("latitude",Double.NaN),lon=location.optDouble("longitude",Double.NaN);
                if(Double.isNaN(lat)||Double.isNaN(lon))throw new IOException("Missing coordinates");
                String city=location.optString("city","").trim();if(city.length()>16)city=city.substring(0,15)+"…";
                String query="https://api.open-meteo.com/v1/forecast?latitude="+lat+"&longitude="+lon+"&current=temperature_2m,weather_code&timezone=auto";
                forecast=(HttpURLConnection)new URL(query).openConnection();
                forecast.setConnectTimeout(4500);forecast.setReadTimeout(4500);forecast.setRequestProperty("Accept","application/json");
                JSONObject root=new JSONObject(new String(forecast.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                JSONObject current=root.optJSONObject("current");
                if(current==null)throw new IOException("No current weather");
                int temp=(int)Math.round(current.optDouble("temperature_2m",Double.NaN));
                int code=current.optInt("weather_code",-1);
                result=(city.isEmpty()?"":city+"  •  ")+weatherCodeEmoji(code)+"  "+temp+"°C";
            }catch(Exception error){android.util.Log.w("MTv-Weather","Weather refresh unavailable",error);}
            finally{if(geo!=null)geo.disconnect();if(forecast!=null)forecast.disconnect();homeWeatherFetchInFlight=false;}
            homeWeatherCachedText=result;
            postUi(()->{if(weather!=null&&weather.isAttachedToWindow())weather.setText(homeWeatherCachedText);});
        });
    }
    private void addHomeDateWeather(){
        LinearLayout strip=row();strip.setGravity(Gravity.CENTER_VERTICAL);strip.setPadding(dp(15),dp(5),dp(15),dp(5));
        GradientDrawable stripBg=bg(PANEL,12);stripBg.setStroke(dp(1),ACCENT);strip.setBackground(stripBg);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(appearanceSectionHeight(50)));params.bottomMargin=dp(11);list.addView(strip,params);
        TextView date=text(new SimpleDateFormat("EEEE d MMMM  •  HH:mm",Locale.getDefault()).format(new Date()),12,Color.WHITE,true);strip.addView(date,new LinearLayout.LayoutParams(0,-1,1f));
        TextView weather=text(homeWeatherCachedText,13,CYAN,true);weather.setGravity(Gravity.CENTER_VERTICAL|Gravity.RIGHT);weather.setMaxLines(1);weather.setSingleLine(true);strip.addView(weather,new LinearLayout.LayoutParams(-2,-1));
        strip.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View view){clockTick(date);refreshHomeWeather(weather);}public void onViewDetachedFromWindow(View view){}});
        refreshHomeWeather(weather);
    }
    private void clockTick(TextView date){
        if(date==null||!date.isAttachedToWindow())return;
        date.setText(new SimpleDateFormat("EEEE d MMMM • HH:mm",Locale.getDefault()).format(new Date()));
        mainHandler.postDelayed(()->clockTick(date),60000L);
    }
    private void renderHome(){
        showLinearCatalog();if(list==null)return;list.removeAllViews();homeRailFocusCards.clear();if(chipScroll!=null)chipScroll.setVisibility(View.GONE);if(search!=null){suppressSearchWatcher=true;try{search.setText("");search.setHint("⌕  Rechercher…");search.clearFocus();}finally{suppressSearchWatcher=false;}}
        addHomeDateWeather();
        LinearLayout hero=row();hero.setGravity(Gravity.CENTER_VERTICAL);hero.setPadding(dp(22),dp(14),dp(18),dp(14));
        GradientDrawable hb=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{PANEL,CARD,BG});hb.setCornerRadius(dp(22));hb.setStroke(dp(1),ACCENT);hero.setBackground(hb);
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,dp(appearanceHeroHeight(150)));hp.bottomMargin=dp(12);list.addView(hero,hp);
        LinearLayout copy=column();copy.setGravity(Gravity.CENTER_VERTICAL);hero.addView(copy,new LinearLayout.LayoutParams(0,-1,1f));
        TextView eyebrow=text("MTv  •  ÉDITION SIGNATURE",10,CYAN,true);eyebrow.setLetterSpacing(.16f);copy.addView(eyebrow);
        TextView headline=text("Votre grand écran, autrement.",21,Color.WHITE,true);headline.setMaxLines(1);headline.setEllipsize(android.text.TextUtils.TruncateAt.END);LinearLayout.LayoutParams htp=new LinearLayout.LayoutParams(-1,dp(34));htp.topMargin=dp(5);copy.addView(headline,htp);
        TextView hint=text("DIRECT  •  CINÉMA  •  DÉCOUVERTES",10,MUTED,true);hint.setLetterSpacing(.06f);copy.addView(hint);
        TextView live=text("▶   REGARDER",11,BG,true);live.setGravity(Gravity.CENTER);live.setBackground(bg(ACCENT,12));live.setFocusable(true);live.setClickable(true);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(146),dp(40));lp.topMargin=dp(12);copy.addView(live,lp);live.setOnClickListener(v->navigateTo("TV EN DIRECT"));live.setOnFocusChangeListener((v,f)->stylePlayerButton((TextView)v,f));
        LinearLayout networkPanel=column();int networkPanelWidth=getResources().getConfiguration().smallestScreenWidthDp<600?dp(142):dp(218);LinearLayout.LayoutParams networkParams=new LinearLayout.LayoutParams(networkPanelWidth,-2);networkParams.leftMargin=dp(10);hero.addView(networkPanel,networkParams);addHomeNetworkPanel(networkPanel,ACCENT);
        if(search!=null)search.setNextFocusDownId(live.getId());
        TextView q=text("✦   EXPLORER",11,CYAN,true);q.setLetterSpacing(.12f);q.setPadding(dp(2),dp(3),0,dp(7));list.addView(q,new LinearLayout.LayoutParams(-1,dp(31)));
        LinearLayout grid=column();list.addView(grid,new LinearLayout.LayoutParams(-1,-2));String[][] quick=homeQuickCategories();int cols=appearanceGridColumns(),h=appearanceTileHeight(88),index=0;LinearLayout line=null;View previous=null;ArrayList<View> tiles=new ArrayList<>();
        for(String[] item:quick){if(item==null||item.length<3||!getHomeCategories().contains(item[2]))continue;if(index%cols==0){line=row();LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(h));if(index>0)rp.topMargin=dp(8);grid.addView(line,rp);previous=null;}
            final String target=item[2];LinearLayout tile=column();tile.setGravity(Gravity.CENTER);tile.setPadding(dp(6),dp(6),dp(6),dp(5));int[] colors={CARD,PANEL,CARD,PANEL};GradientDrawable tb=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{colors[index%colors.length],BG});tb.setCornerRadius(dp(15));tb.setStroke(dp(1),ACCENT);tile.setBackground(tb);tile.setFocusable(true);tile.setClickable(true);tile.setId(View.generateViewId());LinearLayout.LayoutParams tpp=new LinearLayout.LayoutParams(0,dp(h),1f);if(index%cols!=cols-1)tpp.rightMargin=dp(8);line.addView(tile,tpp);
            if(previous!=null){previous.setNextFocusRightId(tile.getId());tile.setNextFocusLeftId(previous.getId());}TextView glyph=text(item[0],31,CYAN,true);glyph.setGravity(Gravity.CENTER);tile.addView(glyph,new LinearLayout.LayoutParams(-1,dp(53)));TextView label=text(item[1],10,Color.WHITE,true);label.setGravity(Gravity.CENTER);label.setMaxLines(1);label.setEllipsize(android.text.TextUtils.TruncateAt.END);tile.addView(label,new LinearLayout.LayoutParams(-1,dp(22)));
            tile.setOnFocusChangeListener((v,f)->{GradientDrawable d=bg(f?PANEL:CARD,15);d.setStroke(dp(f?2:1),f?FOCUS_GOLD:ACCENT);v.setBackground(d);});tile.setOnClickListener(v->navigateTo(target));tiles.add(tile);previous=tile;index++;
        }
        if(!tiles.isEmpty())live.setNextFocusDownId(tiles.get(0).getId());homeRailFocusCards.clear();homeRailFocusCards.addAll(tiles);
        addHomeRail("▶   REPRENDRE",getHomeHistoryEntries(8),ACCENT);addHomeRail("✦   À DÉCOUVRIR",getHomeMostWatchedEntries(8),FOCUS_GOLD);addHomeRail("♡   MES FAVORIS",getHomeFavoriteEntries(8),CYAN);addHomeWorldRegions(ACCENT);
        TextView guide=text("▦   GUIDE TV  •  PROGRAMMES",11,CYAN,true);guide.setGravity(Gravity.CENTER_VERTICAL);guide.setPadding(dp(14),0,dp(14),0);guide.setBackground(bg(PANEL,12));guide.setFocusable(true);guide.setClickable(true);LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(-1,dp(46));gp.topMargin=dp(10);list.addView(guide,gp);guide.setOnClickListener(v->navigateTo("GUIDE TV"));
    }
    private void renderHistory(){
        showLinearCatalog();try{renderHistoryContent();}catch(Exception historyError){
            try{if(list!=null){list.removeAllViews();TextView fallback=text("Impossible d’afficher l’historique pour le moment. Réessaie après le rechargement des chaînes.",13,MUTED,false);fallback.setPadding(dp(12),dp(24),dp(12),dp(20));list.addView(fallback);}}catch(Exception ignored){}
            android.util.Log.e("MTv-History","History rendering failed",historyError);
        }
    }
    private void renderHistoryContent(){
        if(list==null)return;
        list.removeAllViews();
        Map<String,?> saved;
        try{saved=prefs==null?Collections.emptyMap():prefs.getAll();}
        catch(Exception ex){saved=Collections.emptyMap();}
        historyKeysCache.clear();
        for(String prefKey:saved.keySet())if(prefKey!=null&&prefKey.startsWith("history_"))historyKeysCache.add(prefKey);
        String query=search==null?"":search.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<MediaEntry> entries=new ArrayList<>();
        for(MediaEntry entry:all){
            if(entry==null||entry.url==null||entry.url.isEmpty())continue;
            String historyKey="history_"+key(entry.url);
            if(!saved.containsKey(historyKey))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            String name=entry.name==null?"":entry.name;
            String group=entry.group==null?"":entry.group;
            String current=findEpgProgram(epgNow,entry),next=findEpgProgram(epgNext,entry);
            if(!matchesSearchFields(query,name,group,current,next,entry.type))continue;
            if(!filterMatches(activeFilter,group,name))continue;
            entries.add(entry);
        }
        Set<String> catalogUrls=new HashSet<>();
        for(MediaEntry catalogEntry:all)if(catalogEntry!=null&&catalogEntry.url!=null)catalogUrls.add(catalogEntry.url);
        for(String prefKey:saved.keySet()){
            if(prefKey==null||!prefKey.startsWith("history_url_"))continue;
            String entryKey=prefKey.substring("history_url_".length());
            Object storedUrl=saved.get(prefKey);
            if(!(storedUrl instanceof String))continue;
            String url=(String)storedUrl;
            if(url.isEmpty()||catalogUrls.contains(url))continue;
            Object storedName=saved.get("history_"+entryKey);
            String restoredName=storedName instanceof String?(String)storedName:"Contenu";
            Object storedType=saved.get("history_type_"+entryKey);
            String restoredType=storedType instanceof String?(String)storedType:"episode";
            Object storedGroup=saved.get("history_group_"+entryKey);
            String restoredGroup=storedGroup instanceof String?(String)storedGroup:"";
            MediaEntry restored=new MediaEntry(restoredName,url,restoredGroup,"",restoredType);
            Object series=saved.get("history_series_"+entryKey);
            restored.seriesTitle=series instanceof String?(String)series:"";
            Object season=saved.get("history_season_"+entryKey);
            restored.seasonNumber=season instanceof Number?((Number)season).intValue():-1;
            Object episode=saved.get("history_episode_"+entryKey);
            restored.episodeNumber=episode instanceof Number?((Number)episode).intValue():-1;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(restored))continue;
            if(!matchesSearchFields(query,restored.name,restored.group,restored.seriesTitle,restored.type))continue;
            if(!filterMatches(activeFilter,restored.group,restored.name))continue;
            entries.add(restored);
        }
        final Map<String,?> historySnapshot=saved;
        Collections.sort(entries,(left,right)->{
            Object leftValue=historySnapshot.get("history_time_"+key(left.url));
            Object rightValue=historySnapshot.get("history_time_"+key(right.url));
            long leftTime=leftValue instanceof Number?((Number)leftValue).longValue():0L;
            long rightTime=rightValue instanceof Number?((Number)rightValue).longValue():0L;
            return Long.compare(rightTime,leftTime);
        });
        String last=saved.get("last_url") instanceof String?(String)saved.get("last_url"):"";
        if(!last.isEmpty())for(int i=0;i<entries.size();i++)if(last.equals(entries.get(i).url)){MediaEntry mostRecent=entries.remove(i);entries.add(0,mostRecent);break;}
        TextView heading=text("REPRENDRE LA LECTURE",12,0xFFFFC45C,true);heading.setLetterSpacing(0.06f);LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,dp(32));hp.bottomMargin=dp(5);list.addView(heading,hp);
        int shown=0;int limit=Math.min(80,Math.max(1,maxRenderItems));
        for(MediaEntry entry:entries){
            if(shown>=limit)break;
            String name=entry.name==null||entry.name.trim().isEmpty()?"Contenu":entry.name.trim();
            String group=entry.group==null?"":entry.group;
            String type=entry.type==null?"":entry.type;
            long position=0L;
            try{Object stored=saved.get("position_"+key(entry.url));if(stored instanceof Number)position=Math.max(0L,((Number)stored).longValue());}catch(Exception ignored){}
            String detail;
            if("live".equals(type)||"m3u".equals(type)){
                detail=group+"  •  En direct  •  Récemment regardé";
            }else{
                if("episode".equals(type)){
                    String episodeLabel=(entry.seasonNumber>0?"S"+entry.seasonNumber:"Saison ?")
                        +(entry.episodeNumber>0?" • E"+entry.episodeNumber:"");
                    detail=(entry.seriesTitle==null||entry.seriesTitle.isEmpty()?"Série":entry.seriesTitle)
                        +"  •  "+episodeLabel
                        +(position>0L?"  •  Reprendre à "+(position/60000)+" min":"  •  À regarder");
                }else{
                    detail=group+"  •  "+("series".equals(type)?"Série":"VOD")
                        +(position>0L?"  •  Reprendre à "+(position/60000)+" min":"  •  À regarder");
                }
            }
            LinearLayout item=row();item.setPadding(dp(12),dp(5),dp(12),dp(5));item.setBackground(bg(PANEL,11));item.setFocusable(true);item.setClickable(true);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,dp(64));ip.bottomMargin=dp(7);list.addView(item,ip);if(chips!=null&&chips.getChildCount()>0)item.setNextFocusUpId(chips.getChildAt(0).getId());
            TextView symbol=text(("live".equals(type)||"m3u".equals(type))?"TV":"▶",16,0xFF56A0FF,true);symbol.setGravity(Gravity.CENTER);symbol.setBackground(bg(CARD,8));item.addView(symbol,new LinearLayout.LayoutParams(dp(54),dp(48)));
            LinearLayout meta=column();meta.setGravity(Gravity.CENTER_VERTICAL);meta.setPadding(dp(12),0,0,0);item.addView(meta,new LinearLayout.LayoutParams(0,-1,1f));
            TextView title=text(name,13,Color.WHITE,true);title.setMaxLines(1);meta.addView(title,new LinearLayout.LayoutParams(-1,dp(24)));
            TextView subtitle=text(detail,10,MUTED,false);subtitle.setMaxLines(1);meta.addView(subtitle,new LinearLayout.LayoutParams(-1,dp(20)));
            item.setOnFocusChangeListener((v,focus)->{if(focus){GradientDrawable d=bg(ACCENT,11);d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);}else v.setBackground(bg(PANEL,11));});
            item.setOnClickListener(v->openContent(entry));
            shown++;
        }
        if(shown==0){TextView empty=text("Aucun historique disponible pour cette source. Les contenus apparaîtront ici après une lecture.",14,MUTED,false);empty.setPadding(dp(12),dp(28),dp(12),dp(20));list.addView(empty);}
    }
    private void renderEpgGuide(){
        showLinearCatalog();if(list==null)return;
        list.removeAllViews();
        String query=search==null?"":search.getText().toString().trim().toLowerCase(Locale.ROOT);
        LinearLayout header=row();
        TextView title=text("GUIDE TV",17,Color.WHITE,true);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(42),1f));
        TextView refresh=text("↻  Actualiser",11,Color.WHITE,true);
        refresh.setGravity(Gravity.CENTER);refresh.setPadding(dp(12),0,dp(12),0);
        refresh.setBackground(bg(CARD,9));refresh.setFocusable(true);refresh.setClickable(true);
        header.addView(refresh,new LinearLayout.LayoutParams(-2,dp(36)));
        refresh.setOnFocusChangeListener((v,focused)->v.setBackground(bg(focused?FOCUS_GOLD:CARD,9)));
        refresh.setOnClickListener(v->{if(epgUrl!=null&&!epgUrl.isEmpty())loadEpg(epgUrl);else showEpgDialog();});
        TextView epgFilter=text(showOnlyEpgChannels?"✓ Avec EPG":"Toutes",10,Color.WHITE,true);
        epgFilter.setGravity(Gravity.CENTER);epgFilter.setPadding(dp(10),0,dp(10),0);epgFilter.setBackground(bg(showOnlyEpgChannels?0xFF76551C:CARD,9));epgFilter.setFocusable(true);epgFilter.setClickable(true);
        LinearLayout.LayoutParams epgFilterParams=new LinearLayout.LayoutParams(-2,dp(36));epgFilterParams.leftMargin=dp(7);header.addView(epgFilter,epgFilterParams);
        epgFilter.setOnFocusChangeListener((v,focused)->v.setBackground(bg(focused?FOCUS_GOLD:(showOnlyEpgChannels?0xFF76551C:CARD),9)));
        epgFilter.setOnClickListener(v->{showOnlyEpgChannels=!showOnlyEpgChannels;renderEpgGuide();});
        TextView source=text(epgUrl==null||epgUrl.isEmpty()?"Configurer XMLTV":"Source XMLTV",11,Color.WHITE,true);
        source.setGravity(Gravity.CENTER);source.setPadding(dp(12),0,dp(12),0);source.setBackground(bg(CARD,9));
        source.setFocusable(true);source.setClickable(true);
        LinearLayout.LayoutParams sourceParams=new LinearLayout.LayoutParams(-2,dp(36));sourceParams.leftMargin=dp(8);header.addView(source,sourceParams);
        source.setOnFocusChangeListener((v,focused)->v.setBackground(bg(focused?FOCUS_GOLD:CARD,9)));
        source.setOnClickListener(v->showEpgDialog());
        list.addView(header,new LinearLayout.LayoutParams(-1,dp(48)));
        int mappedNow=epgNow.size(),mappedNext=epgNext.size();
        String guideStatus=epgUrl==null||epgUrl.isEmpty()?"Aucune source XMLTV configurée.":"Programmes disponibles : "+mappedNow+" en cours • "+mappedNext+" à suivre";
        TextView summary=text(guideStatus,11,MUTED,false);summary.setPadding(0,0,0,dp(8));
        list.addView(summary,new LinearLayout.LayoutParams(-1,dp(30)));
        if(all==null||all.isEmpty()){
            TextView empty=text("Charge une playlist pour afficher les chaînes dans le Guide TV.",13,MUTED,false);
            empty.setPadding(dp(8),dp(20),dp(8),dp(20));list.addView(empty);return;
        }
        int shown=0,matched=0;HashSet<String> seen=new HashSet<>();
        for(MediaEntry entry:all){
            if(entry==null||entry.url==null||entry.name==null)continue;
            if(!"live".equals(entry.type)&&!"m3u".equals(entry.type))continue;
            if(!seen.add(entry.url))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            String name=entry.name.trim();
            String current=findEpgProgram(epgNow,entry),next=findEpgProgram(epgNext,entry);
            boolean hasEpg=!current.isEmpty()||!next.isEmpty();
            if(showOnlyEpgChannels&&!hasEpg)continue;
            if(!matchesSearchFields(query,name,entry.group,current,next,entry.type))continue;
            if(!filterMatches(activeFilter,entry.group,entry.name))continue;
            matched++;if(shown>=maxRenderItems)continue;
            LinearLayout card=row();card.setPadding(dp(10),dp(7),dp(10),dp(7));
            card.setBackground(bg(PANEL,11));card.setFocusable(true);card.setClickable(true);
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,dp(78));cardParams.bottomMargin=dp(7);list.addView(card,cardParams);
            ImageView logo=new ImageView(this);logo.setScaleType(ImageView.ScaleType.FIT_CENTER);logo.setBackground(bg(CARD,8));
            card.addView(logo,new LinearLayout.LayoutParams(dp(64),dp(58)));
            if(entry.logo!=null&&!entry.logo.isEmpty())com.bumptech.glide.Glide.with(this).load(entry.logo).override(dp(64),dp(58)).fitCenter().dontAnimate().placeholder(bg(CARD,8)).error(bg(CARD,8)).into(logo);
            LinearLayout details=column();details.setGravity(Gravity.CENTER_VERTICAL);details.setPadding(dp(11),0,dp(4),0);
            card.addView(details,new LinearLayout.LayoutParams(0,-1,1f));
            TextView channelName=text(name,13,Color.WHITE,true);channelName.setMaxLines(1);
            details.addView(channelName,new LinearLayout.LayoutParams(-1,dp(21)));
            String currentStart=epgTimeLabel(epgNowStart,entry),currentStop=epgTimeLabel(epgNowStop,entry),nextStartLabel=epgTimeLabel(epgNextStart,entry);
            String currentTime=currentStart.isEmpty()||currentStop.isEmpty()?"":currentStart+"–"+currentStop+"  •  ";
            TextView nowLine=text(current.isEmpty()?"EN COURS  •  Programme non renseigné":"EN COURS  •  "+currentTime+current,10,current.isEmpty()?MUTED:CYAN,true);
            nowLine.setMaxLines(1);details.addView(nowLine,new LinearLayout.LayoutParams(-1,dp(19)));
            android.widget.ProgressBar progressBar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            progressBar.setMax(100);long startMs=epgTimeValue(epgNowStart,entry),stopMs=epgTimeValue(epgNowStop,entry),nowTime=System.currentTimeMillis();
            int progress=startMs>0L&&stopMs>startMs?(int)Math.max(0L,Math.min(100L,(nowTime-startMs)*100L/(stopMs-startMs))):0;
            progressBar.setProgress(progress);progressBar.setIndeterminate(false);
            LinearLayout.LayoutParams progressParams=new LinearLayout.LayoutParams(-1,dp(4));progressParams.topMargin=dp(1);progressParams.bottomMargin=dp(1);
            details.addView(progressBar,progressParams);
            TextView nextLine=text(next.isEmpty()?"ENSUITE  •  Programme non renseigné":"ENSUITE  •  "+(nextStartLabel.isEmpty()?"":nextStartLabel+"  •  ")+next,9,MUTED,false);
            nextLine.setMaxLines(1);details.addView(nextLine,new LinearLayout.LayoutParams(-1,dp(17)));
            TextView playIcon=text("▶",16,0xFFFFD98A,true);playIcon.setGravity(Gravity.CENTER);card.addView(playIcon,new LinearLayout.LayoutParams(dp(34),-1));
            card.setOnFocusChangeListener((v,focused)->{if(focused){GradientDrawable d=bg(0xFF3C2B12,11);d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);}else v.setBackground(bg(PANEL,11));});
            card.setOnClickListener(v->play(entry));shown++;
        }
        if(matched==0){
            TextView empty=text(query.isEmpty()?"Aucune chaîne en direct disponible pour le guide.":"Aucune chaîne ne correspond à cette recherche ou à ce filtre.",13,MUTED,false);
            empty.setPadding(dp(8),dp(22),dp(8),dp(20));list.addView(empty);
        }else if(matched>shown){
            TextView more=text("Affichage limité à "+shown+" chaînes pour préserver la fluidité de l'appareil.",10,MUTED,false);
            more.setPadding(dp(8),dp(10),dp(8),dp(10));list.addView(more);
        }
    }
    private MediaEntry mediaEntryFromCatalogRow(CatalogEntryEntity row){
        if(row==null)return null;
        MediaEntry entry=new MediaEntry(row.name,row.url,row.groupName,row.logo,row.type);
        entry.id=row.entryId;entry.container=row.container;entry.tvgId=row.tvgId;entry.tvgLanguage=row.tvgLanguage;entry.sourceId=row.sourceId;
        entry.plot=row.plot;entry.rating=row.rating;entry.year=row.year;entry.duration=row.duration;
        entry.genre=row.genre;entry.cast=row.cast;entry.director=row.director;
        entry.seasonNumber=row.seasonNumber;entry.episodeNumber=row.episodeNumber;entry.seriesTitle=row.seriesTitle;
        return entry;
    }
    private List<MediaEntry> getLocalDatabaseSnapshot(List<MediaEntry> inMemorySnapshot,int request){
        if(localDatabaseLoaded)return localDatabaseSnapshot;
        synchronized(this){
            if(localDatabaseLoaded)return localDatabaseSnapshot;
            ArrayList<MediaEntry> cached=new ArrayList<>();
            HashSet<String> knownUrls=new HashSet<>();
            if(inMemorySnapshot!=null)for(MediaEntry entry:inMemorySnapshot){
                if(entry!=null&&entry.url!=null&&!entry.url.isEmpty())knownUrls.add(entry.url);
            }
            try{
                CatalogDao dao=CatalogDatabase.getInstance(getApplicationContext()).catalogDao();
                int cachedCount=Math.min(MAX_CATALOG_ITEMS,dao.count());
                final int pageSize=500;
                for(int offset=0;offset<cachedCount;offset+=pageSize){
                    if(destroyed)return Collections.emptyList();
                    List<CatalogEntryEntity> page=dao.page(Math.min(pageSize,cachedCount-offset),offset);
                    if(page==null||page.isEmpty())break;
                    for(CatalogEntryEntity row:page){
                        if(row==null||row.url==null||row.url.isEmpty()||!knownUrls.add(row.url))continue;
                        MediaEntry entry=mediaEntryFromCatalogRow(row);
                        if(entry!=null)cached.add(entry);
                    }
                }
            }catch(Exception error){android.util.Log.w("MTv-Catalog","Unable to read local catalogue",error);}
            if(destroyed)return Collections.emptyList();
            localDatabaseSnapshot=Collections.unmodifiableList(cached);
            localDatabaseLoaded=true;
            return localDatabaseSnapshot;
        }
    }
    private void publishCatalogSnapshot(){
        catalogSnapshot=Collections.unmodifiableList(new ArrayList<>(all));
    }
    private synchronized List<MediaEntry> getCachedCatalogResult(String key){
        return catalogResultCache.get(key);
    }
    private boolean isMemoryConstrained(){
        long now=SystemClock.elapsedRealtime();
        if(now-memoryInfoLastCheckAt<10000L)return memoryConstrainedCached;
        synchronized(this){
            if(now-memoryInfoLastCheckAt<10000L)return memoryConstrainedCached;
            try{
                ActivityManager manager=(ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
                if(manager!=null)manager.getMemoryInfo(info);
                long total=info.totalMem;
                memoryConstrainedCached=info.lowMemory||(total>0L&&info.availMem<Math.max(192L*1024L*1024L,total/12L));
            }catch(Exception memoryInfoError){
                android.util.Log.w("MTv-Memory","Unable to inspect available memory",memoryInfoError);
                memoryConstrainedCached=lastMemoryTrimLevel>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW;
            }
            memoryInfoLastCheckAt=now;
            return memoryConstrainedCached;
        }
    }
    private synchronized void trimDisposableMemoryCaches(boolean aggressive){
        try{
            catalogResultCache.clear();
            catalogResultCacheItems=0;
            normalizedSearchIndex.clear();normalizedSectionTextCache.clear();
            homeFeaturedCache=null;
            if(!progressiveSearchInFlight){
                progressiveSearchResults.clear();
                progressiveSearchCacheQuery="";
                progressiveSearchCacheAt=0L;
                progressiveSearchTokens=new String[0];
            }
            if(aggressive)lastRenderedSourceSnapshot=null;
        }catch(RuntimeException trimError){
            android.util.Log.w("MTv-Memory","Unable to trim temporary catalog caches",trimError);
        }
    }
    private void cacheNormalizedSearchValue(String identity,String value){
        if(identity==null||identity.isEmpty()||value==null)return;
        if(isMemoryConstrained()){
            normalizedSearchIndex.clear();normalizedSectionTextCache.clear();
            return;
        }
        normalizedSearchIndex.put(identity,value);
        if(normalizedSearchIndex.size()>MAX_NORMALIZED_SEARCH_CACHE){
            java.util.Iterator<String> keys=normalizedSearchIndex.keySet().iterator();
            int removed=0;
            while(keys.hasNext()&&removed<500){keys.next();keys.remove();removed++;}
        }
    }
    private synchronized void cacheCatalogResult(String key,List<MediaEntry> result){
        if(key==null||result==null||result.isEmpty()||result.size()>1800)return;
        boolean constrained=isMemoryConstrained();
        int maxEntries=constrained?2:4;
        int maxItems=constrained?1200:3500;
        if(constrained&&result.size()>900)return;
        List<MediaEntry> previous=catalogResultCache.remove(key);
        if(previous!=null)catalogResultCacheItems-=previous.size();
        catalogResultCache.put(key,Collections.unmodifiableList(new ArrayList<>(result)));
        catalogResultCacheItems+=result.size();
        java.util.Iterator<Map.Entry<String,List<MediaEntry>>> it=catalogResultCache.entrySet().iterator();
        while((catalogResultCache.size()>maxEntries||catalogResultCacheItems>maxItems)&&it.hasNext()){
            Map.Entry<String,List<MediaEntry>> eldest=it.next();
            catalogResultCacheItems-=eldest.getValue().size();
            it.remove();
        }
    }
    private void displayCatalogResult(List<MediaEntry> result,String targetRenderKey,List<MediaEntry> sourceSnapshot,int playableHash,String optionsKey,int sourceCount){
        if(destroyed||catalogAdapter==null)return;
        catalogAdapter.submit(result);
        if(catalogRecycler!=null)catalogRecycler.setVisibility(result.isEmpty()?View.GONE:View.VISIBLE);
        renderedCatalogItems=result.size();
        renderedCatalogKeys.clear();
        if(catalogEmpty!=null){
            catalogEmpty.setText(sourceCount==0?"Aucun contenu chargé. Configure une source M3U ou Xtream dans Paramètres.":"Aucun résultat dans cette rubrique. Vérifie la source ou le filtre.");
            catalogEmpty.setVisibility(result.isEmpty()?View.VISIBLE:View.GONE);
        }
        if(catalogRecycler!=null&&!targetRenderKey.equals(lastRenderedCatalogKey))catalogRecycler.scrollToPosition(0);
        lastRenderedCatalogKey=targetRenderKey;
        lastRenderedSourceSnapshot=sourceSnapshot;
        lastRenderedPlayableHash=playableHash;
        lastRenderedOptionsKey=optionsKey;
    }
    private void renderList(){
        if(catalogContainer==null||catalogAdapter==null)return;
        // A WebView section must never trigger a full M3U/category scan.
        if(isWebSection(section)){catalogRequestId++;return;}
        if(section.equals("HISTORIQUE")){catalogRequestId++;showLinearCatalog();renderHistory();return;}
        if(section.equals("GUIDE TV")){catalogRequestId++;showLinearCatalog();renderEpgGuide();return;}
        String query=search==null?"":search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if(section.equals("ACCUEIL")&&query.isEmpty()){catalogRequestId++;showLinearCatalog();renderHome();return;}
        final String targetRenderKey=section+"\\u001F"+activeFilter+"\\u001F"+activeProfile+"\\u001F"+query;
        if(catalogAdapter.getItemCount()>0)showVirtualCatalog();else showCatalogLoading();
        if(!query.isEmpty()&&!query.equals("__assistant_filters__"))requestDatabaseSearch(query);else{databaseSearchRequestId++;databaseSearchQuery="";databaseSearchResults.clear();}
        final int request=++catalogRequestId;
        final String sectionSnapshot=section;
        final String filterSnapshot=activeFilter;
        final String profileSnapshot=activeProfile;
        final boolean universalSearch=!query.isEmpty();
        final boolean frenchOnly=assistantFrenchOnly,sportsOnly=assistantSportsOnly,availableOnly=assistantAvailableOnly;
        if(!universalSearch)requestProgressiveCategoryScan(sectionSnapshot);
        List<MediaEntry> source=sectionSnapshot.equals("MTV")?mtvCatalogSnapshot:catalogSnapshot;
        // catalogSnapshot / mtvCatalogSnapshot are immutable published snapshots: reuse them instead of copying up to 30,000 entries on every render.
        final List<MediaEntry> sourceSnapshot=source;
        final ArrayList<MediaEntry> databaseSnapshot=new ArrayList<>(databaseSearchResults);
        final HashSet<String> recentSnapshot=new HashSet<>(recentlyPlayable);
        final String renderOptionsKey=assistantFrenchOnly+"|"+assistantSportsOnly+"|"+assistantAvailableOnly;
        if(!universalSearch&&!sectionSnapshot.equals("FAVORIS")&&catalogAdapter.getItemCount()>0
            &&targetRenderKey.equals(lastRenderedCatalogKey)&&sourceSnapshot==lastRenderedSourceSnapshot
            &&recentSnapshot.hashCode()==lastRenderedPlayableHash&&renderOptionsKey.equals(lastRenderedOptionsKey)){
            showVirtualCatalog();
            return;
        }
        final int sourceCount=all.size();
        final String resultCacheKey=universalSearch||sectionSnapshot.equals("FAVORIS")
            ?null:targetRenderKey+"|"+System.identityHashCode(sourceSnapshot)+"|"+recentSnapshot.hashCode()+"|"+renderOptionsKey+"|db:"+localDatabaseLoaded;
        List<MediaEntry> cachedResult=resultCacheKey==null?null:getCachedCatalogResult(resultCacheKey);
        if(cachedResult!=null){
            final List<MediaEntry> cached=cachedResult;
            postUi(()->{if(request==catalogRequestId&&sectionSnapshot.equals(section)){showVirtualCatalog();displayCatalogResult(cached,targetRenderKey,sourceSnapshot,recentSnapshot.hashCode(),renderOptionsKey,sourceCount);}});
            return;
        }
        if(search!=null){
            if(sectionSnapshot.equals("ACCUEIL"))search.setNextFocusDownId(catalogRecycler.getId());
            else if(chips!=null&&chips.getChildCount()>0)search.setNextFocusDownId(chips.getChildAt(0).getId());
        }
        executeIo(()->{
            final long categoryWorkStartedAt=SystemClock.elapsedRealtime();
            boolean warmLocalDatabase=!universalSearch&&!sectionSnapshot.equals("MTV")&&!sectionSnapshot.equals("HISTORIQUE")&&!sectionSnapshot.equals("FAVORIS")&&!localDatabaseLoaded;
            List<MediaEntry> localSectionSnapshot=universalSearch||sectionSnapshot.equals("MTV")||sectionSnapshot.equals("HISTORIQUE")||sectionSnapshot.equals("FAVORIS")||!localDatabaseLoaded
                ?Collections.emptyList():localDatabaseSnapshot;
            HashSet<String> seenEntries=new HashSet<>();
            ArrayList<MediaEntry> visible;
            if(universalSearch){
                ArrayList<MediaEntry> frenchPlayable=new ArrayList<>();
                ArrayList<MediaEntry> frenchUnverified=new ArrayList<>();
                ArrayList<MediaEntry> otherPlayable=new ArrayList<>();
                ArrayList<MediaEntry> otherUnverified=new ArrayList<>();
                int scanned=0;
                for(MediaEntry entry:sourceSnapshot){
                    if((++scanned&127)==0&&(request!=catalogRequestId||destroyed))return;
                    if(entry==null||entry.url==null||entry.url.isEmpty())continue;
                    if(PROFILE_CHILD.equals(profileSnapshot)&&isAdultEntry(entry))continue;
                    if(!seenEntries.add(catalogSearchIdentity(entry)))continue;
                    if(matchesUniversalSearch(entry,query)&&matchesAssistantSearchFilters(entry,frenchOnly,sportsOnly,availableOnly,recentSnapshot)){boolean french=isFrenchLanguageEntry(entry),knownPlayable=recentSnapshot.contains(entry.url);if(french){if(knownPlayable)frenchPlayable.add(entry);else frenchUnverified.add(entry);}else{if(knownPlayable)otherPlayable.add(entry);else otherUnverified.add(entry);}}
                }
                for(MediaEntry entry:databaseSnapshot){
                    if((++scanned&127)==0&&(request!=catalogRequestId||destroyed))return;
                    if(entry==null||entry.url==null||entry.url.isEmpty())continue;
                    if(PROFILE_CHILD.equals(profileSnapshot)&&isAdultEntry(entry))continue;
                    if(!seenEntries.add(catalogSearchIdentity(entry)))continue;
                    if(matchesUniversalSearch(entry,query)&&matchesAssistantSearchFilters(entry,frenchOnly,sportsOnly,availableOnly,recentSnapshot)){boolean french=isFrenchLanguageEntry(entry),knownPlayable=recentSnapshot.contains(entry.url);if(french){if(knownPlayable)frenchPlayable.add(entry);else frenchUnverified.add(entry);}else{if(knownPlayable)otherPlayable.add(entry);else otherUnverified.add(entry);}}
                }
                visible=new ArrayList<>(frenchPlayable.size()+frenchUnverified.size()+otherPlayable.size()+otherUnverified.size());
                visible.addAll(frenchPlayable);
                visible.addAll(frenchUnverified);
                visible.addAll(otherPlayable);
                visible.addAll(otherUnverified);
            }else{
                ArrayList<MediaEntry> frenchRecent=new ArrayList<>();
                ArrayList<MediaEntry> frenchOther=new ArrayList<>();
                ArrayList<MediaEntry> otherRecent=new ArrayList<>();
                ArrayList<MediaEntry> other=new ArrayList<>();
                int scanned=0;
                for(MediaEntry entry:sourceSnapshot){
                    if((++scanned&127)==0&&(request!=catalogRequestId||destroyed))return;
                    if(entry==null||entry.url==null||entry.url.isEmpty())continue;
                    if(!seenEntries.add(entry.url))continue;
                    if(PROFILE_CHILD.equals(profileSnapshot)&&isAdultEntry(entry))continue;
                    if(!matchSection(entry)||!filterMatches(filterSnapshot,entry.group,entry.name))continue;
                    if(isFrenchLanguageEntry(entry)){if(recentSnapshot.contains(entry.url))frenchRecent.add(entry);else frenchOther.add(entry);}else if(recentSnapshot.contains(entry.url))otherRecent.add(entry);else other.add(entry);
                }
                for(MediaEntry entry:localSectionSnapshot){
                    if((++scanned&127)==0&&(request!=catalogRequestId||destroyed))return;
                    if(entry==null||entry.url==null||entry.url.isEmpty()||!seenEntries.add(entry.url))continue;
                    if(PROFILE_CHILD.equals(profileSnapshot)&&isAdultEntry(entry))continue;
                    if(!matchSection(entry)||!filterMatches(filterSnapshot,entry.group,entry.name))continue;
                    if(isFrenchLanguageEntry(entry)){if(recentSnapshot.contains(entry.url))frenchRecent.add(entry);else frenchOther.add(entry);}else if(recentSnapshot.contains(entry.url))otherRecent.add(entry);else other.add(entry);
                }
                frenchRecent.addAll(frenchOther);
                frenchRecent.addAll(otherRecent);
                frenchRecent.addAll(other);
                visible=frenchRecent;
            }
            if(request!=catalogRequestId||destroyed)return;
            PerformanceDiagnostics.record(this,"Calcul rubrique "+sectionSnapshot,SystemClock.elapsedRealtime()-categoryWorkStartedAt,io.getQueue().size());
            final ArrayList<MediaEntry> result=visible;
            if(resultCacheKey!=null)cacheCatalogResult(resultCacheKey,result);
            postUi(()->{
                if(request!=catalogRequestId||!sectionSnapshot.equals(section))return;
                displayCatalogResult(result,targetRenderKey,sourceSnapshot,recentSnapshot.hashCode(),renderOptionsKey,sourceCount);
            });
            // Affiche d'abord les résultats du catalogue déjà en mémoire. La lecture
            // de la base locale (qui peut contenir jusqu'à 30 000 lignes) ne bloque
            // plus l'ouverture de la rubrique sur les TV Box.
            if(warmLocalDatabase){
                List<MediaEntry> extraLocalEntries=getLocalDatabaseSnapshot(sourceSnapshot,request);
                if(!destroyed&&request==catalogRequestId&&sectionSnapshot.equals(section)&&!extraLocalEntries.isEmpty()){
                    postUi(()->{if(!destroyed&&request==catalogRequestId&&sectionSnapshot.equals(section))renderList();});
                }
            }
        });
    }
        // Conserve l'élément focalisé lors d'une reconstruction du catalogue.
    private String focusedCatalogItemUrl(){
        View focused=getCurrentFocus();
        while(focused!=null){
            android.view.ViewParent parent=focused.getParent();
            if(parent==list){Object tag=focused.getTag();return tag instanceof String?(String)tag:"";}
            focused=parent instanceof View?(View)parent:null;
        }
        return "";
    }
    private void restoreCatalogFocus(String url){
        if(url==null||url.isEmpty()||list==null)return;
        for(int i=0;i<list.getChildCount();i++){
            View child=list.getChildAt(i);
            Object tag=child.getTag();
            if(url.equals(tag)){
                child.requestFocus();
                if(catalogScroll!=null){Rect rect=new Rect();child.getDrawingRect(rect);catalogScroll.requestChildRectangleOnScreen(child,rect,true);}
                return;
            }
        }
    }
    private void play(MediaEntry c){countedWatchUrls.clear();failedInCurrentRun.clear();transientRetryAttempts.clear();consecutiveAutoSkipFailures=0;startPlayer(c);}
    private List<MediaEntry> playableQueue(MediaEntry selected){
        List<MediaEntry> source=section.equals("MTV")?mtvCatalogSnapshot:catalogSnapshot;
        if(selected!=null&&source.indexOf(selected)<0&&!localDatabaseSnapshot.isEmpty())source=localDatabaseSnapshot;
        ArrayList<MediaEntry> queue=new ArrayList<>();
        if(selected==null||selected.url==null||source.isEmpty()){if(selected!=null)queue.add(selected);return queue;}
        String query=search==null?"":search.getText().toString().trim().toLowerCase(Locale.ROOT);
        int selectedSourceIndex=source.indexOf(selected);
        if(selectedSourceIndex<0){queue.add(selected);return queue;}
        final int maxQueue=32;
        final int maxPrevious=8;
        ArrayList<MediaEntry> previous=new ArrayList<>();
        HashSet<String> seenUrls=new HashSet<>();
        seenUrls.add(selected.url);
        int scanned=0;
        for(int i=selectedSourceIndex-1;i>=0&&previous.size()<maxPrevious&&scanned<512;i--,scanned++){
            MediaEntry entry=source.get(i);
            if(entry==null||entry.url==null||entry.url.isEmpty()||seenUrls.contains(entry.url))continue;
            if(!(entry.url.startsWith("http://")||entry.url.startsWith("https://")))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            if(!matchSection(entry))continue;
            String searchable=((entry.name==null?"":entry.name)+" "+(entry.group==null?"":entry.group)).toLowerCase(Locale.ROOT);
            if(!query.isEmpty()&&!searchable.contains(query))continue;
            if(activeFilter!=null&&!filterMatches(activeFilter,entry.group,entry.name))continue;
            seenUrls.add(entry.url);previous.add(entry);
        }
        Collections.reverse(previous);
        queue.addAll(previous);
        queue.add(selected);
        scanned=0;
        for(int i=selectedSourceIndex+1;i<source.size()&&queue.size()<maxQueue&&scanned<1024;i++,scanned++){
            MediaEntry entry=source.get(i);
            if(entry==null||entry.url==null||entry.url.isEmpty()||seenUrls.contains(entry.url))continue;
            if(!(entry.url.startsWith("http://")||entry.url.startsWith("https://")))continue;
            if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry))continue;
            if(!matchSection(entry))continue;
            String searchable=((entry.name==null?"":entry.name)+" "+(entry.group==null?"":entry.group)).toLowerCase(Locale.ROOT);
            if(!query.isEmpty()&&!searchable.contains(query))continue;
            if(activeFilter!=null&&!filterMatches(activeFilter,entry.group,entry.name))continue;
            seenUrls.add(entry.url);queue.add(entry);
        }
        return queue;
    }
    private MediaEntry nextPlayable(MediaEntry failed){
        List<MediaEntry> queue=playableQueue(failed);int index=queue.indexOf(failed);
        for(int i=index+1;i<queue.size();i++)if(!failedInCurrentRun.contains(queue.get(i).url))return queue.get(i);
        return null;
    }
    private boolean matchSectionFor(MediaEntry entry){return matchSection(entry);}
    private boolean isAnimeEntry(MediaEntry e){
        String v=((e.name==null?"":e.name)+" "+(e.group==null?"":e.group)).toLowerCase(Locale.ROOT);
        return v.contains("anime")||v.contains("animation")||v.contains("cartoon");
    }
    private boolean isRadioEntry(MediaEntry e){if(e==null)return false;String name=e.name==null?"":e.name.toLowerCase(Locale.ROOT);String group=e.group==null?"":e.group.toLowerCase(Locale.ROOT);String meta=(e.tvgId==null?"":e.tvgId)+" "+(e.genre==null?"":e.genre);String u=e.url==null?"":e.url.toLowerCase(Locale.ROOT);boolean radioGroup=matchesAny(group,"radio","radios","webradio","web radio","audio only");boolean radioMetadata=matchesAny(meta,"radio","webradio","web radio");boolean audioUrl=u.matches(".*\\.(mp3|aac|ogg|opus|m4a|flac|wav)(\\?.*)?$");boolean radioName=(name.startsWith("radio ")||name.startsWith("radio-")||name.startsWith("radio_"))&&!matchesAny(name,"radio tv","radio television","radio canada télé","radio canada tele");return radioGroup||radioMetadata||audioUrl||radioName;}
    private boolean isMusicEntry(MediaEntry e){if(e==null||isRadioEntry(e))return false;String v=((e.name==null?"":e.name)+" "+(e.group==null?"":e.group)).toLowerCase(Locale.ROOT);String[] keys={"music","musique","mtv","trace","mezzo","mcm","vevo","concert","hits","clip"};for(String k:keys)if(v.contains(k))return true;return false;}
    private boolean isNewsEntry(MediaEntry e){String v=((e.name==null?"":e.name)+" "+(e.group==null?"":e.group)).toLowerCase(Locale.ROOT);String[] keys={"news","info","information","actualité","actualite","journal","france 24","bfm","cnews","lci","euronews","al jazeera","bbc","cnn"};for(String k:keys)if(v.contains(k))return true;return false;}
    // Diagnostic reseau sans journaliser l'URL complete (les URLs Xtream peuvent contenir des identifiants).
    private String safeHost(String address){try{String host=Uri.parse(address).getHost();return host==null?"unknown":host;}catch(Exception ignored){return "unknown";}}
    private boolean isTransientPlaybackError(int errorCode){
        return errorCode==2000||errorCode==2001||errorCode==2002;
    }
    private MediaItem buildCompatibleMediaItem(MediaEntry entry){
        Uri uri=Uri.parse(entry.url);
        String path=uri.getPath()==null?"":uri.getPath().toLowerCase(Locale.ROOT);
        String mime=null;
        if(path.endsWith(".m3u8"))mime=androidx.media3.common.MimeTypes.APPLICATION_M3U8;
        else if(path.endsWith(".mpd"))mime=androidx.media3.common.MimeTypes.APPLICATION_MPD;
        else if(path.endsWith(".ismc")||path.contains(".ism/manifest"))mime=androidx.media3.common.MimeTypes.APPLICATION_SS;
        MediaItem.Builder builder=new MediaItem.Builder().setUri(uri).setMediaId(entry.url);
        if(mime!=null)builder.setMimeType(mime);
        return builder.build();
    }
    private int preferredRenderBatchSize(){return Math.min(maxRenderItems,isTelevisionDevice()?64:120);}
    private boolean isTelevisionDevice(){
        try{
            boolean feature=getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                ||getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEVISION);
            android.app.UiModeManager ui=(android.app.UiModeManager)getSystemService(UI_MODE_SERVICE);
            return feature||(ui!=null&&ui.getCurrentModeType()==android.content.res.Configuration.UI_MODE_TYPE_TELEVISION);
        }catch(Exception ignored){return false;}
    }
    private void recordDevicePlaybackSnapshot(){
        try{
            android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo memory=new android.app.ActivityManager.MemoryInfo();
            if(manager!=null)manager.getMemoryInfo(memory);
            String manufacturer=android.os.Build.MANUFACTURER==null?"inconnu":android.os.Build.MANUFACTURER;
            String model=android.os.Build.MODEL==null?"inconnu":android.os.Build.MODEL;
            long availableMb=manager==null?0L:memory.availMem/(1024L*1024L);
            long totalMb=manager==null?0L:memory.totalMem/(1024L*1024L);
            if(prefs!=null)prefs.edit()
                .putString("smart_repair_device",manufacturer+" "+model+" • Android "+android.os.Build.VERSION.RELEASE+" (API "+android.os.Build.VERSION.SDK_INT+")")
                .putLong("smart_repair_available_ram_mb",availableMb)
                .putLong("smart_repair_total_ram_mb",totalMb)
                .putString("smart_repair_device_hardware",android.os.Build.BOARD+" / "+android.os.Build.HARDWARE)
                .putString("smart_repair_device_abis",android.os.Build.SUPPORTED_ABIS==null?"inconnues":android.text.TextUtils.join(", ",android.os.Build.SUPPORTED_ABIS))
                .putBoolean("smart_repair_is_tv",isTelevisionDevice())
                .putLong("smart_repair_device_snapshot_at",System.currentTimeMillis()).apply();
        }catch(Exception diagnosticError){
            android.util.Log.w("MTv-Diagnostics","Unable to capture device snapshot",diagnosticError);
        }
    }
    private void startPlayer(MediaEntry c){
        if(destroyed||isFinishing()||isDestroyed())return;
        if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(c)){
            Toast.makeText(this,"Ce contenu est masqué par le profil Enfant.",Toast.LENGTH_SHORT).show();return;
        }
        if(c==null||c.url==null||!(c.url.startsWith("https://")||c.url.startsWith("http://"))){
            Toast.makeText(this,"Adresse du flux invalide",Toast.LENGTH_LONG).show();return;
        }
        try{
            recordDevicePlaybackSnapshot();savePlaybackPosition();releasePlayer();currentEntry=c;
            androidx.media3.exoplayer.DefaultRenderersFactory renderersFactory=new androidx.media3.exoplayer.DefaultRenderersFactory(getApplicationContext()).setEnableDecoderFallback(true);
            // Limite la mémoire tampon sur les TV Box modestes sans supprimer la marge nécessaire aux flux instables.
            boolean televisionPlayback=isTelevisionDevice();
            androidx.media3.exoplayer.LoadControl loadControl=new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(televisionPlayback?8000:10000,televisionPlayback?24000:30000,1000,televisionPlayback?1800:2500)
                    .setTargetBufferBytes(televisionPlayback?8*1024*1024:16*1024*1024)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build();
            player=new ExoPlayer.Builder(getApplicationContext(),renderersFactory).setLoadControl(loadControl).build();
            // Sur Android TV, éviter de solliciter inutilement les décodeurs/GPU avec des rendus 4K sur les box dont les capacités sont inconnues.
            if(televisionPlayback)player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setMaxVideoSize(1920,1080).build());
            playerView=new PlayerView(this);playerView.setPlayer(player);playerView.setUseController(true);playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);playerView.setBackgroundColor(Color.BLACK);
            GestureDetector playerGestures=new GestureDetector(this,new GestureDetector.SimpleOnGestureListener(){@Override public boolean onDown(android.view.MotionEvent e){return true;}@Override public boolean onDoubleTap(android.view.MotionEvent e){togglePlayerExpanded();return true;}});playerView.setOnTouchListener((v,event)->{playerGestures.onTouchEvent(event);return false;});
            playerToolbar=column();playerToolbar.setGravity(Gravity.CENTER);playerToolbar.setPadding(0,dp(3),0,dp(3));
            TextView expand=text("⛶",23,Color.WHITE,true);
            expand.setGravity(Gravity.CENTER);expand.setContentDescription("Plein écran");expand.setFocusable(true);expand.setClickable(true);expand.setPadding(dp(5),dp(5),dp(5),dp(5));expand.setBackground(bg(CARD,10));
            expand.setOnFocusChangeListener((v,focus)->stylePlayerButton((TextView)v,focus));
            expand.setOnClickListener(v->togglePlayerExpanded());
            LinearLayout transportControls=row();transportControls.setGravity(Gravity.CENTER);transportControls.addView(playerControl("🔇","Muet / Son",()->{if(player!=null){boolean muted=player.getVolume()>0f;player.setVolume(muted?0f:1f);Toast.makeText(this,muted?"Son coupé":"Son activé",Toast.LENGTH_SHORT).show();}}),new LinearLayout.LayoutParams(dp(44),dp(40)));
            transportControls.addView(playerControl("⏮","Précédent",()->{if(player!=null&&player.hasPreviousMediaItem())player.seekToPreviousMediaItem();}),new LinearLayout.LayoutParams(dp(44),dp(40)));
            transportControls.addView(playerControl("▶","Pause / Lecture",()->{if(player!=null){if(player.isPlaying())player.pause();else player.play();}}),new LinearLayout.LayoutParams(dp(44),dp(40)));
            transportControls.addView(playerControl("⏭","Suivant",()->{if(player!=null&&player.hasNextMediaItem())player.seekToNextMediaItem();}),new LinearLayout.LayoutParams(dp(44),dp(40)));
            LinearLayout optionControls=row();optionControls.setGravity(Gravity.CENTER);optionControls.addView(playerControl("♫","Pistes audio",()->{if(player!=null)new androidx.media3.ui.TrackSelectionDialogBuilder(this,"Pistes audio",player,androidx.media3.common.C.TRACK_TYPE_AUDIO).build().show();}),new LinearLayout.LayoutParams(dp(44),dp(38)));optionControls.addView(playerControl("CC","Sous-titres",()->{if(player!=null)new androidx.media3.ui.TrackSelectionDialogBuilder(this,"Sous-titres",player,androidx.media3.common.C.TRACK_TYPE_TEXT).build().show();}),new LinearLayout.LayoutParams(dp(44),dp(38)));optionControls.addView(playerControl("▣","Format image",()->{if(playerView!=null){int[] modes={AspectRatioFrameLayout.RESIZE_MODE_ZOOM,AspectRatioFrameLayout.RESIZE_MODE_FIT,AspectRatioFrameLayout.RESIZE_MODE_FILL,AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH};String[] labels={"Zoom","Ajuster","Remplir","Largeur fixe"};int current=0;for(int i=0;i<modes.length;i++)if(modes[i]==playerResizeMode)current=i;playerResizeMode=modes[(current+1)%modes.length];playerView.setResizeMode(playerResizeMode);Toast.makeText(this,"Format : "+labels[(current+1)%labels.length],Toast.LENGTH_SHORT).show();}}),new LinearLayout.LayoutParams(dp(44),dp(38)));transportControls.addView(expand,new LinearLayout.LayoutParams(-2,dp(40)));playerToolbar.addView(transportControls,new LinearLayout.LayoutParams(-1,dp(42)));playerToolbar.addView(optionControls,new LinearLayout.LayoutParams(-1,dp(38)));
            if(catalogContainer.getParent()==playerArea)playerArea.removeView(catalogContainer);
            boolean wideLayout=(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density)>=720f;
            playerArea.setOrientation(wideLayout?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
            LinearLayout videoColumn=column();videoColumn.setGravity(Gravity.CENTER_HORIZONTAL);
            if(wideLayout)playerArea.addView(videoColumn,new LinearLayout.LayoutParams(0,-1,0.62f));
            else playerArea.addView(videoColumn,new LinearLayout.LayoutParams(-1,dp(327)));
            if(wideLayout)videoColumn.addView(playerView,new LinearLayout.LayoutParams(-1,0,1f));
            else videoColumn.addView(playerView,new LinearLayout.LayoutParams(-1,dp(245)));
            videoColumn.addView(playerToolbar,new LinearLayout.LayoutParams(-1,dp(82)));
            if(wideLayout)playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(0,-1,0.38f));
            else playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(-1,0,1f));
            final ExoPlayer activePlayer=player;
            // Mesures réelles du décodeur vidéo pour distinguer un problème réseau d'un codec instable.
            activePlayer.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener(){
                @Override public void onLoadCompleted(EventTime eventTime,androidx.media3.exoplayer.source.LoadEventInfo loadEventInfo,androidx.media3.exoplayer.source.MediaLoadData mediaLoadData){
                    if(prefs==null||loadEventInfo==null)return;
                    String host=loadEventInfo.uri==null?"hôte inconnu":loadEventInfo.uri.getHost();
                    prefs.edit().putString("smart_repair_last_network_host",host==null?"hôte inconnu":host)
                        .putLong("smart_repair_last_network_load_ms",loadEventInfo.loadDurationMs)
                        .putLong("smart_repair_last_network_bytes",loadEventInfo.bytesLoaded)
                        .putInt("smart_repair_last_network_data_type",mediaLoadData==null?0:mediaLoadData.dataType)
                        .putLong("smart_repair_last_network_load_at",System.currentTimeMillis())
                        .putString("smart_repair_last_network_result","chargement terminé").apply();
                }
                @Override public void onLoadError(EventTime eventTime,androidx.media3.exoplayer.source.LoadEventInfo loadEventInfo,androidx.media3.exoplayer.source.MediaLoadData mediaLoadData,IOException error,boolean wasCanceled){
                    if(prefs==null)return;
                    String host=loadEventInfo==null||loadEventInfo.uri==null?"hôte inconnu":loadEventInfo.uri.getHost();
                    String type=error==null?"IOException":error.getClass().getSimpleName();
                    prefs.edit().putString("smart_repair_last_network_host",host==null?"hôte inconnu":host)
                        .putLong("smart_repair_last_network_load_ms",loadEventInfo==null?0L:loadEventInfo.loadDurationMs)
                        .putInt("smart_repair_last_network_data_type",mediaLoadData==null?0:mediaLoadData.dataType)
                        .putLong("smart_repair_last_network_load_at",System.currentTimeMillis())
                        .putString("smart_repair_last_network_result",wasCanceled?"chargement annulé":"échec • "+type).apply();
                    android.util.Log.w("MTv-Network","Media load failed host="+host+" durationMs="+(loadEventInfo==null?0L:loadEventInfo.loadDurationMs)+" type="+type);
                }
                @Override public void onVideoInputFormatChanged(EventTime eventTime,androidx.media3.common.Format format,androidx.media3.exoplayer.DecoderReuseEvaluation decoderReuseEvaluation){
                    if(prefs!=null&&format!=null)prefs.edit()
                        .putString("smart_repair_last_video_format",(format.sampleMimeType==null?"?":format.sampleMimeType)+" • "+format.width+"x"+format.height+" • "+format.frameRate+" fps")
                        .putLong("smart_repair_last_video_format_at",System.currentTimeMillis()).apply();
                }
                @Override public void onVideoDecoderInitialized(EventTime eventTime,String decoderName,long initializedTimestampMs,long initializationDurationMs){
                    String safeDecoder=decoderName==null?"inconnu":decoderName.replaceAll("[\\r\\n\\t]"," ");
                    if(prefs!=null)prefs.edit().putString("smart_repair_last_video_decoder",safeDecoder)
                        .putString("smart_repair_last_decoder_kind",(safeDecoder.toLowerCase(Locale.ROOT).contains("google")||safeDecoder.toLowerCase(Locale.ROOT).contains("software")||safeDecoder.toLowerCase(Locale.ROOT).contains("c2.android")?"logiciel":"matériel / fournisseur"))
                        .putLong("smart_repair_last_decoder_init_ms",initializationDurationMs)
                        .putLong("smart_repair_last_decoder_at",System.currentTimeMillis()).apply();
                    android.util.Log.i("MTv-Codec","Video decoder initialized: "+safeDecoder+" initMs="+initializationDurationMs);
                }
                @Override public void onDroppedVideoFrames(EventTime eventTime,int droppedFrames,long elapsedMs){
                    if(droppedFrames<=0)return;
                    if(prefs!=null)prefs.edit().putInt("smart_repair_dropped_video_frames",
                        prefs.getInt("smart_repair_dropped_video_frames",0)+droppedFrames)
                        .putLong("smart_repair_last_dropped_frames_at",System.currentTimeMillis()).apply();
                    android.util.Log.w("MTv-Codec","Dropped video frames="+droppedFrames+" elapsedMs="+elapsedMs);
                }
                @Override public void onVideoCodecError(EventTime eventTime,Exception videoCodecError){
                    String type=videoCodecError==null?"CodecError":videoCodecError.getClass().getSimpleName();
                    try{PlaybackDiagnostics.record(MainActivity.this,4001,safeHost(c.url),type);PlaybackDiagnostics.recordCodecFailure(MainActivity.this,type);}catch(RuntimeException diagnosticError){android.util.Log.w("MTv-Codec","Codec diagnostic could not be saved",diagnosticError);}
                    android.util.Log.e("MTv-Codec","Video codec failure type="+type,videoCodecError);
                }
            });
            lastPlayedUrl=c.url;long resumePosition=("live".equals(c.type)||"m3u".equals(c.type))?0L:historyPosition(c);pendingResumePosition=0L;
            recordHistoryEntry(c);
            List<MediaEntry> queue=playableQueue(c);ArrayList<MediaItem> mediaItems=new ArrayList<>();int startIndex=0;
            for(int i=0;i<queue.size();i++){
                MediaEntry entry=queue.get(i);
                mediaItems.add(buildCompatibleMediaItem(entry));
                if(entry.url.equals(c.url))startIndex=i;
            }
            activePlayer.addListener(new Player.Listener(){
                @Override public void onPlaybackStateChanged(int state){
                    if(player!=activePlayer||destroyed||isFinishing()||isDestroyed())return;
                    try{
                        if(state==Player.STATE_READY){long readyAt=SystemClock.elapsedRealtime();if(playerPrepareStartedAt>0L){PerformanceDiagnostics.record(MainActivity.this,"Préparation lecteur",readyAt-playerPrepareStartedAt,io.getQueue().size());playerPrepareStartedAt=0L;}if(playerBufferingStartedAt>0L){PerformanceDiagnostics.record(MainActivity.this,"Tampon vidéo",readyAt-playerBufferingStartedAt,io.getQueue().size());playerBufferingStartedAt=0L;}consecutiveAutoSkipFailures=0;MediaEntry playing=currentEntry;String readyUrl=playing==null?c.url:playing.url;recordSuccessfulStream(readyUrl);if(playing!=null&&countedWatchUrls.add(readyUrl))recordManualWatch(playing);}
                        else if(state==Player.STATE_BUFFERING&&playerBufferingStartedAt==0L){playerBufferingStartedAt=SystemClock.elapsedRealtime();}
                        else if(state==Player.STATE_ENDED){clearPlaybackPosition(currentEntry);}
                    }catch(RuntimeException callbackError){android.util.Log.w("MTv-Player","Playback state callback isolated",callbackError);}
                }
                @Override public void onPlayerError(androidx.media3.common.PlaybackException e){
                    MediaEntry diagnosticEntry=currentEntry;
                    String diagnosticAddress=diagnosticEntry!=null?diagnosticEntry.url:c.url;
                    StringBuilder diagnosticContext=new StringBuilder(androidx.media3.common.PlaybackException.getErrorCodeName(e.errorCode));
                    Throwable diagnosticCause=e.getCause();int diagnosticDepth=0;
                    while(diagnosticCause!=null&&diagnosticDepth<3){
                        diagnosticContext.append(" cause").append(diagnosticDepth+1).append('=').append(diagnosticCause.getClass().getSimpleName());
                        if(diagnosticCause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException){
                            diagnosticContext.append(" http=").append(((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)diagnosticCause).responseCode);
                        }
                        diagnosticCause=diagnosticCause.getCause();diagnosticDepth++;
                    }
                    try{
                        androidx.media3.common.Format failedFormat=activePlayer.getVideoFormat();
                        if(failedFormat!=null){
                            if(failedFormat.sampleMimeType!=null)diagnosticContext.append(" video=").append(failedFormat.sampleMimeType);
                            if(failedFormat.width>0&&failedFormat.height>0)diagnosticContext.append(' ').append(failedFormat.width).append('x').append(failedFormat.height);
                        }
                        diagnosticContext.append(" state=").append(activePlayer.getPlaybackState());
                        diagnosticContext.append(" posMs=").append(Math.max(0L,activePlayer.getCurrentPosition()));
                        diagnosticContext.append(" network=").append(isNetworkConnected()?"connected":"unavailable");
                    }catch(RuntimeException contextError){android.util.Log.w("MTv-Player","Unable to collect playback context",contextError);}
                    try{PlaybackDiagnostics.record(MainActivity.this,e.errorCode,safeHost(diagnosticAddress),e.getClass().getSimpleName(),diagnosticContext.toString());}catch(RuntimeException diagnosticError){android.util.Log.w("MTv-Player","Playback error diagnostic could not be saved",diagnosticError);}
                    android.util.Log.w("MTv-Player","Playback error code="+e.errorCode+" host="+safeHost(diagnosticAddress)+" type="+e.getClass().getSimpleName());
                    final int errorIndex=activePlayer.getCurrentMediaItemIndex();
                    final String errorUrl=diagnosticEntry!=null&&diagnosticEntry.url!=null?diagnosticEntry.url:
                            (errorIndex>=0&&errorIndex<queue.size()?queue.get(errorIndex).url:c.url);
                    postUi(()->{
                        if(player!=activePlayer||destroyed)return;
                        MediaEntry activeEntry=currentEntry;
                        String activeUrl=activeEntry!=null?activeEntry.url:null;
                        if(activeUrl==null&&activePlayer.getCurrentMediaItemIndex()>=0&&activePlayer.getCurrentMediaItemIndex()<queue.size())
                            activeUrl=queue.get(activePlayer.getCurrentMediaItemIndex()).url;
                        // Une erreur déjà mise en file ne doit jamais faire sauter la chaîne sélectionnée entre-temps.
                        if(errorUrl==null||!errorUrl.equals(activeUrl))return;
                        int failedIndex=errorIndex;
                        String failedUrl=errorUrl;
                        // Media3 peut renvoyer INDEX_UNSET (-1) lors d'un échec très précoce.
                        // On retrouve alors l'index depuis l'URL réelle avant de planifier une reprise.
                        if(failedIndex<0||failedIndex>=queue.size()||!failedUrl.equals(queue.get(failedIndex).url)){
                            failedIndex=-1;
                            for(int i=0;i<queue.size();i++)if(failedUrl.equals(queue.get(i).url)){failedIndex=i;break;}
                        }
                        int retryAttempt=transientRetryAttempts.containsKey(failedUrl)?transientRetryAttempts.get(failedUrl):0;
                        // BehindLiveWindow est récupérable : revenir au point live par défaut au lieu de zapper la chaîne.
                        final boolean behindLiveWindow=e.errorCode==1002;
                        if((behindLiveWindow||isTransientPlaybackError(e.errorCode))&&retryAttempt<(behindLiveWindow?1:2)&&failedIndex>=0){
                            retryAttempt++;
                            transientRetryAttempts.put(failedUrl,retryAttempt);
                            final int expectedIndex=failedIndex;
                            final String expectedUrl=failedUrl;
                            long retryDelay=retryAttempt==1?1200L:2800L;
                            if(pendingPlaybackRetry!=null)mainHandler.removeCallbacks(pendingPlaybackRetry);
                            pendingPlaybackRetry=()->{
                                pendingPlaybackRetry=null;
                                if(player!=activePlayer||destroyed)return;
                                int currentIndex=activePlayer.getCurrentMediaItemIndex();
                                String currentUrl=currentEntry!=null?currentEntry.url:
                                        (currentIndex>=0&&currentIndex<queue.size()?queue.get(currentIndex).url:null);
                                if(!expectedUrl.equals(currentUrl))return;
                                // Repositionner explicitement le média évite de rester bloqué
                                // si Media3 a perdu son index pendant l'erreur réseau.
                                try{if(behindLiveWindow)activePlayer.seekToDefaultPosition(expectedIndex);else activePlayer.seekTo(expectedIndex,0L);activePlayer.prepare();activePlayer.play();}
                                catch(RuntimeException retryError){android.util.Log.w("MTv-Player","Playback retry failed safely",retryError);}
                            };
                            mainHandler.postDelayed(pendingPlaybackRetry,retryDelay);
                            return;
                        }
                        if(pendingPlaybackRetry!=null){mainHandler.removeCallbacks(pendingPlaybackRetry);pendingPlaybackRetry=null;}
                        transientRetryAttempts.remove(failedUrl);
                        if(!failedInCurrentRun.add(failedUrl))return;
                        consecutiveAutoSkipFailures++;
                        int nextIndex=-1;
                        for(int i=Math.max(0,failedIndex+1);i<queue.size();i++){
                            MediaEntry candidate=queue.get(i);
                            if(candidate!=null&&candidate.url!=null&&!failedInCurrentRun.contains(candidate.url)){nextIndex=i;break;}
                        }
                        if(prefs!=null&&failedUrl!=null){String failedKey=key(failedUrl);prefs.edit().remove("position_"+failedKey).remove("duration_"+failedKey).apply();}
                        recordFailedStream(failedUrl);
                        maybeRefreshPlaylistAfterUnavailableStream(e);
                        if(consecutiveAutoSkipFailures>=3){
                            try{activePlayer.stop();}catch(RuntimeException stopError){android.util.Log.w("MTv-Player","Unable to stop after bounded auto-skip",stopError);}
                            if(status!=null)status.setText("Plusieurs flux indisponibles • sélectionne une autre chaîne manuellement.");
                        }else if(nextIndex>=0){
                            try{activePlayer.seekTo(nextIndex,0L);activePlayer.prepare();activePlayer.play();}
                            catch(RuntimeException advanceError){android.util.Log.w("MTv-Player","Unable to advance after failed stream",advanceError);if(status!=null)status.setText("Impossible de passer à la chaîne suivante.");}
                        }else{
                            try{activePlayer.stop();}catch(RuntimeException stopError){android.util.Log.w("MTv-Player","Unable to stop failed stream cleanly",stopError);}
                            if(status!=null)status.setText("Flux indisponible • aucune autre chaîne disponible dans cette rubrique.");
                        }
                    });
                }
                @Override public void onMediaItemTransition(MediaItem item,int reason){
                    if(player!=activePlayer||destroyed||isFinishing()||isDestroyed())return;
                    try{
                    resetVideoFreezeWatchState();
                    if(item==null||item.localConfiguration==null||item.localConfiguration.uri==null)return;
                    String uri=item.localConfiguration.uri.toString();
                    // Un changement de média invalide toute reprise différée du flux précédent.
                    MediaEntry previousEntry=currentEntry;
                    if(previousEntry!=null&&previousEntry.url!=null&&!previousEntry.url.equals(uri)&&pendingPlaybackRetry!=null){
                        mainHandler.removeCallbacks(pendingPlaybackRetry);
                        pendingPlaybackRetry=null;
                    }
                    transientRetryAttempts.remove(uri);
                    for(MediaEntry entry:queue)if(entry!=null&&entry.url!=null&&entry.url.equals(uri)){
                        currentEntry=entry;lastPlayedUrl=entry.url;
                        recordHistoryEntry(entry);
                        break;
                    }
                    }catch(RuntimeException transitionError){android.util.Log.w("MTv-Player","Media transition callback isolated",transitionError);}
                }
            });
            activePlayer.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(),true);
            playerPrepareStartedAt=SystemClock.elapsedRealtime();playerBufferingStartedAt=0L;activePlayer.setMediaItems(mediaItems,startIndex,resumePosition);activePlayer.prepare();activePlayer.play();
            if(activityStarted)startVideoFreezeWatchdog(activePlayer);
            mainHandler.post(()->{if(player==activePlayer&&playerView!=null&&!playerFullscreen)togglePlayerExpanded();});
            playbackSaveRunnable=()->{if(player!=activePlayer||destroyed)return;savePlaybackPosition();mainHandler.postDelayed(playbackSaveRunnable,15000L);};
            mainHandler.postDelayed(playbackSaveRunnable,15000L);
            status.setText("Lecture : "+c.name);
        }catch(Exception e){PlaybackDiagnostics.record(this,-1,safeHost(c.url),e.getClass().getSimpleName());android.util.Log.w("MTv-Player","Player initialization failed host="+safeHost(c.url)+" type="+e.getClass().getSimpleName());releasePlayer();if(status!=null)status.setText("Impossible de lancer ce flux • essaie une autre chaîne.");}
    }

    private void styleFullscreenPlayerControls(){
        if(playerView==null)return;
        styleFullscreenControlTree(playerView);
    }
    private void styleFullscreenControlTree(View view){
        if(view==null)return;
        if(view!=playerView&&view.isFocusable()){
            view.setOnFocusChangeListener((v,focused)->{
                if(focused){GradientDrawable d=bg(FOCUS_GOLD,9);d.setStroke(dp(3),FOCUS_RED);v.setBackground(d);v.setElevation(dp(7));}
                else{v.setBackgroundColor(Color.TRANSPARENT);v.setElevation(0f);}
            });
        }
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)styleFullscreenControlTree(group.getChildAt(i));}
    }
    private void togglePlayerExpanded(){
        if(playerView==null||playerArea==null)return;
        playerFullscreen=!playerFullscreen;playerExpanded=playerFullscreen;
        // Masquer le conteneur complet de la barre laterale (pas seulement ses libelles).
        sidebarShell.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        sidebarScroll.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        sidebar.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        content.setPadding(playerFullscreen?0:dp(25),playerFullscreen?0:dp(18),playerFullscreen?0:dp(25),playerFullscreen?0:dp(14));
        root.setBackgroundColor(playerFullscreen?Color.BLACK:BG);
        for(int i=0;i<content.getChildCount();i++){
            View child=content.getChildAt(i);
            if(child==playerArea)continue;
            child.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        }
        if(playerToolbar!=null)playerToolbar.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        if(catalogContainer!=null)catalogContainer.setVisibility(playerFullscreen?View.GONE:View.VISIBLE);
        playerArea.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams areaParams=(LinearLayout.LayoutParams)playerArea.getLayoutParams();
        areaParams.width=-1;areaParams.height=0;areaParams.weight=1f;playerArea.setLayoutParams(areaParams);
        View videoColumn=playerView.getParent() instanceof ViewGroup? (View)playerView.getParent():null;
        boolean wideLayout=(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density)>=720f;
        // En plein écran, la vidéo occupe toute la largeur, y compris sur TV.
        // L'ancien width=0 avec weight=0 réduisait la vue à zéro sur écran large.
        playerArea.setOrientation(playerFullscreen?LinearLayout.VERTICAL:(wideLayout?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL));
        if(videoColumn instanceof LinearLayout){
            LinearLayout.LayoutParams columnParams=(LinearLayout.LayoutParams)videoColumn.getLayoutParams();
            columnParams.width=playerFullscreen?-1:(wideLayout?0:-1);columnParams.height=playerFullscreen?-1:(wideLayout?-1:dp(327));
            columnParams.weight=playerFullscreen?0f:(wideLayout?0.62f:0f);videoColumn.setLayoutParams(columnParams);
        }
        LinearLayout.LayoutParams videoParams=(LinearLayout.LayoutParams)playerView.getLayoutParams();
        videoParams.width=-1;videoParams.height=playerFullscreen?-1:(wideLayout?0:dp(245));
        videoParams.weight=playerFullscreen?0f:(wideLayout?1f:0f);playerView.setLayoutParams(videoParams);
        if(!playerFullscreen&&catalogContainer.getParent()!=playerArea){
            if(wideLayout)playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(0,-1,0.38f));
            else playerArea.addView(catalogContainer,new LinearLayout.LayoutParams(-1,0,1f));
        }
        applyImmersiveMode();styleFullscreenPlayerControls();playerView.post(()->{styleFullscreenPlayerControls();playerView.requestFocus();});
    }
    private void applyImmersiveMode(){
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void showMediaDetailDialog(MediaEntry entry,String plot,String genre,String year,String duration,String rating,String director,String cast,String actionLabel,Runnable action){
        if(entry==null||destroyed)return;
        final AlertDialog[] dialogRef=new AlertDialog[1];
        LinearLayout panel=column();panel.setPadding(dp(18),dp(14),dp(18),dp(12));panel.setBackgroundColor(BG);
        LinearLayout hero=row();hero.setGravity(Gravity.TOP);panel.addView(hero,new LinearLayout.LayoutParams(-1,-2));
        ImageView poster=new ImageView(this);poster.setScaleType(ImageView.ScaleType.CENTER_CROP);poster.setBackground(bg(CARD,10));
        LinearLayout.LayoutParams posterParams=new LinearLayout.LayoutParams(dp(126),dp(178));posterParams.rightMargin=dp(15);hero.addView(poster,posterParams);
        if(entry.logo!=null&&!entry.logo.isEmpty())com.bumptech.glide.Glide.with(this).load(entry.logo).override(dp(126),dp(178)).centerCrop().dontAnimate().placeholder(bg(CARD,10)).error(bg(CARD,10)).into(poster);
        LinearLayout summary=column();summary.setGravity(Gravity.CENTER_VERTICAL);hero.addView(summary,new LinearLayout.LayoutParams(0,-2,1f));
        TextView typeLabel=text("series".equals(entry.type)?"SÉRIE":"movie".equals(entry.type)?"FILM":"CONTENU",10,FOCUS_GOLD,true);summary.addView(typeLabel,new LinearLayout.LayoutParams(-1,dp(22)));
        TextView title=text(entry.name==null?"Contenu":entry.name,19,Color.WHITE,true);title.setMaxLines(3);summary.addView(title,new LinearLayout.LayoutParams(-1,-2));
        String meta="";if(year!=null&&!year.isEmpty())meta+=year;if(duration!=null&&!duration.isEmpty())meta+=(meta.isEmpty()?"":"  •  ")+duration;if(rating!=null&&!rating.isEmpty())meta+=(meta.isEmpty()?"":"  •  ")+"★ "+rating;
        if(!meta.isEmpty()){TextView metaView=text(meta,11,0xFFFFD16B,true);metaView.setPadding(0,dp(8),0,0);summary.addView(metaView,new LinearLayout.LayoutParams(-1,-2));}
        if(genre!=null&&!genre.isEmpty()){TextView genreView=text(genre,11,0xFFB8C8DE,false);genreView.setMaxLines(2);genreView.setPadding(0,dp(6),0,0);summary.addView(genreView,new LinearLayout.LayoutParams(-1,-2));}
        if(plot!=null&&!plot.trim().isEmpty()){TextView synopsisTitle=text("SYNOPSIS",11,FOCUS_GOLD,true);synopsisTitle.setPadding(0,dp(16),0,dp(5));panel.addView(synopsisTitle);TextView synopsis=text(plot.trim(),12,0xFFE1E7F0,false);synopsis.setLineSpacing(dp(2),1f);panel.addView(synopsis,new LinearLayout.LayoutParams(-1,-2));}
        if((director!=null&&!director.isEmpty())||(cast!=null&&!cast.isEmpty())){TextView credits=text((director==null||director.isEmpty()?"":"Réalisation : "+director)+(cast==null||cast.isEmpty()?"":"\nAvec : "+cast),10,MUTED,false);credits.setPadding(0,dp(10),0,0);panel.addView(credits,new LinearLayout.LayoutParams(-1,-2));}
        ArrayList<MediaEntry> recommendations=new ArrayList<>();String targetType=entry.type==null?"":entry.type;String targetGroup=entry.group==null?"":entry.group.trim();
        if(!targetGroup.isEmpty())for(MediaEntry candidate:all){
            if(candidate==null||candidate==entry||candidate.url==null||candidate.url.isEmpty()||candidate.url.equals(entry.url))continue;
            if(!targetType.equals(candidate.type)||(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(candidate)))continue;
            if(candidate.group==null||!targetGroup.equalsIgnoreCase(candidate.group.trim()))continue;
            boolean duplicate=false;for(MediaEntry picked:recommendations)if(picked.url.equals(candidate.url)){duplicate=true;break;}
            if(!duplicate)recommendations.add(candidate);if(recommendations.size()>=6)break;
        }
        if(!recommendations.isEmpty()){
            TextView recommendationTitle=text("À DÉCOUVRIR AUSSI",11,FOCUS_GOLD,true);recommendationTitle.setPadding(0,dp(18),0,dp(8));panel.addView(recommendationTitle);
            HorizontalScrollView horizontal=new HorizontalScrollView(this);horizontal.setHorizontalScrollBarEnabled(false);horizontal.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout cards=row();horizontal.addView(cards);panel.addView(horizontal,new LinearLayout.LayoutParams(-1,dp(154)));
            for(MediaEntry candidate:recommendations){
                LinearLayout card=column();card.setGravity(Gravity.CENTER_HORIZONTAL);card.setPadding(dp(6),dp(6),dp(6),dp(5));card.setBackground(bg(PANEL,9));card.setFocusable(true);card.setClickable(true);
                LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(dp(112),dp(146));cardParams.rightMargin=dp(8);cards.addView(card,cardParams);
                ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setBackground(bg(CARD,7));card.addView(image,new LinearLayout.LayoutParams(dp(98),dp(102)));
                if(candidate.logo!=null&&!candidate.logo.isEmpty())com.bumptech.glide.Glide.with(this).load(candidate.logo).override(dp(98),dp(102)).centerCrop().dontAnimate().placeholder(bg(CARD,7)).error(bg(CARD,7)).into(image);
                TextView candidateName=text(candidate.name==null?"Contenu":candidate.name,10,Color.WHITE,true);candidateName.setGravity(Gravity.CENTER);candidateName.setMaxLines(2);candidateName.setPadding(0,dp(5),0,0);card.addView(candidateName,new LinearLayout.LayoutParams(-1,-2));
                card.setOnFocusChangeListener((v,focused)->{GradientDrawable d=bg(focused?ACCENT:PANEL,9);if(focused)d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);});
                card.setOnClickListener(v->{if(dialogRef[0]!=null)dialogRef[0].dismiss();openContent(candidate);});
            }
        }
        LinearLayout actions=row();actions.setGravity(Gravity.CENTER_VERTICAL);actions.setPadding(0,dp(14),0,0);panel.addView(actions,new LinearLayout.LayoutParams(-1,dp(48)));
        TextView primary=text(actionLabel,13,Color.BLACK,true);primary.setGravity(Gravity.CENTER);primary.setBackground(bg(0xFFFFD98A,9));primary.setFocusable(true);primary.setClickable(true);actions.addView(primary,new LinearLayout.LayoutParams(0,-1,1f));
        TextView close=text("Fermer",12,Color.WHITE,true);close.setGravity(Gravity.CENTER);close.setBackground(bg(CARD,9));close.setFocusable(true);close.setClickable(true);LinearLayout.LayoutParams closeParams=new LinearLayout.LayoutParams(dp(100),-1);closeParams.leftMargin=dp(9);actions.addView(close,closeParams);
        AlertDialog dialog=new AlertDialog.Builder(this).setView(panel).create();dialogRef[0]=dialog;
        primary.setOnFocusChangeListener((v,focused)->{GradientDrawable d=bg(focused?0xFFFFD36A:0xFFFFD98A,9);if(focused)d.setStroke(dp(2),FOCUS_RED);v.setBackground(d);});
        close.setOnFocusChangeListener((v,focused)->{GradientDrawable d=bg(focused?ACCENT:CARD,9);if(focused)d.setStroke(dp(2),FOCUS_GOLD);v.setBackground(d);});
        primary.setOnClickListener(v->{dialog.dismiss();if(action!=null)action.run();});close.setOnClickListener(v->dialog.dismiss());
        dialog.setOnShowListener(d->{if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);dialog.getWindow().setLayout((int)(getResources().getDisplayMetrics().widthPixels*0.88f),-2);}primary.requestFocus();});
        dialog.show();
    }
    private void showSeasonPicker(MediaEntry series,TreeMap<Integer,ArrayList<MediaEntry>> seasons){
        if(seasons==null||seasons.isEmpty())return;ArrayList<Integer> seasonKeys=new ArrayList<>(seasons.keySet());String[] seasonNames=new String[seasonKeys.size()];
        for(int i=0;i<seasonKeys.size();i++)seasonNames[i]=seasonKeys.get(i)>0?"Saison "+seasonKeys.get(i):"Autres épisodes";
        new AlertDialog.Builder(this).setTitle(series.name).setItems(seasonNames,(dialog,which)->{
            ArrayList<MediaEntry> episodes=seasons.get(seasonKeys.get(which));if(episodes==null)return;String[] labels=new String[episodes.size()];
            for(int i=0;i<episodes.size();i++){MediaEntry episode=episodes.get(i);long position=historyPosition(episode);labels[i]="Épisode "+episode.episodeNumber+" — "+episode.name+(position>0L?"  •  Reprendre à "+(position/60000)+" min":"");}
            new AlertDialog.Builder(this).setTitle(seasonNames[which]).setItems(labels,(d,index)->play(episodes.get(index))).setNegativeButton("Retour",null).show();
        }).setNegativeButton("Fermer",null).show();
    }
    private void showSeries(MediaEntry s){
        if(!"XTREAM".equals(sourceMode)||s==null||s.id==null||s.id.isEmpty()){Toast.makeText(this,"Les saisons et épisodes nécessitent une source Xtream compatible.",Toast.LENGTH_LONG).show();return;}
        executeIo(()->{
            String err=null;final TreeMap<Integer,ArrayList<MediaEntry>> seasons=new TreeMap<>();
            try{
                JSONObject data=new JSONObject(get(api("get_series_info","&series_id="+enc(s.id))));JSONObject info=data.optJSONObject("info");
                if(info!=null){s.plot=info.optString("plot",s.plot);s.genre=info.optString("genre",s.genre);s.cast=info.optString("cast",s.cast);s.director=info.optString("director",s.director);s.rating=info.optString("rating",s.rating);s.year=info.optString("releaseDate",s.year);String cover=info.optString("cover","");if((s.logo==null||s.logo.isEmpty())&&!cover.isEmpty())s.logo=cover;}
                JSONObject episodes=data.optJSONObject("episodes");
                if(episodes!=null){Iterator<String> keys=episodes.keys();while(keys.hasNext()){
                    String key=keys.next();int seasonNo;try{seasonNo=Integer.parseInt(key);}catch(Exception ignored){seasonNo=0;}JSONArray arr=episodes.optJSONArray(key);if(arr==null)continue;
                    ArrayList<MediaEntry> bucket=seasons.get(seasonNo);if(bucket==null){bucket=new ArrayList<>();seasons.put(seasonNo,bucket);}
                    for(int i=0;i<arr.length();i++){JSONObject o=arr.optJSONObject(i);if(o==null)continue;String id=o.optString("id","");if(id.isEmpty())continue;String ext=o.optString("container_extension","mp4");String url=xtreamBase+(xtreamBase.endsWith("/")?"":"/")+"series/"+enc(xtreamUser)+"/"+enc(xtreamPass)+"/"+id+"."+ext;MediaEntry ep=new MediaEntry(o.optString("title","Épisode "+(i+1)),url,"Saison "+(seasonNo>0?seasonNo:key),"","episode");ep.episodeNumber=o.optInt("episode_num",i+1);ep.seasonNumber=seasonNo;ep.seriesTitle=s.name==null?"":s.name;ep.duration=o.optString("info","");bucket.add(ep);}
                }}
                for(ArrayList<MediaEntry> bucket:seasons.values())Collections.sort(bucket,(a,b)->Integer.compare(a.episodeNumber,b.episodeNumber));
            }catch(Exception e){err=e.getMessage();}
            final String error=err;postUi(()->{if(destroyed)return;if(error!=null||seasons.isEmpty()){Toast.makeText(this,"Impossible de charger les épisodes de cette série.",Toast.LENGTH_LONG).show();return;}showMediaDetailDialog(s,s.plot,s.genre,s.year,"",s.rating,s.director,s.cast,"Voir les saisons",()->showSeasonPicker(s,seasons));});
        });
    }
    private void showMovieDetails(MediaEntry movie){
        if(movie==null)return;if(!"XTREAM".equals(sourceMode)||movie.id==null||movie.id.isEmpty()){play(movie);return;}
        executeIo(()->{
            String plot=movie.plot,genre=movie.genre,cast=movie.cast,director=movie.director,rating=movie.rating,year=movie.year,duration=movie.duration;
            try{JSONObject root=new JSONObject(get(api("get_vod_info","&vod_id="+enc(movie.id))));JSONObject info=root.optJSONObject("info");if(info!=null){plot=info.optString("plot",plot);genre=info.optString("genre",genre);cast=info.optString("cast",cast);director=info.optString("director",director);rating=info.optString("rating",rating);year=info.optString("releasedate",info.optString("releaseDate",year));duration=info.optString("duration",duration);String image=info.optString("movie_image","");if((movie.logo==null||movie.logo.isEmpty())&&!image.isEmpty())movie.logo=image;}}catch(Exception ignored){}
            final String fPlot=plot,fGenre=genre,fCast=cast,fDirector=director,fRating=rating,fYear=year,fDuration=duration;
            postUi(()->{if(destroyed)return;showMediaDetailDialog(movie,fPlot,fGenre,fYear,fDuration,fRating,fDirector,fCast,"Lire le film",()->play(movie));});
        });
    }
    private String buildMediaDetails(MediaEntry entry,String plot,String genre,String year,String duration,String rating,String director,String cast){StringBuilder b=new StringBuilder();if(genre!=null&&!genre.isEmpty())b.append(genre).append("\n");if(year!=null&&!year.isEmpty())b.append(year).append("  •  ");if(duration!=null&&!duration.isEmpty())b.append(duration).append("  •  ");if(rating!=null&&!rating.isEmpty())b.append("Note ").append(rating);if(director!=null&&!director.isEmpty())b.append("\nRéalisation : ").append(director);if(cast!=null&&!cast.isEmpty())b.append("\nAvec : ").append(cast);if(plot!=null&&!plot.isEmpty())b.append("\n\n").append(plot);if(b.length()==0)b.append(entry.group==null?"Informations non fournies par la source.":entry.group+"\nInformations détaillées non fournies par la source.");return b.toString();}
    private void openContent(MediaEntry entry){if(entry==null)return;if(PROFILE_CHILD.equals(activeProfile)&&isAdultEntry(entry)){Toast.makeText(this,"Ce contenu est masqué par le profil Enfant.",Toast.LENGTH_SHORT).show();return;}if("series".equals(entry.type))showSeries(entry);else if("movie".equals(entry.type))showMovieDetails(entry);else play(entry);}

    private boolean isAdultEntry(MediaEntry item){
        if(item==null)return false;
        StringBuilder metadata=new StringBuilder(256);
        if(item.name!=null)metadata.append(item.name).append(' ');
        if(item.group!=null)metadata.append(item.group).append(' ');
        if(item.plot!=null)metadata.append(item.plot).append(' ');
        if(item.genre!=null)metadata.append(item.genre).append(' ');
        if(item.cast!=null)metadata.append(item.cast).append(' ');
        if(item.director!=null)metadata.append(item.director).append(' ');
        if(item.seriesTitle!=null)metadata.append(item.seriesTitle);
        String value=metadata.toString().toLowerCase(Locale.ROOT);
        String[] blocked={"adult","xxx","18+","18 plus","porn","erotic","adulte","hentai","onlyfans","explicit","nude"};
        for(String word:blocked)if(value.contains(word))return true;
        return false;
    }
    private String profileFavoritesKey(){return PROFILE_CHILD.equals(activeProfile)?"favorites_child":"favorites";}
    private String profileFavoriteGroupsKey(){return PROFILE_CHILD.equals(activeProfile)?"favorite_groups_child":"favorite_groups";}
    private String profileFavoriteGroupKey(String group){return (PROFILE_CHILD.equals(activeProfile)?"favorite_group_child_":"favorite_group_")+key(group);}
    private void persistProfileFavoriteData(){
        if(prefs==null)return;
        SharedPreferences.Editor editor=prefs.edit();
        editor.putStringSet(profileFavoritesKey(),new HashSet<>(favorites));
        editor.putStringSet(profileFavoriteGroupsKey(),new HashSet<>(favoriteGroups.keySet()));
        for(Map.Entry<String,Set<String>> group:favoriteGroups.entrySet()){
            if(group.getKey()!=null&&group.getValue()!=null)
                editor.putStringSet(profileFavoriteGroupKey(group.getKey()),new HashSet<>(group.getValue()));
        }
        editor.apply();
    }
    private void loadProfileFavoriteData(){
        favorites.clear();favoriteGroups.clear();
        Set<String> savedFavorites=prefs.getStringSet(profileFavoritesKey(),new HashSet<>());
        if(savedFavorites!=null)favorites.addAll(savedFavorites);
        Set<String> savedGroups=prefs.getStringSet(profileFavoriteGroupsKey(),new HashSet<>());
        if(savedGroups!=null)for(String group:savedGroups){
            Set<String> urls=prefs.getStringSet(profileFavoriteGroupKey(group),new HashSet<>());
            favoriteGroups.put(group,new LinkedHashSet<>(urls==null?new HashSet<>():urls));
        }
        // Répare les anciennes listes : un favori de groupe doit aussi appartenir à la base générale.
        boolean migrated=false;
        for(Set<String> groupUrls:favoriteGroups.values())if(groupUrls!=null)for(String url:groupUrls){
            if(url!=null&&!url.isEmpty()&&favorites.add(url))migrated=true;
        }
        if(migrated)prefs.edit().putStringSet(profileFavoritesKey(),new HashSet<>(favorites)).apply();
    }
    private void switchProfile(String next){
        if(next==null||next.equals(activeProfile))return;
        if(PROFILE_CHILD.equals(next)&&prefs.getString("parental_pin_hash","").isEmpty()){
            showPinSetupForChild();
            return;
        }
        activeProfile=next;
        prefs.edit().putString("active_profile",next).apply();
        loadProfileFavoriteData();
        activeFilter="Tout";
        updateChips();
        renderList();
        if(PROFILE_CHILD.equals(next))Toast.makeText(this,"Profil Enfant activé • Filtrage indicatif",Toast.LENGTH_LONG).show();
    }
    private void showPinSetupForChild(){
        EditText pin=field("Nouveau code PIN (4 à 8 chiffres)");
        EditText confirm=field("Confirmer le code PIN");
        pin.setInputType(2);confirm.setInputType(2);
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20),dp(8),dp(20),0);
        form.addView(pin,new LinearLayout.LayoutParams(-1,dp(52)));
        form.addView(confirm,new LinearLayout.LayoutParams(-1,dp(52)));
        new AlertDialog.Builder(this).setTitle("Protéger le profil Enfant")
            .setMessage("Crée un code parental pour pouvoir revenir au profil Adulte.")
            .setView(form).setNegativeButton("Annuler",null)
            .setPositiveButton("Enregistrer",(d,w)->{
                String value=pin.getText().toString();
                if(!value.matches("\\d{4,8}")){
                    Toast.makeText(this,"Utilise un code de 4 à 8 chiffres",Toast.LENGTH_LONG).show();
                }else if(!value.equals(confirm.getText().toString())){
                    Toast.makeText(this,"Les deux codes PIN ne correspondent pas",Toast.LENGTH_LONG).show();
                }else{
                    prefs.edit().putString("parental_pin_hash",hash(value)).apply();
                    switchProfile(PROFILE_CHILD);
                }
            }).show();
    }
    private void showProfileDialog(){
        String[] profiles={"Adulte","Enfant"};
        int selected=PROFILE_CHILD.equals(activeProfile)?1:0;
        new AlertDialog.Builder(this).setTitle("Profil GLOBAL TV")
            .setSingleChoiceItems(profiles,selected,(dialog,which)->{
                String next=profiles[which];
                if(PROFILE_CHILD.equals(next)){
                    dialog.dismiss();
                    switchProfile(next);
                    return;
                }else if(PROFILE_CHILD.equals(activeProfile)){
                    String pinHash=prefs.getString("parental_pin_hash","");
                    if(pinHash.isEmpty()){
                        Toast.makeText(this,"Code PIN parental manquant : configure-le depuis le profil Adulte.",Toast.LENGTH_LONG).show();
                    }else{
                        EditText pin=field("Code PIN parental"); pin.setInputType(2);
                        new AlertDialog.Builder(this).setTitle("Accès profil Adulte").setView(pin)
                            .setNegativeButton("Annuler",null).setPositiveButton("Valider",(d,w)->{
                                if(pinHash.equals(hash(pin.getText().toString()))){
                                    switchProfile(PROFILE_ADULT);
                                }else Toast.makeText(this,"Code PIN incorrect",Toast.LENGTH_LONG).show();
                            }).show();
                    }
                }else{
                    switchProfile(PROFILE_ADULT);
                }
                dialog.dismiss();
            }).setNegativeButton("Fermer",null).show();
    }
    private boolean isWebSection(String target){return "MITV".equals(target)||"MTV".equals(target)||"WITV".equals(target)||"FRSTV".equals(target)||"EPI XTV".equals(target)||"BRAFLIX".equals(target);}
    private String webUrlFor(String target){if("MITV".equals(target))return "https://witv.channel/";if("WITV".equals(target))return "https://wiflix.mov/";if("FRSTV".equals(target))return "https://french-stream.net/";if("FSLIVE".equals(target))return "https://fstv.one/";if("EPI XTV".equals(target))return "https://www.xnxx.com/";if("DUDETV".equals(target))return "https://theporndude.com/";if("BRAFLIX".equals(target))return "https://braflix.uk/";return "https://oxax.tv/";}
    private boolean isAllowedWebNavigation(String targetUrl){
        try{
            Uri target=Uri.parse(targetUrl),current=Uri.parse(activeWebUrl);
            String scheme=target.getScheme(),host=target.getHost(),currentHost=current.getHost();
            if(host==null||currentHost==null||!("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme)))return false;
            host=host.toLowerCase(Locale.ROOT);currentHost=currentHost.toLowerCase(Locale.ROOT);
            // Politique de référence : une navigation principale reste sur le site courant
            // ou un sous-domaine de celui-ci. Les CDN/iframes et ressources vidéo restent
            // chargés comme sous-ressources et ne sont pas concernés par cette règle.
            return host.equals(currentHost)||host.endsWith("."+currentHost)||currentHost.endsWith("."+host);
        }catch(Exception ignored){return false;}
    }
    private void installWebAdAndVideoControls(WebView view){
        if(view==null)return;
        final String script="(function(){"+
            "var d=document;if(!d||!d.documentElement)return;"+
            "function visible(e){if(!e)return false;var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>8&&r.height>8&&s.display!=='none'&&s.visibility!=='hidden'&&Number(s.opacity||1)>.02;}"+
            "function floating(e){var s=getComputedStyle(e);return (s.position==='fixed'||s.position==='sticky')&&parseInt(s.zIndex||'0',10)>=10;}"+
            "function partial(e){var r=e.getBoundingClientRect(),w=innerWidth||d.documentElement.clientWidth,h=innerHeight||d.documentElement.clientHeight,a=r.width*r.height;return a>9000&&a<w*h*.82&&r.bottom>0&&r.right>0&&r.top<h&&r.left<w;}"+
            "function hide(e){if(!e||e===d.body||e===d.documentElement)return;e.setAttribute('data-mtv-ad-hidden','1');e.style.setProperty('display','none','important');e.style.setProperty('visibility','hidden','important');}"+
            "function scan(){try{"+
            "var adWords=/advert|publicit|sponsor|promotion|promo code|claim your bonus|claim bonus|réclamez votre bonus|félicitations|congratulations|trending now|confirm to continue|confirmer pour continuer|bonus|reward|récompense|spin to win|casino|jackpot/i;"+
            "var close=d.querySelectorAll('button,[role=button],a,[aria-label],[title]');"+
            "for(var i=0;i<close.length;i++){var b=close[i];if(!visible(b))continue;var label=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.innerText||b.textContent||'')).trim();if(!/^(×|✕|x|close|fermer|dismiss|no thanks|non merci)$/i.test(label))continue;"+
            "var p=b;for(var n=0;n<6&&p&&p!==d.body;n++,p=p.parentElement){if(visible(p)&&floating(p)&&partial(p)){var attrs=((p.id||'')+' '+(p.className||'')+' '+(p.getAttribute('data-ad')||'')+' '+(p.innerText||p.textContent||'').slice(0,500)).toString();if(adWords.test(attrs)||/ad|advert|pub|popup|popunder|sponsor|promo|banner|commercial/i.test(attrs)||p.querySelector('iframe, [data-ad], [class*=advert], [id*=advert]'))hide(p);break;}}"+
            "}"+
            "var marked=d.querySelectorAll('[data-ad], [data-ad-slot], [id*=advert i], [class*=advert i], [id*=popunder i], [class*=popunder i], [aria-label*=advert i], [aria-label*=publicit i]');"+
            "for(var j=0;j<marked.length;j++){var e=marked[j];if(visible(e)&&floating(e)&&partial(e))hide(e);}"+
            "var overlays=d.querySelectorAll('[role=dialog],[aria-modal=true],[class*=modal i],[class*=overlay i],[id*=modal i],[id*=overlay i],[class*=interstitial i]');"+
            "for(var k=0;k<overlays.length;k++){var o=overlays[k];if(!visible(o)||!partial(o))continue;var os=getComputedStyle(o),txt=((o.innerText||o.textContent||'').slice(0,900));if((os.position==='fixed'||parseInt(os.zIndex||'0',10)>=100)&&adWords.test(txt)&&!o.querySelector('video'))hide(o);}"+
            "}catch(ignore){}}"+
            "if(!d.getElementById('mtv-ad-guard-style')){var st=d.createElement('style');st.id='mtv-ad-guard-style';st.textContent='[data-mtv-ad-hidden=\"1\"]{display:none!important;visibility:hidden!important;pointer-events:none!important;}';(d.head||d.documentElement).appendChild(st);}"+
            "if(!window.__mtvAdGuard){window.__mtvAdGuard=true;var queued=false,last=0;var mo=new MutationObserver(function(){if(queued)return;var now=Date.now();if(now-last<700)return;queued=true;setTimeout(function(){queued=false;last=Date.now();scan();},700);});mo.observe(d.documentElement,{childList:true,subtree:true});d.addEventListener('DOMContentLoaded',scan,{once:true});d.addEventListener('play',function(ev){var v=ev.target;if(v&&v.tagName==='VIDEO'){try{if(!d.fullscreenElement&&v.requestFullscreen){var p=v.requestFullscreen();if(p&&p.catch)p.catch(function(){});}}catch(ignore){}}},true);}"+
            "scan();return true;})()";
        try{view.evaluateJavascript(script,null);}catch(RuntimeException error){android.util.Log.w("MTv-WebView","Ad/video helper injection skipped",error);}
    }

    private void installBraflixAdGuard(WebView view){
        if(view==null)return;
        final String script="(function(){"+
            "var d=document;if(!d||!d.documentElement||window.__mtvBraflixGuard)return;window.__mtvBraflixGuard=true;"+
            "var lastGesture=0;d.addEventListener('pointerdown',function(e){if(e&&e.isTrusted)lastGesture=Date.now();},true);"+
            "var nativeOpen=window.open;window.open=function(){if(Date.now()-lastGesture>1400)return null;return nativeOpen?nativeOpen.apply(window,arguments):null;};"+
            "function visible(e){var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>70&&r.height>45&&s.display!=='none'&&s.visibility!=='hidden'&&Number(s.opacity||1)>.02;}"+
            "function scan(){try{var nodes=d.querySelectorAll('iframe,[role=dialog],[aria-modal=true],[id*=popup i],[class*=popup i],[id*=popunder i],[class*=popunder i],[id*=advert i],[class*=advert i],[id*=ad-overlay i],[class*=ad-overlay i],[id*=interstitial i],[class*=interstitial i]');"+
            "for(var i=0;i<nodes.length;i++){var e=nodes[i];if(!visible(e)||e.getAttribute('data-mtv-braflix-hidden')==='1'||e.matches('video')||e.querySelector('video'))continue;"+
            "var r=e.getBoundingClientRect(),s=getComputedStyle(e),id=((e.id||'')+' '+(typeof e.className==='string'?e.className:'')).toLowerCase(),txt=((e.innerText||e.textContent||'').slice(0,500)).toLowerCase();"+
            "if(/player|video|stream|movie|content-frame/.test(id))continue;"+
            "var floating=s.position==='fixed'||s.position==='sticky'||parseInt(s.zIndex||'0',10)>=100;"+
            "var adLike=/advert|publicit|sponsor|popunder|popup|interstitial|ad-overlay|banner|promo|casino|bonus|reward/.test(id+' '+txt);"+
            "if(floating&&adLike&&r.width*r.height>7000){e.setAttribute('data-mtv-braflix-hidden','1');e.style.setProperty('display','none','important');e.style.setProperty('visibility','hidden','important');e.style.setProperty('pointer-events','none','important');}}"+
            "}catch(ignore){}}"+
            "var queued=false;var mo=new MutationObserver(function(){if(queued)return;queued=true;setTimeout(function(){queued=false;scan();},350);});"+
            "mo.observe(d.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['class','style','aria-hidden']});scan();"+
            "})()";
        try{view.evaluateJavascript(script,null);}catch(RuntimeException error){android.util.Log.w("MTv-WebView","Braflix ad guard skipped",error);}
    }

    private void controlWebMedia(int keyCode){
        final WebView target=mtvWebView;
        if(target==null||!isWebSection(section))return;
        final String action;
        if(keyCode==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||keyCode==KeyEvent.KEYCODE_MEDIA_PLAY||keyCode==KeyEvent.KEYCODE_MEDIA_PAUSE)action="toggle";
        else if(keyCode==KeyEvent.KEYCODE_CHANNEL_UP||keyCode==KeyEvent.KEYCODE_MEDIA_NEXT||keyCode==KeyEvent.KEYCODE_PAGE_DOWN||keyCode==KeyEvent.KEYCODE_P)action="next";
        else action="previous";
        final String script="(function(){try{"+
            "var d=document;function vis(v){var r=v.getBoundingClientRect(),s=getComputedStyle(v);return r.width>20&&r.height>20&&s.display!=='none'&&s.visibility!=='hidden';}"+
            "var videos=Array.prototype.slice.call(d.querySelectorAll('video')).filter(vis);"+
            "var active=videos.filter(function(v){return !v.paused&&!v.ended;})[0]||videos[0]||null;"+
            "var mode='"+action+"';"+
            "if(mode==='toggle'&&active){if(active.paused){var p=active.play();if(p&&p.catch)p.catch(function(){});return 'play';}active.pause();return 'pause';}"+
            "if(mode!=='toggle'){var controls=Array.prototype.slice.call(d.querySelectorAll('button,[role=button],a,[aria-label],[title]'));"+
            "var re=mode==='next'?/(^(next|suivant|suivante|chaîne suivante|video suivante)$|next episode|next video|next channel|épisode suivant|vidéo suivante)/i:/(^(previous|prev|précédent|précédente|chaîne précédente|vidéo précédente)$|previous episode|previous video|previous channel|épisode précédent)/i;"+
            "for(var i=0;i<controls.length;i++){var c=controls[i];if(!vis(c))continue;var t=((c.getAttribute('aria-label')||'')+' '+(c.getAttribute('title')||'')+' '+(c.innerText||c.textContent||'')).trim();if(re.test(t)){c.click();return mode+'-button';}}"+
            "var rel=d.querySelector('a[rel=\"'+(mode==='next'?'next':'prev')+'\"]');if(rel){rel.click();return mode+'-link';}"+
            "if(videos.length>1&&active){var idx=videos.indexOf(active),targetVideo=videos[(idx+(mode==='next'?1:videos.length-1))%videos.length];try{videos.forEach(function(v){v.pause();v.style.display='none';});targetVideo.style.display='';var p=targetVideo.play();if(p&&p.catch)p.catch(function(){});return mode+'-video';}catch(ignore){}}"+
            "}"+
            "var key=mode==='next'?'ArrowRight':(mode==='previous'?'ArrowLeft':' ');var el=d.activeElement||d;['keydown','keyup'].forEach(function(type){el.dispatchEvent(new KeyboardEvent(type,{key:key,code:key===' '?'Space':key,bubbles:true,cancelable:true}));});return 'key-fallback';"+
            "}catch(e){return 'error';}})()";
        try{target.evaluateJavascript(script,null);}catch(RuntimeException error){android.util.Log.w("MTv-WebView","Remote media command failed",error);}
    }
    private boolean isBraflixSession(String targetUrl){
        if(targetUrl==null)return false;
        try{String host=Uri.parse(targetUrl).getHost();if(host==null)return false;host=host.toLowerCase(Locale.ROOT);return host.equals("braflix.uk")||host.endsWith(".braflix.uk");}
        catch(RuntimeException ignored){return false;}
    }
    private boolean isBraflixAdResource(String requestUrl){
        if(!isBraflixSession(activeWebUrl)||requestUrl==null)return false;
        try{
            Uri uri=Uri.parse(requestUrl);String path=uri.getPath()==null?"":uri.getPath().toLowerCase(Locale.ROOT);
            String query=uri.getQuery()==null?"":uri.getQuery().toLowerCase(Locale.ROOT);
            if(path.matches(".*\\.(m3u8|mpd|mp4|m4v|m4s|ts|aac|mp3|m4a|webm|vtt|srt)$"))return false;
            if(path.matches(".*(?:^|/)(?:ads?|advert|advertising|popunder|popup|interstitial|prebid|banner|sponsor|vast|vpaid)(?:/|\\.|$).*"))return true;
            return query.contains("adunit=")||query.contains("ad_slot=")||query.contains("popunder=")||query.contains("prebid=")||query.contains("vast=");
        }catch(RuntimeException ignored){return false;}
    }
    private boolean isBlockedAdRequest(String requestUrl){
        return SmartAdBlockEngine.shouldBlock(this,requestUrl)||isBraflixAdResource(requestUrl);
    }
    private boolean isMitvTelevisionSession(String targetUrl){
        if(!isTelevisionDevice()||targetUrl==null)return false;
        try{
            Uri uri=Uri.parse(targetUrl);
            String host=uri.getHost();
            if(host==null)return false;
            host=host.toLowerCase(Locale.ROOT);
            return host.equals("witv.channel")||host.endsWith(".witv.channel");
        }catch(Exception ignored){return false;}
    }
    private void showMtvWebView(){showSiteWebView("https://oxax.tv/");}
    private void showSiteWebView(String url){
        if(destroyed||isFinishing()||url==null||!(url.startsWith("https://")||url.startsWith("http://")))return;
        if(player!=null||playerView!=null){savePlaybackPosition();releasePlayer();}
        activeWebUrl=url;
        if(mtvWebView==null){
            mtvWebView=new WebView(this);mtvWebView.setBackgroundColor(Color.BLACK);
            mtvWebView.setFocusable(true);mtvWebView.setFocusableInTouchMode(true);
            mtvWebView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            mtvWebView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            android.webkit.WebSettings settings=mtvWebView.getSettings();
            settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
            settings.setDatabaseEnabled(true);settings.setLoadsImagesAutomatically(true);
            settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setSupportMultipleWindows(false);
            settings.setLoadWithOverviewMode(true);settings.setUseWideViewPort(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setCacheMode(android.webkit.WebSettings.LOAD_DEFAULT);
            settings.setSupportZoom(false);settings.setBuiltInZoomControls(false);settings.setDisplayZoomControls(false);
            if(android.os.Build.VERSION.SDK_INT>=23)settings.setOffscreenPreRaster(false);
            mtvWebView.setWebViewClient(new WebViewClient(){
                @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view,android.webkit.WebResourceRequest request){
                    if(request!=null&&!request.isForMainFrame()){
                        String resource=request.getUrl()==null?"":request.getUrl().toString();
                        if(isBlockedAdRequest(resource))return new android.webkit.WebResourceResponse("text/plain","UTF-8",new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return super.shouldInterceptRequest(view,request);
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view,android.webkit.WebResourceRequest request){
                    if(request==null||!request.isForMainFrame())return false;
                    String target=request.getUrl()==null?"":request.getUrl().toString();
                    if(!isAllowedWebNavigation(target)){Toast.makeText(MainActivity.this,"Redirection externe bloquée.",Toast.LENGTH_SHORT).show();return true;}
                    activeWebUrl=target;return false;
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view,String target){
                    if(!isAllowedWebNavigation(target)){Toast.makeText(MainActivity.this,"Redirection externe bloquée.",Toast.LENGTH_SHORT).show();return true;}
                    activeWebUrl=target;return false;
                }
                @Override public void onPageStarted(WebView view,String loaded,android.graphics.Bitmap favicon){
                    super.onPageStarted(view,loaded,favicon);
                    if(view==mtvWebView)webPageLoadStartedAt=SystemClock.elapsedRealtime();
                }
                @Override public void onPageFinished(WebView view,String loaded){
                    super.onPageFinished(view,loaded);
                    if(view==mtvWebView&&webPageLoadStartedAt>0L){PerformanceDiagnostics.record(MainActivity.this,"Chargement WebView",SystemClock.elapsedRealtime()-webPageLoadStartedAt,io.getQueue().size());webPageLoadStartedAt=0L;}
                    if(isWebSection(section)&&view.getVisibility()==View.VISIBLE){
                        if(isMitvTelevisionSession(activeWebUrl)){
                            // MiTv sur TV : éviter les observers DOM et le contrôle vidéo injecté,
                            // qui peuvent surcharger le renderer Chromium de certains boîtiers.
                            view.evaluateJavascript("(function(){var d=document;if(!d||!d.head)return;var s=d.getElementById('mtv-focus-style');if(!s){s=d.createElement('style');s.id='mtv-focus-style';d.head.appendChild(s);}s.textContent=':focus,:focus-visible{outline:3px solid #FFC84A !important;outline-offset:2px !important;}';})()",null);
                            android.util.Log.i("MTv-WebView","MiTv TV lightweight mode: DOM observers and automatic media hooks disabled");
                        }else{
                            // Repere visuel homogène et déplacement du viewport vers le contrôle réellement focalisé.
                            view.evaluateJavascript("(function(){var d=document;if(!d||!d.head)return;var s=d.getElementById('mtv-focus-style');if(!s){s=d.createElement('style');s.id='mtv-focus-style';d.head.appendChild(s);}s.textContent=':focus,:focus-visible{outline:3px solid #FFC84A !important;outline-offset:2px !important;}button:focus,a:focus,[role=button]:focus,[role=menuitem]:focus,input:focus,select:focus,textarea:focus{outline:3px solid #FFC84A !important;}';if(d.__mtvDpad)return;d.__mtvDpad=true;var sel='a,button,[role=button],[role=menuitem],input,select,textarea,[tabindex]';function visible(e){var r=e.getBoundingClientRect(),c=getComputedStyle(e);return r.width>1&&r.height>1&&c.display!=='none'&&c.visibility!=='hidden'&&!e.disabled;}d.addEventListener('keydown',function(ev){var dir={ArrowLeft:[-1,0],ArrowRight:[1,0],ArrowUp:[0,-1],ArrowDown:[0,1]}[ev.key];if(!dir)return;var a=d.activeElement;if(!a||!a.matches||!a.matches(sel)){var all=[].slice.call(d.querySelectorAll(sel)).filter(visible);if(all.length){all[0].focus();ev.preventDefault();ev.stopPropagation();}return;}var ar=a.getBoundingClientRect(),ax=ar.left+ar.width/2,ay=ar.top+ar.height/2,best=null,score=1e12;[].slice.call(d.querySelectorAll(sel)).forEach(function(e){if(e===a||!visible(e))return;var r=e.getBoundingClientRect(),dx=r.left+r.width/2-ax,dy=r.top+r.height/2-ay,forward=dx*dir[0]+dy*dir[1];if(forward<=4)return;var cross=Math.abs(dx*dir[1]-dy*dir[0]),v=forward+cross*2.8;if(v<score){score=v;best=e;}});if(best){best.focus();best.scrollIntoView({block:'nearest',inline:'nearest'});ev.preventDefault();ev.stopPropagation();}},true);})()",null);
                            installWebAdAndVideoControls(view);
                            if(isBraflixSession(activeWebUrl))installBraflixAdGuard(view);
    
                        }
                        view.requestFocus();
                    }
                }
                @Override public void onReceivedError(WebView view,android.webkit.WebResourceRequest request,android.webkit.WebResourceError error){super.onReceivedError(view,request,error);if(request.isForMainFrame())postUi(()->Toast.makeText(MainActivity.this,"Erreur de chargement de la page Web.",Toast.LENGTH_LONG).show());}
                @Override public void onReceivedHttpError(WebView view,android.webkit.WebResourceRequest request,android.webkit.WebResourceResponse response){super.onReceivedHttpError(view,request,response);if(request.isForMainFrame()&&response.getStatusCode()>=400)postUi(()->Toast.makeText(MainActivity.this,"Erreur Web HTTP "+response.getStatusCode(),Toast.LENGTH_LONG).show());}
                @Override public boolean onRenderProcessGone(WebView view,android.webkit.RenderProcessGoneDetail detail){
                    if(view==mtvWebView){
                        final String retryUrl=activeWebUrl;
                        final boolean mitvTv=isMitvTelevisionSession(retryUrl);
                        android.util.Log.e("MTv-WebView","Web renderer exited; site="+(mitvTv?"MiTv-TV":"other")+" crashed="+(detail!=null&&detail.didCrash()));
                        if(webCustomView!=null)hideWebCustomView();
                        if(webContainer!=null&&webContainer.getParent()==content)content.removeView(webContainer);
                        mtvWebView=null;
                        if(webContainer!=null){webContainer.removeAllViews();webContainer=null;}
                        try{view.destroy();}catch(Exception ignored){}
                        if(mitvTv){
                            // Ne pas relancer automatiquement MiTv après un crash renderer :
                            // cela recrée immédiatement la même charge et peut provoquer une boucle/OOM.
                            webRendererRecoveryPending=false;
                            postUi(()->{
                                if(!destroyed&&!isFinishing()){
                                    Toast.makeText(MainActivity.this,"MiTv a dépassé les limites du moteur Web de ce téléviseur. Retour à l'accueil ; les autres rubriques restent disponibles.",Toast.LENGTH_LONG).show();
                                    if(isWebSection(section))navigateTo("ACCUEIL");
                                }
                            });
                        }else if(!webRendererRecoveryPending){
                            webRendererRecoveryPending=true;
                            postUi(()->mainHandler.postDelayed(()->{
                                webRendererRecoveryPending=false;
                                if(!destroyed&&!isFinishing()&&isWebSection(section)&&retryUrl!=null&&retryUrl.equals(activeWebUrl))showSiteWebView(retryUrl);
                            },900L));
                        }else{
                            postUi(()->Toast.makeText(MainActivity.this,"Le moteur Web s'est arrêté deux fois. Retour à l'accueil conseillé.",Toast.LENGTH_LONG).show());
                        }
                    }else{try{view.destroy();}catch(Exception ignored){}}
                    return true;
                }
            });
            mtvWebView.setWebChromeClient(new WebChromeClient(){
                @Override public void onShowCustomView(View view,CustomViewCallback callback){showWebCustomView(view,callback);}
                @Override public void onHideCustomView(){hideWebCustomView();}
                @Override public void onShowCustomView(View view,int requestedOrientation,CustomViewCallback callback){showWebCustomView(view,callback);}
                @Override public boolean onCreateWindow(WebView view,boolean isDialog,boolean isUserGesture,android.os.Message resultMsg){return false;}
            });
            mtvWebView.setOnFocusChangeListener((v,focused)->{if(focused)v.setBackgroundColor(Color.BLACK);});
        }
        chipScroll.setVisibility(View.GONE);status.setVisibility(View.GONE);catalogScroll.setVisibility(View.GONE);if(playerArea!=null)playerArea.setVisibility(View.GONE);
        if(webContainer==null){
            webContainer=column();webContainer.setBackgroundColor(Color.BLACK);
            webContainer.addView(mtvWebView,new LinearLayout.LayoutParams(-1,0,1));
        }
        if(webContainer.getParent()==null)content.addView(webContainer,Math.min(3,content.getChildCount()),new LinearLayout.LayoutParams(-1,0,1));
        webContainer.setVisibility(View.VISIBLE);mtvWebView.setVisibility(View.VISIBLE);mtvWebView.setFocusable(true);mtvWebView.setFocusableInTouchMode(true);
        mtvWebView.bringToFront();mtvWebView.requestFocus();
        mtvWebView.onResume();mtvWebView.resumeTimers();
        try{mtvWebView.getSettings().setMediaPlaybackRequiresUserGesture(isMitvTelevisionSession(url));}catch(RuntimeException settingsError){android.util.Log.w("MTv-WebView","Unable to apply MiTv TV playback policy",settingsError);}
        if(mtvWebView.getUrl()==null||!mtvWebView.getUrl().equals(url))mtvWebView.loadUrl(url);
        setWebSectionFullscreen(true);
    }
    private void showWebCustomView(View view,WebChromeClient.CustomViewCallback callback){
        if(webCustomView!=null){if(callback!=null)callback.onCustomViewHidden();return;}
        webCustomView=view;webCustomViewCallback=callback;
        webOriginalSystemUiVisibility=getWindow().getDecorView().getSystemUiVisibility();
        webFullscreenContainer=new FrameLayout(this);webFullscreenContainer.setBackgroundColor(Color.BLACK);
        webFullscreenContainer.addView(view,new FrameLayout.LayoutParams(-1,-1));
        View decor=getWindow().getDecorView();
        if(decor instanceof ViewGroup)((ViewGroup)decor).addView(webFullscreenContainer,new ViewGroup.LayoutParams(-1,-1));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    private void hideWebCustomView(){
        if(webCustomView==null)return;
        if(webFullscreenContainer!=null){View decor=getWindow().getDecorView();if(decor instanceof ViewGroup)((ViewGroup)decor).removeView(webFullscreenContainer);webFullscreenContainer.removeAllViews();webFullscreenContainer=null;}
        webCustomView=null;
        if(webCustomViewCallback!=null){webCustomViewCallback.onCustomViewHidden();webCustomViewCallback=null;}
        getWindow().getDecorView().setSystemUiVisibility(webOriginalSystemUiVisibility);
        applyImmersiveMode();
        // Après la fermeture du plein écran HTML5, réaffirmer l'isolation du WebView :
        // les autres rubriques ne doivent jamais réapparaître derrière la page Web.
        if(isWebSection(section)&&webContainer!=null&&content!=null){
            for(int i=0;i<content.getChildCount();i++){
                View child=content.getChildAt(i);
                child.setVisibility(child==webContainer?View.VISIBLE:View.GONE);
            }
            webContainer.setBackgroundColor(Color.BLACK);
            webContainer.bringToFront();
            if(mtvWebView!=null){
                mtvWebView.setVisibility(View.VISIBLE);
                mtvWebView.bringToFront();
                mtvWebView.post(()->{
                    if(!destroyed&&isWebSection(section)&&mtvWebView!=null){
                        mtvWebView.requestFocus();
                        mtvWebView.invalidate();
                    }
                });
            }
        }else if(mtvWebView!=null){
            mtvWebView.requestFocus();
        }
    }
    private void setWebSectionFullscreen(boolean fullscreen){
        if(webSectionFullscreen==fullscreen)return;
        webSectionFullscreen=fullscreen;
        if(sidebarShell!=null)sidebarShell.setVisibility(fullscreen?View.GONE:View.VISIBLE);
        if(sidebarScroll!=null)sidebarScroll.setVisibility(fullscreen?View.GONE:View.VISIBLE);
        if(sidebar!=null)sidebar.setVisibility(fullscreen?View.GONE:View.VISIBLE);
        if(content!=null){content.setPadding(fullscreen?0:dp(25),fullscreen?0:dp(18),fullscreen?0:dp(25),fullscreen?0:dp(14));for(int i=0;i<content.getChildCount();i++){View child=content.getChildAt(i);if(child!=webContainer)child.setVisibility(fullscreen?View.GONE:View.VISIBLE);}}
        if(root!=null)root.setBackgroundColor(fullscreen?Color.BLACK:BG);
        applyImmersiveMode();
        if(fullscreen&&mtvWebView!=null)mtvWebView.post(()->{if(webSectionFullscreen&&mtvWebView!=null)mtvWebView.requestFocus();});
    }
    private void setWebSectionCompactLayout(){
        webSectionFullscreen=false;
        if(sidebarShell!=null)sidebarShell.setVisibility(View.VISIBLE);
        if(sidebarScroll!=null)sidebarScroll.setVisibility(View.VISIBLE);
        if(sidebar!=null)sidebar.setVisibility(View.VISIBLE);
        if(content!=null){content.setPadding(dp(25),dp(18),dp(25),dp(14));for(int i=0;i<content.getChildCount();i++){View child=content.getChildAt(i);child.setVisibility(child==webContainer?View.VISIBLE:View.GONE);}}
        if(webContainer!=null)webContainer.setVisibility(View.VISIBLE);
        if(root!=null)root.setBackgroundColor(BG);
        applyImmersiveMode();
        if(mtvWebView!=null)mtvWebView.post(()->{if(!destroyed&&isWebSection(section)&&mtvWebView!=null)mtvWebView.requestFocus();});
    }
    private void hideMtvWebView(){
        if(webCustomView!=null)hideWebCustomView();
        webSectionFullscreen=false;activeWebUrl="";lastWebBackAt=0L;
        if(sidebarShell!=null)sidebarShell.setVisibility(View.VISIBLE);
        if(sidebarScroll!=null)sidebarScroll.setVisibility(View.VISIBLE);
        if(sidebar!=null)sidebar.setVisibility(View.VISIBLE);
        if(content!=null){content.setPadding(dp(25),dp(18),dp(25),dp(14));for(int i=0;i<content.getChildCount();i++){View child=content.getChildAt(i);if(child!=webContainer)child.setVisibility(View.VISIBLE);}}
        if(mtvWebView!=null){
            try{mtvWebView.stopLoading();mtvWebView.onPause();mtvWebView.pauseTimers();if(mtvWebView.getParent() instanceof ViewGroup)((ViewGroup)mtvWebView.getParent()).removeView(mtvWebView);mtvWebView.destroy();}catch(Exception error){android.util.Log.w("MTv-WebView","Unable to release WebView",error);}
            mtvWebView=null;
        }
        if(webContainer!=null){if(webContainer.getParent()==content)content.removeView(webContainer);webContainer.removeAllViews();webContainer=null;}
        if(chipScroll!=null)chipScroll.setVisibility(View.VISIBLE);if(status!=null)status.setVisibility(View.GONE);if(catalogScroll!=null)catalogScroll.setVisibility(View.VISIBLE);if(playerArea!=null)playerArea.setVisibility(View.VISIBLE);
        if(root!=null)root.setBackgroundColor(BG);applyImmersiveMode();
    }
    private void showMtvPlaylistDialog(){if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showMtvPlaylistDialog());return;}
        EditText url=field("URL de playlist M3U autorisée pour MTV");
        url.setText(mtvPlaylistUrl);
        new AlertDialog.Builder(this).setTitle("Source MTV")
            .setMessage("Ajoute uniquement une playlist ou un flux que tu es autorisé à utiliser. GLOBAL TV ne récupère pas automatiquement le contenu du site oxax.tv.")
            .setView(url).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer et charger",(d,w)->{
                String value=url.getText().toString().trim();
                if(!(value.startsWith("https://")||value.startsWith("http://"))){
                    Toast.makeText(this,"URL HTTP(S) requise",Toast.LENGTH_LONG).show();return;
                }
                mtvPlaylistUrl=value;
                prefs.edit().putString("mtv_playlist_url",value).apply();
                loadMtvPlaylist(value);
            }).show();
    }
    private void loadMtvPlaylist(String url){
        final int request=++mtvPlaylistRequestId;
        status.setText("Chargement de la source MTV…");
        executeIo(()->{
            ArrayList<MediaEntry> parsed=new ArrayList<>();String error=null;HttpURLConnection connection=null;
            try{
                connection=open(url);
                int code=connection.getResponseCode();
                if(code<200||code>=300)throw new IOException("Serveur HTTP "+code);
                InputStream input=connection.getInputStream();
                if(input==null)throw new IOException("Réponse vide du serveur");
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(input,"UTF-8"))){
                    String line,name=null,group="MTV",logo="",tvgId="";int count=0;long bytes=0L;
                    while((line=readBoundedPlaylistLine(reader))!=null&&count<MAX_CATALOG_ITEMS){
                        if(request!=mtvPlaylistRequestId||destroyed)return;
                        bytes+=line.length()*2L;
                        if(bytes>15L*1024L*1024L)throw new IOException("Playlist trop volumineuse (limite 15 Mo)");
                        line=line.trim();
                        if(line.startsWith("#EXTINF:")){
                            name=line.substring(line.lastIndexOf(',')+1).trim();group="MTV";logo="";tvgId="";
                            int g=line.indexOf("group-title=\"");
                            if(g>=0){int e=line.indexOf('"',g+13);if(e>g)group=line.substring(g+13,e);}
                            int tid=line.indexOf("tvg-id=\"");
                            if(tid>=0){int e=line.indexOf('"',tid+8);if(e>tid)tvgId=line.substring(tid+8,e);}
                            int l=line.indexOf("tvg-logo=\"");
                            if(l>=0){int e=line.indexOf('"',l+10);if(e>l)logo=line.substring(l+10,e);}
                        }else if(!line.isEmpty()&&!line.startsWith("#")&&name!=null){
                            if(line.startsWith("https://")||line.startsWith("http://")){
                                MediaEntry entry=new MediaEntry(name,line,group,logo,"m3u");entry.tvgId=tvgId;parsed.add(entry);count++;
                            }name=null;
                        }
                    }
                }
            }catch(Exception ex){if(request==mtvPlaylistRequestId&&!destroyed)error=ex.getMessage();}
            finally{if(connection!=null)connection.disconnect();}
            if(request!=mtvPlaylistRequestId||destroyed)return;
            final String err=error;
            postUi(()->{
                if(request!=mtvPlaylistRequestId)return;
                if(err!=null){status.setText("Erreur source MTV : "+err);return;}
                mtvItems.clear();mtvItems.addAll(parsed);mtvCatalogSnapshot=Collections.unmodifiableList(new ArrayList<>(mtvItems));
                status.setText(parsed.size()+" éléments chargés • Source MTV dédiée");
                if(section.equals("MTV"))renderList();
            });
        });
    }
    private boolean consumeAdultSettingsAccess(){
        if(!PROFILE_CHILD.equals(activeProfile))return true;
        if(parentalSettingsAccessGranted){parentalSettingsAccessGranted=false;return true;}
        return false;
    }
    private void runAdultSettingsAction(Runnable action){
        if(!PROFILE_CHILD.equals(activeProfile)){action.run();return;}
        String expected=prefs.getString("parental_pin_hash","");
        if(expected.isEmpty()){
            Toast.makeText(this,"Action indisponible : configure le code parental depuis le profil Adulte.",Toast.LENGTH_LONG).show();
            return;
        }
        EditText pin=field("Code PIN parental");
        pin.setInputType(2);
        new AlertDialog.Builder(this).setTitle("Accès aux paramètres sensibles")
            .setMessage("Entre le code PIN pour modifier les sources ou les réglages.")
            .setView(pin).setNegativeButton("Annuler",null).setPositiveButton("Valider",(d,w)->{
                if(expected.equals(hash(pin.getText().toString()))){
                    parentalSettingsAccessGranted=true;
                    action.run();
                }else Toast.makeText(this,"Code PIN incorrect",Toast.LENGTH_LONG).show();
            }).show();
    }
    private void showClearHistoryDialog(){
        if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showClearHistoryDialog());return;}
        new AlertDialog.Builder(this).setTitle("Effacer l’historique ?")
            .setMessage("Les positions de lecture et l’historique seront supprimés.")
            .setNegativeButton("Annuler",null).setPositiveButton("Effacer",(a,b)->{
                Map<String,?> allPrefs=prefs.getAll();SharedPreferences.Editor ed=prefs.edit();
                for(String k:allPrefs.keySet())if(k.startsWith("history_")||k.startsWith("position_"))ed.remove(k);
                ed.apply();renderList();
            }).show();
    }
    private static final String[] APPEARANCE_THEME_IDS={"obsidian","neon","cyber","arctic","matrix","solar","crimson","titanium","ocean","aurora","violet","ruby","ice","copper","stealth","toxic","sakura","midnight","sapphire","platinum"};
    private static final String[] APPEARANCE_THEME_NAMES={"Obsidienne Or","Neon Arena","Cyber Pulse","Arctic Pulse","Emerald Matrix","Solar Flare","Crimson Edge","Titanium","Oceanic Deep","Aurora X","Violet Nova","Ruby Storm","Glacier","Copper Luxe","Stealth Black","Toxic Reactor","Sakura","Midnight Blue","Sapphire Glow","Platinum"};
    private static final int[][] APPEARANCE_PALETTES={
        {0xFF080706,0xFF17130F,0xFF241C15,0xFFB5A18B,0xFFB98532,0xFFE3B45B,0xFFFFC84A,0xFFFF5A36},
        {0xFF090D16,0xFF101827,0xFF172337,0xFF9EACC0,0xFFFF6A00,0xFF287BFF,0xFFB5EF00,0xFFFF6A00},
        {0xFF0A0715,0xFF171027,0xFF24183A,0xFFB8A7D4,0xFFFF3DCE,0xFF8B5CFF,0xFFFF7AE6,0xFF8B5CFF},
        {0xFF07131E,0xFF102536,0xFF18364A,0xFFA9C4D6,0xFF00C8E8,0xFF3D8DFF,0xFF65F0FF,0xFF168BA8},
        {0xFF06140F,0xFF0C2419,0xFF143626,0xFFA9C8B2,0xFF26D07C,0xFF7CE7A5,0xFFB5FFCE,0xFF178D55},
        {0xFF160D08,0xFF2A180E,0xFF3B2415,0xFFCDB69D,0xFFFF8A00,0xFFFFC247,0xFFFFE08A,0xFFCF4C13},
        {0xFF16090D,0xFF2B111B,0xFF3A1A26,0xFFD0AAB4,0xFFFF355E,0xFFFF6B81,0xFFFF9AAE,0xFFAF173A},
        {0xFF0B1017,0xFF1A2430,0xFF263442,0xFFB7C2CE,0xFFD5E1EC,0xFF78A8D8,0xFFFFFFFF,0xFF526D89},
        {0xFF06131A,0xFF0D2630,0xFF143843,0xFFA5C4C9,0xFF00C2A8,0xFF3C9DB7,0xFF72F5D7,0xFF147F82},
        {0xFF0A0D1C,0xFF171D38,0xFF222C4C,0xFFB7C0E8,0xFF8A7CFF,0xFF39D7FF,0xFFBDFF73,0xFF6255C8},
        {0xFF10091C,0xFF211332,0xFF302047,0xFFC6B1E8,0xFFB46CFF,0xFFE2A8FF,0xFFF2D4FF,0xFF7136A8},
        {0xFF19070D,0xFF2B101B,0xFF401A29,0xFFE0B5C2,0xFFFF315B,0xFFFF7A91,0xFFFFB6C5,0xFFB51E42},
        {0xFF07141B,0xFF102B38,0xFF1A3B4B,0xFFB3CFD8,0xFF48C8E8,0xFF8BE4F5,0xFFD5FAFF,0xFF287E9B},
        {0xFF160D08,0xFF2C1A10,0xFF422719,0xFFD7B99F,0xFFD88745,0xFFFFB36B,0xFFFFD4A6,0xFF995323},
        {0xFF05080C,0xFF10151D,0xFF1B2430,0xFF9BA8B8,0xFF778899,0xFFB8C5D4,0xFFEAF2FA,0xFF526273},
        {0xFF07140C,0xFF112819,0xFF1D3A27,0xFFB2D4B8,0xFF9BE33D,0xFFC5FF70,0xFFE5FFB8,0xFF5E9C20},
        {0xFF190B18,0xFF2C1428,0xFF402039,0xFFE1B9D7,0xFFEC78B7,0xFFFFB0D8,0xFFFFD8EA,0xFFB44380},
        {0xFF080D1C,0xFF111D38,0xFF1A2B4B,0xFFB1C5E5,0xFF527FE8,0xFF7FA9FF,0xFFD0E1FF,0xFF3154A8},
        {0xFF111316,0xFF20262B,0xFF303A42,0xFFC0CBD2,0xFFB7C5CF,0xFFE3EDF3,0xFFFFFFFF,0xFF687985},
        {0xFF10151B,0xFF202A34,0xFF303D49,0xFFC7D2DC,0xFFD6E0E8,0xFF91A7B8,0xFFFFFFFF,0xFF657B8C}
    };
    private void applySavedAppearanceTheme(){
        String fallback=APP_DEFAULT_THEME;
        String selected=prefs==null?fallback:prefs.getString("appearance_theme",fallback);
        int index=0;
        for(int i=0;i<APPEARANCE_THEME_IDS.length;i++)if(APPEARANCE_THEME_IDS[i].equals(selected)){index=i;break;}
        int[] p=APPEARANCE_PALETTES[index];
        BG=p[0];PANEL=p[1];CARD=p[2];MUTED=p[3];ACCENT=p[4];CYAN=p[5];FOCUS_GOLD=p[6];FOCUS_RED=p[7];
    }
    private String appearanceLayout(){return prefs==null?"grid":prefs.getString("appearance_layout","grid");}
    private int appearanceGridColumns(){int desired;switch(appearanceLayout()){case "command":case "horizon":desired=4;break;case "compact":case "panorama":desired=5;break;case "cinema":case "split":case "focus":desired=2;break;case "gallery":case "cards":desired=3;break;default:desired=3;}float widthDp=getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density;int safeMaximum=widthDp<600f?2:(widthDp<900f?3:5);return Math.max(2,Math.min(desired,safeMaximum));}
        private int appearanceHeroHeight(int normal){switch(appearanceLayout()){case "command":return 148;case "compact":return 144;case "cinema":return 188;case "horizon":return 150;case "split":return 166;case "gallery":return 174;case "focus":return 210;case "panorama":return 140;case "cards":return 154;default:return normal;}}
    private int appearanceTileHeight(int normal){switch(appearanceLayout()){case "command":return 84;case "compact":return 82;case "cinema":return 124;case "horizon":return 86;case "split":return 100;case "gallery":return 112;case "focus":return 136;case "panorama":return 78;case "cards":return 92;default:return normal;}}
    private int appearanceSectionHeight(int normal){switch(appearanceLayout()){case "compact":case "panorama":return Math.max(58,normal-14);case "cinema":case "focus":return normal+16;case "gallery":return normal+8;default:return normal;}}
    private void showAppearanceDialog(){
        String[] actions={"Couleurs et ambiance","Disposition de l’accueil","Réinitialiser l’apparence"};
        new AlertDialog.Builder(this).setTitle("Apparence et thèmes").setItems(actions,(dialog,which)->{
            if(which==0)showAppearanceThemePicker();
            else if(which==1)showAppearanceLayoutPicker();
            else{prefs.edit().remove("appearance_theme").remove("appearance_layout").apply();Toast.makeText(this,"Apparence réinitialisée",Toast.LENGTH_SHORT).show();recreate();}
        }).show();
    }
    private void showAppearanceThemePicker(){
        String[] labels=new String[APPEARANCE_THEME_NAMES.length];
        for(int i=0;i<labels.length;i++)labels[i]=APPEARANCE_THEME_NAMES[i];
        String selected=prefs.getString("appearance_theme",APP_DEFAULT_THEME);int checked=0;
        for(int i=0;i<APPEARANCE_THEME_IDS.length;i++)if(APPEARANCE_THEME_IDS[i].equals(selected)){checked=i;break;}
        new AlertDialog.Builder(this).setTitle("Choisir un thème").setSingleChoiceItems(labels,checked,(dialog,which)->{
            prefs.edit().putString("appearance_theme",APPEARANCE_THEME_IDS[which]).apply();
            dialog.dismiss();recreate();
        }).setNegativeButton("Annuler",null).show();
    }
    private void showAppearanceLayoutPicker(){
        final String[] ids={"mosaic","command","compact","cinema","horizon","split","gallery","focus","panorama","cards"};
        final String[] labels={"Mosaïque premium","Centre de commande","Compact intelligent","Cinéma immersif","Horizon panoramique","Double colonne","Galerie élégante","Focus grand format","Panorama dynamique","Cartes essentielles"};
        String selected=appearanceLayout();int checked=0;for(int i=0;i<ids.length;i++)if(ids[i].equals(selected)){checked=i;break;}
        new AlertDialog.Builder(this).setTitle("Disposition de l’accueil").setSingleChoiceItems(labels,checked,(dialog,which)->{prefs.edit().putString("appearance_layout",ids[which]).apply();dialog.dismiss();recreate();}).setNegativeButton("Annuler",null).show();
    }
    private void addSettingsCard(LinearLayout parent,String glyph,String label,String subtitle,AlertDialog dialog,Runnable action){
        LinearLayout card=row();card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(13),dp(8),dp(12),dp(8));GradientDrawable d=bg(0xFF20201E,13);d.setStroke(dp(1),0xFF514331);card.setBackground(d);card.setFocusable(true);card.setClickable(true);
        TextView icon=text(glyph,25,0xFFD8B887,true);icon.setGravity(Gravity.CENTER);card.addView(icon,new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout copy=column();copy.setGravity(Gravity.CENTER_VERTICAL);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1f);cp.leftMargin=dp(10);card.addView(copy,cp);
        TextView title=text(label,12,0xFFF1ECE4,true);copy.addView(title);TextView detail=text(subtitle,9,0xFFB8B0A4,false);detail.setMaxLines(1);detail.setEllipsize(android.text.TextUtils.TruncateAt.END);copy.addView(detail);
        TextView arrow=text("›",25,0xFFD8B887,true);card.addView(arrow,new LinearLayout.LayoutParams(dp(22),dp(38)));
        card.setOnFocusChangeListener((v,focused)->{GradientDrawable state=bg(focused?0xFF3B3022:0xFF20201E,13);state.setStroke(dp(focused?2:1),focused?0xFFD8B887:0xFF514331);v.setBackground(state);});
        card.setOnClickListener(v->{dialog.dismiss();action.run();});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(62));p.bottomMargin=dp(7);parent.addView(card,p);
    }
    private void addSettingsHeading(LinearLayout parent,String title){TextView label=text(title,10,0xFFD8B887,true);label.setLetterSpacing(.13f);label.setPadding(dp(3),dp(12),0,dp(7));parent.addView(label,new LinearLayout.LayoutParams(-1,dp(32)));}
    private void showSettings(){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(true);LinearLayout panel=column();panel.setPadding(dp(5),dp(7),dp(5),dp(9));scroll.addView(panel);AlertDialog dialog=new AlertDialog.Builder(this).setTitle("MTv Standard  •  SIGNATURE").setView(scroll).setNegativeButton("Fermer",null).create();addSettingsHeading(panel,"PERSONNALISATION");addSettingsCard(panel,"🎨","Apparence et thèmes","Couleurs et disposition",dialog,()->showAppearanceDialog());addSettingsCard(panel,"👤","Profil","Adulte / Enfant",dialog,()->showProfileDialog());addSettingsHeading(panel,"SOURCES & PROGRAMMES");addSettingsCard(panel,"＋","Ajouter une playlist","Charger une source M3U",dialog,()->runAdultSettingsAction(()->showM3uDialog()));addSettingsCard(panel,"▤","Gérer les playlists","Sources enregistrées",dialog,()->runAdultSettingsAction(()->showPlaylistManager()));addSettingsCard(panel,"◈","Connexion Xtream","Identifiants fournisseur",dialog,()->runAdultSettingsAction(()->showXtreamDialog()));addSettingsCard(panel,"▦","Guide TV","Programme XMLTV",dialog,()->runAdultSettingsAction(()->showEpgDialog()));addSettingsCard(panel,"🌐","Source MTV","Playlist MTv",dialog,()->runAdultSettingsAction(()->showMtvPlaylistDialog()));addSettingsHeading(panel,"SÉCURITÉ");addSettingsCard(panel,"⌑","Code parental","Accès et profils",dialog,()->showPinDialog());addSettingsCard(panel,"🛡","Smart AdBlock","Protection Web",dialog,()->showSmartAdBlockDialog());addSettingsHeading(panel,"INTELLIGENCE");addSettingsCard(panel,"✦","MTv AutoPilot","Automatisation des sources",dialog,()->runAdultSettingsAction(()->showAutoPilotDialog()));addSettingsCard(panel,"⚙","MTv Smart Repair","Diagnostic et stabilité",dialog,()->runAdultSettingsAction(()->showSmartRepairDialog()));addSettingsHeading(panel,"DONNÉES");addSettingsCard(panel,"◷","Historique","Effacer reprises et historique",dialog,()->runAdultSettingsAction(()->showClearHistoryDialog()));dialog.show();}
    private String buildSmartRepairExport(){
        return "MTv Smart Repair • Rapport de diagnostic\n\n"
            +PlaybackDiagnostics.buildReport(this)+"\n\n"+PerformanceDiagnostics.buildReport(this)+"\n\n"+AutoPilotAdvisor.buildReport(this)
            +"\n\nRapport généré localement. Les URL complètes et identifiants des flux ne sont pas inclus.";
    }
    private void copySmartRepairReport(String value){
        try{
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(clipboard==null)throw new IllegalStateException("Presse-papiers indisponible");
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Rapport MTv Smart Repair",value));
            Toast.makeText(this,"Rapport copié. Tu peux le coller dans un message.",Toast.LENGTH_LONG).show();
        }catch(RuntimeException copyError){
            android.util.Log.w("MTv-Diagnostics","Unable to copy diagnostic report",copyError);
            Toast.makeText(this,"Copie indisponible sur cet appareil.",Toast.LENGTH_LONG).show();
        }
    }
    private void shareSmartRepairReport(String value){
        Intent shareIntent=new Intent(Intent.ACTION_SEND);
        shareIntent.setType("text/plain");
        shareIntent.putExtra(Intent.EXTRA_SUBJECT,"MTv • Rapport de diagnostic");
        shareIntent.putExtra(Intent.EXTRA_TEXT,value);
        try{
            if(shareIntent.resolveActivity(getPackageManager())!=null){
                startActivity(Intent.createChooser(shareIntent,"Partager le rapport MTv"));
            }else{
                copySmartRepairReport(value);
            }
        }catch(RuntimeException shareError){
            android.util.Log.w("MTv-Diagnostics","Share unavailable; falling back to clipboard",shareError);
            copySmartRepairReport(value);
        }
    }
    private void showSmartAdBlockDialog(){
        String state=SmartAdBlockEngine.isEnabled(this)?"Activée":"Désactivée";
        String mode="strict".equals(SmartAdBlockEngine.getMode(this))?"Renforcée":"Équilibrée";
        String[] options={
            "Protection : "+state,
            "Niveau : "+mode,
            "Statistiques de cette session",
            "Autoriser un site (liste blanche)",
            "Bloquer un domaine personnalisé"
        };
        new AlertDialog.Builder(this).setTitle("MTv Smart AdBlock")
            .setItems(options,(dialog,which)->{
                if(which==0){
                    boolean next=!SmartAdBlockEngine.isEnabled(this);
                    SmartAdBlockEngine.setEnabled(this,next);
                    Toast.makeText(this,next?"Protection Smart AdBlock activée":"Protection Smart AdBlock désactivée",Toast.LENGTH_SHORT).show();
                    showSmartAdBlockDialog();
                }else if(which==1){
                    String[] modes={"Équilibré (recommandé)","Renforcé (filtrage plus strict)"};
                    int selected="strict".equals(SmartAdBlockEngine.getMode(this))?1:0;
                    new AlertDialog.Builder(this).setTitle("Niveau de protection").setSingleChoiceItems(modes,selected,(d,w)->{
                        SmartAdBlockEngine.setMode(this,w==1?"strict":"balanced");d.dismiss();showSmartAdBlockDialog();
                    }).setNegativeButton("Annuler",null).show();
                }else if(which==2){
                    new AlertDialog.Builder(this).setTitle("MTv Smart AdBlock • Session")
                        .setMessage("Requêtes examinées : "+SmartAdBlockEngine.getCheckedCount()
                            +"\\nÉléments bloqués : "+SmartAdBlockEngine.getBlockedCount()
                            +"\\n\\nLes compteurs sont locaux à cette session.")
                        .setPositiveButton("Réinitialiser",(d,w)->{SmartAdBlockEngine.resetSessionStats();showSmartAdBlockDialog();})
                        .setNegativeButton("Fermer",null).show();
                }else{
                    EditText input=field(which==3?"Domaine à autoriser (ex. example.com)":"Domaine à bloquer (ex. ads.example.com)");
                    new AlertDialog.Builder(this).setTitle(which==3?"Liste blanche":"Liste de blocage").setView(input)
                        .setPositiveButton("Enregistrer",(d,w)->{
                            boolean ok=which==3?SmartAdBlockEngine.addAllowedDomain(this,input.getText().toString()):SmartAdBlockEngine.addBlockedDomain(this,input.getText().toString());
                            Toast.makeText(this,ok?"Règle enregistrée":"Nom de domaine invalide",Toast.LENGTH_SHORT).show();
                        }).setNegativeButton("Annuler",null).show();
                }
            }).setNegativeButton("Fermer",null).show();
    }
    private void showSmartRepairDialog(){
        String report=PlaybackDiagnostics.buildReport(this)+"\\n\\n"+PerformanceDiagnostics.buildReport(this)+"\\n\\n"+AutoPilotAdvisor.buildReport(this);
        final String exportReport=buildSmartRepairExport();
        new AlertDialog.Builder(this).setTitle("MTv Smart Repair • Diagnostic")
            .setMessage(report)
            .setNegativeButton("Copier le rapport",(dialog,which)->copySmartRepairReport(exportReport))
            .setNeutralButton("Partager",(dialog,which)->shareSmartRepairReport(exportReport))
            .setPositiveButton("Fermer",null).show();
    }

    private void showAutoPilotDialog(){
        String mode=prefs.getString("autopilot_mode","assist");
        boolean enabled=prefs.getBoolean("autopilot_enabled",false);
        String modeLabel="manual".equals(mode)?"Manuel":("auto".equals(mode)?"Automatique":"Assisté");
        String[] options={
            "Mode actuel : "+modeLabel,
            enabled?"Désactiver la planification":"Activer la planification",
            "Lancer un contrôle des sources maintenant",
            "Consulter le dernier rapport"
        };
        new AlertDialog.Builder(this).setTitle("MTv AutoPilot")
            .setMessage("Manuel : contrôle à la demande. Assisté : contrôle léger des playlists toutes les 24 h. Automatique : contrôle toutes les 12 h avec un échantillon limité de flux et vérification XMLTV. Les contrôles sont en lecture seule : aucune playlist ni chaîne n’est modifiée.")
            .setItems(options,(dialog,which)->{
                if(which==0){
                    String[] labels={"Manuel","Assisté","Automatique"};
                    String[] values={"manual","assist","auto"};
                    int selected="manual".equals(mode)?0:("auto".equals(mode)?2:1);
                    new AlertDialog.Builder(this).setTitle("Mode AutoPilot")
                        .setSingleChoiceItems(labels,selected,(choice,index)->{
                            SharedPreferences.Editor modeEdit=prefs.edit().putString("autopilot_mode",values[index]);
                            if(index==0)modeEdit.putBoolean("autopilot_enabled",false);
                            modeEdit.apply();
                            AutoPilotScheduler.sync(this);
                            choice.dismiss();
                            showAutoPilotDialog();
                        }).setNegativeButton("Annuler",null).show();
                }else if(which==1){
                    boolean next=!enabled;
                    SharedPreferences.Editor edit=prefs.edit().putBoolean("autopilot_enabled",next);
                    if(next&&"manual".equals(mode))edit.putString("autopilot_mode","assist");
                    edit.apply();
                    AutoPilotScheduler.sync(this);
                    Toast.makeText(this,next?"Planification AutoPilot activée":"Planification AutoPilot désactivée",Toast.LENGTH_SHORT).show();
                    showAutoPilotDialog();
                }else if(which==2){
                    AutoPilotScheduler.runNow(this);
                    Toast.makeText(this,"Contrôle des sources programmé. Le rapport apparaîtra ici.",Toast.LENGTH_LONG).show();
                }else{
                    long checkedAt=prefs.getLong("autopilot_last_check",0L);
                    String when=checkedAt==0L?"Aucun contrôle effectué":new SimpleDateFormat("dd/MM/yyyy HH:mm",Locale.getDefault()).format(new Date(checkedAt));
                    String report=prefs.getString("autopilot_last_report","Aucun rapport disponible.");
                    String details=prefs.getString("autopilot_last_details","");
                    new AlertDialog.Builder(this).setTitle("Rapport AutoPilot")
                        .setMessage("Dernier contrôle : "+when+"\n"+report+(details.isEmpty()?"":"\n\n"+details+"\n\nHistorique récent :\n"+prefs.getString("autopilot_history","Aucun historique")))
                        .setPositiveButton("Fermer",null).show();
                }
            }).show();
    }
    private boolean isAdultWebSection(String target){return "MTV".equals(target)||"EPI XTV".equals(target)||"DUDETV".equals(target);}
    private boolean isProtectedSection(String target){return target.equals("FILMS")||target.equals("SÉRIES")||target.equals("ANIMÉS")||isAdultWebSection(target);}
    private void requestParentalAccess(String target){
 String expected=prefs.getString("parental_pin_hash","");EditText pin=field("Code PIN parental");pin.setInputType(2);
 new AlertDialog.Builder(this).setTitle("Contrôle parental").setMessage("Entre le code PIN pour accéder à cette rubrique.").setView(pin).setNegativeButton("Annuler",null).setPositiveButton("Valider",(d,w)->{
  if(expected.equals(hash(pin.getText().toString()))){parentalAuthorizedTarget=target;navigateTo(target);}else Toast.makeText(this,"Code PIN incorrect",Toast.LENGTH_LONG).show();
 }).show();
}
    private void showPinDialog(){
        // Le profil Enfant ne peut jamais modifier, désactiver ou réinitialiser le PIN,
        // même s'il connaît le code actuel. Cette opération reste réservée au profil Adulte.
        if(PROFILE_CHILD.equals(activeProfile)){
            Toast.makeText(this,"Passe au profil Adulte pour gérer le code parental.",Toast.LENGTH_LONG).show();
            return;
        }
        String existing=prefs.getString("parental_pin_hash","");
        if(existing.isEmpty()){showPinEditor();return;}
        EditText current=field("Code PIN actuel");current.setInputType(2);
        new AlertDialog.Builder(this).setTitle("Vérification du code parental").setMessage("Entre le code actuel avant de le modifier ou de le désactiver.").setView(current).setNegativeButton("Annuler",null).setPositiveButton("Continuer",(d,w)->{
            if(existing.equals(hash(current.getText().toString())))showPinEditor();
            else Toast.makeText(this,"Code PIN incorrect",Toast.LENGTH_LONG).show();
        }).show();
    }
    private void showPinEditor(){
 EditText pin=field("Nouveau code PIN (4 à 8 chiffres)");
 EditText confirm=field("Confirmer le nouveau code PIN");
 pin.setInputType(2);confirm.setInputType(2);
 LinearLayout form=column();
 form.addView(pin,new LinearLayout.LayoutParams(-1,dp(52)));
 form.addView(confirm,new LinearLayout.LayoutParams(-1,dp(52)));
 new AlertDialog.Builder(this).setTitle("Contrôle parental")
  .setMessage("Confirme le nouveau code pour éviter toute erreur. Laisse les deux champs vides pour désactiver le contrôle parental (profil Adulte uniquement).")
  .setView(form).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",(d,w)->{
   String v=pin.getText().toString(), repeated=confirm.getText().toString();
   if(v.isEmpty()&&repeated.isEmpty()){
    if(PROFILE_CHILD.equals(activeProfile))Toast.makeText(this,"Passe d'abord au profil Adulte pour désactiver le code PIN.",Toast.LENGTH_LONG).show();
    else{prefs.edit().remove("parental_pin_hash").apply();Toast.makeText(this,"Contrôle parental désactivé",Toast.LENGTH_LONG).show();}
   }else if(!v.matches("\\d{4,8}")){
    Toast.makeText(this,"Utilise un code de 4 à 8 chiffres",Toast.LENGTH_LONG).show();
   }else if(!v.equals(repeated)){
    Toast.makeText(this,"Les deux codes PIN ne correspondent pas",Toast.LENGTH_LONG).show();
   }else{
    prefs.edit().putString("parental_pin_hash",hash(v)).apply();
    Toast.makeText(this,"Code parental enregistré",Toast.LENGTH_LONG).show();
   }
  }).show();
}
    private String hash(String value){try{byte[] b=MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));StringBuilder out=new StringBuilder();for(byte x:b)out.append(String.format(Locale.US,"%02x",x));return out.toString();}catch(Exception e){return value;}}
    private String key(String value){if(value==null||value.isEmpty())return "000000000000000000000000";String digest=hash(value);if(digest==null)digest="";if(digest.length()<24){String fallback=Integer.toHexString(value.hashCode());StringBuilder padded=new StringBuilder();while(padded.length()+fallback.length()<24)padded.append("0");padded.append(fallback);digest=padded.toString();}return digest.substring(0,24);}
    private boolean isResumableEntry(MediaEntry entry){
        return entry!=null&&entry.url!=null&&!entry.url.isEmpty()
            &&!("live".equals(entry.type)||"m3u".equals(entry.type));
    }
    private void recordHistoryEntry(MediaEntry entry){
        if(entry==null||entry.url==null||entry.url.isEmpty()||prefs==null)return;
        String entryKey=key(entry.url);
        String historyKey="history_"+entryKey;
        historyKeysCache.add(historyKey);
        prefs.edit().putString("last_url",entry.url)
            .putString(historyKey,entry.name==null?"":entry.name)
            .putString("history_url_"+entryKey,entry.url)
            .putString("history_type_"+entryKey,entry.type==null?"":entry.type)
            .putString("history_group_"+entryKey,entry.group==null?"":entry.group)
            .putString("history_series_"+entryKey,entry.seriesTitle==null?"":entry.seriesTitle)
            .putInt("history_season_"+entryKey,entry.seasonNumber)
            .putInt("history_episode_"+entryKey,entry.episodeNumber)
            .putLong("history_time_"+entryKey,System.currentTimeMillis()).apply();
    }
    private void clearPlaybackPosition(MediaEntry entry){
        if(!isResumableEntry(entry)||prefs==null)return;
        String entryKey=key(entry.url);
        prefs.edit().remove("position_"+entryKey).remove("duration_"+entryKey).apply();
    }
    private void savePlaybackPosition(){
        ExoPlayer active=player;
        MediaEntry entry=currentEntry;
        if(active==null||!isResumableEntry(entry)||prefs==null)return;
        try{
            long position=active.getCurrentPosition();
            long duration=active.getDuration();
            if(duration<=0L||duration==androidx.media3.common.C.TIME_UNSET)return;
            String positionKey="position_"+key(entry.url);
            if(position<=5000L||position>=duration-15000L){
                prefs.edit().remove(positionKey).apply();
                return;
            }
            prefs.edit().putLong(positionKey,position).putLong("duration_"+key(entry.url),duration).apply();
        }catch(Exception e){android.util.Log.w("MTv-Player","Unable to save playback position",e);}
    }
    private void showCreateFavoriteGroup(){EditText name=field("Nom de la liste");new AlertDialog.Builder(this).setTitle("Créer une liste de favoris").setView(name).setNegativeButton("Annuler",null).setPositiveButton("Créer",(d,w)->{String n=name.getText().toString().trim();if(n.isEmpty())return;if(favoriteGroups.containsKey(n)){Toast.makeText(this,"Cette liste existe déjà",Toast.LENGTH_SHORT).show();return;}favoriteGroups.put(n,new LinkedHashSet<>());persistProfileFavoriteData();activeFilter=n;updateChips();renderList();}).show();}
    private void showAssignFavoriteGroup(MediaEntry entry){
        if(entry==null||entry.url==null||entry.url.isEmpty())return;
        // Fusionne la mémoire active et les noms persistés pour ne pas masquer les listes créées.
        LinkedHashSet<String> availableGroups=new LinkedHashSet<>(favoriteGroups.keySet());
        Set<String> savedGroups=prefs.getStringSet(profileFavoriteGroupsKey(),new HashSet<>());
        if(savedGroups!=null)for(String name:savedGroups)if(name!=null&&!name.trim().isEmpty())availableGroups.add(name);
        if(availableGroups.isEmpty()){
            new AlertDialog.Builder(this)
                .setTitle("Aucune playlist disponible")
                .setMessage("Crée d’abord une liste dans Favoris, puis réessaie.")
                .setPositiveButton("Créer une liste",(dialog,which)->showCreateFavoriteGroup())
                .setNegativeButton("Annuler",null)
                .show();
            return;
        }
        String[] names=availableGroups.toArray(new String[0]);
        // Ne pas combiner setMessage() et setItems() : sur certains thèmes Android,
        // le message masque la liste et donne l'impression qu'aucune destination n'existe.
        new AlertDialog.Builder(this)
            .setTitle("Choisir la playlist de destination")
            .setItems(names,(dialog,index)->{
                String groupName=names[index];
                Set<String> current=favoriteGroups.get(groupName);
                LinkedHashSet<String> urls=new LinkedHashSet<>(current==null?new HashSet<>():current);
                boolean groupAdded=urls.add(entry.url);
                favoriteGroups.put(groupName,urls);
                favorites.add(entry.url);
                for(String available:availableGroups)if(!favoriteGroups.containsKey(available))favoriteGroups.put(available,new LinkedHashSet<>());
                favoriteGroups.put(groupName,urls);
                persistProfileFavoriteData();
                if(section.equals("FAVORIS")){
                    activeFilter=groupName;
                    updateChips();
                    renderList();
                }
                Toast.makeText(this,(groupAdded?"Chaîne ajoutée à « "+groupName+" »":"Cette chaîne est déjà dans « "+groupName+" »"),Toast.LENGTH_LONG).show();
            })
            .setNegativeButton("Annuler",null)
            .show();
    }
    // Recherche multi-termes : les mots saisis sont normalisés une seule fois par requête.
    private void prepareSearchTokens(String query){
        String normalizedQuery=query==null?"":query.trim();
        if(!normalizedQuery.equals(cachedSearchQuery)){
            cachedSearchQuery=normalizedQuery;
            ArrayList<String> tokens=new ArrayList<>();
            for(String token:normalizedQuery.split("\\s+")){
                String normalized=epgLookupKey(token);
                if(!normalized.isEmpty())tokens.add(normalized);
            }
            cachedSearchTokens=tokens.toArray(new String[0]);
        }
    }
    private boolean matchesNormalizedSearchFields(String query,String... normalizedValues){
        if(query==null||query.trim().isEmpty())return true;
        prepareSearchTokens(query);
        if(cachedSearchTokens.length==0)return true;
        StringBuilder searchable=new StringBuilder(128);
        if(normalizedValues!=null)for(String value:normalizedValues)if(value!=null&&!value.isEmpty())searchable.append(value).append(' ');
        String haystack=" "+searchable.toString().trim()+" ";
        for(String token:cachedSearchTokens){
            String normalizedToken=epgLookupKey(token);
            if(normalizedToken.isEmpty())continue;
            if(!haystack.contains(" "+normalizedToken+" "))return false;
        }
        return true;
    }
    private boolean matchesSearchFields(String query,String... values){
        if(query==null||query.trim().isEmpty())return true;
        if(values==null||values.length==0)return matchesNormalizedSearchFields(query);
        StringBuilder searchable=new StringBuilder(96);
        for(String value:values){String normalized=epgLookupKey(value);if(!normalized.isEmpty())searchable.append(normalized).append(' ');}
        return matchesNormalizedSearchFields(query,searchable.toString());
    }
    private String catalogSearchIdentity(MediaEntry entry){
        if(entry==null)return "";
        char separator=31;
        return (entry.url==null?"":entry.url)+separator+(entry.name==null?"":entry.name)+separator+
            (entry.group==null?"":entry.group)+separator+(entry.tvgId==null?"":entry.tvgId)+separator+
            (entry.type==null?"":entry.type);
    }
    private boolean matchesAssistantSearchFilters(MediaEntry entry,boolean frenchOnly,boolean sportsOnly,boolean availableOnly,Set<String> playable){
        if(entry==null)return false;
        if(frenchOnly&&!isFrenchLanguageEntry(entry))return false;
        if(sportsOnly&&!matchSection(entry,"SPORTS"))return false;
        if(availableOnly&&(playable==null||!playable.contains(entry.url)))return false;
        return true;
    }

    private boolean matchesUniversalSearch(MediaEntry entry,String query){
        if(entry==null)return false;
        String identity=catalogSearchIdentity(entry);
        String base=normalizedSearchIndex.get(identity);
        if(base==null){
            StringBuilder fields=new StringBuilder(192);
            String[] values={entry.name,entry.group,entry.type,entry.tvgId,entry.plot,entry.rating,entry.year,
                entry.duration,entry.genre,entry.cast,entry.director,entry.seriesTitle};
            for(String value:values){String normalized=epgLookupKey(value);if(!normalized.isEmpty())fields.append(normalized).append(' ');}
            base=fields.toString();
            if(!identity.isEmpty())cacheNormalizedSearchValue(identity,base);
        }
        String current=epgLookupKey(findEpgProgram(epgNow,entry));
        String next=epgLookupKey(findEpgProgram(epgNext,entry));
        if("__assistant_filters__".equals(query))return true;
        return matchesNormalizedSearchFields(query,base,current,next);
    }
    // Normalisation sans expressions régulières : appelée potentiellement des milliers de fois.
    private String epgLookupKey(String value){
        if(value==null||value.isEmpty())return "";
        String normalized=Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT),Normalizer.Form.NFD);
        StringBuilder out=new StringBuilder(normalized.length());
        boolean separator=true;
        for(int i=0;i<normalized.length();i++){
            char ch=normalized.charAt(i);
            int kind=Character.getType(ch);
            if(kind==Character.NON_SPACING_MARK||kind==Character.COMBINING_SPACING_MARK||kind==Character.ENCLOSING_MARK)continue;
            if((ch>='a'&&ch<='z')||(ch>='0'&&ch<='9')){out.append(ch);separator=false;}
            else if(!separator){out.append(' ');separator=true;}
        }
        int length=out.length();
        if(length>0&&out.charAt(length-1)==' ')out.setLength(length-1);
        return out.toString();
    }
    private String findEpgProgram(Map<String,String> programs,MediaEntry entry){
        if(programs==null||entry==null)return "";
        String id=epgLookupKey(entry.tvgId);
        String title=id.isEmpty()?"":programs.get(id);
        if(title==null||title.isEmpty())title=programs.get(epgLookupKey(entry.name));
        return title==null?"":title;
    }
    private String epgTimeLabel(Map<String,Long> times,MediaEntry entry){
        if(times==null||entry==null)return "";
        String id=epgLookupKey(entry.tvgId);
        Long value=id.isEmpty()?null:times.get(id);
        if(value==null)value=times.get(epgLookupKey(entry.name));
        return value==null?"":new java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(new java.util.Date(value));
    }
    private long epgTimeValue(Map<String,Long> times,MediaEntry entry){
        if(times==null||entry==null)return 0L;
        String id=epgLookupKey(entry.tvgId);
        Long value=id.isEmpty()?null:times.get(id);
        if(value==null)value=times.get(epgLookupKey(entry.name));
        return value==null?0L:value;
    }
    private void showEpgDialog(){if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showEpgDialog());return;}EditText input=field("URL du fichier XMLTV (HTTPS conseillé)");input.setText(epgUrl);new AlertDialog.Builder(this).setTitle("Guide TV XMLTV").setMessage("Ajoute l’URL XMLTV de ton fournisseur ou une source autorisée. Les chaînes doivent avoir un tvg-id correspondant.").setView(input).setNegativeButton("Annuler",null).setPositiveButton("Charger",(d,w)->{String u=input.getText().toString().trim();if(u.startsWith("https://")||u.startsWith("http://")){epgUrl=u;prefs.edit().putString("epg_url",u).apply();loadEpg(u);}else Toast.makeText(this,"URL HTTP/HTTPS requise",Toast.LENGTH_LONG).show();}).show();}
    private void loadEpg(String url){
        final int request=++epgRequestId;
        if(status!=null)status.setText("Chargement du guide TV…");
        executeIo(()->{
            Map<String,String> now=new HashMap<>(),next=new HashMap<>();Map<String,Long> nowStart=new HashMap<>(),nowStop=new HashMap<>(),nextStart=new HashMap<>();
            String error=null;
            try{
                HttpURLConnection connection=open(url);
                try{
                    int response=connection.getResponseCode();
                    if(response<200||response>=300)throw new IOException("HTTP "+response);
                    InputStream input=connection.getInputStream();
                    if(input==null)throw new IOException("Réponse XMLTV vide");
                    XmlPullParser parser=XmlPullParserFactory.newInstance().newPullParser();
                    parser.setInput(input,"UTF-8");
                    String channel=null;long start=0L,stop=0L,nowMs=System.currentTimeMillis();
                    int event=parser.getEventType(),events=0,programmes=0;
                    while(event!=XmlPullParser.END_DOCUMENT){
                        if(++events>500000)throw new IOException("Guide TV trop volumineux");
                        if(event==XmlPullParser.START_TAG&&"programme".equals(parser.getName())){
                            if(++programmes>100000)throw new IOException("Trop de programmes dans le guide TV");
                            channel=parser.getAttributeValue(null,"channel");
                            start=parseXmlTvTime(parser.getAttributeValue(null,"start"));
                            stop=parseXmlTvTime(parser.getAttributeValue(null,"stop"));
                        }else if(event==XmlPullParser.START_TAG&&"title".equals(parser.getName())&&channel!=null){
                            String title=parser.nextText();
                            if(title!=null&&!title.trim().isEmpty()){
                                title=title.trim();
                                if(title.length()>300)title=title.substring(0,300);
                                String channelKey=epgLookupKey(channel);if(!channelKey.isEmpty()&&start<=nowMs&&stop>nowMs&&now.size()<20000){if(!now.containsKey(channelKey)){now.put(channelKey,title);nowStart.put(channelKey,start);nowStop.put(channelKey,stop);}}
                                else if(!channelKey.isEmpty()&&start>nowMs&&stop>start&&next.size()<20000){Long previousStart=nextStart.get(channelKey);if(previousStart==null||start<previousStart){nextStart.put(channelKey,start);next.put(channelKey,title);}}
                            }
                        }
                        event=parser.next();
                    }
                }finally{connection.disconnect();}
            }catch(Exception e){error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
            if(request!=epgRequestId||destroyed)return;
            final String failure=error;
            epgNow.clear();epgNow.putAll(now);epgNowStart.clear();epgNowStart.putAll(nowStart);epgNowStop.clear();epgNowStop.putAll(nowStop);
            epgNext.clear();epgNext.putAll(next);epgNextStart.clear();epgNextStart.putAll(nextStart);
            postUi(()->{
                if(request!=epgRequestId)return;
                if(status!=null)status.setText(failure==null?now.size()+" programmes en cours • "+next.size()+" à suivre • Guide TV XMLTV":"Erreur EPG : "+failure);
                renderList();
            });
        });
    }
    private long parseXmlTvTime(String value){
        if(value==null)return 0L;
        try{
            String v=value.trim();
            if(v.length()==14)v+=" +0000";
            else if(v.length()==15&&v.charAt(14)=='Z')v=v.substring(0,14)+" +0000";
            else if(v.length()==19&&(v.charAt(14)=='+'||v.charAt(14)=='-'))v=v.substring(0,14)+" "+v.substring(14);
            if(!v.matches("\\d{14} [+-]\\d{4}"))return 0L;
            SimpleDateFormat format=new SimpleDateFormat("yyyyMMddHHmmss Z",Locale.US);
            format.setLenient(false);
            Date parsed=format.parse(v);
            return parsed==null?0L:parsed.getTime();
        }catch(Exception ignored){return 0L;}
    }
    private void showM3uDialog(){if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showM3uDialog());return;}EditText input=new EditText(this);input.setSingleLine(true);input.setHint("https://exemple.com/playlist.m3u");input.setTextColor(Color.WHITE);input.setHintTextColor(MUTED);input.setText("");new AlertDialog.Builder(this).setTitle("Ajouter une playlist M3U").setMessage("Ajoute une nouvelle source. Les chaînes des playlists seront réunies dans le même catalogue.").setView(input).setNegativeButton("Annuler",null).setPositiveButton("Ajouter et charger",(d,w)->{String u=input.getText().toString().trim();if(u.startsWith("https://")||u.startsWith("http://")){section="TV EN DIRECT";refreshAllNavStyles();loadPlaylist(u);}else Toast.makeText(this,"Adresse HTTP/HTTPS requise",Toast.LENGTH_LONG).show();}).show();}
    private void showPlaylistManager(){if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showPlaylistManager());return;}ArrayList<String> urls=new ArrayList<>(playlistSources);if(urls.isEmpty()){new AlertDialog.Builder(this).setTitle("Sources M3U").setMessage("Aucune source enregistrée.").setPositiveButton("Ajouter", (d,w)->showM3uDialog()).show();return;}String[] labels=new String[urls.size()];for(int i=0;i<urls.size();i++)labels[i]=(i+1)+". "+Uri.parse(urls.get(i)).getHost()+" — "+urls.get(i);new AlertDialog.Builder(this).setTitle("Sources M3U • "+urls.size()).setItems(labels,(d,which)->new AlertDialog.Builder(this).setTitle("Gérer cette source").setMessage(urls.get(which)).setNegativeButton("Fermer",null).setNeutralButton("Supprimer",(a,b)->{playlistSources.remove(urls.get(which));prefs.edit().putStringSet("m3u_sources",new HashSet<>(playlistSources)).apply();loadAllPlaylists();}).setPositiveButton("Recharger",(a,b)->loadPlaylist(urls.get(which))).show()).setPositiveButton("Ajouter une source",(d,w)->showM3uDialog()).setNegativeButton("Fermer",null).show();}
    private void showXtreamDialog(){if(!consumeAdultSettingsAccess()){runAdultSettingsAction(()->showXtreamDialog());return;}LinearLayout form=column();form.setPadding(dp(8),dp(4),dp(8),dp(4));EditText host=field("URL du serveur (https://serveur:port)");EditText user=field("Nom d’utilisateur");EditText pass=field("Mot de passe");pass.setInputType(129);form.addView(host);form.addView(user);form.addView(pass);new AlertDialog.Builder(this).setTitle("Connexion Xtream Codes").setMessage("Utilise les identifiants fournis par ton fournisseur IPTV autorisé. HTTPS est recommandé.").setView(form).setNegativeButton("Annuler",null).setPositiveButton("Se connecter",(d,w)->{String h=host.getText().toString().trim(),u=user.getText().toString().trim(),p=pass.getText().toString();try{Uri uri=Uri.parse(h);if((!"https".equalsIgnoreCase(uri.getScheme())&&!("http".equalsIgnoreCase(uri.getScheme())))||uri.getHost()==null||u.isEmpty()||p.isEmpty())throw new Exception();xtreamBase=h;xtreamUser=u;xtreamPass=p;section="ACCUEIL";heading.setText("Bienvenue sur GLOBAL TV");loadXtream();}catch(Exception e){Toast.makeText(this,"Vérifie l’URL et les identifiants",Toast.LENGTH_LONG).show();}}).show();}
    private EditText field(String hint){EditText e=new EditText(this);e.setSingleLine(true);e.setTextColor(Color.WHITE);e.setHintTextColor(MUTED);e.setHint(hint);e.setPadding(dp(10),dp(6),dp(10),dp(6));return e;}
    private void handleWebBack(){
        long now=SystemClock.elapsedRealtime();
        if(lastWebBackAt>0L&&now-lastWebBackAt<=WEB_BACK_DOUBLE_TAP_MS){
            lastWebBackAt=0L;
            navigateTo("ACCUEIL");
            return;
        }
        lastWebBackAt=now;
        if(webCustomView!=null){hideWebCustomView();return;}
        final WebView target=mtvWebView;
        if(target==null){navigateTo("ACCUEIL");return;}
        final String closeOverlayScript="(function(){"+
            "var visible=function(e){if(!e)return false;var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden';};"+
            "var overlays=Array.prototype.slice.call(document.querySelectorAll('dialog[open],[role=dialog],[aria-modal=true],[role=menu]')).filter(visible);"+
            "if(overlays.length){var e=overlays[overlays.length-1];if(e.tagName==='DIALOG'&&e.close){e.close();return true;}e.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',keyCode:27,bubbles:true}));e.dispatchEvent(new KeyboardEvent('keyup',{key:'Escape',keyCode:27,bubbles:true}));return true;}"+
            "var expanded=Array.prototype.slice.call(document.querySelectorAll('[aria-expanded=true]')).filter(visible);"+
            "if(expanded.length){expanded[expanded.length-1].click();return true;}return false;})()";
        try{
            target.evaluateJavascript(closeOverlayScript,value->{
                if(destroyed||target!=mtvWebView||!isWebSection(section))return;
                if("true".equals(value))return;
                try{
                    if(target.canGoBack())target.goBack();
                    else navigateTo("ACCUEIL");
                }catch(RuntimeException backError){
                    android.util.Log.w("MTv-WebView","Unable to navigate WebView history",backError);
                    navigateTo("ACCUEIL");
                }
            });
        }catch(RuntimeException webError){
            android.util.Log.w("MTv-WebView","WebView back handling failed",webError);
            try{if(target.canGoBack())target.goBack();else navigateTo("ACCUEIL");}
            catch(RuntimeException ignored){navigateTo("ACCUEIL");}
        }
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&player!=null&&playerView!=null){
            try{
                int code=event.getKeyCode();
                boolean next=code==KeyEvent.KEYCODE_MEDIA_NEXT||code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_PAGE_DOWN||code==KeyEvent.KEYCODE_P;
                boolean previous=code==KeyEvent.KEYCODE_MEDIA_PREVIOUS||code==KeyEvent.KEYCODE_CHANNEL_DOWN||code==KeyEvent.KEYCODE_PAGE_UP;
                if(next){if(player.hasNextMediaItem())player.seekToNextMediaItem();return true;}
                if(previous){if(player.hasPreviousMediaItem())player.seekToPreviousMediaItem();return true;}
            }catch(RuntimeException keyError){
                android.util.Log.w("MTv-Player","Ignoring remote-key event from an inactive player",keyError);
                try{savePlaybackPosition();}catch(RuntimeException saveError){android.util.Log.w("MTv-Player","Unable to save after stale remote-key event",saveError);}
                try{releasePlayer();}catch(RuntimeException releaseError){android.util.Log.w("MTv-Player","Unable to recover stale player after remote-key event",releaseError);}
                return true;
            }
        }
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(isWebSection(section)){handleWebBack();return true;}
            if(webCustomView!=null){hideWebCustomView();return true;}
            if(playerView!=null){if(playerFullscreen){togglePlayerExpanded();return true;}savePlaybackPosition();releasePlayer();if(status!=null)status.setVisibility(View.GONE);return true;}
        }
        if(isWebSection(section)&&mtvWebView!=null&&mtvWebView.getVisibility()==View.VISIBLE
            &&event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
            int webKey=event.getKeyCode();
            if(webKey==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||webKey==KeyEvent.KEYCODE_MEDIA_PLAY||webKey==KeyEvent.KEYCODE_MEDIA_PAUSE
                ||webKey==KeyEvent.KEYCODE_CHANNEL_UP||webKey==KeyEvent.KEYCODE_CHANNEL_DOWN
                ||webKey==KeyEvent.KEYCODE_MEDIA_NEXT||webKey==KeyEvent.KEYCODE_MEDIA_PREVIOUS
                ||webKey==KeyEvent.KEYCODE_P||webKey==KeyEvent.KEYCODE_PAGE_UP||webKey==KeyEvent.KEYCODE_PAGE_DOWN){
                controlWebMedia(webKey);
                return true;
            }
        }
        if(isWebSection(section)&&mtvWebView!=null&&mtvWebView.getVisibility()==View.VISIBLE
            &&event.getAction()==KeyEvent.ACTION_DOWN
            &&(event.getKeyCode()==KeyEvent.KEYCODE_DPAD_UP||event.getKeyCode()==KeyEvent.KEYCODE_DPAD_DOWN
            ||event.getKeyCode()==KeyEvent.KEYCODE_DPAD_LEFT||event.getKeyCode()==KeyEvent.KEYCODE_DPAD_RIGHT
            ||event.getKeyCode()==KeyEvent.KEYCODE_DPAD_CENTER||event.getKeyCode()==KeyEvent.KEYCODE_ENTER)
            &&!mtvWebView.hasFocus())mtvWebView.requestFocus();
        return super.dispatchKeyEvent(event);
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        lastMemoryTrimLevel=level;
        if(level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)PerformanceDiagnostics.recordMemoryPressure(this,level);
        if(level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)memoryConstrainedCached=true;
        else if(level<ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)memoryConstrainedCached=false;
        memoryInfoLastCheckAt=SystemClock.elapsedRealtime();
        // Les caches de résultats et d'index sont temporaires : les données utilisateur restent intactes.
        if(level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW){
            trimDisposableMemoryCaches(level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
        }
        // Glide adapte ses caches sans appeler clearMemory() sur le thread UI.
        try{com.bumptech.glide.Glide.get(this).trimMemory(level);}catch(Exception memoryError){
            android.util.Log.w("MTv-Memory","Glide trimMemory failed",memoryError);
        }
    }
    @Override public void onLowMemory(){
        super.onLowMemory();
        lastMemoryTrimLevel=ComponentCallbacks2.TRIM_MEMORY_COMPLETE;
        memoryConstrainedCached=true;
        memoryInfoLastCheckAt=SystemClock.elapsedRealtime();
        trimDisposableMemoryCaches(true);
        try{com.bumptech.glide.Glide.get(this).trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);}
        catch(Exception memoryError){android.util.Log.w("MTv-Memory","Emergency image cache trim failed",memoryError);}
    }
    @Override protected void onStart(){super.onStart();activityStarted=true;if(player!=null)startVideoFreezeWatchdog(player);if(resumePlaybackOnStart&&player!=null){resumePlaybackOnStart=false;if(resumePlaybackNeedsPrepare){resumePlaybackNeedsPrepare=false;try{player.prepare();}catch(RuntimeException resumeError){android.util.Log.w("MTv-Player","Unable to resume deferred playback preparation",resumeError);}}try{player.play();}catch(RuntimeException resumeError){android.util.Log.w("MTv-Player","Playback resume skipped after lifecycle change",resumeError);}}if(isWebSection(section)&&mtvWebView!=null){try{mtvWebView.onResume();mtvWebView.resumeTimers();}catch(Exception webError){android.util.Log.w("MTv-WebView","Unable to resume WebView",webError);}}if(playbackSaveRunnable!=null)mainHandler.postDelayed(playbackSaveRunnable,15000L);}
    @Override protected void onStop(){super.onStop();activityStarted=false;stopVideoFreezeWatchdog();if(playbackSaveRunnable!=null)mainHandler.removeCallbacks(playbackSaveRunnable);if(webCustomView!=null)hideWebCustomView();if(mtvWebView!=null){try{mtvWebView.onPause();mtvWebView.pauseTimers();}catch(Exception webError){android.util.Log.w("MTv-WebView","Unable to pause WebView",webError);}}if(isWebSection(section))navigateTo("ACCUEIL");if(player!=null){boolean shouldResume=false;try{shouldResume=player.getPlayWhenReady();}catch(RuntimeException stateError){android.util.Log.w("MTv-Lifecycle","Unable to read player state while stopping",stateError);}if(pendingPlaybackRetry!=null){mainHandler.removeCallbacks(pendingPlaybackRetry);pendingPlaybackRetry=null;resumePlaybackNeedsPrepare=shouldResume;}resumePlaybackOnStart=shouldResume;try{savePlaybackPosition();}catch(RuntimeException saveError){android.util.Log.w("MTv-Lifecycle","Unable to save playback state during backgrounding",saveError);}try{player.pause();}catch(RuntimeException pauseError){android.util.Log.w("MTv-Lifecycle","Unable to pause player during backgrounding",pauseError);}}}
    @Override protected void onDestroy(){
        destroyed=true;catalogRequestId++;m3uLoadRequestId++;m3uCatalogLoading=false;progressiveCategoryScanGeneration++;pendingProgressiveCategorySection="";mtvPlaylistRequestId++;epgRequestId++;if(pendingSearch!=null)mainHandler.removeCallbacks(pendingSearch);
        if(webCustomView!=null)hideWebCustomView();
        for(WebView popup:new HashSet<>(webPopupViews)){try{popup.stopLoading();popup.destroy();}catch(Exception ignored){}}webPopupViews.clear();
        if(mtvWebView!=null){try{mtvWebView.stopLoading();mtvWebView.loadUrl("about:blank");mtvWebView.clearHistory();if(mtvWebView.getParent() instanceof ViewGroup)((ViewGroup)mtvWebView.getParent()).removeView(mtvWebView);mtvWebView.destroy();}catch(Exception ignored){}mtvWebView=null;}
        try{savePlaybackPosition();}catch(RuntimeException saveError){android.util.Log.w("MTv-Lifecycle","Unable to save playback state during destruction",saveError);}try{releasePlayer();}catch(RuntimeException releaseError){android.util.Log.e("MTv-Lifecycle","Player cleanup failed during destruction",releaseError);}try{io.shutdownNow();}catch(RuntimeException shutdownError){android.util.Log.w("MTv-Lifecycle","Background executor shutdown failed",shutdownError);}finally{super.onDestroy();}
    }
}
