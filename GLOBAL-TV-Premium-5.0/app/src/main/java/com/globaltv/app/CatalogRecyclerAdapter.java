package com.globaltv.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.DiffUtil;
import com.bumptech.glide.Glide;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Two-column, logo-forward catalogue cards optimized for TV remote navigation. */
final class CatalogRecyclerAdapter extends RecyclerView.Adapter<CatalogRecyclerAdapter.Holder> {
    interface EntryAction { void onEntry(MainActivity.MediaEntry entry); }
    interface FavoriteAction { boolean onToggle(MainActivity.MediaEntry entry); }
    interface FavoriteLongAction { void onLongPress(MainActivity.MediaEntry entry); }
    interface DetailProvider { String detail(MainActivity.MediaEntry entry); }
    interface FavoriteStateProvider { boolean isFavorite(MainActivity.MediaEntry entry); }

    private final Context context;
    private final EntryAction entryAction;
    private final FavoriteAction favoriteAction;
    private final FavoriteLongAction favoriteLongAction;
    private final DetailProvider detailProvider;
    private final int accent;
    private final ArrayList<MainActivity.MediaEntry> items = new ArrayList<>();
    // Un seul calcul de diff à la fois et une seule tâche en attente : évite l'accumulation
    // de rendus obsolètes lors des changements rapides de rubriques sur Android TV.
    private static final ThreadPoolExecutor DIFF_EXECUTOR=new ThreadPoolExecutor(
        1,1,30L,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(1),
        r->{Thread t=new Thread(r,"globaltv-catalog-diff");t.setPriority(Thread.NORM_PRIORITY-1);return t;},
        new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Handler mainHandler=new Handler(Looper.getMainLooper());
    private volatile int submitGeneration=0;
    private FavoriteStateProvider favoriteStateProvider;
    private RecyclerView attachedRecyclerView;

    private static final class FocusSnapshot {
        final String url;
        final int previousPosition;
        final boolean favoriteFocused;
        final boolean playlistFocused;
        FocusSnapshot(String url,int previousPosition,boolean favoriteFocused,boolean playlistFocused){
            this.url=url;this.previousPosition=previousPosition;
            this.favoriteFocused=favoriteFocused;this.playlistFocused=playlistFocused;
        }
    }

    @Override public void onAttachedToRecyclerView(RecyclerView recyclerView){
        super.onAttachedToRecyclerView(recyclerView);
        attachedRecyclerView=recyclerView;
    }

    @Override public void onDetachedFromRecyclerView(RecyclerView recyclerView){
        if(attachedRecyclerView==recyclerView)attachedRecyclerView=null;
        super.onDetachedFromRecyclerView(recyclerView);
    }

    CatalogRecyclerAdapter(Context context, int accent, EntryAction entryAction, FavoriteAction favoriteAction,
                           FavoriteLongAction favoriteLongAction, DetailProvider detailProvider) {
        this.context=context;
        this.accent=accent;
        this.entryAction=entryAction;
        this.favoriteAction=favoriteAction;
        this.favoriteLongAction=favoriteLongAction;
        this.detailProvider=detailProvider;
        setHasStableIds(true);
    }

    void submit(List<MainActivity.MediaEntry> values) {
        final ArrayList<MainActivity.MediaEntry> next=new ArrayList<>();
        if(values!=null)next.addAll(values);
        if(items.equals(next))return;
        final ArrayList<MainActivity.MediaEntry> previous=new ArrayList<>(items);
        final FocusSnapshot focusSnapshot=captureFocusedEntry();
        final int generation=++submitGeneration;
        DIFF_EXECUTOR.execute(()->{
            if(generation!=submitGeneration)return;
            DiffUtil.DiffResult diff=DiffUtil.calculateDiff(new DiffUtil.Callback(){
                @Override public int getOldListSize(){return previous.size();}
                @Override public int getNewListSize(){return next.size();}
                @Override public boolean areItemsTheSame(int oldPosition,int newPosition){
                    MainActivity.MediaEntry old=previous.get(oldPosition),fresh=next.get(newPosition);
                    if(old==fresh)return true;
                    return old!=null&&fresh!=null&&old.url!=null&&old.url.equals(fresh.url);
                }
                @Override public boolean areContentsTheSame(int oldPosition,int newPosition){
                    MainActivity.MediaEntry old=previous.get(oldPosition),fresh=next.get(newPosition);
                    if(old==fresh)return true;
                    if(old==null||fresh==null)return false;
                    return java.util.Objects.equals(old.name,fresh.name)
                        &&java.util.Objects.equals(old.logo,fresh.logo)
                        &&java.util.Objects.equals(old.group,fresh.group)
                        &&java.util.Objects.equals(old.url,fresh.url);
                }
            },false);
            mainHandler.post(()->{
                if(generation!=submitGeneration)return;
                items.clear();
                items.addAll(next);
                diff.dispatchUpdatesTo(this);
                if(focusSnapshot!=null&&!next.isEmpty())
                    restoreFocusedEntry(focusSnapshot,0);
            });
        });
    }

    @Override public long getItemId(int position) {
        MainActivity.MediaEntry entry=items.get(position);
        return entry==null||entry.url==null?position:((long)entry.url.hashCode()<<32) ^ entry.url.length();
    }

    @Override public Holder onCreateViewHolder(ViewGroup parent,int viewType) {
        LinearLayout root=new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(9),dp(9),dp(9),dp(8));
        root.setFocusable(true);
        root.setClickable(true);
        root.setBackground(background(0xFF201A13,13));
        root.setId(View.generateViewId());
        RecyclerView.LayoutParams params=new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(252));
        params.setMargins(dp(5),dp(5),dp(5),dp(5));
        root.setLayoutParams(params);

        FrameLayout artworkFrame=new FrameLayout(context);
        artworkFrame.setBackground(background(0xFF14110D,9));
        root.addView(artworkFrame,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(130)));
        ImageView artwork=new ImageView(context);
        artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
        artwork.setPadding(dp(5),dp(5),dp(5),dp(5));
        artworkFrame.addView(artwork,new FrameLayout.LayoutParams(-1,-1));

        TextView title=new TextView(context);
        title.setTextColor(Color.WHITE);
        title.setTextSize(13);
        title.setTypeface(android.graphics.Typeface.DEFAULT,android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);title.setPadding(dp(5),0,dp(5),0);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(-1,dp(34));
        titleParams.topMargin=dp(5);
        root.addView(title,titleParams);

        TextView detail=new TextView(context);
        detail.setTextColor(0xFFB8AD9D);
        detail.setTextSize(9);
        detail.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);detail.setPadding(dp(5),0,dp(5),0);
        detail.setMaxLines(2);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(detail,new LinearLayout.LayoutParams(-1,dp(22)));

        TextView favorite=new TextView(context);
        favorite.setTextColor(accent);
        favorite.setTextSize(19);
        favorite.setGravity(Gravity.CENTER);
        favorite.setFocusable(true);
        favorite.setClickable(true);
        favorite.setBackground(background(0xFF2A241B,8));
        favorite.setContentDescription("Ajouter aux favoris. Maintenir pour choisir une playlist.");
        TextView playlist=new TextView(context);
        playlist.setText("＋");
        playlist.setTextColor(0xFFFFD18A);
        playlist.setTextSize(18);
        playlist.setGravity(Gravity.CENTER);
        playlist.setFocusable(true);
        playlist.setClickable(true);
        playlist.setBackground(background(0xFF2A241B,8));
        playlist.setContentDescription("Ajouter cette chaîne à une playlist personnalisée");
        LinearLayout actions=new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams=new LinearLayout.LayoutParams(-1,dp(36));
        actionsParams.topMargin=dp(2);
        root.addView(actions,actionsParams);
        LinearLayout.LayoutParams actionButtonParams=new LinearLayout.LayoutParams(dp(42),dp(30));
        actionButtonParams.leftMargin=dp(6);
        actions.addView(favorite,actionButtonParams);
        actions.addView(playlist,new LinearLayout.LayoutParams(dp(42),dp(30)));
        root.setNextFocusDownId(favorite.getId());
        favorite.setNextFocusUpId(root.getId());
        favorite.setNextFocusRightId(playlist.getId());
        playlist.setNextFocusUpId(favorite.getId());
        return new Holder(root,artwork,title,detail,favorite,playlist);
    }

    @Override public void onBindViewHolder(Holder holder,int position) {
        MainActivity.MediaEntry entry=items.get(position);
        holder.item=entry;
        holder.root.setTag(entry==null?null:entry.url);
        holder.title.setText(entry==null||entry.name==null?"Contenu":entry.name);
        holder.detail.setText(entry==null||detailProvider==null?"":detailProvider.detail(entry));
        boolean saved=entry!=null&&favoriteStateProvider!=null&&favoriteStateProvider.isFavorite(entry);
        holder.favorite.setText(saved?"♥":"♡");
        holder.favorite.setContentDescription(saved?"Retirer des favoris":"Ajouter aux favoris. Maintenir pour choisir une playlist.");
        holder.root.setOnFocusChangeListener((v,focused)->{
            GradientDrawable bg=background(focused?0xFF2A241B:0xFF201A13,13);
            if(focused)bg.setStroke(dp(2),accent);
            v.setBackground(bg);
            v.animate().scaleX(focused?1.018f:1f).scaleY(focused?1.018f:1f).setDuration(90).start();
        });
        holder.favorite.setOnFocusChangeListener((v,focused)->{
            GradientDrawable bg=background(focused?accent:0xFF2A241B,8);
            if(focused)bg.setStroke(dp(2),Color.WHITE);
            v.setBackground(bg);
            ((TextView)v).setTextColor(focused?Color.BLACK:accent);
        });
        holder.root.setOnKeyListener((v,keyCode,event)->{
            if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            int adapterPosition=holder.getAdapterPosition();
            if(adapterPosition==RecyclerView.NO_POSITION)return false;
            if(keyCode==KeyEvent.KEYCODE_DPAD_CENTER||keyCode==KeyEvent.KEYCODE_ENTER){v.performClick();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_DOWN){holder.favorite.requestFocus();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT&&adapterPosition%2==1)return focusCardAt(holder,adapterPosition-1);
            if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT&&adapterPosition%2==0&&adapterPosition+1<items.size())return focusCardAt(holder,adapterPosition+1);
            if(keyCode==KeyEvent.KEYCODE_DPAD_UP&&adapterPosition>=2)return focusCardAt(holder,adapterPosition-2);
            return false;
        });
        holder.favorite.setOnKeyListener((v,keyCode,event)->{
            if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            int adapterPosition=holder.getAdapterPosition();
            if(adapterPosition==RecyclerView.NO_POSITION)return false;
            if(keyCode==KeyEvent.KEYCODE_DPAD_CENTER||keyCode==KeyEvent.KEYCODE_ENTER){v.performClick();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_UP){holder.root.requestFocus();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT){holder.playlist.requestFocus();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT&&adapterPosition%2==1)return focusFavoriteAt(holder,adapterPosition-1);
            if(keyCode==KeyEvent.KEYCODE_DPAD_DOWN&&adapterPosition+2<items.size())return focusFavoriteAt(holder,adapterPosition+2);
            return false;
        });
        holder.playlist.setOnFocusChangeListener((v,focused)->{
            GradientDrawable bg=background(focused?0xFFFFD18A:0xFF2A241B,8);
            if(focused)bg.setStroke(dp(2),0xFF8E5D2E);
            v.setBackground(bg);
            ((TextView)v).setTextColor(focused?Color.BLACK:0xFFFFD18A);
        });
        holder.playlist.setOnKeyListener((v,keyCode,event)->{
            if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            int adapterPosition=holder.getAdapterPosition();
            if(adapterPosition==RecyclerView.NO_POSITION)return false;
            if(keyCode==KeyEvent.KEYCODE_DPAD_CENTER||keyCode==KeyEvent.KEYCODE_ENTER){v.performClick();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_UP||keyCode==KeyEvent.KEYCODE_DPAD_LEFT){holder.favorite.requestFocus();return true;}
            if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT&&adapterPosition%2==0&&adapterPosition+1<items.size())return focusPlaylistAt(holder,adapterPosition+1);
            if(keyCode==KeyEvent.KEYCODE_DPAD_DOWN&&adapterPosition+2<items.size())return focusPlaylistAt(holder,adapterPosition+2);
            return false;
        });
        holder.root.setOnClickListener(v->{if(entryAction!=null&&entry!=null)entryAction.onEntry(entry);});
        holder.favorite.setOnClickListener(v->{
            if(favoriteAction!=null&&entry!=null){
                boolean added=favoriteAction.onToggle(entry);
                holder.favorite.setText(added?"♥":"♡");
                holder.favorite.setContentDescription(added?"Retirer des favoris":"Ajouter aux favoris. Maintenir pour choisir une playlist.");
            }
        });
        holder.favorite.setOnLongClickListener(v->{if(favoriteLongAction!=null&&entry!=null)favoriteLongAction.onLongPress(entry);return true;});
        holder.playlist.setOnClickListener(v->{if(favoriteLongAction!=null&&entry!=null)favoriteLongAction.onLongPress(entry);});
        holder.artwork.setImageDrawable(background(0xFF14110D,9));
        if(entry!=null&&entry.logo!=null&&!entry.logo.isEmpty()){
            Glide.with(holder.artwork).load(entry.logo).override(dp(160),dp(90)).fitCenter().dontAnimate()
                .placeholder(background(0xFF14110D,9)).error(background(0xFF14110D,9)).into(holder.artwork);
        } else {
            Glide.with(holder.artwork).clear(holder.artwork);
        }
    }

    private FocusSnapshot captureFocusedEntry(){
        RecyclerView recycler=attachedRecyclerView;
        if(recycler==null)return null;
        View focused=recycler.findFocus();
        if(focused==null)return null;
        View direct=focused;
        while(direct.getParent()!=recycler){
            android.view.ViewParent parent=direct.getParent();
            if(!(parent instanceof View))return null;
            direct=(View)parent;
        }
        Object tag=direct.getTag();
        if(!(tag instanceof String)||((String)tag).isEmpty())return null;
        RecyclerView.ViewHolder holder=recycler.getChildViewHolder(direct);
        int previousPosition=recycler.getChildAdapterPosition(direct);
        if(previousPosition==RecyclerView.NO_POSITION)return null;
        boolean favorite=holder instanceof Holder&&focused==((Holder)holder).favorite;
        boolean playlist=holder instanceof Holder&&focused==((Holder)holder).playlist;
        return new FocusSnapshot((String)tag,previousPosition,favorite,playlist);
    }

    private boolean containsUrl(List<MainActivity.MediaEntry> values,String url){
        if(url==null)return false;
        for(MainActivity.MediaEntry entry:values)
            if(entry!=null&&url.equals(entry.url))return true;
        return false;
    }

    private void restoreFocusedEntry(FocusSnapshot snapshot,int attempt){
        RecyclerView recycler=attachedRecyclerView;
        if(recycler==null||snapshot==null||attempt>=4)return;
        recycler.postOnAnimation(()->{
            if(attachedRecyclerView!=recycler)return;
            View rootFocus=recycler.getRootView().findFocus();
            if(rootFocus!=null&&!isDescendantOf(rootFocus,recycler))return;
            int position=-1;
            for(int i=0;i<items.size();i++){
                MainActivity.MediaEntry entry=items.get(i);
                if(entry!=null&&snapshot.url.equals(entry.url)){position=i;break;}
            }
            if(position<0&&!items.isEmpty())position=Math.min(snapshot.previousPosition,items.size()-1);
            if(position<0)return;
            RecyclerView.ViewHolder holder=recycler.findViewHolderForAdapterPosition(position);
            if(holder instanceof Holder){
                View target=snapshot.favoriteFocused?((Holder)holder).favorite:
                    snapshot.playlistFocused?((Holder)holder).playlist:holder.itemView;
                if(!target.hasFocus())target.requestFocus();
            }else{
                recycler.scrollToPosition(position);
                restoreFocusedEntry(snapshot,attempt+1);
            }
        });
    }

    private boolean isDescendantOf(View view,ViewGroup ancestor){
        android.view.ViewParent parent=view.getParent();
        while(parent instanceof View){
            if(parent==ancestor)return true;
            parent=parent.getParent();
        }
        return false;
    }

    // Conserve le focus sur les commandes Favoris lors des déplacements dans la grille 2 colonnes.
    private boolean focusFavoriteAt(Holder source,int targetPosition){
        if(targetPosition<0||targetPosition>=items.size())return false;
        android.view.ViewParent parent=source.itemView.getParent();
        if(!(parent instanceof RecyclerView))return false;
        RecyclerView recycler=(RecyclerView)parent;
        recycler.scrollToPosition(targetPosition);
        requestFavoriteFocusAfterLayout(recycler,targetPosition,0);
        return true;
    }

    private void requestFavoriteFocusAfterLayout(RecyclerView recycler,int position,int attempt){
        if(recycler==null||position<0||position>=items.size()||attempt>=4)return;
        recycler.postOnAnimation(()->{
            if(position<0||position>=items.size())return;
            RecyclerView.ViewHolder target=recycler.findViewHolderForAdapterPosition(position);
            if(target instanceof Holder){
                View favorite=((Holder)target).favorite;
                if(!favorite.hasFocus())favorite.requestFocus();
            }else{
                requestFavoriteFocusAfterLayout(recycler,position,attempt+1);
            }
        });
    }

    private boolean focusPlaylistAt(Holder source,int targetPosition){
        if(targetPosition<0||targetPosition>=items.size())return false;
        android.view.ViewParent parent=source.itemView.getParent();
        if(!(parent instanceof RecyclerView))return false;
        RecyclerView recycler=(RecyclerView)parent;
        recycler.scrollToPosition(targetPosition);
        requestPlaylistFocusAfterLayout(recycler,targetPosition,0);
        return true;
    }

    private void requestPlaylistFocusAfterLayout(RecyclerView recycler,int position,int attempt){
        if(recycler==null||position<0||position>=items.size()||attempt>=4)return;
        recycler.postOnAnimation(()->{
            if(position<0||position>=items.size())return;
            RecyclerView.ViewHolder target=recycler.findViewHolderForAdapterPosition(position);
            if(target instanceof Holder){
                View playlist=((Holder)target).playlist;
                if(!playlist.hasFocus())playlist.requestFocus();
            }else{
                requestPlaylistFocusAfterLayout(recycler,position,attempt+1);
            }
        });
    }

    private boolean focusCardAt(Holder source,int targetPosition){
        if(targetPosition<0||targetPosition>=items.size())return false;
        android.view.ViewParent parent=source.itemView.getParent();
        if(!(parent instanceof RecyclerView))return false;
        RecyclerView recycler=(RecyclerView)parent;
        recycler.scrollToPosition(targetPosition);
        requestFocusAfterLayout(recycler,targetPosition,0);
        return true;
    }

    // Le scroll peut nécessiter un cycle de layout supplémentaire sur les box Android TV.
    // Les tentatives sont bornées pour éviter toute boucle ou tâche persistante.
    private void requestFocusAfterLayout(RecyclerView recycler,int position,int attempt){
        if(recycler==null||position<0||position>=items.size()||attempt>=4)return;
        recycler.postOnAnimation(()->{
            if(position<0||position>=items.size())return;
            RecyclerView.ViewHolder target=recycler.findViewHolderForAdapterPosition(position);
            if(target instanceof Holder){
                if(!target.itemView.hasFocus())target.itemView.requestFocus();
            }else{
                requestFocusAfterLayout(recycler,position,attempt+1);
            }
        });
    }

    void setFavoriteStateProvider(FavoriteStateProvider provider){favoriteStateProvider=provider;}

    @Override public void onViewRecycled(Holder holder) {
        Glide.with(holder.artwork).clear(holder.artwork);
        holder.item=null;
        super.onViewRecycled(holder);
    }
    @Override public int getItemCount(){return items.size();}

    private int dp(float value){return (int)(value*context.getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable background(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}

    static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout root;
        final ImageView artwork;
        final TextView title,detail,favorite,playlist;
        MainActivity.MediaEntry item;
        Holder(LinearLayout root,ImageView artwork,TextView title,TextView detail,TextView favorite,TextView playlist){
            super(root);this.root=root;this.artwork=artwork;this.title=title;this.detail=detail;this.favorite=favorite;this.playlist=playlist;
        }
    }
}
