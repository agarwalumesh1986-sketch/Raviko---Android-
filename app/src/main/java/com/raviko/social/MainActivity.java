package com.raviko.social;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ClipData;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import android.view.SurfaceView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private final int blue = Color.rgb(35, 104, 210);
    private LinearLayout root, feed;
    private final ArrayList<Post> posts = new ArrayList<>();
    private Uri pendingMedia;
    private String pendingType = "";
    private boolean pendingStory = false;
    private static final int PICK_MEDIA = 701;
    private static final int RECORD_VIDEO = 702;
    private static final int PICK_PROFILE_AVATAR = 703;
    private static final int PICK_PROFILE_COVER = 704;
    private SharedPreferences prefs;
    private final ArrayList<ExoPlayer> activePlayers = new ArrayList<>();

    private static class Post {
        String body, media, type;
        boolean liked;
        Post(String body, String media, String type, boolean liked) {
            this.body = body; this.media = media; this.type = type; this.liked = liked;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("raviko_local", MODE_PRIVATE);
        loadPosts();
        if (posts.isEmpty()) {
            posts.add(new Post("Welcome to RAVIKO! Share your first post.", "", "", false));
            savePosts();
        }
        showHome();
        handleIncomingShare(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShare(intent);
    }

    private void handleIncomingShare(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        Uri shared = null;
        try {
            if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (streams != null && !streams.isEmpty()) shared = streams.get(0);
            } else {
                shared = (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM);
            }
        } catch (Exception ignored) { }
        if (shared == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            shared = intent.getClipData().getItemAt(0).getUri();
        }
        String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
        String mime = intent.getType();
        if (shared != null) {
            String resolvedMime = getContentResolver().getType(shared);
            if (resolvedMime != null && !resolvedMime.trim().isEmpty()) mime = resolvedMime;
            try {
                if (mime == null || (!mime.startsWith("video/") && !mime.startsWith("image/"))) {
                    String name = shared.getLastPathSegment();
                    mime = name != null && name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(mp4|m4v|mov|webm|3gp)$")
                            ? "video/mp4" : "image/jpeg";
                }
                pendingType = mime.startsWith("video/") ? "video" : "image";
                pendingMedia = copyMediaIntoAppStorage(shared, mime);
                composePost(sharedText == null ? "" : sharedText, pendingMedia, pendingType);
                if (Intent.ACTION_SEND_MULTIPLE.equals(action)) info("Multiple items received; the first media item was added. You can add the others separately.");
            } catch (Exception ex) {
                pendingMedia = null; pendingType = "";
                info("RAVIKO could not import this shared media: " + ex.getMessage());
                if (sharedText != null && !sharedText.trim().isEmpty()) composePost(sharedText, null, "");
            }
        } else if (sharedText != null && !sharedText.trim().isEmpty()) {
            composePost(sharedText, null, "");
        } else {
            info("Facebook did not provide a video file to RAVIKO. Try sharing the video file from your phone gallery.");
        }
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setPadding(16, 10, 16, 10);
        return t;
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private android.graphics.drawable.GradientDrawable panelShape(int color, int radius) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(radius * getResources().getDisplayMetrics().density);
        return shape;
    }
    private Button actionButton(String title, int background, int foreground) {
        Button b = new Button(this); b.setText(title); b.setTextSize(13);
        b.setAllCaps(false); b.setTextColor(foreground); b.setBackground(panelShape(background,16));
        b.setPadding(10,8,10,8); return b;
    }
    private void base(String title) {
        releasePlayers();
        root = column(); root.setBackgroundColor(Color.rgb(244,247,251));
        LinearLayout header = new LinearLayout(this); header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(18,14,18,14); header.setBackgroundColor(Color.WHITE);
        TextView brand = label("RAVIKO",25,Color.rgb(20,45,82),true);
        brand.setPadding(4,0,4,0);
        TextView subtitle = label("Connect • Share • Grow",12,Color.rgb(105,119,139),false);
        subtitle.setPadding(5,2,5,0);
        header.addView(brand); header.addView(subtitle);
        root.addView(header); setContentView(root);
    }
    private void addNav() {
        LinearLayout nav=new LinearLayout(this);
        nav.setGravity(android.view.Gravity.CENTER);
        nav.setBackgroundColor(Color.WHITE);
        nav.setElevation(dp(8));
        nav.setPadding(dp(4),dp(5),dp(4),dp(5));
        String[][] items={{"⌂","Home"},{"▣","Videos"},{"＋","Post"},{"☺","Profile"}};
        for(int i=0;i<items.length;i++){
            final int index=i;
            LinearLayout item=column();
            item.setGravity(android.view.Gravity.CENTER);
            TextView icon=centeredLabel(items[i][0],22,index==0?Color.rgb(20,157,148):Color.rgb(91,108,119),true);
            TextView text=centeredLabel(items[i][1],10,index==0?Color.rgb(24,119,242):Color.rgb(75,85,98),true);
            item.addView(icon);item.addView(text);
            item.setOnClickListener(v->{
                if(index==0) showHome();
                else if(index==1) showVideos();
                else if(index==2) composePost();
                else showProfile();
            });
            nav.addView(item,new LinearLayout.LayoutParams(0,dp(50),1));
        }
        root.addView(nav);
    }
    private int dp(float value) {
        return (int)(value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView centeredLabel(String value, int size, int color, boolean bold) {
        TextView t=label(value,size,color,bold);
        t.setGravity(android.view.Gravity.CENTER);
        return t;
    }

    private void showHome() {
        releasePlayers();
        root=column();
        root.setBackgroundColor(Color.rgb(255,255,255));
        setContentView(root);

        // RAVIKO signature header: deep ocean blue with a teal identity
        LinearLayout top=new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14),dp(9),dp(12),dp(9));
        top.setBackgroundColor(Color.rgb(13,38,58));
        TextView monogram=centeredLabel("R",19,Color.WHITE,true);
        monogram.setBackground(panelShape(Color.rgb(22,177,164),13));
        top.addView(monogram,new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout brandBlock=column();
        brandBlock.setPadding(dp(9),0,0,0);
        TextView brand=label("RAVIKO",22,Color.WHITE,true);
        brand.setIncludeFontPadding(false); brand.setPadding(0,0,0,0);
        TextView tagline=label("YOUR CIRCLE • YOUR SPACE",9,Color.rgb(164,220,216),true);
        tagline.setPadding(0,dp(3),0,0);
        brandBlock.addView(brand); brandBlock.addView(tagline);
        top.addView(brandBlock,new LinearLayout.LayoutParams(0,-2,1));
        Button create=actionButton("＋",Color.rgb(28,64,83),Color.WHITE);
        create.setTextSize(25); create.setMinWidth(dp(42)); create.setPadding(0,0,0,0);
        create.setOnClickListener(v->composePost());
        Button search=actionButton("⌕",Color.rgb(28,64,83),Color.WHITE);
        search.setTextSize(27); search.setMinWidth(dp(42)); search.setPadding(0,0,0,0);
        search.setOnClickListener(v->searchPeople());
        Button messages=actionButton("✉",Color.rgb(28,64,83),Color.WHITE);
        messages.setTextSize(19); messages.setMinWidth(dp(40)); messages.setPadding(0,0,0,0);
        messages.setOnClickListener(v->loadChats());
        LinearLayout.LayoutParams actionSpace=new LinearLayout.LayoutParams(dp(42),dp(42)); actionSpace.setMargins(dp(5),0,0,0);
        top.addView(create,actionSpace);
        LinearLayout.LayoutParams searchSpace=new LinearLayout.LayoutParams(dp(42),dp(42)); searchSpace.setMargins(dp(5),0,0,0);
        top.addView(search,searchSpace);
        LinearLayout.LayoutParams messageSpace=new LinearLayout.LayoutParams(dp(40),dp(42)); messageSpace.setMargins(dp(5),0,0,0);
        top.addView(messages,messageSpace);
        Button alerts=actionButton("♧",Color.rgb(28,64,83),Color.WHITE);
        alerts.setTextSize(19); alerts.setMinWidth(dp(40)); alerts.setPadding(0,0,0,0);
        alerts.setOnClickListener(v->loadNotifications());
        LinearLayout.LayoutParams alertSpace=new LinearLayout.LayoutParams(dp(40),dp(42)); alertSpace.setMargins(dp(5),0,0,0);
        top.addView(alerts,alertSpace);
        root.addView(top);

        // Main section navigation
        LinearLayout tabs=new LinearLayout(this);
        tabs.setGravity(android.view.Gravity.CENTER);
        tabs.setBackgroundColor(Color.WHITE);
        String[][] tabData={{"⌂","Home"},{"▷","Reels"},{"♧","People"},{"◉","More"},{"☺","Me"}};
        for(int i=0;i<tabData.length;i++){
            final int index=i;
            LinearLayout tab=column();
            tab.setGravity(android.view.Gravity.CENTER);
            TextView icon=centeredLabel(tabData[i][0],25,i==0?Color.rgb(24,119,242):Color.rgb(75,85,98),true);
            TextView caption=centeredLabel(tabData[i][1],10,i==0?Color.rgb(20,157,148):Color.rgb(91,108,119),false);
            tab.addView(icon); tab.addView(caption);
            if(i==0){ View line=new View(this);line.setBackgroundColor(Color.rgb(20,177,164));tab.addView(line,new LinearLayout.LayoutParams(-1,dp(3))); }
            tab.setOnClickListener(v->{
                if(index==0) showHome();
                else if(index==1) showVideos();
                else if(index==2) searchPeople();
                else if(index==3) loadNotifications();
                else showProfile();
            });
            tabs.addView(tab,new LinearLayout.LayoutParams(0,dp(58),1));
        }
        root.addView(tabs);
        View topDivider=new View(this);topDivider.setBackgroundColor(Color.rgb(225,228,232));
        root.addView(topDivider,new LinearLayout.LayoutParams(-1,dp(1)));

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout content=column();
        content.setBackgroundColor(Color.rgb(246,247,249));

        // Composer row
        LinearLayout composer= new LinearLayout(this);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(13),dp(12),dp(13),dp(12));
        composer.setBackgroundColor(Color.WHITE);
        TextView avatar=centeredLabel("R",18,Color.WHITE,true);
        avatar.setBackground(panelShape(Color.rgb(20,157,148),30));
        composer.addView(avatar,new LinearLayout.LayoutParams(dp(42),dp(42)));
        TextView prompt=label("Share something with your circle…",14,Color.rgb(66,82,94),false);
        prompt.setGravity(android.view.Gravity.CENTER_VERTICAL);
        prompt.setBackground(panelShape(Color.rgb(246,247,249),24));
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(0,dp(44),1);
        pp.setMargins(dp(10),0,dp(8),0);
        composer.addView(prompt,pp);
        prompt.setOnClickListener(v->composePost());
        Button photo=actionButton("▧",Color.WHITE,Color.rgb(20,157,148));
        photo.setTextSize(23); photo.setMinWidth(dp(42));
        photo.setOnClickListener(v->pickMedia("image/*"));
        composer.addView(photo);
        content.addView(composer);

        View separator=new View(this);separator.setBackgroundColor(Color.rgb(226,228,232));
        content.addView(separator,new LinearLayout.LayoutParams(-1,dp(7)));

        // Stories strip (publish a photo or video moment)
        LinearLayout storySection=column();
        storySection.setPadding(0,dp(10),0,dp(10));
        storySection.setBackgroundColor(Color.WHITE);
        TextView storyTitle=label("Your Moments · 24 hours",17,Color.rgb(20,43,59),true);
        storyTitle.setPadding(dp(14),dp(2),dp(14),dp(8));
        storySection.addView(storyTitle);
        HorizontalScrollView storyScroll=new HorizontalScrollView(this);
        storyScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout storyRow=new LinearLayout(this);
        storyRow.setPadding(dp(10),0,dp(10),0);
        LinearLayout ownStory=column();
        ownStory.setBackground(panelShape(Color.rgb(224,246,243),14));
        ownStory.setClipToOutline(true);
        TextView ownArt=centeredLabel("✦",34,Color.rgb(20,157,148),true);
        ownArt.setBackground(panelShape(Color.rgb(205,239,233),14));
        ownStory.addView(ownArt,new LinearLayout.LayoutParams(dp(112),dp(132)));
        TextView ownText=centeredLabel("Add a moment",12,Color.rgb(35,57,65),true);
        ownStory.addView(ownText,new LinearLayout.LayoutParams(dp(112),dp(38)));
        storyRow.addView(ownStory);
        LinearLayout.LayoutParams storyGap=new LinearLayout.LayoutParams(dp(112),dp(170));
        storyGap.setMargins(0,0,dp(8),0);
        ownStory.setLayoutParams(storyGap);
        ownStory.setOnClickListener(v->createStory());
        LinearLayout emptyStory=column();
        emptyStory.setGravity(android.view.Gravity.CENTER);
        emptyStory.setBackground(panelShape(Color.rgb(239,242,246),14));
        emptyStory.addView(centeredLabel("Moments from your circle",12,Color.rgb(92,112,121),true));
        LinearLayout.LayoutParams es=new LinearLayout.LayoutParams(dp(145),dp(170));
        es.setMargins(0,0,dp(8),0);
        storyRow.addView(emptyStory,es);
        storyScroll.addView(storyRow);
        storySection.addView(storyScroll);
        content.addView(storySection);

        // Real member suggestions are loaded from the RAVIKO server.
        loadPeopleSuggestions(content);

        View storyDivider=new View(this);storyDivider.setBackgroundColor(Color.rgb(225,228,232));
        LinearLayout.LayoutParams sd=new LinearLayout.LayoutParams(-1,dp(8));sd.topMargin=dp(5);
        content.addView(storyDivider,sd);

        // Feed heading and refresh
        LinearLayout feedHeader=new LinearLayout(this);
        feedHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        feedHeader.setPadding(dp(12),dp(8),dp(12),dp(4));
        TextView heading=label("Your Circle",18,Color.rgb(20,43,59),true);
        feedHeader.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button refresh=actionButton("↻ Refresh",Color.rgb(224,246,243),Color.rgb(20,125,118));
        refresh.setTextSize(12);
        refresh.setOnClickListener(v->loadOnlineFeed());
        feedHeader.addView(refresh);
        content.addView(feedHeader);

        feed=column();
        feed.setPadding(dp(8),dp(2),dp(8),dp(10));
        renderPosts();
        content.addView(feed);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }
    private void loadPeopleSuggestions(LinearLayout content) {
        LinearLayout section=column();
        section.setBackgroundColor(Color.WHITE);
        section.setPadding(0,dp(8),0,dp(10));
        LinearLayout headingRow=new LinearLayout(this);
        headingRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title=label("People you may know",17,Color.rgb(20,43,59),true);
        headingRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView seeAll=label("Find people",12,Color.rgb(20,157,148),true);
        seeAll.setOnClickListener(v->searchPeople());
        headingRow.addView(seeAll);
        section.addView(headingRow);
        HorizontalScrollView horizontal=new HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        LinearLayout cards=new LinearLayout(this);
        cards.setPadding(dp(12),dp(4),dp(12),dp(4));
        horizontal.addView(cards);
        section.addView(horizontal);
        content.addView(section);
        if(ApiClient.getToken(this).isEmpty()) {
            cards.addView(label("Sign in to discover RAVIKO members.",13,Color.GRAY,false));
            return;
        }
        ApiClient.request(this,"GET","/api/users/suggestions?limit=10",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result) {
                JSONArray rows=result.optJSONArray("items");
                if(rows==null || rows.length()==0) {
                    cards.addView(label("No new suggestions right now. Search for people to connect.",13,Color.GRAY,false));
                    return;
                }
                for(int i=0;i<rows.length();i++) {
                    JSONObject person=rows.optJSONObject(i);
                    if(person==null) continue;
                    long userId=person.optLong("id");
                    String name=person.optString("name","RAVIKO Member");
                    LinearLayout card=column();
                    card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    card.setPadding(dp(10),dp(12),dp(10),dp(10));
                    card.setBackground(panelShape(Color.rgb(247,250,251),16));
                    TextView avatar=centeredLabel(name.isEmpty()?"R":name.substring(0,1).toUpperCase(),24,Color.WHITE,true);
                    avatar.setBackground(panelShape(Color.rgb(20,157,148),40));
                    card.addView(avatar,new LinearLayout.LayoutParams(dp(58),dp(58)));
                    TextView memberName=centeredLabel(name,14,Color.rgb(25,43,55),true);
                    memberName.setMaxWidth(dp(145));
                    memberName.setMaxLines(2);
                    card.addView(memberName);
                    Button add=actionButton("＋ Add Friend",Color.rgb(20,157,148),Color.WHITE);
                    add.setOnClickListener(v->sendFriendRequest(userId));
                    card.addView(add,new LinearLayout.LayoutParams(dp(145),dp(42)));
                    TextView remove=centeredLabel("Remove",12,Color.rgb(100,112,122),false);
                    remove.setOnClickListener(v->{
                        ApiClient.request(MainActivity.this,"DELETE","/api/users/suggestions/"+userId,null,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){ cards.removeView(card); }
                            public void onError(String error){ info("Could not remove this suggestion: "+error); }
                        });
                    });
                    card.addView(remove,new LinearLayout.LayoutParams(dp(145),dp(34)));
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(dp(165),-2);
                    cp.setMargins(0,0,dp(9),0);
                    cards.addView(card,cp);
                }
            }
            public void onError(String error) {
                cards.addView(label("Suggestions are temporarily unavailable. Use Find people.",13,Color.GRAY,false));
            }
        });
    }

    private void loadOnlineFeed() {
        ApiClient.loadFeed(this,0,20,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                JSONArray items=response.optJSONArray("items");
                if(items==null || items.length()==0){ info("There are no posts in the online feed yet."); return; }
                LinearLayout list=column();
                for(int i=0;i<items.length();i++){
                    JSONObject post=items.optJSONObject(i); if(post==null) continue;
                    LinearLayout card=column(); card.setPadding(14,12,14,12); card.setBackground(panelShape(Color.WHITE,18));
                    card.addView(label(post.optString("name","RAVIKO Member"),16,blue,true));
                    card.addView(label(post.optString("body",""),16,Color.BLACK,false));
                    String mediaId=post.optString("mediaId","");
                    String mediaType=post.optString("mediaType","");
                    if(!mediaId.isEmpty()) {
                        TextView loading=label("Loading media…",13,Color.DKGRAY,false);
                        card.addView(loading);
                        ApiClient.downloadMedia(MainActivity.this,mediaId,new ApiClient.MediaFileCallback(){
                            public void onSuccess(java.io.File file){
                                if(isFinishing()||isDestroyed()) return;
                                card.removeView(loading);
                                if(mediaType.startsWith("video/")){
                                    android.widget.FrameLayout videoContainer=new android.widget.FrameLayout(MainActivity.this);
                                    videoContainer.setBackgroundColor(Color.BLACK);
                                    ImageView poster=new ImageView(MainActivity.this);
                                    poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                    Bitmap preview=extractVideoFrame(file);
                                    if(preview!=null) poster.setImageBitmap(preview);
                                    VideoView video=new VideoView(MainActivity.this);
                                    video.setVideoPath(file.getAbsolutePath());
                                    video.setBackgroundColor(Color.BLACK);
                                    video.setOnPreparedListener(mp->{ mp.setLooping(false); mp.setVideoScalingMode(android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING); sizeVideoToAspect(video,videoContainer,mp); });
                                    videoContainer.addView(video,new android.widget.FrameLayout.LayoutParams(-1,-1,android.view.Gravity.CENTER));
                                    videoContainer.addView(poster,new android.widget.FrameLayout.LayoutParams(-1,-1));
                                    TextView play=centeredLabel("▶",34,Color.WHITE,true);
                                    play.setBackground(panelShape(0xCC000000,50));
                                    android.widget.FrameLayout.LayoutParams playParams=new android.widget.FrameLayout.LayoutParams(dp(84),dp(84),android.view.Gravity.CENTER);
                                    videoContainer.addView(play,playParams);
                                    play.bringToFront();
                                    video.setOnErrorListener((mp,what,extra)->{ info("This video format could not be played in RAVIKO."); return true; });
                                    final String[] watchSession={""};
                                    final Handler watchHandler=new Handler(Looper.getMainLooper());
                                    final Runnable[] heartbeat={null};
                                    final Runnable stopWatch=()->{
                                        watchHandler.removeCallbacks(heartbeat[0]);
                                        if(!watchSession[0].isEmpty()){
                                            JSONObject stopBody=new JSONObject();
                                            try{stopBody.put("sessionId",watchSession[0]);}catch(Exception ignored){}
                                            ApiClient.request(MainActivity.this,"POST","/api/posts/"+post.optLong("id")+"/watch/stop",stopBody,true,new ApiClient.Callback(){
                                                public void onSuccess(JSONObject result){ }
                                                public void onError(String error){ }
                                            });
                                            watchSession[0]="";
                                        }
                                    };
                                    heartbeat[0]=()->{
                                        if(watchSession[0].isEmpty()||!video.isPlaying())return;
                                        JSONObject beatBody=new JSONObject();
                                        try{beatBody.put("sessionId",watchSession[0]);}catch(Exception ignored){}
                                        ApiClient.request(MainActivity.this,"POST","/api/posts/"+post.optLong("id")+"/watch/heartbeat",beatBody,true,new ApiClient.Callback(){
                                            public void onSuccess(JSONObject result){if(video.isPlaying()&&!watchSession[0].isEmpty())watchHandler.postDelayed(heartbeat[0],10000);}
                                            public void onError(String error){ }
                                        });
                                    };
                                    video.setOnCompletionListener(mp->{stopWatch.run();play.setText("▶");play.setVisibility(View.VISIBLE);poster.setVisibility(View.VISIBLE);});
                                    play.setOnClickListener(v->{
                                        if(video.isPlaying()){
                                            video.pause();stopWatch.run();play.setText("▶");play.setVisibility(View.VISIBLE);poster.setVisibility(View.VISIBLE);
                                        } else {
                                            ApiClient.request(MainActivity.this,"POST","/api/posts/"+post.optLong("id")+"/view",new JSONObject(),true,new ApiClient.Callback(){
                                                public void onSuccess(JSONObject result){ }
                                                public void onError(String error){ }
                                            });
                                            ApiClient.request(MainActivity.this,"POST","/api/posts/"+post.optLong("id")+"/watch/start",new JSONObject(),true,new ApiClient.Callback(){
                                                public void onSuccess(JSONObject result){
                                                    watchSession[0]=result.optString("sessionId","");
                                                    if(video.isPlaying()&&!watchSession[0].isEmpty())watchHandler.postDelayed(heartbeat[0],10000);
                                                }
                                                public void onError(String error){ }
                                            });
                                            video.start();play.setVisibility(View.GONE);poster.setVisibility(View.GONE);
                                        }
                                    });
                                    videoContainer.setOnClickListener(v->{if(video.isPlaying()){video.pause();stopWatch.run();play.setVisibility(View.VISIBLE);}else{play.performClick();}});
                                    card.addView(videoContainer,new LinearLayout.LayoutParams(-1,dp(360)));
                                } else {
                                    ImageView image=new ImageView(MainActivity.this);
                                    Bitmap bitmap=BitmapFactory.decodeFile(file.getAbsolutePath());
                                    if(bitmap!=null) image.setImageBitmap(bitmap);
                                    ApiClient.request(MainActivity.this,"POST","/api/posts/"+post.optLong("id")+"/view",new JSONObject(),true,new ApiClient.Callback(){
                                        public void onSuccess(JSONObject result){ }
                                        public void onError(String error){ }
                                    });
                                    image.setAdjustViewBounds(true);
                                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                                    card.addView(image,new LinearLayout.LayoutParams(-1,480));
                                }
                            }
                            public void onError(String error){if(!isFinishing()&&!isDestroyed()) loading.setText("Media unavailable: "+error);}
                        });
                    }
                    TextView counts=label("♥ "+post.optInt("likeCount",0)+"   ·   Comments "+post.optInt("commentCount",0)+"   ·   Views "+post.optInt("viewsCount",0),13,Color.DKGRAY,false);
                    card.addView(counts);
                    LinearLayout primaryActions=new LinearLayout(MainActivity.this);
                    Button like=actionButton("♥ Like",Color.rgb(224,246,243),Color.rgb(20,125,118));
                    like.setOnClickListener(v->onlineLike(post.optLong("id"),counts));
                    Button comment=actionButton("Comment",Color.rgb(224,246,243),Color.rgb(20,125,118));
                    comment.setOnClickListener(v->onlineComments(post.optLong("id")));
                    Button share=actionButton("Share",Color.rgb(224,246,243),Color.rgb(20,125,118));
                    share.setOnClickListener(v->{
                        String shareText=post.optString("body","")+"\n\nShared from RAVIKO";
                        Intent send=new Intent(Intent.ACTION_SEND); send.setType("text/plain"); send.putExtra(Intent.EXTRA_TEXT,shareText);
                        startActivity(Intent.createChooser(send,"Share post"));
                    });
                    Button save=actionButton("☆ Save",Color.rgb(224,246,243),Color.rgb(20,125,118));
                    save.setOnClickListener(v->{
                        SharedPreferences saved=getSharedPreferences("raviko_saved_posts",MODE_PRIVATE);
                        java.util.Set<String> ids=new java.util.HashSet<>(saved.getStringSet("ids",new java.util.HashSet<>()));
                        String key=String.valueOf(post.optLong("id"));
                        boolean wasSaved=ids.contains(key);
                        if(wasSaved) ids.remove(key); else ids.add(key);
                        saved.edit().putStringSet("ids",ids).apply();
                        save.setText(wasSaved?"☆ Save":"★ Saved");
                        info(wasSaved?"Post removed from your saved list.":"Post saved on this device.");
                    });
                    primaryActions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(share,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(save,new LinearLayout.LayoutParams(0,-2,1));
                    card.addView(primaryActions);
                    LinearLayout secondaryActions=new LinearLayout(MainActivity.this);
                    Button report=actionButton("Report",Color.rgb(247,247,247),Color.DKGRAY);
                    Button block=actionButton("Block Author",Color.rgb(255,239,239),Color.rgb(150,55,55));
                    long postOwnerId=post.optLong("userId");
                    String postOwnerName=post.optString("name","RAVIKO Member");
                    report.setOnClickListener(v->reportOnlinePost(post.optLong("id")));
                    block.setOnClickListener(v->blockPerson(postOwnerId,postOwnerName));
                    secondaryActions.addView(report,new LinearLayout.LayoutParams(0,-2,1));
                    secondaryActions.addView(block,new LinearLayout.LayoutParams(0,-2,1));
                    if(post.optBoolean("isOwner",false)){
                        Button edit=actionButton("Edit",Color.rgb(247,247,247),Color.DKGRAY);
                        Button delete=actionButton("Delete",Color.rgb(255,239,239),Color.rgb(160,45,45));
                        edit.setOnClickListener(v->editOnlinePost(post.optLong("id"),post.optString("body","")));
                        delete.setOnClickListener(v->deleteOnlinePost(post.optLong("id")));
                        secondaryActions.addView(edit,new LinearLayout.LayoutParams(0,-2,1));
                        secondaryActions.addView(delete,new LinearLayout.LayoutParams(0,-2,1));
                    }
                    card.addView(secondaryActions);
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
                    cp.setMargins(10,6,10,6); list.addView(card,cp);
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(list);
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO News Feed").setView(scroll)
                    .setPositiveButton("Close",null).show();
            }
            public void onError(String message){ info("Could not load online feed: "+message); }
        });
    }

    private void editOnlinePost(long postId,String currentBody) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to edit posts."); return; }
        EditText body=new EditText(this); body.setHint("Post text"); body.setMinLines(2); body.setText(currentBody);
        new AlertDialog.Builder(this).setTitle("Edit Your Posts").setView(body)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                String value=body.getText().toString().trim();
                if(value.isEmpty()){ info("Posts cannot be empty."); return; }
                JSONObject payload=new JSONObject();
                try{payload.put("body",value);}catch(Exception ignored){}
                ApiClient.request(this,"PATCH","/api/posts/"+postId,payload,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Posts updated."); loadOnlineFeed(); }
                    public void onError(String error){ info("Could not update posts: "+error); }
                });
            }).show();
    }

    private void deleteOnlinePost(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to delete posts."); return; }
        new AlertDialog.Builder(this).setTitle("Delete your posts?")
            .setMessage("You can only delete your own posts. This action cannot be undone.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->
                ApiClient.request(this,"DELETE","/api/posts/"+postId,null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Posts deleted."); loadOnlineFeed(); }
                    public void onError(String error){ info("Could not delete posts: "+error); }
                })).show();
    }

    private void reportOnlinePost(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to report posts."); return; }
        EditText reason=new EditText(this); reason.setHint("Enter a reason for the report");
        new AlertDialog.Builder(this).setTitle("Report Post").setView(reason)
            .setNegativeButton("Cancel",null).setPositiveButton("Send",(d,w)->{
                String value=reason.getText().toString().trim();
                if(value.isEmpty()){ info("Please enter a reason for the report."); return; }
                JSONObject body=new JSONObject();
                try{body.put("reason",value);}catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/posts/"+postId+"/report",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Your report has been submitted for moderation."); }
                    public void onError(String error){ info("Could not submit report: "+error); }
                });
            }).show();
    }

    private void onlineLike(long postId, TextView counts) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to like posts."); return; }
        ApiClient.request(this,"POST","/api/posts/"+postId+"/like",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                counts.setText("♥ "+result.optInt("likeCount",0)+"   ·   Like updated");
            }
            public void onError(String message){ info("Could not update like: "+message); }
        });
    }

    private void onlineComments(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view or add comments."); return; }
        ApiClient.request(this,"GET","/api/posts/"+postId+"/comments?page=0&size=30",null,false,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                StringBuilder text=new StringBuilder();
                if(rows!=null) for(int i=0;i<rows.length();i++){
                    JSONObject c=rows.optJSONObject(i); if(c!=null) text.append(c.optString("name","Member")).append(": ").append(c.optString("body","")).append("\n\n");
                }
                showCommentComposer(postId,text.toString());
            }
            public void onError(String message){ info("Could not load comments: "+message); }
        });
    }

    private void showCommentComposer(long postId,String existing) {
        LinearLayout panel=column();
        TextView comments=label(existing.isEmpty()?"No comments yet.":existing,14,Color.DKGRAY,false);
        ScrollView scroll=new ScrollView(this); scroll.addView(comments);
        EditText input=new EditText(this); input.setHint("Write a comment");
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); panel.addView(input);
        new AlertDialog.Builder(this).setTitle("Comments").setView(panel)
            .setNegativeButton("Close",null).setPositiveButton("Send",(d,w)->{
                String body=input.getText().toString().trim();
                if(body.isEmpty()) return;
                JSONObject data=new JSONObject();
                try{data.put("body",body);}catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/posts/"+postId+"/comments",data,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Your comment was posted."); }
                    public void onError(String message){ info("Could not send comment: "+message); }
                });
            }).show();
    }

    private Uri copyMediaIntoAppStorage(Uri source, String type) throws IOException {
        if(source==null) throw new IOException("No media selected");
        File folder=new File(getFilesDir(),"raviko_media");
        if(!folder.exists()&&!folder.mkdirs()) throw new IOException("Cannot create media folder");
        String extension=type!=null&&type.startsWith("video/")?".mp4":".jpg";
        File target=new File(folder,"media_"+System.currentTimeMillis()+extension);
        try(InputStream in=getContentResolver().openInputStream(source);
            OutputStream out=new FileOutputStream(target)) {
            if(in==null) throw new IOException("Cannot read selected media");
            byte[] buffer=new byte[8192]; int count; long total=0;
            while((count=in.read(buffer))!=-1) {
                total+=count;
                if(total>250L*1024L*1024L) throw new IOException("Media file is larger than 250 MB");
                out.write(buffer,0,count);
            }
            out.flush();
        } catch(Exception ex) {
            target.delete();
            if(ex instanceof IOException) throw (IOException)ex;
            throw new IOException("Could not copy selected media",ex);
        }
        return Uri.fromFile(target);
    }

    private Bitmap getVideoThumbnail(Uri uri) {
        if(uri==null) return null;
        android.media.MediaMetadataRetriever retriever=new android.media.MediaMetadataRetriever();
        try {
            if("file".equalsIgnoreCase(uri.getScheme())) retriever.setDataSource(uri.getPath());
            else retriever.setDataSource(this,uri);
            Bitmap frame=retriever.getFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if(frame==null) frame=retriever.getFrameAtTime(1000000,android.media.MediaMetadataRetriever.OPTION_CLOSEST);
            return frame;
        } catch(Exception ex) {
            android.util.Log.e("RAVIKO","Video thumbnail extraction failed",ex);
            return null;
        } finally {
            try { retriever.release(); } catch(Exception ignored) {}
        }
    }

    private void releasePlayers() {
        for (ExoPlayer player : activePlayers) {
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
        }
        activePlayers.clear();
    }

    private ExoPlayer createVideoPlayer(Uri uri, android.widget.FrameLayout parent, boolean autoPlay) {
        ExoPlayer player = null;
        try {
            if (uri == null || uri.toString().trim().isEmpty()) {
                throw new IllegalArgumentException("Video address is empty");
            }
            // Use Media3's supported PlayerView instead of attaching a raw TextureView.
            PlayerView playerView = new PlayerView(this);
            playerView.setUseController(true);
            playerView.setControllerAutoShow(true);
            playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
            playerView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            parent.addView(playerView, new android.widget.FrameLayout.LayoutParams(-1, -1));

            player = new ExoPlayer.Builder(this).build();
            activePlayers.add(player);
            playerView.setPlayer(player);
            player.setMediaItem(MediaItem.fromUri(uri));
            player.addListener(new Player.Listener() {
                @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                    android.util.Log.e("RAVIKO", "Media3 playback error: " + uri, error);
                    Toast.makeText(MainActivity.this,
                        "Video playback error: " + error.getErrorCodeName(), Toast.LENGTH_LONG).show();
                }
            });
            player.prepare();
            if (autoPlay) player.play();
            return player;
        } catch (Exception ex) {
            android.util.Log.e("RAVIKO", "Could not create video player for " + uri, ex);
            if (player != null) {
                activePlayers.remove(player);
                try { player.release(); } catch (Exception ignored) {}
            }
            parent.removeAllViews();
            parent.setBackgroundColor(Color.BLACK);
            String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            TextView error = centeredLabel("Unable to open video: " + detail, 13, Color.WHITE, false);
            parent.addView(error, new android.widget.FrameLayout.LayoutParams(-1, -1));
            return null;
        }
    }

    @Override protected void onPause() {
        for (ExoPlayer player : activePlayers) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        releasePlayers();
        super.onDestroy();
    }

    private Bitmap extractVideoFrame(java.io.File file) {
        android.media.MediaMetadataRetriever retriever=new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            Bitmap frame=retriever.getFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if(frame==null) frame=retriever.getFrameAtTime(500000,android.media.MediaMetadataRetriever.OPTION_CLOSEST);
            return frame;
        } catch(Exception ex) {
            android.util.Log.e("RAVIKO","Could not extract video preview",ex);
            return null;
        } finally { try { retriever.release(); } catch(Exception ignored) {} }
    }

    private void sizeVideoToAspect(VideoView video, android.widget.FrameLayout container,
                                   android.media.MediaPlayer mp) {
        int vw=mp.getVideoWidth(), vh=mp.getVideoHeight();
        if(vw<=0||vh<=0) return;
        container.post(() -> {
            int available=container.getWidth();
            if(available<=0) available=getResources().getDisplayMetrics().widthPixels-dp(52);
            int target=Math.max(dp(180),Math.min(dp(520),(int)((float)available*vh/vw)));
            android.view.ViewGroup.LayoutParams box=container.getLayoutParams();
            if(box!=null){box.height=target;container.setLayoutParams(box);}
            android.widget.FrameLayout.LayoutParams videoParams=
                new android.widget.FrameLayout.LayoutParams(-1,-1,android.view.Gravity.CENTER);
            video.setLayoutParams(videoParams);
            video.requestLayout();
        });
    }

    private void renderPosts() {
        feed.removeAllViews();
        if(posts.isEmpty()) {
            LinearLayout empty=column(); empty.setPadding(22,28,22,28);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setBackground(panelShape(Color.WHITE,18));
            empty.addView(label("No posts yet",17,Color.rgb(35,55,80),true));
            empty.addView(label("Share your first post to get started.",13,Color.GRAY,false));
            feed.addView(empty); return;
        }
        for (Post post : posts) {
            LinearLayout card = column(); card.setBackground(panelShape(Color.WHITE,18)); card.setPadding(12,10,12,10);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1,-2);
            cp.setMargins(0,7,0,9);
            LinearLayout author=new LinearLayout(this); author.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView avatar=label("R",16,Color.WHITE,true); avatar.setGravity(android.view.Gravity.CENTER);
            avatar.setBackground(panelShape(Color.rgb(30,91,151),28));
            author.addView(avatar,new LinearLayout.LayoutParams(42,42));
            LinearLayout identity=column(); identity.setPadding(9,0,0,0);
            identity.addView(label("RAVIKO Member",14,Color.rgb(28,48,72),true));
            identity.addView(label("Saved on this device",11,Color.rgb(125,137,151),false));
            author.addView(identity); card.addView(author);
            if (post.body != null && !post.body.isEmpty()) {
                TextView body=label(post.body,16,Color.rgb(35,45,58),false);
                body.setPadding(3,12,3,12); card.addView(body);
            }
            if (post.media != null && !post.media.isEmpty()) {
                Uri mediaUri = Uri.parse(post.media);
                if ("video".equals(post.type)) {
                    android.widget.FrameLayout videoFrame=new android.widget.FrameLayout(this);
                    videoFrame.setBackgroundColor(Color.BLACK);
                    int videoHeight=dp(260);
                    videoFrame.setLayoutParams(new LinearLayout.LayoutParams(-1,videoHeight));
                    createVideoPlayer(mediaUri,videoFrame,false);
                    card.addView(videoFrame);
                } else {
                    ImageView image = new ImageView(this);
                    image.setImageURI(mediaUri); image.setAdjustViewBounds(true);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    card.addView(image, new LinearLayout.LayoutParams(-1, 420));
                }
            }
            View divider=new View(this); divider.setBackgroundColor(Color.rgb(235,239,244));
            LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(-1,1); dp.topMargin=8; dp.bottomMargin=5; card.addView(divider,dp);
            LinearLayout actions = new LinearLayout(this);
            Button like = actionButton(post.liked ? "♥ Liked" : "♡ Like",Color.WHITE,post.liked?Color.rgb(205,55,85):Color.rgb(70,85,105));
            like.setOnClickListener(v -> { post.liked = !post.liked; like.setText(post.liked ? "♥ Liked" : "♡ Like"); savePosts(); });
            Button comment = actionButton("◯ Comment",Color.WHITE,Color.rgb(70,85,105));
            comment.setOnClickListener(v -> info("Comments will be available when an online server is connected."));
            Button share = actionButton("↗ Share",Color.WHITE,Color.rgb(70,85,105));
            share.setOnClickListener(v -> {
                if ("video".equals(post.type) && post.media != null && !post.media.isEmpty()) {
                    shareVideo(Uri.parse(post.media), post.body);
                } else {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, (post.body == null ? "RAVIKO post" : post.body) + "\nRAVIKO");
                    startActivity(Intent.createChooser(send, "Share Post"));
                }
            });
            actions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
            actions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
            actions.addView(share,new LinearLayout.LayoutParams(0,-2,1));
            card.addView(actions); feed.addView(card,cp);
        }
    }
    private void composePost() { composePost("", null, ""); }

    private void composePost(String initialText, Uri initialMedia, String initialType) {
        pendingMedia = initialMedia;
        pendingType = initialType == null ? "" : initialType;
        EditText input = new EditText(this); input.setHint("What would you like to share?");
        input.setText(initialText == null ? "" : initialText);
        input.setMinLines(2);
        if (initialMedia != null) info("Shared " + pendingType + " received. Add a caption and publish.");
        LinearLayout panel = column(); panel.addView(input);
        Button photo = new Button(this); photo.setText("Choose Photo from Gallery");
        photo.setOnClickListener(v -> pickMedia("image/*"));
        Button video = new Button(this); video.setText("Choose Video from Gallery");
        video.setOnClickListener(v -> pickMedia("video/*"));
        Button record = new Button(this); record.setText("Record Video with Camera");
        record.setOnClickListener(v -> recordVideo());
        panel.addView(photo); panel.addView(video); panel.addView(record);
        new AlertDialog.Builder(this).setTitle("Create Post").setView(panel)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Publish Post",(d,w)->{
                String body=input.getText().toString().trim();
                if (body.isEmpty() && pendingMedia == null) { info("Add text, a photo, or a video to your post."); return; }
                if (!ApiClient.getToken(this).isEmpty() && pendingMedia != null) {
                    Uri mediaToUpload = pendingMedia;
                    String localType = pendingType;
                    ApiClient.uploadMedia(this,mediaToUpload,new ApiClient.Callback(){
                        public void onSuccess(JSONObject uploaded){
                            String mediaId=uploaded.optString("id","");
                            String publishedBody=body;
                            ApiClient.createTextPost(MainActivity.this,publishedBody,mediaId,new ApiClient.Callback(){
                                public void onSuccess(JSONObject result){
                                    posts.add(0,new Post(body,mediaToUpload.toString(),localType,false)); savePosts(); showHome();
                                    info("Media uploaded and post published.");
                                }
                                public void onError(String error){ info("Media uploaded, but the post was not published: "+error+" | Media ID: "+mediaId); }
                            });
                        }
                        public void onError(String error){ info("Could not upload media: "+error+"\nThe file will remain saved on this device."); }
                    });
                } else if (!ApiClient.getToken(this).isEmpty()) {
                    ApiClient.createTextPost(this,body,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ posts.add(0,new Post(body,"","",false)); savePosts(); showHome(); info("Post published online."); }
                        public void onError(String message){ info("Could not publish post online: "+message+"\nThe post will be saved in the local demo."); posts.add(0,new Post(body,"","",false)); savePosts(); showHome(); }
                    });
                } else {
                    posts.add(0,new Post(body,pendingMedia==null?"":pendingMedia.toString(),pendingType,false));
                    savePosts(); showHome();
                    if(pendingMedia!=null) info("Media is saved on this device. Log in and connect to a server to upload it online.");
                }
            }).show();
    }
    private void pickMedia(String mime) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(mime); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent,PICK_MEDIA);
    }
    private void recordVideo() {
        Intent intent = new Intent(android.provider.MediaStore.ACTION_VIDEO_CAPTURE);
        if (intent.resolveActivity(getPackageManager()) != null) startActivityForResult(intent, RECORD_VIDEO);
        else info("No video recording app is available on this phone.");
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if (requestCode == PICK_MEDIA && (resultCode != RESULT_OK || data == null)) { if(pendingStory) pendingStory=false; return; }
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == PICK_PROFILE_AVATAR || requestCode == PICK_PROFILE_COVER) {
            Uri chosen=data.getData();
            if(chosen==null){info("Could not read selected profile photo.");return;}
            final boolean avatar=requestCode==PICK_PROFILE_AVATAR;
            ApiClient.uploadMedia(this,chosen,new ApiClient.Callback(){
                public void onSuccess(JSONObject uploaded){
                    String path=uploaded.optString("url","");
                    String full=ApiClient.getBaseUrl(MainActivity.this)+path;
                    JSONObject patch=new JSONObject();
                    try{patch.put(avatar?"avatarUrl":"coverUrl",full);}catch(Exception ignored){}
                    ApiClient.request(MainActivity.this,"PATCH","/api/profile",patch,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){info(avatar?"Profile photo updated.":"Cover photo updated.");loadOnlineProfile();}
                        public void onError(String error){info("Photo uploaded, but profile update failed: "+error);}
                    });
                }
                public void onError(String error){info("Could not upload profile photo: "+error);}
            });
            return;
        }
        if (requestCode == PICK_MEDIA || requestCode == RECORD_VIDEO) {
            Uri selected=data.getData();
            if(selected==null) { info("The selected media could not be opened."); return; }
            String mime=requestCode==RECORD_VIDEO?"video/mp4":getContentResolver().getType(selected);
            if(pendingStory && (mime==null||(!mime.startsWith("image/")&&!mime.startsWith("video/")))){pendingStory=false;info("Choose an image or video file for your Story.");return;}
            pendingType=(mime!=null&&mime.startsWith("video/"))?"video":"image";
            try {
                pendingMedia=copyMediaIntoAppStorage(selected,mime);
                if(pendingStory){pendingStory=false;publishStory(pendingMedia);return;}
                info(pendingType.equals("video") ? "Video copied safely into RAVIKO. You can now publish it." : "Photo copied safely into RAVIKO. You can now publish it.");
            } catch(Exception ex) {
                pendingMedia=null;
                info("Could not import media: "+ex.getMessage());
            }
        }
    }
    private void savePosts() {
        JSONArray array = new JSONArray();
        try {
            for (Post p : posts) {
                JSONObject o = new JSONObject();
                o.put("body", p.body); o.put("media", p.media); o.put("type", p.type); o.put("liked", p.liked);
                array.put(o);
            }
            prefs.edit().putString("posts", array.toString()).apply();
        } catch (Exception ignored) { }
    }
    private void loadPosts() {
        String raw = prefs.getString("posts", "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i=0; i<array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                posts.add(new Post(o.optString("body"), o.optString("media"), o.optString("type"), o.optBoolean("liked")));
            }
        } catch (Exception ignored) { posts.clear(); }
    }
    private void showVideos() {
        if(!ApiClient.getToken(this).isEmpty() && !ApiClient.getBaseUrl(this).isEmpty()){ loadReels(); return; }
        base("RAVIKO Videos");
        root.addView(label("Video Feed",20,blue,true));
        Button create=new Button(this); create.setText("＋ Videos Posts Create");
        create.setOnClickListener(v->composePost()); root.addView(create);
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=column();
        int count=0;
        for(Post post:posts){
            if(!"video".equals(post.type)||post.media==null||post.media.isEmpty()) continue;
            count++;
            LinearLayout card=column(); card.setBackgroundColor(Color.WHITE);
            card.addView(label("RAVIKO Member · Saved on this device",13,Color.DKGRAY,true));
            if(post.body!=null&&!post.body.isEmpty()) card.addView(label(post.body,15,Color.BLACK,false));
            android.widget.FrameLayout videoBox=new android.widget.FrameLayout(this);
            videoBox.setBackgroundColor(Color.BLACK);
            createVideoPlayer(Uri.parse(post.media),videoBox,false);
            card.addView(videoBox,new LinearLayout.LayoutParams(-1,dp(260)));
            Button share=new Button(this); share.setText("Share Video on WhatsApp");
            share.setOnClickListener(v->shareVideo(Uri.parse(post.media),post.body));
            card.addView(share);
            list.addView(card,new LinearLayout.LayoutParams(-1,-2));
            View gap=new View(this); list.addView(gap,new LinearLayout.LayoutParams(1,10));
        }
        if(count==0) list.addView(label("No local videos yet. Choose a video from your gallery or record one to create a post.",15,Color.DKGRAY,false));
        scroll.addView(list); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); addNav();
    }
    private void addProfileAction(LinearLayout list,String title,String detail,Runnable action) {
        LinearLayout card=column(); card.setPadding(14,10,14,10);
        card.setBackground(panelShape(Color.WHITE,16));
        TextView heading=label(title,15,Color.rgb(25,48,76),true);
        heading.setPadding(2,2,2,0);
        TextView description=label(detail,12,Color.rgb(105,119,139),false);
        description.setPadding(2,1,2,5);
        card.addView(heading); card.addView(description);
        card.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.setMargins(0,5,0,5); list.addView(card,params);
    }

    private void showProfile() {
        base("My Profile");
        ScrollView scroll=new ScrollView(this);
        LinearLayout content=column(); content.setPadding(14,14,14,14);
        LinearLayout hero=column(); hero.setPadding(18,18,18,18);
        hero.setBackground(panelShape(Color.rgb(20,55,98),22));
        TextView avatar=label("R",30,Color.rgb(20,55,98),true);
        avatar.setGravity(android.view.Gravity.CENTER);
        avatar.setBackground(panelShape(Color.WHITE,40));
        LinearLayout.LayoutParams avatarSize=new LinearLayout.LayoutParams(76,76);
        avatarSize.bottomMargin=10; hero.addView(avatar,avatarSize);
        hero.addView(label("Your RAVIKO Space",20,Color.WHITE,true));
        hero.addView(label("Build your identity, connect with people, and grow your community.",13,Color.rgb(224,235,248),false));
        content.addView(hero);
        TextView section=label("Account & Profile",18,Color.rgb(25,45,70),true);
        section.setPadding(3,14,3,5); content.addView(section);
        LinearLayout actions=column();
        addProfileAction(actions,"Log In / Create Account",ApiClient.getToken(this).isEmpty()?"Join RAVIKO":"Log Out",()->{
            if(ApiClient.getToken(this).isEmpty()) accountDialog();
            else new AlertDialog.Builder(this).setMessage("Are you sure you want to log out of RAVIKO?")
                .setNegativeButton("No",null).setPositiveButton("Yes",(d,w)->
                    ApiClient.request(this,"POST","/api/auth/logout",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ApiClient.clearToken(MainActivity.this);info("You have been logged out.");showProfile();}
                        public void onError(String message){ApiClient.clearToken(MainActivity.this);info("Logged out on this device. Server message: "+message);showProfile();}
                    })).show();
        });
        addProfileAction(actions,"Online Profile","View photo, bio, and followers",()->loadOnlineProfile());
        addProfileAction(actions,"Edit Profile","Update your name and bio",()->editOnlineProfile());
        addProfileAction(actions,"Find People & Follow","Connect with new people",()->searchPeople());
        addProfileAction(actions,"My Chats & Messages","Open private conversations",()->loadChats());
        addProfileAction(actions,"New Group Chat","Create your group",()->createGroupChatDialog());
        addProfileAction(actions,"Friend Requests","View Incoming Requests",()->loadFriendRequests());
        addProfileAction(actions,"Blocked Members","View or unblock blocked members",()->loadBlockedMembers());
        addProfileAction(actions,"Notifications","See updates about new activity",()->loadNotifications());
        addProfileAction(actions,"Creator Professional Dashboard","View followers, posts, and monetization status",()->creatorDashboard());
        addProfileAction(actions,"Admin Monetization Panel","View creator eligibility, payout totals, and campaign drafts",()->adminMonetizationPanel());
        addProfileAction(actions,"Server Settings","Configure and test your online connection",()->serverSettings());
        addProfileAction(actions,"Clear Demo Posts","Delete only local posts saved on this device",()->new AlertDialog.Builder(this)
            .setMessage("Do you want to delete all local demo posts?")
            .setNegativeButton("No",null).setPositiveButton("Yes",(d,w)->{posts.clear();savePosts();showHome();}).show());
        content.addView(actions);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
    }

    private void adminMonetizationPanel() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in with the configured administrator account."); return; }
        ApiClient.request(this,"GET","/api/admin/monetization/overview",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject overview){
                LinearLayout panel=column(); panel.setPadding(14,12,14,12);
                panel.addView(label("RAVIKO Admin • Monetization",19,Color.rgb(20,55,98),true));
                panel.addView(label("Creators: "+overview.optInt("creators",0)+"  |  Eligible: "+overview.optInt("eligibleCreators",0),15,Color.DKGRAY,true));
                panel.addView(label("Pending creator payouts: ₹"+(overview.optLong("pendingCreatorPayoutMinor",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label("Paid creator payouts: ₹"+(overview.optLong("paidCreatorPayoutMinor",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label("Campaign drafts: "+overview.optInt("campaigns",0),14,Color.DKGRAY,false));
                panel.addView(label("Draft campaign budgets: ₹"+(overview.optLong("campaignBudgetMinor",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label(overview.optString("note","Campaign budgets are not revenue."),12,Color.rgb(130,80,30),false));
                Button creators=actionButton("View Creator Accounts",Color.rgb(25,91,155),Color.WHITE);
                creators.setOnClickListener(v->loadAdminCreators());
                panel.addView(creators);
                Button campaign=actionButton("Create Advertiser Campaign Draft",Color.rgb(25,91,155),Color.WHITE);
                campaign.setOnClickListener(v->createAdminCampaignDialog());
                panel.addView(campaign);
                Button campaignList=actionButton("View Campaign Drafts",Color.rgb(235,241,248),Color.rgb(25,65,105));
                campaignList.setOnClickListener(v->loadAdminCampaigns());
                panel.addView(campaignList);
                Button payouts=actionButton("Review Approved Payout Queue",Color.rgb(25,91,155),Color.WHITE);
                payouts.setOnClickListener(v->loadAdminPayoutQueue());
                panel.addView(payouts);
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Admin Monetization").setView(scroll).setPositiveButton("Close",null).show();
            }
            public void onError(String error){ info("Admin panel unavailable: "+error+" (server admin email must be configured)."); }
        });
    }

    private void loadAdminCreators() {
        ApiClient.request(this,"GET","/api/admin/monetization/creators",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject data){
                org.json.JSONArray items=data.optJSONArray("items");
                if(items==null || items.length()==0){ info("No creator accounts found."); return; }
                LinearLayout panel=column(); panel.setPadding(14,10,14,10);
                for(int i=0;i<items.length();i++){
                    JSONObject creator=items.optJSONObject(i); if(creator==null) continue;
                    String name=creator.optString("name","Creator");
                    String status=creator.optString("monetizationStatus","under_review");
                    panel.addView(label(name+"  •  ID "+creator.optLong("creatorId"),15,Color.rgb(25,48,76),true));
                    panel.addView(label(creator.optString("email",""),12,Color.DKGRAY,false));
                    panel.addView(label("Status: "+status.replace('_',' ')+" | Pending ₹"+(creator.optLong("pendingMinor",0)/100.0)+" | Paid ₹"+(creator.optLong("paidMinor",0)/100.0),13,Color.DKGRAY,false));
                    Button change=actionButton("Change Monetization Status",Color.rgb(235,241,248),Color.rgb(25,65,105));
                    long creatorId=creator.optLong("creatorId",0);
                    change.setOnClickListener(v->{
                        String[] choices={"under_review","eligible","restricted","not_eligible"};
                        new AlertDialog.Builder(MainActivity.this).setTitle("Set creator status")
                            .setItems(choices,(dialog,which)->{
                                try {
                                    JSONObject body=new JSONObject(); body.put("status",choices[which]);
                                    ApiClient.request(MainActivity.this,"PATCH","/api/admin/monetization/creators/"+creatorId+"/status",body,true,new ApiClient.Callback(){
                                        public void onSuccess(JSONObject result){ info("Creator status updated."); loadAdminCreators(); }
                                        public void onError(String error){ info("Status update failed: "+error); }
                                    });
                                } catch(Exception e){ info("Could not prepare status update."); }
                            }).show();
                    });
                    panel.addView(change);
                    Button earning=actionButton("Record Approved Creator Earning",Color.rgb(235,241,248),Color.rgb(25,65,105));
                    earning.setOnClickListener(v->recordAdminEarningDialog(creatorId));
                    panel.addView(earning);
                    panel.addView(new android.view.View(MainActivity.this){{
                        setBackgroundColor(Color.rgb(225,230,236));
                    }},new LinearLayout.LayoutParams(-1,1));
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Creator Accounts").setView(scroll).setPositiveButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load creators: "+error); }
        });
    }




    private void loadAdminCampaigns() {
        ApiClient.request(this,"GET","/api/admin/monetization/campaigns",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject data){
                JSONArray items=data.optJSONArray("items");
                if(items==null || items.length()==0){ info("No advertiser campaign drafts saved."); return; }
                LinearLayout panel=column(); panel.setPadding(14,10,14,10);
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.optJSONObject(i); if(item==null) continue;
                    panel.addView(label(item.optString("name","Campaign"),15,Color.rgb(25,48,76),true));
                    panel.addView(label(item.optString("advertiser","")+" • "+item.optString("placement","")+" • "+item.optString("status","draft"),13,Color.DKGRAY,false));
                    panel.addView(label("Draft budget: ₹"+(item.optLong("budgetMinor",0)/100.0),13,Color.DKGRAY,false));
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Advertiser Campaign Drafts").setView(scroll).setPositiveButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load campaign drafts: "+error); }
        });
    }

    private void loadAdminPayoutQueue() {
        ApiClient.request(this,"GET","/api/admin/monetization/payouts",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject data){
                JSONArray items=data.optJSONArray("items");
                if(items==null || items.length()==0){ info("No approved payouts are waiting."); return; }
                LinearLayout panel=column(); panel.setPadding(14,10,14,10);
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.optJSONObject(i); if(item==null) continue;
                    long ledgerId=item.optLong("ledgerId",0);
                    panel.addView(label(item.optString("creatorName","Creator")+" • Ledger #"+ledgerId,15,Color.rgb(25,48,76),true));
                    panel.addView(label("₹"+(item.optLong("amountMinor",0)/100.0)+" • "+item.optString("sourceType","")+" • "+item.optString("status",""),13,Color.DKGRAY,false));
                    Button paid=actionButton("Mark Paid After Bank Transfer",Color.rgb(235,241,248),Color.rgb(25,65,105));
                    paid.setOnClickListener(v->{
                        EditText ref=new EditText(MainActivity.this); ref.setHint("Bank transfer / payout reference");
                        new AlertDialog.Builder(MainActivity.this).setTitle("Confirm External Payment").setMessage("Only continue after the money has actually been transferred.")
                            .setView(ref).setNegativeButton("Cancel",null).setPositiveButton("Confirm",(d,w)->{
                                try {
                                    JSONObject body=new JSONObject(); body.put("payoutReference",ref.getText().toString().trim());
                                    ApiClient.request(MainActivity.this,"POST","/api/admin/monetization/payouts/"+ledgerId+"/mark-paid",body,true,new ApiClient.Callback(){
                                        public void onSuccess(JSONObject result){ info("Payout marked paid with reference."); loadAdminPayoutQueue(); }
                                        public void onError(String error){ info("Payout update failed: "+error); }
                                    });
                                } catch(Exception e){ info("Could not prepare payout reference."); }
                            }).show();
                    });
                    panel.addView(paid);
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Approved Payout Queue").setView(scroll).setPositiveButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load payout queue: "+error); }
        });
    }

    private void createAdminCampaignDialog() {
        LinearLayout form=column(); form.setPadding(12,8,12,8);
        EditText name=new EditText(this); name.setHint("Campaign name");
        EditText advertiser=new EditText(this); advertiser.setHint("Advertiser / business");
        EditText placement=new EditText(this); placement.setHint("Placement: feed, video, reels, story");
        EditText budget=new EditText(this); budget.setHint("Budget in INR (e.g. 5000)"); budget.setInputType(8194);
        form.addView(name); form.addView(advertiser); form.addView(placement); form.addView(budget);
        new AlertDialog.Builder(this).setTitle("New Campaign Draft").setView(form)
            .setNegativeButton("Cancel",null).setPositiveButton("Save Draft",(d,w)->{
                try {
                    double rupees=Double.parseDouble(budget.getText().toString().trim());
                    if(rupees<=0) throw new IllegalArgumentException();
                    JSONObject body=new JSONObject();
                    body.put("name",name.getText().toString().trim());
                    body.put("advertiser",advertiser.getText().toString().trim());
                    body.put("placement",placement.getText().toString().trim().toLowerCase());
                    body.put("budgetMinor",Math.round(rupees*100));
                    ApiClient.request(this,"POST","/api/admin/monetization/campaigns",body,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ info("Campaign draft saved. It is not an active advertisement."); adminMonetizationPanel(); }
                        public void onError(String error){ info("Campaign draft failed: "+error); }
                    });
                } catch(Exception e){ info("Enter a valid positive budget and complete campaign details."); }
            }).show();
    }

    private void recordAdminEarningDialog(long creatorId) {
        LinearLayout form=column(); form.setPadding(12,8,12,8);
        EditText amount=new EditText(this); amount.setHint("Amount in INR");
        amount.setInputType(8194);
        EditText source=new EditText(this); source.setHint("Source: content, gift, subscription, brand_deal, adjustment");
        EditText reference=new EditText(this); reference.setHint("Reference (optional)");
        form.addView(amount); form.addView(source); form.addView(reference);
        new AlertDialog.Builder(this).setTitle("Record Creator Earning").setView(form)
            .setMessage("Only record an amount supported by verified revenue or an approved adjustment.")
            .setNegativeButton("Cancel",null).setPositiveButton("Save Approved Entry",(d,w)->{
                try {
                    double rupees=Double.parseDouble(amount.getText().toString().trim());
                    if(rupees<=0) throw new IllegalArgumentException();
                    JSONObject body=new JSONObject();
                    body.put("creatorId",creatorId);
                    body.put("amountMinor",Math.round(rupees*100));
                    body.put("sourceType",source.getText().toString().trim().toLowerCase());
                    body.put("reference",reference.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/admin/monetization/earnings",body,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ info("Approved earning entry recorded."); loadAdminCreators(); }
                        public void onError(String error){ info("Earning entry failed: "+error); }
                    });
                } catch(Exception e){ info("Enter a valid positive amount and source type."); }
            }).show();
    }

    private void creatorDashboard() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view the Creator Dashboard."); return; }
        ApiClient.request(this,"GET","/api/creator/dashboard",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject data){
                JSONObject metrics=data.optJSONObject("metrics");
                JSONObject earnings=data.optJSONObject("earnings");
                if(metrics==null) metrics=new JSONObject();
                if(earnings==null) earnings=new JSONObject();
                LinearLayout panel=column(); panel.setPadding(14,12,14,12);
                LinearLayout hero=column(); hero.setPadding(16,14,16,14);
                hero.setBackground(panelShape(Color.rgb(20,55,98),18));
                hero.addView(label("RAVIKO Creator Studio",19,Color.WHITE,true));
                hero.addView(label("Your profile and content progress",13,Color.rgb(220,233,248),false));
                panel.addView(hero);
                panel.addView(label("Your Statistics",17,Color.rgb(25,48,76),true));
                String[][] values={
                    {"Posts",String.valueOf(metrics.optInt("posts",0))},
                    {"Followers",String.valueOf(metrics.optInt("followers",0))},
                    {"Following",String.valueOf(metrics.optInt("following",0))},
                    {"Likes Received",String.valueOf(metrics.optInt("likesReceived",0))},
                    {"Total Unique Views",String.valueOf(metrics.optInt("uniqueViews",0))},
                    {"Comments Received",String.valueOf(metrics.optInt("commentsReceived",0))}
                };
                for(String[] pair:values){
                    LinearLayout line=new LinearLayout(MainActivity.this);
                    line.setPadding(12,9,12,9); line.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    line.setBackground(panelShape(Color.WHITE,12));
                    line.addView(label(pair[0],14,Color.DKGRAY,false),new LinearLayout.LayoutParams(0,-2,1));
                    line.addView(label(pair[1],16,blue,true));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=5; panel.addView(line,lp);
                }
                panel.addView(label("Monetization Status",17,Color.rgb(25,48,76),true));
                panel.addView(label("Not Started",15,Color.rgb(150,85,25),true));
                panel.addView(label("Earnings from views, Stars, and payouts are not available on RAVIKO yet. No estimated or fictional earnings are shown.",13,Color.DKGRAY,false));
                panel.addView(label("Amount Paid: ₹"+(earnings.optLong("paidMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label("Pending Amount: ₹"+(earnings.optLong("pendingMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                if(!data.optBoolean("creatorMode",false)){
                    Button enable=actionButton("Enable Creator Mode",Color.rgb(25,91,155),Color.WHITE);
                    enable.setOnClickListener(v->{
                        enable.setEnabled(false);
                        ApiClient.request(MainActivity.this,"POST","/api/creator/enable",new JSONObject(),true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){ info("Creator Mode enabled."); creatorDashboard(); }
                            public void onError(String error){ enable.setEnabled(true); info("Could not enable Creator Mode: "+error); }
                        });
                    });
                    panel.addView(enable);
                } else {
                    panel.addView(label("Creator Mode is enabled",13,Color.rgb(35,120,75),true));
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Creator Dashboard")
                    .setView(scroll).setPositiveButton("Close",null).show();
            }
            public void onError(String error){ info("Could not open Creator Dashboard: "+error); }
        });
    }

    private void loadOnlineProfile() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view your profile."); return; }
        ApiClient.request(this,"GET","/api/profile",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject p){
                LinearLayout panel=column();
                String coverUrl=p.optString("coverUrl","");
                String avatarUrl=p.optString("avatarUrl","");
                if(!coverUrl.isEmpty()){
                    ImageView cover=new ImageView(MainActivity.this);
                    cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    panel.addView(cover,new LinearLayout.LayoutParams(-1,180));
                    loadRemoteImage(cover,coverUrl);
                }
                if(!avatarUrl.isEmpty()){
                    ImageView avatar=new ImageView(MainActivity.this);
                    avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(150,150);
                    size.gravity=android.view.Gravity.CENTER_HORIZONTAL;
                    panel.addView(avatar,size); loadRemoteImage(avatar,avatarUrl);
                }
                panel.addView(label("Name: "+p.optString("name",""),17,Color.BLACK,true));
                panel.addView(label("Email: "+p.optString("email",""),14,Color.DKGRAY,false));
                panel.addView(label("Bio: "+p.optString("bio",""),15,Color.DKGRAY,false));
                panel.addView(label("Followers: "+p.optInt("followersCount",0)+"   ·   Following: "+p.optInt("followingCount",0)+"   ·   Posts: "+p.optInt("postsCount",0),14,Color.DKGRAY,false));
                new AlertDialog.Builder(MainActivity.this).setTitle("My Online Profile")
                    .setView(panel).setPositiveButton("OK",null).show();
            }
            public void onError(String error){ info("Could not load profile: "+error); }
        });
    }

    private void loadRemoteImage(ImageView target,String imageUrl) {
        if(imageUrl==null || !imageUrl.startsWith("https://")) return;
        new Thread(()->{
            HttpURLConnection connection=null;
            try{
                connection=(HttpURLConnection)new URL(imageUrl).openConnection();
                connection.setConnectTimeout(7000); connection.setReadTimeout(7000);
                connection.setInstanceFollowRedirects(true);
                connection.connect();
                if(connection.getResponseCode()==200){
                    Bitmap bitmap=BitmapFactory.decodeStream(connection.getInputStream());
                    if(bitmap!=null) runOnUiThread(()->target.setImageBitmap(bitmap));
                }
            }catch(Exception ignored){}
            finally{if(connection!=null) connection.disconnect();}
        }).start();
    }

    private void pickProfileImage(int requestCode) {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent,requestCode);
    }

    private void editOnlineProfile() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to edit your profile."); return; }
        ApiClient.request(this,"GET","/api/profile",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject p){
                LinearLayout panel=column();
                EditText name=new EditText(MainActivity.this); name.setSingleLine(true);
                name.setHint("Your Name"); name.setText(p.optString("name",""));
                EditText bio=new EditText(MainActivity.this); bio.setHint("Write about yourself (up to 500 characters)");
                bio.setMinLines(2); bio.setText(p.optString("bio",""));
                EditText avatar=new EditText(MainActivity.this); avatar.setSingleLine(true);
                avatar.setHint("Profile Photo URL"); avatar.setText(p.optString("avatarUrl",""));
                Button chooseAvatar=actionButton("Choose Profile Photo from Phone",Color.rgb(225,238,250),Color.rgb(25,75,130));
                chooseAvatar.setOnClickListener(v->pickProfileImage(PICK_PROFILE_AVATAR));
                Spinner visibility=new Spinner(MainActivity.this);
                String[] visibilityOptions={"Public","Followers Only","Private"};
                ArrayAdapter<String> visibilityAdapter=new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_item,visibilityOptions);
                visibilityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); visibility.setAdapter(visibilityAdapter);
                String currentVisibility=p.optString("visibility","public"); visibility.setSelection("private".equals(currentVisibility)?2:("followers".equals(currentVisibility)?1:0));
                EditText cover=new EditText(MainActivity.this); cover.setSingleLine(true);
                cover.setHint("Cover Photo URL"); cover.setText(p.optString("coverUrl",""));
                Button chooseCover=actionButton("Choose Cover Photo from Phone",Color.rgb(225,238,250),Color.rgb(25,75,130));
                chooseCover.setOnClickListener(v->pickProfileImage(PICK_PROFILE_COVER));
                panel.addView(name); panel.addView(bio); panel.addView(avatar); panel.addView(chooseAvatar); panel.addView(cover); panel.addView(chooseCover);
                panel.addView(label("Who can see your profile?",14,Color.DKGRAY,true)); panel.addView(visibility);
                new AlertDialog.Builder(MainActivity.this).setTitle("Edit Profile")
                    .setView(panel).setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                        JSONObject body=new JSONObject();
                        try{
                            body.put("name",name.getText().toString().trim());
                            body.put("bio",bio.getText().toString().trim());
                            body.put("avatarUrl",avatar.getText().toString().trim());
                            body.put("coverUrl",cover.getText().toString().trim());
                            body.put("visibility",visibility.getSelectedItemPosition()==2?"private":(visibility.getSelectedItemPosition()==1?"followers":"public"));
                        } catch(Exception ignored){}
                        ApiClient.request(MainActivity.this,"PATCH","/api/profile",body,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){ info("Your profile information and photo links have been updated."); }
                            public void onError(String error){ info("Could not update profile: "+error); }
                        });
                    }).show();
            }
            public void onError(String error){ info("Could not open profile: "+error); }
        });
    }

    private void searchPeople() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to find people."); return; }
        EditText query=new EditText(this); query.setSingleLine(true); query.setHint("Enter at least 2 characters of a name or email");
        new AlertDialog.Builder(this).setTitle("Find People on RAVIKO").setView(query)
            .setNegativeButton("Close",null).setPositiveButton("Search",(d,w)->{
                String q=query.getText().toString().trim();
                if(q.length()<2){ info("Enter at least 2 characters."); return; }
                try {
                    String encoded=java.net.URLEncoder.encode(q,"UTF-8");
                    ApiClient.request(this,"GET","/api/users/search?q="+encoded+"&limit=20",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){
                            JSONArray rows=result.optJSONArray("items");
                            if(rows==null||rows.length()==0){ info("No members found."); return; }
                            ArrayList<JSONObject> users=new ArrayList<>();
                            ArrayList<String> names=new ArrayList<>();
                            for(int i=0;i<rows.length();i++){
                                JSONObject u=rows.optJSONObject(i);
                                if(u!=null){ users.add(u); names.add(u.optString("name","RAVIKO Member")+"  ·  ID "+u.optLong("id")); }
                            }
                            new AlertDialog.Builder(MainActivity.this).setTitle("Select a Member")
                                .setItems(names.toArray(new String[0]),(dialog,index)->showPersonActions(users.get(index))).setNegativeButton("Close",null).show();
                        }
                        public void onError(String error){ info("Search failed: "+error); }
                    });
                } catch(Exception e){ info("Could not prepare search query."); }
            }).show();
    }

    private void showPersonActions(JSONObject person) {
        long id=person.optLong("id");
        String name=person.optString("name","Member");
        new AlertDialog.Builder(this).setTitle(name)
            .setItems(new String[]{"Follow","Friend Request Send","Send Message","Block This Member"},(d,which)->{
                if(which==0) followPerson(id); else if(which==1) sendFriendRequest(id);
                else if(which==2) startDirectChat(id,name); else blockPerson(id,name);
            }).setNegativeButton("Close",null).show();
    }

    private void followPerson(long id) {
        ApiClient.request(this,"POST","/api/users/"+id+"/follow",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("You are now following this member."); }
            public void onError(String error){ info("Could not follow member: "+error); }
        });
    }

    private void sendFriendRequest(long id) {
        ApiClient.request(this,"POST","/api/users/"+id+"/friend-request",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("Friend request sent."); }
            public void onError(String error){ info("Could not send friend request: "+error); }
        });
    }

    private void loadFriendRequests() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view friend requests."); return; }
        ApiClient.request(this,"GET","/api/users/friend-requests",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("There are no pending friend requests."); return; }
                ArrayList<JSONObject> requests=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject item=rows.optJSONObject(i);
                    if(item!=null){ requests.add(item); names.add(item.optString("senderName","Member")+"  ·  Request #"+item.optLong("id")); }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Friend Requests")
                    .setItems(names.toArray(new String[0]),(d,index)->respondFriendRequest(requests.get(index)))
                    .setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load friend requests: "+error); }
        });
    }

    private void respondFriendRequest(JSONObject request) {
        long id=request.optLong("id");
        String name=request.optString("senderName","Member");
        new AlertDialog.Builder(this).setTitle(name+"’s request")
            .setItems(new String[]{"Accept","Decline"},(d,which)->{
                String action=which==0?"accept":"decline";
                ApiClient.request(this,"POST","/api/users/friend-requests/"+id+"/"+action,null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info(which==0?"Friend request accepted.":"Friend request declined."); }
                    public void onError(String error){ info("Action failed: "+error); }
                });
            }).setNegativeButton("Close",null).show();
    }

    private void createGroupChatDialog() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to create a group."); return; }
        LinearLayout panel=column();
        EditText title=new EditText(this); title.setHint("Group Name");
        EditText query=new EditText(this); query.setSingleLine(true); query.setHint("Search members by name");
        TextView selectedLabel=label("Selected members: none",13,Color.rgb(70,85,100),false);
        ArrayList<Long> selectedIds=new ArrayList<>();
        Button find=actionButton("Search & Select Members",Color.rgb(225,238,250),Color.rgb(25,75,130));
        find.setOnClickListener(v->{
            String q=query.getText().toString().trim();
            if(q.length()<2){ info("Enter at least 2 letters to search members."); return; }
            try{
                String encoded=java.net.URLEncoder.encode(q,"UTF-8");
                ApiClient.request(this,"GET","/api/users/search?q="+encoded+"&limit=20",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        JSONArray rows=result.optJSONArray("items");
                        if(rows==null||rows.length()==0){ info("No members found."); return; }
                        ArrayList<JSONObject> people=new ArrayList<>();
                        ArrayList<String> names=new ArrayList<>();
                        boolean[] checked=new boolean[rows.length()];
                        for(int i=0;i<rows.length();i++){
                            JSONObject person=rows.optJSONObject(i); if(person==null) continue;
                            people.add(person); long id=person.optLong("id");
                            names.add(person.optString("name","RAVIKO Member")+"  ·  ID "+id);
                            checked[i]=selectedIds.contains(id);
                        }
                        new AlertDialog.Builder(MainActivity.this).setTitle("Choose group members")
                            .setMultiChoiceItems(names.toArray(new String[0]),checked,(dlg,which,isChecked)->{
                                long id=people.get(which).optLong("id");
                                if(isChecked){ if(!selectedIds.contains(id)) selectedIds.add(id); }
                                else selectedIds.remove(id);
                            }).setPositiveButton("Done",(dlg,w)->selectedLabel.setText("Selected members: "+selectedIds.size()))
                            .setNegativeButton("Cancel",null).show();
                    }
                    public void onError(String error){ info("Member search failed: "+error); }
                });
            }catch(Exception e){ info("Could not search members."); }
        });
        panel.addView(title); panel.addView(query); panel.addView(find); panel.addView(selectedLabel);
        new AlertDialog.Builder(this).setTitle("New Group Chat").setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Create",(d,w)->{
                if(selectedIds.size()<2){ info("Select at least two other members."); return; }
                try{
                    JSONArray members=new JSONArray(); for(Long id:selectedIds) members.put(id);
                    JSONObject payload=new JSONObject(); payload.put("memberIds",members); payload.put("title",title.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/chats",payload,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ info("Group chat created."); openChat(result.optLong("id"),result.optString("title","RAVIKO Group"),true); }
                        public void onError(String error){ info("Could not create group: "+error); }
                    });
                }catch(Exception e){ info("Could not create group."); }
            }).show();
    }
    private void loadBlockedMembers() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view blocked members."); return; }
        ApiClient.request(this,"GET","/api/users/blocked",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("You have not blocked any members."); return; }
                ArrayList<JSONObject> members=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject member=rows.optJSONObject(i);
                    if(member!=null){
                        members.add(member);
                        names.add(member.optString("name","RAVIKO Member")+"  ·  ID "+member.optLong("id"));
                    }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Blocked Members")
                    .setItems(names.toArray(new String[0]),(dialog,index)->{
                        JSONObject selected=members.get(index);
                        long id=selected.optLong("id");
                        String name=selected.optString("name","RAVIKO Member");
                        new AlertDialog.Builder(MainActivity.this).setTitle(name)
                            .setMessage("Do you want to unblock this member?")
                            .setNegativeButton("Cancel",null)
                            .setPositiveButton("Unblock",(d,w)->
                                ApiClient.request(MainActivity.this,"DELETE","/api/users/"+id+"/block",null,true,new ApiClient.Callback(){
                                    public void onSuccess(JSONObject response){ info("Member unblocked."); loadBlockedMembers(); }
                                    public void onError(String error){ info("Could not unblock member: "+error); }
                                })).show();
                    }).setPositiveButton("Refresh",(dialog,which)->loadBlockedMembers())
                    .setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load blocked members: "+error); }
        });
    }

    private void blockPerson(long id,String name) {
        new AlertDialog.Builder(this).setTitle(name+"? Block this member")
            .setMessage("Blocking this member will prevent them from following you and will remove mutual follows and friend requests.")
            .setNegativeButton("Cancel",null).setPositiveButton("Block",(d,w)->
                ApiClient.request(this,"POST","/api/users/"+id+"/block",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Member blocked."); }
                    public void onError(String error){ info("Could not block member: "+error); }
                })).show();
    }

    private void startDirectChat(long userId,String name) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to send messages."); return; }
        JSONObject body=new JSONObject();
        try { JSONArray members=new JSONArray(); members.put(userId); body.put("memberIds",members); }
        catch(Exception ignored){}
        ApiClient.request(this,"POST","/api/chats",body,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                long chatId=result.optLong("id");
                if(chatId>0) openChat(chatId,name); else info("Could not open chat.");
            }
            public void onError(String error){ info("Could not start chat: "+error); }
        });
    }

    private void loadChats() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view chats."); return; }
        ApiClient.request(this,"GET","/api/chats",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("No chats yet. Find a member and send a message."); return; }
                ArrayList<JSONObject> chats=new ArrayList<>();
                ArrayList<String> titles=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject chat=rows.optJSONObject(i);
                    if(chat!=null){
                        chats.add(chat);
                        String title=chat.optString("title","");
                        if(title.isEmpty()) title="Chat #"+chat.optLong("id");
                        String last=chat.optString("lastMessage","");
                        titles.add(title+(last.isEmpty()?"":"\n"+last));
                    }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Your Chats")
                    .setItems(titles.toArray(new String[0]),(d,index)->{
                        JSONObject selected=chats.get(index);
                        openChat(selected.optLong("id"),selected.optString("title","RAVIKO Chat"),"group".equals(selected.optString("type","")));
                    }).setPositiveButton("Refresh", (d,w)->loadChats()).setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load chats: "+error); }
        });
    }

    private void openChat(long chatId,String title) { openChat(chatId,title,false); }
    private void openChat(long chatId,String title,boolean group) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/messages?limit=50",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                showChatComposer(chatId,title,rows==null?new JSONArray():rows,group);
            }
            public void onError(String error){ info("Could not load messages: "+error); }
        });
    }

    private void showChatComposer(long chatId,String title,JSONArray rows) { showChatComposer(chatId,title,rows,false); }
    private void showChatComposer(long chatId,String title,JSONArray rows,boolean group) {
        final JSONArray[] currentRows={rows};
        LinearLayout panel=column();
        panel.setPadding(dp(12),dp(10),dp(12),dp(10));
        panel.setBackgroundColor(Color.rgb(241,245,249));
        LinearLayout heading=column();
        heading.setPadding(dp(14),dp(12),dp(14),dp(12));
        heading.setBackground(panelShape(Color.rgb(20,55,98),16));
        TextView headingTitle=label(title,17,Color.WHITE,true);
        heading.addView(headingTitle);
        TextView countLabel=label(currentRows[0].length()+" messages · Auto refresh on",12,Color.rgb(220,233,248),false);
        heading.addView(countLabel);
        panel.addView(heading);
        if(group){
            Button manage=actionButton("Group Members & Settings",Color.rgb(225,238,250),Color.rgb(25,75,130));
            manage.setOnClickListener(v->manageGroup(chatId,title));
            panel.addView(manage);
        }
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout messageList=column();
        messageList.setPadding(dp(4),dp(8),dp(4),dp(8));
        scroll.addView(messageList);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,0,1);
        sp.topMargin=dp(8); sp.bottomMargin=dp(8);
        panel.addView(scroll,sp);
        Runnable renderMessages = () -> {
            messageList.removeAllViews();
            JSONArray visibleRows=currentRows[0];
            if(visibleRows==null || visibleRows.length()==0){
                TextView empty=label("Start this conversation.\nSend your first message.",14,Color.rgb(90,105,120),false);
                empty.setGravity(android.view.Gravity.CENTER);
                empty.setPadding(dp(16),dp(30),dp(16),dp(30));
                messageList.addView(empty);
            } else {
                for(int i=visibleRows.length()-1;i>=0;i--){
                    JSONObject message=visibleRows.optJSONObject(i); if(message==null) continue;
                    LinearLayout bubble=column();
                    bubble.setPadding(dp(12),dp(9),dp(12),dp(9));
                    bubble.setBackground(panelShape(i%2==0?Color.WHITE:Color.rgb(229,241,250),14));
                    TextView sender=label(message.optString("senderName","RAVIKO Member"),12,Color.rgb(20,105,145),true);
                    sender.setPadding(0,0,0,dp(3));
                    TextView body=label(message.optString("body",""),15,Color.rgb(35,48,62),false);
                    body.setPadding(0,0,0,dp(3));
                    bubble.addView(sender); bubble.addView(body);
                    if(!message.optString("createdAt","").isEmpty()) bubble.addView(label(message.optString("createdAt",""),10,Color.rgb(115,128,140),false));
                    LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,-2);
                    bp.setMargins(dp(3),dp(4),dp(28),dp(4));
                    messageList.addView(bubble,bp);
                }
            }
            countLabel.setText((currentRows[0]==null?0:currentRows[0].length())+" messages · Auto refresh on");
        };
        renderMessages.run();
        LinearLayout composer=new LinearLayout(this);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(5),dp(5),dp(5),dp(5));
        composer.setBackground(panelShape(Color.WHITE,24));
        EditText input=new EditText(this);
        input.setHint("Write a message…"); input.setMinLines(1); input.setMaxLines(4); input.setTextSize(15);
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        Button send=actionButton("Send  ➤",Color.rgb(25,91,155),Color.WHITE);
        composer.addView(send); panel.addView(composer);
        final AlertDialog dialog=new AlertDialog.Builder(this).setTitle("RAVIKO Chat")
            .setView(panel).setNegativeButton("Close",null)
            .setNeutralButton("↻ Refresh",(d,w)->openChat(chatId,title)).create();
        final Handler refreshHandler=new Handler(Looper.getMainLooper());
        final Runnable[] refreshTask=new Runnable[1];
        refreshTask[0]=()->{
            if(!dialog.isShowing()) return;
            ApiClient.request(MainActivity.this,"GET","/api/chats/"+chatId+"/messages?limit=50",null,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject result){
                    JSONArray latest=result.optJSONArray("items");
                    if(latest!=null && latest.length()>0){
                        long oldNewest=rows.length()==0?0:rows.optJSONObject(0).optLong("id",0);
                        long newNewest=latest.optJSONObject(0)==null?oldNewest:latest.optJSONObject(0).optLong("id",oldNewest);
                        if(newNewest>oldNewest){
                            currentRows[0]=latest;
                            renderMessages.run();
                            scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                        }
                    }
                }
                public void onError(String error) { /* Keep the chat open; next cycle retries. */ }
            });
            refreshHandler.postDelayed(refreshTask[0],5000);
        };
        dialog.setOnDismissListener(d->refreshHandler.removeCallbacks(refreshTask[0]));
        send.setOnClickListener(v->{
            String body=input.getText().toString().trim(); if(body.isEmpty()) return;
            send.setEnabled(false);
            JSONObject payload=new JSONObject(); try{payload.put("body",body);}catch(Exception ignored){}
            ApiClient.request(this,"POST","/api/chats/"+chatId+"/messages",payload,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject result){ dialog.dismiss(); openChat(chatId,title,group); }
                public void onError(String error){ send.setEnabled(true); info("Could not send message: "+error); }
            });
        });
        dialog.show();
        refreshHandler.postDelayed(refreshTask[0],5000);
    }

    private void manageGroup(long chatId,String currentTitle) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/members",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray members=result.optJSONArray("items");
                boolean isCreator=false;
                if(members!=null) for(int i=0;i<members.length();i++){
                    JSONObject member=members.optJSONObject(i);
                    if(member!=null && member.optBoolean("isMe",false)){ isCreator=member.optBoolean("isCreator",false); break; }
                }
                final boolean creator=isCreator;
                ArrayList<String> options=new ArrayList<>();
                options.add("View members"); options.add("Add members"); options.add("Rename group");
                if(!creator) options.add("Leave group");
                new AlertDialog.Builder(MainActivity.this).setTitle("Group settings")
                    .setItems(options.toArray(new String[0]),(d,which)->{
                        if(which==0) showGroupMembers(chatId,currentTitle);
                        else if(which==1) addGroupMembers(chatId,currentTitle);
                        else if(which==2) renameGroup(chatId,currentTitle);
                        else new AlertDialog.Builder(MainActivity.this).setMessage("Do you want to leave this group?")
                            .setNegativeButton("Cancel",null).setPositiveButton("Leave",(x,w)->
                                ApiClient.request(MainActivity.this,"DELETE","/api/chats/"+chatId+"/members/me",null,true,new ApiClient.Callback(){
                                    public void onSuccess(JSONObject r){info("You left the group.");loadChats();}
                                    public void onError(String e){info("Could not leave group: "+e);}
                                })).show();
                    }).show();
            }
            public void onError(String error){info("Could not load group settings: "+error);}
        });
    }
    private void showGroupMembers(long chatId,String title) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/members",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                StringBuilder text=new StringBuilder();
                if(rows!=null) for(int i=0;i<rows.length();i++){
                    JSONObject m=rows.optJSONObject(i); if(m!=null) text.append(m.optString("name","Member"))
                        .append(m.optBoolean("isCreator",false)?" (Creator)":"").append("\n");
                }
                info(text.length()==0?"Member list unavailable.":text.toString());
            }
            public void onError(String error){info("Could not load group members: "+error);}
        });
    }
    private void addGroupMembers(long chatId,String title) {
        EditText query=new EditText(this); query.setHint("Search by member name");
        new AlertDialog.Builder(this).setTitle("Add group members").setView(query)
            .setNegativeButton("Close",null).setPositiveButton("Search",(d,w)->{
                String q=query.getText().toString().trim();
                if(q.length()<2){info("Enter at least two letters.");return;}
                try{
                    String encoded=java.net.URLEncoder.encode(q,"UTF-8");
                    ApiClient.request(this,"GET","/api/users/search?q="+encoded+"&limit=30",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){
                            JSONArray rows=result.optJSONArray("items");
                            if(rows==null||rows.length()==0){info("No members found.");return;}
                            ArrayList<JSONObject> people=new ArrayList<>();ArrayList<String> names=new ArrayList<>();
                            for(int i=0;i<rows.length();i++){JSONObject p=rows.optJSONObject(i);if(p!=null){people.add(p);names.add(p.optString("name","Member")+" · ID "+p.optLong("id"));}}
                            boolean[] checked=new boolean[names.size()];
                            new AlertDialog.Builder(MainActivity.this).setTitle("Select members")
                                .setMultiChoiceItems(names.toArray(new String[0]),checked,(dlg,index,on)->checked[index]=on)
                                .setNegativeButton("Cancel",null).setPositiveButton("Add",(dlg,which)->{
                                    JSONArray ids=new JSONArray();for(int i=0;i<checked.length;i++)if(checked[i])ids.put(people.get(i).optLong("id"));
                                    if(ids.length()==0){info("Select at least one member.");return;}
                                    JSONObject body=new JSONObject();try{body.put("memberIds",ids);}catch(Exception ignored){}
                                    ApiClient.request(MainActivity.this,"POST","/api/chats/"+chatId+"/members",body,true,new ApiClient.Callback(){
                                        public void onSuccess(JSONObject r){info("Group members added: "+r.optInt("added",0));}
                                        public void onError(String e){info("Could not add members: "+e);}
                                    });
                                }).show();
                        }
                        public void onError(String error){info("Member search failed: "+error);}
                    });
                }catch(Exception e){info("Could not search members.");}
            }).show();
    }
    private void renameGroup(long chatId,String oldTitle) {
        EditText title=new EditText(this);title.setSingleLine(true);title.setText(oldTitle);
        new AlertDialog.Builder(this).setTitle("Rename group").setView(title)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                JSONObject body=new JSONObject();try{body.put("title",title.getText().toString().trim());}catch(Exception ignored){}
                ApiClient.request(this,"PATCH","/api/chats/"+chatId+"/title",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject r){info("Group name updated.");openChat(chatId,r.optString("title",oldTitle),true);}
                    public void onError(String e){info("Could not rename group: "+e);}
                });
            }).show();
    }

    private void loadNotifications() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view notifications."); return; }
        ApiClient.request(this,"GET","/api/notifications/unread-count",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject count){
                ApiClient.request(MainActivity.this,"GET","/api/notifications?page=0&size=50",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        JSONArray rows=result.optJSONArray("items");
                        LinearLayout panel=column(); panel.setPadding(14,12,14,12);
                        int unread=count.optInt("unreadCount",0);
                        LinearLayout summary=column(); summary.setPadding(16,14,16,14);
                        summary.setBackground(panelShape(Color.rgb(20,55,98),18));
                        summary.addView(label("Your Activity",19,Color.WHITE,true));
                        summary.addView(label("New notifications: "+unread,13,Color.rgb(225,235,248),false));
                        panel.addView(summary);
                        Button markAll=actionButton("✓  Mark All as Read",Color.rgb(225,238,250),Color.rgb(25,75,130));
                        markAll.setOnClickListener(v->markAllNotificationsRead());
                        LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-1,-2); mp.topMargin=10; panel.addView(markAll,mp);
                        if(rows==null||rows.length()==0){
                            LinearLayout empty=column(); empty.setPadding(18,25,18,25);
                            empty.setGravity(android.view.Gravity.CENTER);
                            empty.addView(label("You’re all caught up",16,Color.rgb(35,55,80),true));
                            empty.addView(label("New activity will appear here.",13,Color.GRAY,false));
                            panel.addView(empty);
                        } else {
                            for(int i=0;i<rows.length();i++){
                                JSONObject n=rows.optJSONObject(i); if(n==null) continue;
                                final long notificationId=n.optLong("id");
                                boolean read=n.optBoolean("isRead",false);
                                LinearLayout item=column(); item.setPadding(13,11,13,11);
                                item.setBackground(panelShape(read?Color.WHITE:Color.rgb(239,246,253),15));
                                TextView status=label(read?"Read":"● New",11,read?Color.GRAY:Color.rgb(30,105,175),true);
                                status.setPadding(2,0,2,4);
                                item.addView(status);
                                item.addView(label(n.optString("message","New notification"),14,Color.rgb(35,48,65),false));
                                if(!read){
                                    Button readButton=actionButton("Mark as Read",Color.WHITE,Color.rgb(30,90,150));
                                    readButton.setOnClickListener(v->markNotificationRead(notificationId));
                                    item.addView(readButton);
                                }
                                LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,-2);
                                ip.topMargin=7; panel.addView(item,ip);
                            }
                        }
                        ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                        new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Notifications")
                            .setView(scroll).setNegativeButton("Close",null).show();
                    }
                    public void onError(String error){ info("Could not load notifications: "+error); }
                });
            }
            public void onError(String error){ info("Could not get unread notification count: "+error); }
        });
    }

    private void markNotificationRead(long id) {
        ApiClient.request(this,"POST","/api/notifications/"+id+"/read",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("Notification marked as read."); loadNotifications(); }
            public void onError(String error){ info("Could not update notification: "+error); }
        });
    }

    private void markAllNotificationsRead() {
        ApiClient.request(this,"POST","/api/notifications/read-all",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("All notifications marked as read."); loadNotifications(); }
            public void onError(String error){ info("Could not update notifications: "+error); }
        });
    }

    private void serverSettings() {
        EditText url = new EditText(this);
        url.setSingleLine(true); url.setHint("https://your-server-address");
        url.setText(ApiClient.getBaseUrl(this));
        LinearLayout panel = column();
        panel.addView(label("Enter your RAVIKO API server HTTPS address. No server is deployed yet, so do not enter a made-up address.",14,Color.DKGRAY,false));
        panel.addView(url);
        new AlertDialog.Builder(this).setTitle("RAVIKO Server Settings").setView(panel)
            .setNegativeButton("Close",null).setPositiveButton("Save & Test",(d,w)->{
                String value=url.getText().toString().trim();
                ApiClient.setBaseUrl(this,value);
                if(value.isEmpty()){ info("Server address is empty. The app will remain in local demo mode."); return; }
                ApiClient.health(this,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("Server connection successful: "+result.optString("status","ok")); }
                    public void onError(String message){ info("Could not test server: "+message); }
                });
            }).show();
    }

    private void accountDialog() {
        new AlertDialog.Builder(this).setTitle("RAVIKO Account")
            .setItems(new String[]{"Log In","Create New Account"},(d,which)->{
                if(which==0) loginDialog(); else registerDialog();
            }).setNegativeButton("Cancel",null).show();
    }

    private void loginDialog() {
        LinearLayout panel=column();
        EditText email=new EditText(this); email.setHint("Email"); email.setSingleLine(true);
        email.setInputType( android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS );
        EditText password=new EditText(this); password.setHint("Password"); password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(email); panel.addView(password);
        new AlertDialog.Builder(this).setTitle("RAVIKO Log In").setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Log In",(d,w)->{
                ApiClient.login(this,email.getText().toString().trim(),password.getText().toString(),new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        ApiClient.saveToken(MainActivity.this,result.optString("token",""));
                        info("Login successful."); showProfile();
                    }
                    public void onError(String message){ info("Login failed: "+message); }
                });
            }).show();
    }

    private void registerDialog() {
        LinearLayout panel=column(); panel.setPadding(dp(12),dp(8),dp(12),dp(8));
        EditText firstName=new EditText(this); firstName.setHint("First name"); firstName.setSingleLine(true);
        EditText lastName=new EditText(this); lastName.setHint("Surname / Last name"); lastName.setSingleLine(true);
        EditText mobile=new EditText(this); mobile.setHint("Mobile number (10 digits)"); mobile.setSingleLine(true); mobile.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        EditText email=new EditText(this); email.setHint("Email address"); email.setSingleLine(true); email.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText address=new EditText(this); address.setHint("Address (house, street, city, state, PIN)"); address.setMinLines(2); address.setMaxLines(3);
        EditText password=new EditText(this); password.setHint("Password (at least 8 characters)"); password.setSingleLine(true); password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(firstName); panel.addView(lastName); panel.addView(mobile); panel.addView(email); panel.addView(address); panel.addView(password);
        ScrollView scroll=new ScrollView(this); scroll.addView(panel);
        new AlertDialog.Builder(this).setTitle("Create Your RAVIKO Account").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Register",(d,w)->{
                String phone=mobile.getText().toString().trim();
                if(!phone.matches("[6-9][0-9]{9}")){ info("Enter a valid 10-digit Indian mobile number."); return; }
                if(firstName.getText().toString().trim().isEmpty() || lastName.getText().toString().trim().isEmpty() || address.getText().toString().trim().isEmpty() || email.getText().toString().trim().isEmpty() || password.getText().toString().length()<8){ info("Please fill every field. Password must be at least 8 characters."); return; }
                ApiClient.register(this,firstName.getText().toString().trim(),lastName.getText().toString().trim(),phone,address.getText().toString().trim(),email.getText().toString().trim(),password.getText().toString(),new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ ApiClient.saveToken(MainActivity.this,result.optString("token","")); info("Account created and logged in."); showProfile(); }
                    public void onError(String message){ info("Registration failed: "+message); }
                });
            }).show();
    }

    private void shareVideo(Uri sourceUri, String caption) {
        try {
            File shareDir = new File(getCacheDir(), "raviko-share");
            if (!shareDir.exists() && !shareDir.mkdirs()) throw new java.io.IOException("Could not create sharing folder");
            File videoFile = new File(shareDir, "RAVIKO-video.mp4");
            try (InputStream input = getContentResolver().openInputStream(sourceUri);
                 OutputStream output = new java.io.FileOutputStream(videoFile)) {
                if (input == null) throw new java.io.IOException("Could not read video");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            Uri shareUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", videoFile);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("video/mp4");
            send.putExtra(Intent.EXTRA_STREAM, shareUri);
            send.putExtra(Intent.EXTRA_TEXT, (caption == null ? "" : caption) + (caption == null || caption.trim().isEmpty() ? "RAVIKO" : "\\nRAVIKO"));
            send.setClipData(ClipData.newUri(getContentResolver(), "RAVIKO Videos", shareUri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "Share Video on WhatsApp"));
        } catch (Exception e) {
            info("Could not share video: " + e.getMessage());
        }
    }


    private boolean requireOnline(){ if(ApiClient.getToken(this).isEmpty()){info("Please log in to use this feature.");return false;} if(ApiClient.getBaseUrl(this).isEmpty()){info("Connect the RAVIKO server in Profile > Server Settings first.");return false;} return true; }

    private void showSocialHub(){
        base("Explore RAVIKO");
        LinearLayout panel=column(); panel.setPadding(dp(12),dp(10),dp(12),dp(18));
        panel.addView(label("Explore your community",20,Color.rgb(20,45,82),true));
        String[][] items={{"Stories","Share a photo or video for 24 hours"},{"Reels","Watch video posts"},{"Marketplace","Buy and sell with members"},{"Events","Create and discover events"},{"Groups & Chats","Open your conversations"},{"Search","Find people, posts and listings"},{"Notifications","See recent activity"}};
        Runnable[] actions={()->loadStories(),()->loadReels(),()->loadMarketplace(),()->loadEvents(),()->loadChats(),()->searchPeople(),()->loadNotifications()};
        for(int i=0;i<items.length;i++){final int n=i;addProfileAction(panel,items[i][0],items[i][1],actions[i]);}
        ScrollView sc=new ScrollView(this);sc.addView(panel);root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));addNav();
    }

    private void createStory(){
        if(!requireOnline())return;
        pendingStory=true;
        pickMedia("*/*");
    }
    private void publishStory(Uri media){
        if(media==null){info("Select a photo or video for your Story.");return;}
        EditText caption=new EditText(this);caption.setHint("Write a Story caption (optional)");
        new AlertDialog.Builder(this).setTitle("New 24-hour Story").setView(caption)
          .setNegativeButton("Cancel",(d,w)->{pendingStory=false;})
          .setPositiveButton("Share Story",(d,w)->{
            String text=caption.getText().toString().trim();
            ApiClient.uploadMedia(this,media,new ApiClient.Callback(){
              public void onSuccess(JSONObject uploaded){
                JSONObject body=new JSONObject();try{body.put("mediaId",uploaded.optString("id"));body.put("caption",text);}catch(Exception ignored){}
                ApiClient.request(MainActivity.this,"POST","/api/stories",body,true,new ApiClient.Callback(){
                  public void onSuccess(JSONObject result){info("Your Story is live for 24 hours.");showHome();}
                  public void onError(String e){info("Story could not be published: "+e);}
                });
              }
              public void onError(String e){info("Story upload failed: "+e);}
            });
          }).show();
    }
    private void loadStories(){
      if(!requireOnline())return;
      ApiClient.request(this,"GET","/api/stories",null,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){
          JSONArray rows=result.optJSONArray("items");LinearLayout list=column();list.setPadding(14,10,14,10);
          Button add=actionButton("＋ Add a Story",Color.rgb(20,157,148),Color.WHITE);add.setOnClickListener(v->createStory());list.addView(add);
          if(rows==null||rows.length()==0)list.addView(label("No active Stories. Share one that disappears after 24 hours.",14,Color.GRAY,false));
          else for(int i=0;i<rows.length();i++){JSONObject item=rows.optJSONObject(i);if(item==null)continue;String mediaId=item.optString("mediaId",""),mediaType=item.optString("mediaType","");list.addView(label(item.optString("name","Member")+" · "+item.optString("caption",""),15,Color.rgb(35,55,80),true));Button open=actionButton(mediaType.startsWith("video/")?"▶ Watch Story":"▧ View Story",Color.rgb(20,157,148),Color.WHITE);open.setOnClickListener(v->viewStoryMedia(mediaId,mediaType));list.addView(open);if(item.optBoolean("isOwner",false)){Button remove=actionButton("Delete My Story",Color.rgb(255,238,238),Color.rgb(150,55,55));remove.setOnClickListener(v->new AlertDialog.Builder(MainActivity.this).setMessage("Delete this Story?").setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->deleteStory(item.optLong("id"))).show());list.addView(remove);}list.addView(label("Story expires: "+item.optString("expiresAt","after 24 hours"),11,Color.GRAY,false));}
          ScrollView sc=new ScrollView(MainActivity.this);sc.addView(list);new AlertDialog.Builder(MainActivity.this).setTitle("Stories").setView(sc).setPositiveButton("Close",null).show();
        }
        public void onError(String e){info("Could not load Stories: "+e);}
      });
    }
    private void deleteStory(long storyId){
      ApiClient.request(this,"DELETE","/api/stories/"+storyId,null,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){info("Your Story was deleted.");loadStories();}
        public void onError(String error){info("Could not delete Story: "+error);}
      });
    }

    private void viewStoryMedia(String mediaId,String mediaType){
      if(mediaId==null||mediaId.isEmpty()){info("Story media is unavailable.");return;}
      if(mediaType!=null&&mediaType.startsWith("video/")){playReel(mediaId);return;}
      ApiClient.downloadMedia(this,mediaId,new ApiClient.MediaFileCallback(){
        public void onSuccess(File file){
          Bitmap bitmap=BitmapFactory.decodeFile(file.getAbsolutePath());
          if(bitmap==null){file.delete();info("Could not display this Story image.");return;}
          ImageView image=new ImageView(MainActivity.this);
          image.setImageBitmap(bitmap);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
          new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Story").setView(image).setPositiveButton("Close",(d,w)->{bitmap.recycle();file.delete();}).setOnCancelListener(d->{bitmap.recycle();file.delete();}).show();
        }
        public void onError(String error){info("Story could not load: "+error);}
      });
    }

    private void loadReels(){
      if(!requireOnline())return;
      ApiClient.request(this,"GET","/api/reels?page=0&size=30",null,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){
          JSONArray rows=result.optJSONArray("items");LinearLayout list=column();list.setPadding(12,10,12,10);
          if(rows==null||rows.length()==0)list.addView(label("No Reels yet. Publish a video post to see it here.",14,Color.GRAY,false));
          else for(int i=0;i<rows.length();i++){JSONObject p=rows.optJSONObject(i);if(p==null)continue;String mediaId=p.optString("mediaId","");list.addView(label(p.optString("name","RAVIKO Member")+" · "+p.optString("body",""),15,Color.rgb(30,50,75),true));if(!mediaId.isEmpty()){Button play=actionButton("▶ Play Reel",Color.rgb(20,157,148),Color.WHITE);play.setOnClickListener(v->playReel(mediaId));list.addView(play);}list.addView(label(p.optString("likeCount","0")+" likes · "+p.optString("commentCount","0")+" comments",11,Color.GRAY,false));}
          ScrollView sc=new ScrollView(MainActivity.this);sc.addView(list);new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Reels").setView(sc).setPositiveButton("Close",null).show();
        }
        public void onError(String e){info("Could not load Reels: "+e);}
      });
    }
    private void playReel(String mediaId){
      ApiClient.downloadMedia(this,mediaId,new ApiClient.MediaFileCallback(){
        public void onSuccess(File file){
          ExoPlayer player=new ExoPlayer.Builder(MainActivity.this).build();
          activePlayers.add(player);
          PlayerView view=new PlayerView(MainActivity.this);
          view.setPlayer(player);
          view.setUseController(true);
          view.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(320)));
          player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)));
          player.prepare();player.play();
          new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Reel").setView(view).setOnDismissListener(d->{player.release();activePlayers.remove(player);file.delete();}).setPositiveButton("Close",(d,w)->{}).show();
        }
        public void onError(String error){info("Reel could not play: "+error);}
      });
    }
    private void respondToEvent(long eventId,String response){
      try{JSONObject body=new JSONObject();body.put("response",response);ApiClient.request(this,"PUT","/api/events/"+eventId+"/response",body,true,new ApiClient.Callback(){public void onSuccess(JSONObject r){info("Event response saved: "+response);loadEvents();}public void onError(String e){info("Could not save response: "+e);}});}catch(Exception e){info("Could not prepare response.");}
    }

    private void loadMarketplace(){
      if(!requireOnline())return;
      ApiClient.request(this,"GET","/api/marketplace/listings?page=0&size=30",null,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){
          JSONArray rows=result.optJSONArray("items");LinearLayout list=column();list.setPadding(12,10,12,10);
          Button sell=actionButton("＋ Create Listing",Color.rgb(20,157,148),Color.WHITE);sell.setOnClickListener(v->createListing());list.addView(sell);
          if(rows==null||rows.length()==0)list.addView(label("No active listings yet.",14,Color.GRAY,false));
          else for(int i=0;i<rows.length();i++){JSONObject x=rows.optJSONObject(i);if(x==null)continue;long listingId=x.optLong("id");list.addView(label(x.optString("title","Item")+" · ₹"+(x.optLong("priceMinor")/100),16,Color.rgb(30,50,75),true));list.addView(label(x.optString("description","")+"\n"+x.optString("city","")+" · "+x.optString("sellerName","Seller"),12,Color.GRAY,false));if(x.optBoolean("isOwner",false)){LinearLayout manage=new LinearLayout(MainActivity.this);Button sold=actionButton("Mark Sold",Color.rgb(224,246,243),Color.rgb(20,125,118));sold.setOnClickListener(v->updateListingStatus(listingId,"sold"));Button remove=actionButton("Remove Listing",Color.rgb(255,238,238),Color.rgb(150,55,55));remove.setOnClickListener(v->new AlertDialog.Builder(MainActivity.this).setMessage("Remove this listing from Marketplace?").setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->updateListingStatus(listingId,"removed")).show());manage.addView(sold,new LinearLayout.LayoutParams(0,dp(44),1));manage.addView(remove,new LinearLayout.LayoutParams(0,dp(44),1));list.addView(manage);}else{long sellerId=x.optLong("sellerId");String sellerName=x.optString("sellerName","Seller");if(sellerId>0){Button contact=actionButton("✉ Contact Seller",Color.rgb(25,91,155),Color.WHITE);contact.setOnClickListener(v->startDirectChat(sellerId,sellerName));list.addView(contact);}}}
          ScrollView sc=new ScrollView(MainActivity.this);sc.addView(list);new AlertDialog.Builder(MainActivity.this).setTitle("Marketplace").setView(sc).setPositiveButton("Close",null).show();
        }
        public void onError(String e){info("Could not load Marketplace: "+e);}
      });
    }
    private void updateListingStatus(long listingId,String status){
      try{JSONObject body=new JSONObject();body.put("status",status);ApiClient.request(this,"PATCH","/api/marketplace/listings/"+listingId+"/status",body,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){info(status.equals("sold")?"Listing marked as sold.":"Listing removed.");loadMarketplace();}
        public void onError(String error){info("Only the seller can change this listing. "+error);}
      });}catch(Exception e){info("Could not update listing status.");}
    }
    private void createListing(){
      LinearLayout p=column();EditText title=new EditText(this);title.setHint("Product title");EditText desc=new EditText(this);desc.setHint("Description");EditText price=new EditText(this);price.setHint("Price in rupees");price.setInputType(2);EditText category=new EditText(this);category.setHint("Category");EditText city=new EditText(this);city.setHint("City");
      p.addView(title);p.addView(desc);p.addView(price);p.addView(category);p.addView(city);
      new AlertDialog.Builder(this).setTitle("Sell an item").setView(p).setNegativeButton("Cancel",null).setPositiveButton("Publish",(d,w)->{
        try{String itemTitle=title.getText().toString().trim(),itemCategory=category.getText().toString().trim(),itemCity=city.getText().toString().trim();if(itemTitle.isEmpty()||itemCategory.isEmpty()||itemCity.isEmpty())throw new IllegalArgumentException("Enter product title, category and city.");long rupees=Long.parseLong(price.getText().toString().trim());if(rupees<0)throw new IllegalArgumentException("Price cannot be negative.");JSONObject b=new JSONObject();b.put("title",itemTitle);b.put("description",desc.getText().toString().trim());b.put("priceMinor",rupees*100);b.put("category",itemCategory);b.put("city",itemCity);ApiClient.request(this,"POST","/api/marketplace/listings",b,true,new ApiClient.Callback(){public void onSuccess(JSONObject r){info("Listing published.");loadMarketplace();}public void onError(String e){info("Listing failed: "+e);}});}catch(Exception ex){info("Enter a valid rupee price.");}
      }).show();
    }
    private void loadEvents(){
      if(!requireOnline())return;
      ApiClient.request(this,"GET","/api/events?page=0&size=30",null,true,new ApiClient.Callback(){
        public void onSuccess(JSONObject result){JSONArray rows=result.optJSONArray("items");LinearLayout list=column();list.setPadding(12,10,12,10);Button add=actionButton("＋ Create Event",Color.rgb(20,157,148),Color.WHITE);add.setOnClickListener(v->createEvent());list.addView(add);
          if(rows==null||rows.length()==0)list.addView(label("No upcoming events.",14,Color.GRAY,false));
          else for(int i=0;i<rows.length();i++){JSONObject e=rows.optJSONObject(i);if(e==null)continue;long eventId=e.optLong("id");list.addView(label(e.optString("title","Event"),16,Color.rgb(30,50,75),true));list.addView(label(e.optString("location","")+" · "+e.optString("startsAt",""),12,Color.GRAY,false));list.addView(label(e.optString("goingCount","0")+" going · Your response: "+e.optString("myResponse","none"),11,Color.GRAY,false));LinearLayout responses=new LinearLayout(MainActivity.this);for(String choice:new String[]{"going","interested","not_going"}){Button answer=actionButton(choice.equals("not_going")?"Can't go":choice.equals("going")?"Going":"Interested",Color.rgb(224,246,243),Color.rgb(20,125,118));answer.setOnClickListener(v->respondToEvent(eventId,choice));responses.addView(answer,new LinearLayout.LayoutParams(0,dp(44),1));}list.addView(responses);}
          ScrollView sc=new ScrollView(MainActivity.this);sc.addView(list);new AlertDialog.Builder(MainActivity.this).setTitle("Events").setView(sc).setPositiveButton("Close",null).show();}
        public void onError(String e){info("Could not load Events: "+e);}
      });
    }
    private void createEvent(){
      LinearLayout p=column();EditText title=new EditText(this);title.setHint("Event title");EditText desc=new EditText(this);desc.setHint("Description");EditText location=new EditText(this);location.setHint("Location");EditText start=new EditText(this);start.setHint("Start: 2026-12-20T18:00:00");EditText end=new EditText(this);end.setHint("End (optional): 2026-12-20T20:00:00");p.addView(title);p.addView(desc);p.addView(location);p.addView(start);p.addView(end);
      new AlertDialog.Builder(this).setTitle("Create Event").setView(p).setNegativeButton("Cancel",null).setPositiveButton("Publish",(d,w)->{try{JSONObject b=new JSONObject();b.put("title",title.getText().toString().trim());b.put("description",desc.getText().toString().trim());b.put("location",location.getText().toString().trim());b.put("startsAt",start.getText().toString().trim());b.put("endsAt",end.getText().toString().trim());b.put("visibility","public");ApiClient.request(this,"POST","/api/events",b,true,new ApiClient.Callback(){public void onSuccess(JSONObject r){info("Event created.");loadEvents();}public void onError(String e){info("Event creation failed: "+e);}});}catch(Exception ex){info("Could not prepare Event.");}}).show();
    }

    private void info(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK",null).show();
    }
}