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
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.CookieManager;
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
    private static final int PICK_MEDIA = 701;
    private static final int RECORD_VIDEO = 702;
    private SharedPreferences prefs;
    private final ArrayList<ExoPlayer> activePlayers = new ArrayList<>();

    private static class Story {
        String text, media, type;
        long createdAt, id;
        String mediaId, userName, visibility;
        boolean remote;
        Story(String text, long createdAt) { this(text, "", "", createdAt); }
        Story(String text, String media, String type, long createdAt) {
            this.text=text; this.media=media; this.type=type; this.createdAt=createdAt;
            this.mediaId=""; this.userName="You"; this.visibility="public"; this.remote=false;
        }
        Story(long id, String text, String mediaId, String type, String userName, String visibility, long createdAt) {
            this.id=id; this.text=text; this.mediaId=mediaId==null?"":mediaId; this.type=type;
            this.userName=userName; this.visibility=visibility; this.createdAt=createdAt;
            this.media=""; this.remote=true;
        }
    }
    private final ArrayList<Story> localStories = new ArrayList<>();
    private final ArrayList<Story> onlineStories = new ArrayList<>();
    private final ArrayList<Long> myOnlineStoryIds = new ArrayList<>();

    private static class Post {
        String body, media, type;
        boolean liked, saved;
        String reaction = "";
        Post(String body, String media, String type, boolean liked) {
            this(body, media, type, liked, false);
        }
        Post(String body, String media, String type, boolean liked, boolean saved) {
            this.body = body; this.media = media; this.type = type; this.liked = liked; this.saved = saved;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("raviko_local", MODE_PRIVATE);
        loadPosts();
        loadStories();
        loadOnlineStories();
        handleIncomingShare(getIntent());
        if (posts.isEmpty()) {
            posts.add(new Post("Welcome to RAVIKO! Share your first post.", "", "", false));
            savePosts();
        }
        showHome();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleIncomingShare(intent)) showHome();
    }

    private boolean handleIncomingShare(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return false;

        CharSequence sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String shared = sharedText == null ? "" : sharedText.toString().trim();
        ArrayList<Uri> sharedUris = new ArrayList<>();

        // Facebook and other apps may share the actual photo/video as EXTRA_STREAM
        // or place it in ClipData, with no EXTRA_TEXT at all.
        try {
            if (Intent.ACTION_SEND.equals(action)) {
                Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream != null) sharedUris.add(stream);
            } else {
                ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (streams != null) sharedUris.addAll(streams);
            }
        } catch (Exception ignored) { }
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null && !sharedUris.contains(uri)) sharedUris.add(uri);
            }
        }

        boolean added = false;
        String mime = intent.getType();
        for (Uri source : sharedUris) {
            try {
                String actualMime = getContentResolver().getType(source);
                if (actualMime == null || actualMime.trim().isEmpty()) actualMime = mime;
                if (actualMime == null || !actualMime.startsWith("image/") && !actualMime.startsWith("video/")) continue;
                String mediaType = actualMime.startsWith("video/") ? "video" : "image";
                Uri localCopy = copyMediaIntoAppStorage(source, actualMime);
                String caption = shared;
                posts.add(0, new Post(caption, localCopy.toString(), mediaType, false));
                added = true;
            } catch (Exception ex) {
                android.util.Log.e("RAVIKO", "Could not import shared Facebook media", ex);
                Toast.makeText(this, "Facebook media could not be imported. Please share the original photo/video file.", Toast.LENGTH_LONG).show();
            }
        }

        // Link-only shares remain link posts. They are not treated as media files.
        if (!added && !shared.isEmpty()) {
            boolean duplicate = false;
            for (Post post : posts) {
                if (shared.equals(post.body)) { duplicate = true; break; }
            }
            if (!duplicate) posts.add(0, new Post(shared, "", "", false));
            added = true;
        }
        if (added) savePosts();
        return added;
    }

    private String extractFacebookUrl(String text) {
        if (text == null) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "https?://(?:(?:www|m|web)\\.)?(?:facebook\\.com|fb\\.watch)/[^\\s<>]+",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        if (!matcher.find()) return "";
        String url = matcher.group();
        while (url.endsWith(".") || url.endsWith(",") || url.endsWith(")") || url.endsWith("]"))
            url = url.substring(0, url.length() - 1);
        return url;
    }

    private void addFacebookVideoPreview(LinearLayout card, String facebookUrl) {
        String lowerUrl = facebookUrl == null ? "" : facebookUrl.toLowerCase(java.util.Locale.US);
        boolean videoLink = lowerUrl.contains("fb.watch/")
                || lowerUrl.contains("/videos/") || lowerUrl.contains("/watch/")
                || lowerUrl.contains("/reel/");
        String contentHeading = videoLink ? "Facebook video" : "Facebook photo / post";
        TextView heading = label(contentHeading, 13, Color.rgb(70, 85, 105), true);
        heading.setPadding(3, 8, 3, 4);
        card.addView(heading);

        WebView web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());

        // Use the video plugin only for identifiable video/reel links. Other
        // Facebook share links use the post plugin, which can show public photo posts.
        String plugin = videoLink ? "video.php" : "post.php";
        String embedUrl = "https://www.facebook.com/plugins/" + plugin + "?href="
                + Uri.encode(facebookUrl) + "&show_text=0&width=560";
        String html = "<!doctype html><html><head>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
                + "<style>html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}"
                + ".frame{position:relative;width:100%;height:100%;overflow:hidden}"
                + "iframe{position:absolute;inset:0;width:100%;height:100%;border:0;display:block}</style>"
                + "</head><body><div class='frame'><iframe src='" + embedUrl
                + "' scrolling='no' frameborder='0' allow='autoplay; clipboard-write; encrypted-media; picture-in-picture; web-share' "
                + "allowfullscreen='true' referrerpolicy='origin-when-cross-origin'></iframe></div></body></html>";
        web.loadDataWithBaseURL("https://www.facebook.com/", html, "text/html", "UTF-8", null);

        int availableWidth = Math.max(dp(240), getResources().getDisplayMetrics().widthPixels - dp(64));
        int responsiveHeight = Math.round(availableWidth * 9f / 16f);
        card.addView(web, new LinearLayout.LayoutParams(-1, responsiveHeight));

        // Keep the fallback link visually secondary so the Facebook preview remains
        // the focus of the post instead of a large blue call-to-action block.
        TextView open = label("Open on Facebook  ↗", 12, Color.rgb(35, 104, 210), true);
        open.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        open.setPadding(8, 8, 4, 8);
        open.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(facebookUrl))); }
            catch (Exception ex) { info("Facebook link could not be opened."); }
        });
        card.addView(open, new LinearLayout.LayoutParams(-1, -2));
        card.addView(label("Only public Facebook posts can be embedded here. Private, removed or restricted content must be opened on Facebook.",
                11, Color.GRAY, false));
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
            TextView icon=centeredLabel(items[i][0],22,index==0?Color.rgb(24,119,242):Color.rgb(75,85,98),true);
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

        // Facebook-inspired top app bar
        LinearLayout top=new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14),dp(7),dp(12),dp(5));
        top.setBackgroundColor(Color.WHITE);
        TextView brand=label("RAVIKO",27,Color.rgb(24,119,242),true);
        brand.setSingleLine(true);
        brand.setMaxLines(1);
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        brand.setIncludeFontPadding(false);
        brand.setPadding(0,0,dp(8),0);
        top.addView(brand,new LinearLayout.LayoutParams(0,dp(48),1));
        Button create=actionButton("＋",Color.WHITE,Color.rgb(25,35,50));
        create.setTextSize(27);
        create.setMinWidth(dp(42)); create.setPadding(0,0,0,0);
        create.setOnClickListener(v->composePost());
        Button search=actionButton("⌕",Color.WHITE,Color.rgb(25,35,50));
        search.setTextSize(28);
        search.setMinWidth(dp(42)); search.setPadding(0,0,0,0);
        search.setOnClickListener(v->new AlertDialog.Builder(this)
                .setTitle("Search RAVIKO")
                .setItems(new String[]{"Search posts on this device","Find people online"},(dialog,which)->{
                    if(which==0) searchRavikoPosts(); else searchPeople();
                }).show());
        Button messages=actionButton("●",Color.WHITE,Color.rgb(25,35,50));
        messages.setTextSize(18);
        messages.setMinWidth(dp(38)); messages.setPadding(0,0,0,0);
        messages.setOnClickListener(v->showProfile());
        top.addView(create,new LinearLayout.LayoutParams(dp(42),dp(44))); top.addView(search,new LinearLayout.LayoutParams(dp(42),dp(44))); top.addView(messages,new LinearLayout.LayoutParams(dp(38),dp(44)));
        root.addView(top);

        // Main section navigation
        LinearLayout tabs=new LinearLayout(this);
        tabs.setGravity(android.view.Gravity.CENTER);
        tabs.setBackgroundColor(Color.WHITE);
        String[][] tabData={{"⌂","Home"},{"▣","Videos"},{"♧","Friends"},{"♧","Alerts"},{"☺","Profile"}};
        for(int i=0;i<tabData.length;i++){
            final int index=i;
            LinearLayout tab=column();
            tab.setGravity(android.view.Gravity.CENTER);
            TextView icon=centeredLabel(tabData[i][0],25,i==0?Color.rgb(24,119,242):Color.rgb(75,85,98),true);
            TextView caption=centeredLabel(tabData[i][1],10,i==0?Color.rgb(24,119,242):Color.rgb(90,98,108),false);
            tab.addView(icon); tab.addView(caption);
            if(i==0){ View line=new View(this);line.setBackgroundColor(Color.rgb(24,119,242));tab.addView(line,new LinearLayout.LayoutParams(-1,dp(3))); }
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
        avatar.setBackground(panelShape(Color.rgb(24,119,242),30));
        composer.addView(avatar,new LinearLayout.LayoutParams(dp(42),dp(42)));
        TextView prompt=label("What's on your mind?",16,Color.rgb(45,52,60),false);
        prompt.setGravity(android.view.Gravity.CENTER_VERTICAL);
        prompt.setBackground(panelShape(Color.rgb(246,247,249),24));
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(0,dp(44),1);
        pp.setMargins(dp(10),0,dp(8),0);
        composer.addView(prompt,pp);
        prompt.setOnClickListener(v->composePost());
        Button photo=actionButton("▧",Color.WHITE,Color.rgb(45,160,95));
        photo.setTextSize(23); photo.setMinWidth(dp(42));
        photo.setOnClickListener(v->pickMedia("image/*"));
        composer.addView(photo);
        content.addView(composer);

        View separator=new View(this);separator.setBackgroundColor(Color.rgb(226,228,232));
        content.addView(separator,new LinearLayout.LayoutParams(-1,dp(7)));

        // RAVIKO Stories: local drafts plus stories shared with all permitted members.
        LinearLayout storySection=column();
        storySection.setPadding(0,dp(10),0,dp(10));
        storySection.setBackgroundColor(Color.WHITE);
        TextView storyTitle=label("Stories",17,Color.rgb(28,35,45),true);
        storyTitle.setPadding(dp(14),dp(2),dp(14),dp(8));
        storySection.addView(storyTitle);
        HorizontalScrollView storyScroll=new HorizontalScrollView(this);
        storyScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout storyRow=new LinearLayout(this);
        storyRow.setPadding(dp(10),0,dp(10),0);
        LinearLayout ownStory=column();
        ownStory.setBackground(panelShape(Color.rgb(231,239,250),14));
        ownStory.setClipToOutline(true);
        TextView ownArt=centeredLabel("＋",38,Color.rgb(24,119,242),true);
        ownArt.setBackground(panelShape(Color.rgb(218,232,250),14));
        ownStory.addView(ownArt,new LinearLayout.LayoutParams(dp(112),dp(132)));
        TextView ownText=centeredLabel("Create story",12,Color.rgb(35,42,52),true);
        ownStory.addView(ownText,new LinearLayout.LayoutParams(dp(112),dp(38)));
        storyRow.addView(ownStory);
        LinearLayout.LayoutParams storyGap=new LinearLayout.LayoutParams(dp(112),dp(170));
        storyGap.setMargins(0,0,dp(8),0);
        ownStory.setLayoutParams(storyGap);
        ownStory.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Create Story")
                .setItems(new String[]{"Write a text story","Add a photo","Add a video"},(d,which)->{
                    if(which==0) createTextStory();
                    else if(which==1) pickStoryMedia("image/*");
                    else pickStoryMedia("video/*");
                }).show());
        for (Story story : localStories) {
            LinearLayout storyTile=column();
            storyTile.setGravity(android.view.Gravity.CENTER);
            storyTile.setPadding(dp(8),dp(8),dp(8),dp(8));
            storyTile.setBackground(panelShape(Color.rgb(30,82,145),14));
            if(story.media!=null && !story.media.isEmpty()) {
                Uri mediaUri=Uri.parse(story.media);
                if("image".equals(story.type)) {
                    ImageView image=new ImageView(this);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    try { image.setImageURI(mediaUri); } catch(Exception ignored) {}
                    storyTile.addView(image,new LinearLayout.LayoutParams(dp(125),0,1));
                } else {
                    Bitmap thumb=getVideoThumbnail(mediaUri);
                    if(thumb!=null) {
                        ImageView image=new ImageView(this); image.setImageBitmap(thumb);
                        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        storyTile.addView(image,new LinearLayout.LayoutParams(dp(125),0,1));
                    } else storyTile.addView(centeredLabel("▶ Video",22,Color.WHITE,true),new LinearLayout.LayoutParams(dp(125),0,1));
                }
            } else {
                TextView preview=centeredLabel(story.text,14,Color.WHITE,true);
                preview.setMaxLines(5);
                storyTile.addView(preview,new LinearLayout.LayoutParams(dp(125),0,1));
            }
            storyTile.addView(centeredLabel("Your story",11,Color.WHITE,true));
            LinearLayout.LayoutParams storyParams=new LinearLayout.LayoutParams(dp(145),dp(170));
            storyParams.setMargins(0,0,dp(8),0);
            storyRow.addView(storyTile,storyParams);
            storyTile.setOnClickListener(v->openLocalStory(story));
        }
        for (Story story : onlineStories) {
            LinearLayout tile=column();
            tile.setGravity(android.view.Gravity.CENTER);
            tile.setPadding(dp(8),dp(8),dp(8),dp(8));
            tile.setBackground(panelShape(Color.rgb(24,119,242),14));
            TextView art=centeredLabel(story.mediaId.isEmpty()?"RAVIKO":"▶",30,Color.WHITE,true);
            tile.addView(art,new LinearLayout.LayoutParams(dp(125),dp(112)));
            TextView who=centeredLabel(story.userName==null?"Member":story.userName,12,Color.WHITE,true);
            tile.addView(who,new LinearLayout.LayoutParams(dp(125),dp(26)));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(145),dp(170));
            lp.setMargins(0,0,dp(8),0); storyRow.addView(tile,lp);
            tile.setOnClickListener(v->openOnlineStory(story));
        }
        storyScroll.addView(storyRow);
        storySection.addView(storyScroll);
        content.addView(storySection);

        View storyDivider=new View(this);storyDivider.setBackgroundColor(Color.rgb(225,228,232));
        LinearLayout.LayoutParams sd=new LinearLayout.LayoutParams(-1,dp(8));sd.topMargin=dp(5);
        content.addView(storyDivider,sd);

        // Feed heading and refresh
        LinearLayout feedHeader=new LinearLayout(this);
        feedHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        feedHeader.setPadding(dp(12),dp(8),dp(12),dp(4));
        TextView heading=label("News Feed",18,Color.rgb(28,35,45),true);
        feedHeader.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button refresh=actionButton("↻ Refresh",Color.WHITE,Color.rgb(24,119,242));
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
                                    poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
                                    Bitmap preview=extractVideoFrame(file);
                                    if(preview!=null) poster.setImageBitmap(preview);
                                    VideoView video=new VideoView(MainActivity.this);
                                    video.setVideoPath(file.getAbsolutePath());
                                    video.setBackgroundColor(Color.BLACK);
                                    video.setOnPreparedListener(mp->{ mp.setLooping(false); sizeVideoToAspect(video,videoContainer,mp); });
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
                    Button like=actionButton("♥ Like",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    like.setOnClickListener(v->onlineLike(post.optLong("id"),counts));
                    Button comment=actionButton("Comment",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    comment.setOnClickListener(v->onlineComments(post.optLong("id")));
                    primaryActions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
                    card.addView(primaryActions);
                    LinearLayout secondaryActions=new LinearLayout(MainActivity.this);
                    Button report=actionButton("Report",Color.rgb(247,247,247),Color.DKGRAY);
                    Button block=actionButton("Block Author",Color.rgb(255,239,239),Color.rgb(150,55,55));
                    Button edit=actionButton("Edit",Color.rgb(247,247,247),Color.DKGRAY);
                    Button delete=actionButton("Delete",Color.rgb(255,239,239),Color.rgb(160,45,45));
                    long postOwnerId=post.optLong("userId");
                    String postOwnerName=post.optString("name","RAVIKO Member");
                    edit.setOnClickListener(v->editOnlinePost(post.optLong("id"),post.optString("body","")));
                    delete.setOnClickListener(v->deleteOnlinePost(post.optLong("id")));
                    report.setOnClickListener(v->reportOnlinePost(post.optLong("id")));
                    block.setOnClickListener(v->blockPerson(postOwnerId,postOwnerName));
                    secondaryActions.addView(report,new LinearLayout.LayoutParams(0,-2,1));
                    secondaryActions.addView(block,new LinearLayout.LayoutParams(0,-2,1));
                    secondaryActions.addView(edit,new LinearLayout.LayoutParams(0,-2,1));
                    secondaryActions.addView(delete,new LinearLayout.LayoutParams(0,-2,1));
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

    private String formatVideoTime(long timeMs) {
        if (timeMs < 0) timeMs = 0;
        long totalSeconds = timeMs / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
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

            // Dedicated elapsed/total time display; this does not alter the player controls.
            TextView timeDisplay = new TextView(this);
            timeDisplay.setText("00:00 / --:--");
            timeDisplay.setTextColor(Color.WHITE);
            timeDisplay.setTextSize(12);
            timeDisplay.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            timeDisplay.setPadding(dp(9), dp(5), dp(9), dp(5));
            android.graphics.drawable.GradientDrawable timeBg = new android.graphics.drawable.GradientDrawable();
            timeBg.setColor(0x99000000);
            timeBg.setCornerRadius(dp(6));
            timeDisplay.setBackground(timeBg);
            android.widget.FrameLayout.LayoutParams timeParams =
                    new android.widget.FrameLayout.LayoutParams(-2, -2,
                            android.view.Gravity.BOTTOM | android.view.Gravity.LEFT);
            timeParams.leftMargin = dp(10);
            timeParams.bottomMargin = dp(34);
            parent.addView(timeDisplay, timeParams);

            player = new ExoPlayer.Builder(this).build();
            activePlayers.add(player);
            playerView.setPlayer(player);
            final ExoPlayer timePlayer = player;
            final Handler timeHandler = new Handler(Looper.getMainLooper());
            final Runnable timeUpdater = new Runnable() {
                @Override public void run() {
                    if (!activePlayers.contains(timePlayer)) return;
                    long position = Math.max(0, timePlayer.getCurrentPosition());
                    long duration = timePlayer.getDuration();
                    String total = duration == androidx.media3.common.C.TIME_UNSET
                            || duration < 0 ? "--:--" : formatVideoTime(duration);
                    timeDisplay.setText(formatVideoTime(position) + " / " + total);
                    timeHandler.postDelayed(this, 500);
                }
            };
            timeHandler.post(timeUpdater);
            player.setMediaItem(MediaItem.fromUri(uri));
            player.addListener(new Player.Listener() {
                @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize videoSize) {
                    if (videoSize.width <= 0 || videoSize.height <= 0) return;
                    // Keep feed videos in a compact landscape 16:9 frame, matching the
                    // approved RAVIKO layout. ZOOM fills the frame; portrait clips may be
                    // cropped at the top/bottom rather than making the feed card excessively tall.
                    parent.post(() -> {
                        int frameWidth = parent.getWidth();
                        if (frameWidth <= 0) return;
                        int targetHeight = Math.round(frameWidth * 9f / 16f);
                        android.view.ViewGroup.LayoutParams frameParams = parent.getLayoutParams();
                        if (frameParams != null && frameParams.height != targetHeight) {
                            frameParams.height = targetHeight;
                            parent.setLayoutParams(frameParams);
                        }
                    });
                }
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
            author.addView(identity);
            TextView follow = label(prefs.getBoolean("follow_raviko_member", false) ? "Following ✓" : "+ Follow", 12,
                    prefs.getBoolean("follow_raviko_member", false) ? Color.rgb(35,104,210) : Color.rgb(45,105,185), true);
            follow.setGravity(android.view.Gravity.CENTER);
            follow.setPadding(dp(10), dp(7), dp(10), dp(7));
            follow.setBackground(panelShape(Color.rgb(239,246,255), 18));
            follow.setOnClickListener(v -> {
                boolean nowFollowing = !prefs.getBoolean("follow_raviko_member", false);
                prefs.edit().putBoolean("follow_raviko_member", nowFollowing).apply();
                follow.setText(nowFollowing ? "Following ✓" : "+ Follow");
                info(nowFollowing ? "You are following this RAVIKO creator on this device." : "You unfollowed this RAVIKO creator on this device.");
            });
            LinearLayout.LayoutParams followParams = new LinearLayout.LayoutParams(-2, -2);
            followParams.gravity = android.view.Gravity.CENTER_VERTICAL;
            followParams.leftMargin = dp(8);
            author.addView(follow, followParams);
            card.addView(author);
            String facebookUrl = extractFacebookUrl(post.body);
            String displayBody = post.body == null ? "" : post.body;
            if (!facebookUrl.isEmpty()) displayBody = displayBody.replace(facebookUrl, "").trim();
            final TextView postBodyView = displayBody.isEmpty() ? null : label(displayBody,16,Color.rgb(35,45,58),false);
            if (postBodyView != null) {
                postBodyView.setPadding(3,12,3,12);
                postBodyView.setMaxLines(3);
                postBodyView.setOnClickListener(v -> postBodyView.setMaxLines(
                        postBodyView.getMaxLines() == 3 ? Integer.MAX_VALUE : 3));
                card.addView(postBodyView);
            }
            // RAVIKO post tools: a compact overflow menu, using our own visual language.
            TextView more = label("⋯", 23, Color.rgb(70,85,105), true);
            more.setGravity(android.view.Gravity.CENTER);
            more.setBackground(panelShape(Color.rgb(245,247,250), 22));
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(dp(42), dp(42));
            moreParams.gravity = android.view.Gravity.CENTER_VERTICAL;
            moreParams.leftMargin = dp(6);
            more.setOnClickListener(v -> showPostOptions(post, more, postBodyView));
            author.addView(more, moreParams);
            if (facebookUrl.isEmpty() && post.media != null && !post.media.isEmpty()) {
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
            } else if (!facebookUrl.isEmpty()) {
                addFacebookVideoPreview(card, facebookUrl);
            }
            View divider=new View(this); divider.setBackgroundColor(Color.rgb(235,239,244));
            LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(-1,1); dp.topMargin=8; dp.bottomMargin=5; card.addView(divider,dp);
            LinearLayout actions = new LinearLayout(this);
            String initialReaction = post.reaction == null || post.reaction.isEmpty()
                    ? (post.liked ? "👍 Like" : "♡ Like") : post.reaction;
            Button like = actionButton(initialReaction, Color.WHITE,
                    post.liked ? Color.rgb(205,55,85) : Color.rgb(70,85,105));
            like.setOnClickListener(v -> showReactionPicker(post, like));
            Button comment = actionButton("◯ Comment",Color.WHITE,Color.rgb(70,85,105));
            comment.setOnClickListener(v -> info("Comments will be available when an online server is connected."));
            Button save = actionButton(post.saved ? "✓ Saved" : "☆ Save", post.saved ? Color.rgb(239,246,255) : Color.WHITE,
                    post.saved ? Color.rgb(35,104,210) : Color.rgb(70,85,105));
            save.setOnClickListener(v -> {
                post.saved = !post.saved;
                save.setText(post.saved ? "✓ Saved" : "☆ Save");
                save.setBackgroundColor(post.saved ? Color.rgb(239,246,255) : Color.WHITE);
                save.setTextColor(post.saved ? Color.rgb(35,104,210) : Color.rgb(70,85,105));
                savePosts();
                info(post.saved ? "Post saved to your RAVIKO collection." : "Post removed from your saved collection.");
            });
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
            actions.addView(save,new LinearLayout.LayoutParams(0,-2,1));
            actions.addView(share,new LinearLayout.LayoutParams(0,-2,1));
            card.addView(actions); feed.addView(card,cp);
        }
    }
    private void showReactionPicker(Post post, Button reactionButton) {
        String[] reactions = {"👍 Like", "❤️ Love", "🤗 Care", "😂 Haha", "😮 Wow", "😢 Sad", "😡 Angry", "Remove reaction"};
        new AlertDialog.Builder(this).setTitle("Choose your reaction")
                .setItems(reactions, (dialog, which) -> {
                    if (which == reactions.length - 1) {
                        post.liked = false;
                        post.reaction = "";
                    } else {
                        post.liked = true;
                        post.reaction = reactions[which];
                    }
                    reactionButton.setText(post.reaction.isEmpty() ? "♡ Like" : post.reaction);
                    reactionButton.setTextColor(post.liked ? Color.rgb(205,55,85) : Color.rgb(70,85,105));
                    savePosts();
                }).show();
    }

    private void showMyStories() {
        base("My RAVIKO Stories");
        LinearLayout list=column();
        list.setPadding(dp(12),dp(10),dp(12),dp(10));
        TextView intro=label("Your stories stay here until you choose to delete them.",14,
                Color.rgb(85,100,118),false);
        intro.setPadding(dp(4),dp(4),dp(4),dp(12));
        list.addView(intro);
        if(localStories.isEmpty()) {
            list.addView(label("You have not published any stories yet.",14,Color.GRAY,false));
        } else {
            for(Story story : new ArrayList<>(localStories)) {
                LinearLayout card=column();
                card.setPadding(dp(14),dp(12),dp(14),dp(12));
                card.setBackground(panelShape(Color.WHITE,16));
                if(story.media!=null && !story.media.isEmpty()) {
                    card.addView(label("Attached "+("video".equals(story.type)?"video":"photo"),13,Color.rgb(70,95,125),true));
                    if("image".equals(story.type)) {
                        ImageView image=new ImageView(this); image.setImageURI(Uri.parse(story.media));
                        image.setAdjustViewBounds(true); image.setMaxHeight(dp(260)); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        card.addView(image,new LinearLayout.LayoutParams(-1,dp(220)));
                    } else {
                        Button play=actionButton("▶ Play video story",Color.rgb(25,91,155),Color.WHITE);
                        play.setOnClickListener(v->openLocalStory(story)); card.addView(play);
                    }
                }
                if(story.text!=null && !story.text.trim().isEmpty())
                    card.addView(label(story.text,15,Color.rgb(35,45,58),false));
                String date=android.text.format.DateFormat.format("dd MMM yyyy, hh:mm a",story.createdAt).toString();
                card.addView(label("Published "+date,11,Color.GRAY,false));
                Button delete=actionButton("Delete story",Color.rgb(255,242,242),Color.rgb(175,45,55));
                delete.setOnClickListener(v->new AlertDialog.Builder(this)
                        .setTitle("Delete this story?")
                        .setMessage("This story will be removed from this device.")
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Delete",(d,w)->{
                            if(story.media!=null && !story.media.isEmpty()) {
                                try { File mediaFile=new File(Uri.parse(story.media).getPath()); if(mediaFile.exists()) mediaFile.delete(); }
                                catch(Exception ignored) {}
                            }
                            localStories.remove(story);
                            saveStories();
                            showMyStories();
                        }).show());
                card.addView(delete);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
                params.setMargins(0,dp(4),0,dp(8));
                list.addView(card,params);
            }
        }
        ScrollView scroll=new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
    }


    private void loadOnlineStories() {
        if (ApiClient.getBaseUrl(this).isEmpty() || ApiClient.getToken(this).isEmpty()) return;
        ApiClient.loadStories(this,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                onlineStories.clear();
                JSONArray items=response.optJSONArray("items");
                if(items!=null) for(int i=0;i<items.length();i++) {
                    JSONObject item=items.optJSONObject(i); if(item==null) continue;
                    String type=item.optString("contentType","");
                    if(type.startsWith("image/")) type="image";
                    else if(type.startsWith("video/")) type="video";
                    else type="";
                    onlineStories.add(new Story(item.optLong("id"),item.optString("caption",""),
                        item.optString("mediaId",""),type,item.optString("userName","Member"),
                        item.optString("visibility","public"),System.currentTimeMillis()));
                }
                ApiClient.loadMyStories(MainActivity.this,new ApiClient.Callback(){
                    public void onSuccess(JSONObject mineResponse) {
                        myOnlineStoryIds.clear();
                        JSONArray mineItems=mineResponse.optJSONArray("items");
                        if(mineItems!=null) for(int j=0;j<mineItems.length();j++) {
                            JSONObject mine=mineItems.optJSONObject(j);
                            if(mine!=null) myOnlineStoryIds.add(mine.optLong("id"));
                        }
                        if(root!=null) showHome();
                    }
                    public void onError(String message) { if(root!=null) showHome(); }
                });
            }
            public void onError(String message) { /* local stories remain available when offline */ }
        });
    }

    private void openOnlineStory(Story story) {
        if(story.mediaId==null || story.mediaId.isEmpty()) {
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(story.userName+" — Story")
                .setMessage(story.text).setPositiveButton("Close",null);
            if(myOnlineStoryIds.contains(story.id)) dialog.setNegativeButton("Delete",(d,w)->deleteOnlineStory(story));
            dialog.show();
            return;
        }
        ApiClient.downloadMedia(this,story.mediaId,new ApiClient.MediaFileCallback(){
            public void onSuccess(File file) {
                if("video".equals(story.type)) {
                    try {
                        Uri uri=FileProvider.getUriForFile(MainActivity.this,getPackageName()+".fileprovider",file);
                        Intent view=new Intent(Intent.ACTION_VIEW); view.setDataAndType(uri,"video/*");
                        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); startActivity(view);
                    } catch(Exception ex) { info("Could not open this video story."); }
                } else {
                    ImageView image=new ImageView(MainActivity.this);
                    image.setImageURI(Uri.fromFile(file)); image.setAdjustViewBounds(true);
                    new AlertDialog.Builder(MainActivity.this).setTitle(story.userName+" — Story")
                        .setView(image).setMessage(story.text).setPositiveButton("Close",null)
                        .setNegativeButton(myOnlineStoryIds.contains(story.id)?"Delete":"Close",(d,w)->{
                            if(myOnlineStoryIds.contains(story.id)) deleteOnlineStory(story);
                        }).show();
                }
            }
            public void onError(String message) { info("Story load failed: "+message); }
        });
    }

    private void deleteOnlineStory(Story story) {
        ApiClient.deleteStory(this,story.id,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                onlineStories.remove(story); myOnlineStoryIds.remove(story.id); showHome();
                info("Story deleted for everyone.");
            }
            public void onError(String message) { info("Could not delete story: "+message); }
        });
    }

    private void pickStoryMedia(String mime) {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(mime); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent,703);
    }

    private void openLocalStory(Story story) {
        if(story.media!=null && !story.media.isEmpty()) {
            Uri uri=Uri.parse(story.media);
            if("video".equals(story.type)) {
                try {
                    Intent view=new Intent(Intent.ACTION_VIEW);
                    Uri shareUri=uri;
                    if("file".equalsIgnoreCase(uri.getScheme())) {
                        shareUri=FileProvider.getUriForFile(this,getPackageName()+".fileprovider",
                                new File(uri.getPath()));
                    }
                    view.setDataAndType(shareUri,"video/*");
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(view);
                } catch(Exception ex) { info("No video player is available."); }
                return;
            }
            ImageView image=new ImageView(this);
            image.setImageURI(uri); image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            new AlertDialog.Builder(this).setTitle("Your Photo Story").setView(image)
                    .setMessage(story.text==null?"":story.text)
                    .setPositiveButton("Close",null)
                    .setNegativeButton("Delete",(d,w)->deleteLocalStory(story)).show();
        } else {
            new AlertDialog.Builder(this).setTitle("Your RAVIKO Story")
                    .setMessage(story.text)
                    .setPositiveButton("Close",null)
                    .setNegativeButton("Delete",(d,w)->deleteLocalStory(story)).show();
        }
    }

    private void deleteLocalStory(Story story) {
        if(story.media!=null && !story.media.isEmpty()) {
            try { File file=new File(Uri.parse(story.media).getPath()); if(file.exists()) file.delete(); }
            catch(Exception ignored) {}
        }
        localStories.remove(story); saveStories(); showHome();
    }

    private void createTextStory() {
        EditText input = new EditText(this);
        input.setHint("Share a quick update with your community");
        input.setMinLines(3);
        new AlertDialog.Builder(this).setTitle("Create RAVIKO Story").setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Publish", (d,w) -> {
                    String value=input.getText().toString().trim();
                    if(value.isEmpty()){ info("Write something before publishing your story."); return; }
                    if(!ApiClient.getBaseUrl(this).isEmpty() && !ApiClient.getToken(this).isEmpty()) {
                        ApiClient.createStory(this,value,"","",new ApiClient.Callback(){
                            public void onSuccess(JSONObject response) { loadOnlineStories(); info("Your story is shared online."); }
                            public void onError(String message) { info("Online publish failed: "+message); }
                        });
                    } else {
                        localStories.add(0,new Story(value,System.currentTimeMillis()));
                        saveStories(); showHome();
                        info("Server is not connected. Story saved only on this phone.");
                    }
                }).show();
    }

    private void saveStories() {
        JSONArray array=new JSONArray();
        try {
            for(Story story:localStories) {
                JSONObject item=new JSONObject();
                item.put("text",story.text);
                item.put("createdAt",story.createdAt);
                item.put("media",story.media==null?"":story.media);
                item.put("type",story.type==null?"":story.type);
                array.put(item);
            }
            prefs.edit().putString("stories",array.toString()).apply();
        } catch(Exception ignored) { }
    }

    private void loadStories() {
        localStories.clear();
        try {
            JSONArray array=new JSONArray(prefs.getString("stories","[]"));
            long now=System.currentTimeMillis();
            for(int i=0;i<array.length();i++) {
                JSONObject item=array.optJSONObject(i);
                if(item==null) continue;
                long created=item.optLong("createdAt",0);
                // RAVIKO stories stay saved until the owner explicitly deletes them.
                localStories.add(new Story(item.optString("text",""),item.optString("media",""),
                        item.optString("type",""),created>0?created:now));
            }
        } catch(Exception ignored) { }
    }

    private void showSavedPosts() {
        base("My Saved Collection");
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column();
        list.setPadding(12, 10, 12, 10);
        int count = 0;
        for (Post post : posts) {
            if (!post.saved) continue;
            count++;
            LinearLayout card = column();
            card.setPadding(14, 12, 14, 12);
            card.setBackground(panelShape(Color.WHITE, 16));
            if (post.body != null && !post.body.trim().isEmpty())
                card.addView(label(post.body, 15, Color.rgb(35,45,58), false));
            if (post.media != null && !post.media.isEmpty()) {
                card.addView(label("Attached " + ("video".equals(post.type) ? "video" : "photo"), 12,
                        Color.rgb(105,119,139), false));
            }
            Button remove = actionButton("Remove from saved", Color.rgb(239,246,255), Color.rgb(35,104,210));
            remove.setOnClickListener(v -> {
                post.saved = false;
                savePosts();
                showSavedPosts();
            });
            card.addView(remove);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.setMargins(0, 5, 0, 7);
            list.addView(card, params);
        }
        if (count == 0) list.addView(label("Your saved posts will appear here.", 14, Color.GRAY, false));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        addNav();
    }

    private void showPostOptions(Post post, View anchorView, TextView postBodyView) {
        String[] options = {
                "Show more / Show less",
                post.saved ? "Remove from saved collection" : "Save to my collection",
                "Report this post",
                "More options"
        };
        new AlertDialog.Builder(this)
                .setTitle("RAVIKO post tools")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        if (postBodyView != null) {
                            postBodyView.setMaxLines(postBodyView.getMaxLines() == 3
                                    ? Integer.MAX_VALUE : 3);
                        } else {
                            info("This post has no long text to expand.");
                        }
                    } else if (which == 1) {
                        post.saved = !post.saved;
                        savePosts();
                        info(post.saved ? "Saved to your RAVIKO collection." : "Removed from your saved collection.");
                        showHome();
                    } else if (which == 2) {
                        reportLocalPost(post);
                    } else if (which == 3) {
                        showMorePostOptions(post);
                    }
                }).show();
    }

    private void showMorePostOptions(Post post) {
        String[] moreOptions = {"Copy post text", "Share post", "Hide this post"};
        new AlertDialog.Builder(this).setTitle("More RAVIKO options")
                .setItems(moreOptions, (dialog, which) -> {
                    if (which == 0) {
                        String text = post.body == null ? "" : post.body;
                        if (post.media != null && !post.media.isEmpty()) text += "\\n" + post.media;
                        android.content.ClipboardManager clipboard =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("RAVIKO post", text));
                            info("Post details copied.");
                        }
                    } else if (which == 1) {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_TEXT, (post.body == null ? "" : post.body) + "\\nShared from RAVIKO");
                        startActivity(Intent.createChooser(send, "Share from RAVIKO"));
                    } else if (which == 2) {
                        new AlertDialog.Builder(this).setTitle("Hide this post?")
                                .setMessage("This post will be removed from this device's feed. Other members' feeds are not affected.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Hide", (d, w) -> {
                                    posts.remove(post);
                                    savePosts();
                                    showHome();
                                }).show();
                    }
                }).show();
    }

    private void reportLocalPost(Post post) {
        String[] reasons = {"Spam or misleading", "Harassment or abuse", "Inappropriate image or video", "Other"};
        new AlertDialog.Builder(this).setTitle("Why are you reporting this post?")
                .setItems(reasons, (dialog, which) -> {
                    String reason = reasons[which];
                    String reports = prefs.getString("local_post_reports", "");
                    String entry = (post.body == null ? "" : post.body) + " | " + reason;
                    prefs.edit().putString("local_post_reports", reports + "\\n" + entry).apply();
                    info("Your report has been noted on this device. Online moderation requires a connected RAVIKO server.");
                }).show();
    }

    private void composePost() {
        pendingMedia = null; pendingType = "";
        EditText input = new EditText(this); input.setHint("What would you like to share?");
        input.setMinLines(2);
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
        if (resultCode != RESULT_OK || data == null) return;
        if(requestCode==703) {
            Uri selected=data.getData();
            if(selected==null){ info("The selected story media could not be opened."); return; }
            String mime=getContentResolver().getType(selected);
            if(mime==null) mime="image/*";
            if(!mime.startsWith("image/") && !mime.startsWith("video/")) {
                info("Please select a photo or video."); return;
            }
            try {
                Uri local=copyMediaIntoAppStorage(selected,mime);
                String kind=mime.startsWith("video/")?"video":"image";
                if(!ApiClient.getBaseUrl(this).isEmpty() && !ApiClient.getToken(this).isEmpty()) {
                    ApiClient.uploadMedia(this,local,new ApiClient.Callback(){
                        public void onSuccess(JSONObject upload) {
                            String mediaId=upload.optString("id","");
                            if(mediaId.isEmpty()){ info("Server did not return the uploaded media ID."); return; }
                            ApiClient.createStory(MainActivity.this,"",mediaId,"",new ApiClient.Callback(){
                                public void onSuccess(JSONObject result) { loadOnlineStories(); info("Your "+kind+" story is shared online."); }
                                public void onError(String message) { info("Story record failed: "+message); }
                            });
                        }
                        public void onError(String message) { info("Story upload failed: "+message); }
                    });
                } else {
                    localStories.add(0,new Story("",local.toString(),kind,System.currentTimeMillis()));
                    saveStories(); showHome();
                    info("Server not connected. "+(kind.equals("video")?"Video":"Photo")+" story saved only on this phone.");
                }
            } catch(Exception ex) { info("Could not import story media: "+ex.getMessage()); }
            return;
        }
        if (requestCode == PICK_MEDIA || requestCode == RECORD_VIDEO) {
            Uri selected=data.getData();
            if(selected==null) { info("The selected media could not be opened."); return; }
            String mime=requestCode==RECORD_VIDEO?"video/mp4":getContentResolver().getType(selected);
            pendingType=(mime!=null&&mime.startsWith("video/"))?"video":"image";
            try {
                pendingMedia=copyMediaIntoAppStorage(selected,mime);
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
                o.put("body", p.body); o.put("media", p.media); o.put("type", p.type); o.put("liked", p.liked); o.put("saved", p.saved); o.put("reaction", p.reaction);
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
                Post loaded = new Post(o.optString("body"), o.optString("media"), o.optString("type"), o.optBoolean("liked"), o.optBoolean("saved"));
                loaded.reaction = o.optString("reaction", "");
                posts.add(loaded);
            }
        } catch (Exception ignored) { posts.clear(); }
    }
    private void showVideos() {
        base("RAVIKO Videos");
        root.addView(label("Video Feed",20,blue,true));
        Button create=new Button(this); create.setText("＋ Videos Posts Create");
        create.setOnClickListener(v->composePost()); root.addView(create);
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=column();
        TextView onlineHeading=label("Online Videos",16,blue,true); list.addView(onlineHeading);
        TextView onlineStatus=label("Loading videos from RAVIKO…",12,Color.DKGRAY,false); list.addView(onlineStatus);
        ApiClient.loadFeed(this,0,50,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                JSONArray items=response.optJSONArray("items"); int onlineCount=0;
                if(items!=null) for(int i=0;i<items.length();i++) {
                    JSONObject post=items.optJSONObject(i); if(post==null) continue;
                    String mediaId=post.optString("mediaId","");
                    String mediaType=post.optString("mediaType","");
                    if(mediaId.isEmpty() || !mediaType.startsWith("video/")) continue;
                    onlineCount++;
                    LinearLayout card=column(); card.setPadding(dp(12),dp(10),dp(12),dp(10));
                    card.setBackground(panelShape(Color.WHITE,14));
                    card.addView(label(post.optString("name","RAVIKO Member"),14,blue,true));
                    if(!post.optString("body","").isEmpty()) card.addView(label(post.optString("body",""),15,Color.BLACK,false));
                    TextView loading=label("Loading video…",12,Color.DKGRAY,false); card.addView(loading);
                    ApiClient.downloadMedia(MainActivity.this,mediaId,new ApiClient.MediaFileCallback(){
                        public void onSuccess(File file) {
                            if(isFinishing()||isDestroyed()) return;
                            card.removeView(loading);
                            VideoView video=new VideoView(MainActivity.this);
                            video.setVideoPath(file.getAbsolutePath());
                            MediaController controls=new MediaController(MainActivity.this);
                            controls.setAnchorView(video); video.setMediaController(controls);
                            video.setOnErrorListener((mp,what,extra)->{ info("This video format could not be played."); return true; });
                            card.addView(video,new LinearLayout.LayoutParams(-1,dp(230)));
                        }
                        public void onError(String message) { loading.setText("Video unavailable: "+message); }
                    });
                    list.addView(card,new LinearLayout.LayoutParams(-1,-2));
                    View gap=new View(MainActivity.this); list.addView(gap,new LinearLayout.LayoutParams(1,dp(8)));
                }
                onlineStatus.setText(onlineCount==0?"No online videos yet.":"Showing "+onlineCount+" online videos.");
            }
            public void onError(String message) { onlineStatus.setText("Connect to RAVIKO server to load online videos."); }
        });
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
        addProfileAction(actions,"Saved Collection","Revisit posts you bookmarked",()->showSavedPosts());
        addProfileAction(actions,"My Stories","View and delete your saved stories",()->showMyStories());
        addProfileAction(actions,"Online Profile","View photo, bio, and followers",()->loadOnlineProfile());
        addProfileAction(actions,"Edit Profile","Update your name and bio",()->editOnlineProfile());
        addProfileAction(actions,"Find People & Follow","Connect with new people",()->searchPeople());
        addProfileAction(actions,"Search All Posts","Find public posts and posts shared with you",()->searchPosts());
        addProfileAction(actions,"My Chats & Messages","Open private conversations",()->loadChats());
        addProfileAction(actions,"New Group Chat","Create your group",()->createGroupChatDialog());
        addProfileAction(actions,"My Groups","View your group conversations and open a group chat",()->loadGroups());
        addProfileAction(actions,"Friend Requests","View Incoming Requests",()->loadFriendRequests());
        addProfileAction(actions,"Blocked Members","View or unblock blocked members",()->loadBlockedMembers());
        addProfileAction(actions,"Notifications","See updates about new activity",()->loadNotifications());
        addProfileAction(actions,"Creator Professional Dashboard","View followers, posts, and monetization status",()->creatorDashboard());
        addProfileAction(actions,"Server Settings","Configure and test your online connection",()->serverSettings());
        addProfileAction(actions,"Clear Demo Posts","Delete only local posts saved on this device",()->new AlertDialog.Builder(this)
            .setMessage("Do you want to delete all local demo posts?")
            .setNegativeButton("No",null).setPositiveButton("Yes",(d,w)->{posts.clear();savePosts();showHome();}).show());
        content.addView(actions);

        TextView privacySection=label("Privacy & Account Controls",18,Color.rgb(25,45,70),true);
        privacySection.setPadding(3,18,3,5);
        content.addView(privacySection);
        LinearLayout privacyActions=column();
        addProfileAction(privacyActions,"Profile Visibility","Choose Public, Followers Only, or Private. This setting applies to your online profile when the server is connected.",()->editOnlineProfile());
        addProfileAction(privacyActions,"Blocked Members","Review members you blocked and unblock them when needed.",()->loadBlockedMembers());
        addProfileAction(privacyActions,"Account Sign-out","End your RAVIKO session on this device and revoke the online session when the server is reachable.",()->{
            if(ApiClient.getToken(this).isEmpty()){ info("You are already signed out."); return; }
            new AlertDialog.Builder(this).setTitle("Sign out of RAVIKO?")
                .setMessage("You can sign in again later. Your locally saved posts and stories will remain on this device.")
                .setNegativeButton("Cancel",null).setPositiveButton("Sign Out",(d,w)->
                    ApiClient.request(this,"POST","/api/auth/logout",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ApiClient.clearToken(MainActivity.this);info("You have been signed out.");showProfile();}
                        public void onError(String message){ApiClient.clearToken(MainActivity.this);info("Signed out on this device. Server session could not be confirmed: "+message);showProfile();}
                    })).show();
        });
        content.addView(privacyActions);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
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
                avatar.setHint("Profile Photo HTTPS URL"); avatar.setText(p.optString("avatarUrl",""));
                Spinner visibility=new Spinner(MainActivity.this);
                String[] visibilityOptions={"Public","Followers Only","Private"};
                ArrayAdapter<String> visibilityAdapter=new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_item,visibilityOptions);
                visibilityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); visibility.setAdapter(visibilityAdapter);
                String currentVisibility=p.optString("visibility","public"); visibility.setSelection("private".equals(currentVisibility)?2:("followers".equals(currentVisibility)?1:0));
                EditText cover=new EditText(MainActivity.this); cover.setSingleLine(true);
                cover.setHint("Cover Photo HTTPS URL"); cover.setText(p.optString("coverUrl",""));
                panel.addView(name); panel.addView(bio); panel.addView(avatar); panel.addView(cover);
                panel.addView(label("Who can see your profile?",14,Color.DKGRAY,true)); panel.addView(visibility);
                new AlertDialog.Builder(MainActivity.this).setTitle("Edit Profile")
                    .setMessage("Photo links are currently saved as URLs. Direct photo uploads will be added later.")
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

    private void searchRavikoPosts() {
        EditText query=new EditText(this);
        query.setSingleLine(true);
        query.setHint("Search words in your RAVIKO posts");
        new AlertDialog.Builder(this).setTitle("Search RAVIKO Posts").setView(query)
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Search",(d,w)->{
                    String term=query.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                    if(term.isEmpty()){ info("Enter a word to search."); return; }
                    base("Search Results");
                    ScrollView scroll=new ScrollView(this);
                    LinearLayout list=column();
                    list.setPadding(dp(12),dp(10),dp(12),dp(10));
                    int count=0;
                    for(Post post:posts){
                        String body=post.body==null?"":post.body;
                        if(!body.toLowerCase(java.util.Locale.ROOT).contains(term)) continue;
                        count++;
                        LinearLayout card=column();
                        card.setPadding(dp(14),dp(12),dp(14),dp(12));
                        card.setBackground(panelShape(Color.WHITE,16));
                        card.addView(label(body,15,Color.rgb(35,45,58),false));
                        if(post.media!=null&&!post.media.isEmpty())
                            card.addView(label("Attached "+("video".equals(post.type)?"video":"photo"),12,Color.GRAY,false));
                        Button save=actionButton(post.saved?"✓ Saved":"☆ Save",Color.rgb(239,246,255),Color.rgb(35,104,210));
                        save.setOnClickListener(v->{
                            post.saved=!post.saved;
                            savePosts();
                            save.setText(post.saved?"✓ Saved":"☆ Save");
                        });
                        card.addView(save);
                        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
                        params.setMargins(0,dp(4),0,dp(8));
                        list.addView(card,params);
                    }
                    if(count==0) list.addView(label("No matching posts found on this device.",14,Color.GRAY,false));
                    scroll.addView(list);
                    root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
                    addNav();
                }).show();
    }

    private void searchPosts() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to search RAVIKO posts."); return; }
        EditText query=new EditText(this); query.setSingleLine(true); query.setHint("Search words in posts (at least 2 characters)");
        new AlertDialog.Builder(this).setTitle("Search RAVIKO Posts").setView(query)
            .setNegativeButton("Close",null).setPositiveButton("Search",(d,w)->{
                String q=query.getText().toString().trim();
                if(q.length()<2){ info("Enter at least 2 characters."); return; }
                try {
                    String encoded=java.net.URLEncoder.encode(q,"UTF-8");
                    ApiClient.request(this,"GET","/api/posts/search?q="+encoded+"&limit=30",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){
                            JSONArray rows=result.optJSONArray("items");
                            if(rows==null||rows.length()==0){ info("No matching posts found."); return; }
                            ArrayList<String> entries=new ArrayList<>();
                            for(int i=0;i<rows.length();i++){
                                JSONObject post=rows.optJSONObject(i);
                                if(post==null) continue;
                                String body=post.optString("body","");
                                if(body.length()>150) body=body.substring(0,147)+"...";
                                entries.add(post.optString("name","RAVIKO Member")+"  ·  "+body
                                    +"\n♥ "+post.optInt("likeCount",0)+"   Comments "+post.optInt("commentCount",0));
                            }
                            new AlertDialog.Builder(MainActivity.this).setTitle("Search Results ("+entries.size()+")")
                                .setItems(entries.toArray(new String[0]),(dialog,index)->info(entries.get(index)))
                                .setPositiveButton("Close",null).show();
                        }
                        public void onError(String error){ info("Post search failed: "+error); }
                    });
                } catch(Exception e){ info("Could not prepare search query."); }
            }).show();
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
        EditText ids=new EditText(this); ids.setHint("Member IDs, separated by commas (e.g. 12,15)");
        ids.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        panel.addView(title); panel.addView(ids);
        new AlertDialog.Builder(this).setTitle("New Group Chat").setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Create",(d,w)->{
                try {
                    JSONArray members=new JSONArray();
                    for(String part:ids.getText().toString().split(",")){
                        String value=part.trim(); if(!value.isEmpty()) members.put(Long.parseLong(value));
                    }
                    if(members.length()<2){ info("Enter at least two other member IDs for the group."); return; }
                    JSONObject payload=new JSONObject(); payload.put("memberIds",members);
                    payload.put("title",title.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/chats",payload,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ info("Group chat created."); openChat(result.optLong("id"),result.optString("title","RAVIKO Group")); }
                        public void onError(String error){ info("Could not create group: "+error); }
                    });
                } catch(Exception e){ info("Enter valid member IDs, e.g. 12,15"); }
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


    private void loadGroups() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view your groups."); return; }
        ApiClient.request(this,"GET","/api/chats",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                ArrayList<JSONObject> groups=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                if(rows!=null) for(int i=0;i<rows.length();i++){
                    JSONObject chat=rows.optJSONObject(i);
                    if(chat!=null && "group".equalsIgnoreCase(chat.optString("type",""))){
                        groups.add(chat);
                        String title=chat.optString("title","").trim();
                        if(title.isEmpty()) title="RAVIKO Group #"+chat.optLong("id");
                        String last=chat.optString("lastMessage","");
                        names.add(title+(last.isEmpty()?"":"\\n"+last));
                    }
                }
                if(groups.isEmpty()){
                    new AlertDialog.Builder(MainActivity.this).setTitle("My Groups")
                        .setMessage("You are not a member of any group chat yet. Create a group and invite members to start one.")
                        .setPositiveButton("Create Group",(d,w)->createGroupChatDialog())
                        .setNegativeButton("Close",null).show();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("My Groups")
                    .setItems(names.toArray(new String[0]),(d,index)->{
                        JSONObject selected=groups.get(index);
                        openChat(selected.optLong("id"),selected.optString("title","RAVIKO Group"));
                    })
                    .setPositiveButton("Create Group",(d,w)->createGroupChatDialog())
                    .setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load groups: "+error); }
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
                        openChat(selected.optLong("id"),selected.optString("title","RAVIKO Chat"));
                    }).setPositiveButton("Refresh", (d,w)->loadChats()).setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load chats: "+error); }
        });
    }

    private void openChat(long chatId,String title) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/messages?limit=50",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                StringBuilder history=new StringBuilder();
                if(rows!=null) for(int i=rows.length()-1;i>=0;i--){
                    JSONObject m=rows.optJSONObject(i);
                    if(m!=null) history.append(m.optString("senderName","Member")).append(": ")
                        .append(m.optString("body","")).append("\n\n");
                }
                showChatComposer(chatId,title,history.toString());
            }
            public void onError(String error){ info("Could not load messages: "+error); }
        });
    }

    private void showChatComposer(long chatId,String title,String history) {
        LinearLayout panel=column(); panel.setPadding(12,10,12,10);
        LinearLayout heading=column(); heading.setPadding(14,12,14,12);
        heading.setBackground(panelShape(Color.rgb(20,55,98),16));
        heading.addView(label(title,17,Color.WHITE,true));
        heading.addView(label("RAVIKO Private Chat",12,Color.rgb(220,233,248),false));
        panel.addView(heading);
        TextView messages=label(history.isEmpty()?"Start this conversation.\nSend your first message.":history,14,Color.rgb(45,58,75),false);
        messages.setPadding(12,12,12,12);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.addView(messages);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,0,1);
        sp.topMargin=8; sp.bottomMargin=8; panel.addView(scroll,sp);
        LinearLayout composer=new LinearLayout(this); composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        EditText input=new EditText(this); input.setHint("Write a message…"); input.setMinLines(1); input.setMaxLines(4);
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        Button send=actionButton("Send  ➤",Color.rgb(25,91,155),Color.WHITE);
        composer.addView(send); panel.addView(composer);
        final AlertDialog dialog=new AlertDialog.Builder(this).setTitle("RAVIKO Chat")
            .setView(panel).setNegativeButton("Close",null)
            .setNeutralButton("↻ Refresh",(d,w)->openChat(chatId,title)).create();
        send.setOnClickListener(v->{
            String body=input.getText().toString().trim();
            if(body.isEmpty()) return;
            send.setEnabled(false);
            JSONObject payload=new JSONObject();
            try{payload.put("body",body);}catch(Exception ignored){}
            ApiClient.request(this,"POST","/api/chats/"+chatId+"/messages",payload,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject result){ dialog.dismiss(); info("Message sent."); openChat(chatId,title); }
                public void onError(String error){ send.setEnabled(true); info("Could not send message: "+error); }
            });
        });
        dialog.show();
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
                        info("Login successful."); loadOnlineStories(); showProfile();
                    }
                    public void onError(String message){ info("Login failed: "+message); }
                });
            }).show();
    }

    private void registerDialog() {
        LinearLayout panel=column();
        EditText name=new EditText(this); name.setHint("Your Name"); name.setSingleLine(true);
        EditText email=new EditText(this); email.setHint("Email"); email.setSingleLine(true);
        email.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password=new EditText(this); password.setHint("Password (at least 8 characters)"); password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(name); panel.addView(email); panel.addView(password);
        new AlertDialog.Builder(this).setTitle("Create RAVIKO Account").setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Register",(d,w)->{
                ApiClient.register(this,name.getText().toString().trim(),email.getText().toString().trim(),password.getText().toString(),new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        ApiClient.saveToken(MainActivity.this,result.optString("token",""));
                        info("Account created and logged in."); loadOnlineStories(); showProfile();
                    }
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

    private void info(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK",null).show();
    }
}