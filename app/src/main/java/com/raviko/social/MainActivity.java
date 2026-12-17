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
    private boolean pickingProfilePhoto = false;
    private boolean creatingStory = false;
    private static final int RECORD_VIDEO = 702;
    private SharedPreferences prefs;
    private String currentUserName = "RAVIKO Member";
    private long currentUserId = -1L;
    private String currentUserAvatarUrl = "";
    private final ArrayList<ExoPlayer> activePlayers = new ArrayList<>();
    private final ArrayList<android.widget.FrameLayout> feedVideoFrames = new ArrayList<>();
    private final ArrayList<ExoPlayer> feedVideoPlayers = new ArrayList<>();
    private ScrollView activeFeedScroll;
    private final ArrayList<VideoView> activePreviewViews = new ArrayList<>();
    private boolean rebuildFeedAfterFullscreen = false;
    private android.widget.FrameLayout activeFullscreenOverlay;
    private PlayerView activeFullscreenPlayerView;
    private android.widget.FrameLayout activeFullscreenOrigin;
    private ExoPlayer activeFullscreenPlayer;

    private static class Post {
        String body, media, type;
        long onlineId;
        boolean liked, disliked;
        Post(String body, String media, String type, boolean liked) {
            this(body,media,type,liked,0L);
        }
        Post(String body, String media, String type, boolean liked, long onlineId) {
            this.body = body; this.media = media; this.type = type; this.liked = liked; this.onlineId=onlineId;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("raviko_local", MODE_PRIVATE);
        // Wake the free Render API in the background after an authenticated app launch,
        // so the first media upload is less likely to pay the server cold-start delay.
        if (!ApiClient.getToken(this).isEmpty()) {
            ApiClient.health(this, new ApiClient.Callback() {
                public void onSuccess(JSONObject response) { }
                public void onError(String message) { }
            });
        }
        currentUserName = prefs.getString("raviko_profile_name", "RAVIKO Member");
        currentUserAvatarUrl = prefs.getString("raviko_profile_avatar", "");
        loadPosts();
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

        String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (shared == null) shared = "";
        shared = shared.trim();
        Uri sharedMedia = null;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                sharedMedia = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            } else {
                //noinspection deprecation
                sharedMedia = (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM);
            }
            if (sharedMedia == null && intent.getClipData() != null
                    && intent.getClipData().getItemCount() > 0) {
                sharedMedia = intent.getClipData().getItemAt(0).getUri();
            }
        } catch (Exception ex) {
            android.util.Log.w("RAVIKO", "Could not read shared media URI", ex);
        }

        String localPath = "";
        String type = "";
        if (sharedMedia != null) {
            try {
                String mime = intent.getType();
                if (mime == null || mime.trim().isEmpty()) mime = getContentResolver().getType(sharedMedia);
                type = mime != null && mime.toLowerCase(java.util.Locale.ROOT).startsWith("video/")
                        ? "video" : "image";
                Uri copied = copyMediaIntoAppStorage(sharedMedia, mime);
                localPath = copied.toString();
            } catch (Exception ex) {
                android.util.Log.e("RAVIKO", "Incoming shared media could not be copied", ex);
                info("The shared file could not be imported. Please save it to your phone and share it again.");
            }
        }

        if (shared.isEmpty() && localPath.isEmpty()) return false;
        boolean duplicate = false;
        for (Post post : posts) {
            if (shared.equals(post.body) && localPath.equals(post.media)) { duplicate = true; break; }
        }
        if (!duplicate) posts.add(0, new Post(shared, localPath, type, false));
        savePosts();
        return true;
    }

    private String extractFacebookUrl(String text) {
        if (text == null) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "https?://(?:www\\.|m\\.)?facebook\\.com/[^\\s<>]+",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        if (!matcher.find()) return "";
        String url = matcher.group();
        while (url.endsWith(".") || url.endsWith(",") || url.endsWith(")") || url.endsWith("]"))
            url = url.substring(0, url.length() - 1);
        return url;
    }

    private void addFacebookVideoPreview(LinearLayout card, String facebookUrl) {
        TextView heading = label("Facebook video preview", 13, Color.rgb(70, 85, 105), true);
        heading.setPadding(3, 8, 3, 4);
        card.addView(heading);
        WebView web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());
        String embedUrl = "https://www.facebook.com/plugins/video.php?href="
                + Uri.encode(facebookUrl) + "&show_text=0&width=560";
        String html = "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;background:#000;display:flex;justify-content:center;align-items:center;min-height:100vh'>"
                + "<iframe src='" + embedUrl + "' width='100%' height='240' style='border:0;overflow:hidden' "
                + "scrolling='no' frameborder='0' allow='autoplay; clipboard-write; encrypted-media; picture-in-picture; web-share' allowfullscreen='true'></iframe>"
                + "</body></html>";
        web.loadDataWithBaseURL("https://www.facebook.com/", html, "text/html", "UTF-8", null);
        card.addView(web, new LinearLayout.LayoutParams(-1, dp(250)));
        Button open = actionButton("Open video in Facebook", Color.rgb(35, 104, 210), Color.WHITE);
        open.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(facebookUrl))); }
            catch (Exception ex) { info("Facebook link could not be opened."); }
        });
        card.addView(open, new LinearLayout.LayoutParams(-1, -2));
        card.addView(label("Note: Facebook only allows previews of public videos. Private or login-required videos open in Facebook.",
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

        // Original RAVIKO brand bar: compact controls, mint identity and no copied platform marks.
        LinearLayout top=new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16),dp(8),dp(14),dp(8));
        top.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(16,39,57),Color.rgb(25,83,78)}));
        TextView brand=label("RAVIKO",26,Color.rgb(151,239,210),true);
        brand.setSingleLine(true);
        brand.setIncludeFontPadding(false);
        brand.setPadding(0,0,dp(8),0);
        top.addView(brand,new LinearLayout.LayoutParams(0,dp(46),1));
        TextView create=centeredLabel("＋",25,Color.WHITE,true);
        create.setBackground(panelShape(0x22FFFFFF,22));
        create.setOnClickListener(v->composePost());
        TextView search=centeredLabel("⌕",26,Color.WHITE,true);
        search.setBackground(panelShape(0x22FFFFFF,22));
        search.setOnClickListener(v->searchPeople());
        TextView inbox=centeredLabel("✉",20,Color.WHITE,true);
        inbox.setBackground(panelShape(0x22FFFFFF,22));
        inbox.setOnClickListener(v->loadChats());
        for(TextView control:new TextView[]{create,search,inbox}){
            LinearLayout.LayoutParams controlParams=new LinearLayout.LayoutParams(dp(42),dp(42));
            controlParams.setMargins(dp(5),0,0,0);
            top.addView(control,controlParams);
        }
        root.addView(top);

        // RAVIKO discovery navigation
        LinearLayout tabs=new LinearLayout(this);
        tabs.setGravity(android.view.Gravity.CENTER);
        tabs.setBackgroundColor(Color.WHITE);
        String[][] tabData={{"⌂","Home"},{"▷","Watch"},{"♙","People"},{"◉","Activity"},{"◇","Me"}};
        for(int i=0;i<tabData.length;i++){
            final int index=i;
            LinearLayout tab=column();
            tab.setGravity(android.view.Gravity.CENTER);
            TextView icon=centeredLabel(tabData[i][0],22,i==0?Color.rgb(25,126,151):Color.rgb(78,91,105),true);
            TextView caption=centeredLabel(tabData[i][1],11,i==0?Color.rgb(25,126,151):Color.rgb(90,98,108),true);
            // Navigation labels must not inherit the large default label padding.
            // Keep the icon and caption inside the fixed-height tab on compact screens.
            icon.setPadding(0,0,0,0);
            caption.setPadding(0,0,0,0);
            icon.setIncludeFontPadding(false);
            caption.setIncludeFontPadding(false);
            icon.setSingleLine(true);
            caption.setSingleLine(true);
            tab.setClipChildren(false);
            tab.addView(icon); tab.addView(caption);
            if(i==0){ View line=new View(this);line.setBackgroundColor(Color.rgb(25,126,151));tab.addView(line,new LinearLayout.LayoutParams(-1,dp(3))); }
            tab.setOnClickListener(v->{
                pauseFeedAudio();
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
        activeFeedScroll = scroll;
        scroll.setFillViewport(false);
        scroll.setOnScrollChangeListener((android.view.View v,int sx,int sy,int oldSx,int oldSy)->{
            updateFeedVideoPlayback(scroll);
        });
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(() -> updateFeedVideoPlayback(scroll));
        scroll.post(() -> updateFeedVideoPlayback(scroll));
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

        // RAVIKO quick discovery shortcuts: compact, swipeable and distinct from other apps.
        HorizontalScrollView shortcutScroll=new HorizontalScrollView(this);
        shortcutScroll.setHorizontalScrollBarEnabled(false);
        shortcutScroll.setBackgroundColor(Color.WHITE);
        LinearLayout shortcutRow=new LinearLayout(this);
        shortcutRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        shortcutRow.setPadding(dp(12),dp(5),dp(12),dp(10));
        String[][] shortcuts={{"▶","Watch videos"},{"⌕","Find people"},{"♧","Communities"},{"＋","Create post"}};
        int[] shortcutColors={Color.rgb(225,240,255),Color.rgb(236,232,255),Color.rgb(230,247,239),Color.rgb(255,241,224)};
        for(int i=0;i<shortcuts.length;i++){
            final int action=i;
            LinearLayout chip=new LinearLayout(this);
            chip.setGravity(android.view.Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(11),dp(8),dp(13),dp(8));
            chip.setBackground(panelShape(shortcutColors[i],22));
            TextView symbol=centeredLabel(shortcuts[i][0],17,Color.rgb(35,92,160),true);
            chip.addView(symbol,new LinearLayout.LayoutParams(dp(25),dp(25)));
            TextView caption=label(shortcuts[i][1],12,Color.rgb(38,48,62),true);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,-2);
            cp.leftMargin=dp(5);
            chip.addView(caption,cp);
            LinearLayout.LayoutParams chipParams=new LinearLayout.LayoutParams(-2,dp(42));
            chipParams.setMargins(0,0,dp(8),0);
            shortcutRow.addView(chip,chipParams);
            chip.setOnClickListener(v->{
                if(action==0) showVideos();
                else if(action==1) searchPeople();
                else if(action==2) loadCommunities();
                else composePost();
            });
        }
        shortcutScroll.addView(shortcutRow);
        content.addView(shortcutScroll);

        View separator=new View(this);separator.setBackgroundColor(Color.rgb(226,228,232));
        content.addView(separator,new LinearLayout.LayoutParams(-1,dp(7)));

        // Stories strip (story publishing is not yet enabled)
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
        ownStory.setOnClickListener(v->createStory());
        LinearLayout emptyStory=column();
        emptyStory.setGravity(android.view.Gravity.CENTER);
        emptyStory.setBackground(panelShape(Color.rgb(239,242,246),14));
        emptyStory.addView(centeredLabel("View Stories",13,Color.rgb(35,75,115),true));
        emptyStory.addView(centeredLabel("From people you follow",10,Color.GRAY,false));
        LinearLayout.LayoutParams es=new LinearLayout.LayoutParams(dp(145),dp(170));
        es.setMargins(0,0,dp(8),0);
        storyRow.addView(emptyStory,es);
        emptyStory.setOnClickListener(v->loadStories());
        storyScroll.addView(storyRow);
        storySection.addView(storyScroll);
        content.addView(storySection);

        // Swipeable RAVIKO Spotlight video shelf, built only from videos already in the feed.
        LinearLayout spotlight=column();
        spotlight.setPadding(0,dp(12),0,dp(12));
        spotlight.setBackgroundColor(Color.WHITE);
        LinearLayout spotlightHeader=new LinearLayout(this);
        spotlightHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        spotlightHeader.setPadding(dp(14),0,dp(14),dp(9));
        TextView spotlightTitle=label("RAVIKO Spotlight",17,Color.rgb(28,35,45),true);
        spotlightHeader.addView(spotlightTitle,new LinearLayout.LayoutParams(0,-2,1));
        TextView seeAll=label("See all  ›",12,Color.rgb(24,119,242),true);
        spotlightHeader.addView(seeAll);
        seeAll.setOnClickListener(v->showVideos());
        spotlight.addView(spotlightHeader);
        HorizontalScrollView videoShelf=new HorizontalScrollView(this);
        videoShelf.setHorizontalScrollBarEnabled(false);
        LinearLayout videoShelfRow=new LinearLayout(this);
        videoShelfRow.setPadding(dp(12),0,dp(12),0);
        int spotlightCount=0;
        for(Post videoPost:posts){
            if(videoPost==null || !"video".equalsIgnoreCase(videoPost.type)
                    || videoPost.media==null || videoPost.media.trim().isEmpty()) continue;
            android.widget.FrameLayout tile=new android.widget.FrameLayout(this);
            tile.setBackground(panelShape(Color.rgb(28,42,62),16));
            tile.setClipToOutline(true);
            ImageView cover=new ImageView(this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            try{
                Uri coverUri=Uri.parse(videoPost.media);
                if("file".equalsIgnoreCase(coverUri.getScheme())){
                    Bitmap frame=extractVideoFrame(new java.io.File(coverUri.getPath()));
                    if(frame!=null) cover.setImageBitmap(frame);
                }
            }catch(Exception ignored){}
            tile.addView(cover,new android.widget.FrameLayout.LayoutParams(-1,-1));

            // Muted, looping inline preview gives the shelf motion while the user browses.
            // Tapping the tile opens the full-screen player with sound.
            VideoView preview=new VideoView(this);
            activePreviewViews.add(preview);
            preview.setVideoURI(Uri.parse(videoPost.media));
            preview.setBackgroundColor(Color.TRANSPARENT);
            preview.setOnPreparedListener(mp->{
                mp.setVolume(0f,0f);
                mp.setLooping(true);
                preview.start();
            });
            preview.setOnErrorListener((mp,what,extra)->true);
            tile.addView(preview,new android.widget.FrameLayout.LayoutParams(-1,-1));
            TextView soundHint=centeredLabel("🔇",14,Color.WHITE,true);
            soundHint.setBackground(panelShape(0x99000000,18));
            android.widget.FrameLayout.LayoutParams soundParams=new android.widget.FrameLayout.LayoutParams(dp(32),dp(32),android.view.Gravity.TOP|android.view.Gravity.RIGHT);
            soundParams.setMargins(0,dp(5),dp(5),0);
            tile.addView(soundHint,soundParams);
            View tint=new View(this);
            tint.setBackgroundColor(0x22000000);
            tile.addView(tint,new android.widget.FrameLayout.LayoutParams(-1,-1));
            TextView play=centeredLabel("▶",24,Color.WHITE,true);
            play.setBackground(panelShape(0x99000000,28));
            tile.addView(play,new android.widget.FrameLayout.LayoutParams(dp(48),dp(48),android.view.Gravity.CENTER));
            TextView caption=label(videoPost.body==null||videoPost.body.trim().isEmpty()?"Watch RAVIKO video":videoPost.body,12,Color.WHITE,true);
            caption.setMaxLines(2);
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            caption.setPadding(dp(9),dp(20),dp(9),dp(8));
            caption.setBackgroundColor(0x99000000);
            tile.addView(caption,new android.widget.FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM));
            LinearLayout.LayoutParams tileParams=new LinearLayout.LayoutParams(dp(154),dp(116));
            tileParams.setMargins(0,0,dp(9),0);
            videoShelfRow.addView(tile,tileParams);
            tile.setOnClickListener(v->{
                try{preview.stopPlayback();}catch(Exception ignored){}
                openFullscreenVideo(videoPost);
            });
            spotlightCount++;
        }
        if(spotlightCount==0){
            LinearLayout empty=column();
            empty.setGravity(android.view.Gravity.CENTER_VERTICAL);
            empty.setPadding(dp(15),dp(10),dp(15),dp(10));
            empty.setBackground(panelShape(Color.rgb(241,245,250),14));
            empty.addView(label("Your video highlights will appear here. Share a video to start your Spotlight.",13,Color.rgb(92,103,118),false));
            videoShelfRow.addView(empty,new LinearLayout.LayoutParams(dp(270),dp(86)));
        }
        videoShelf.addView(videoShelfRow);
        spotlight.addView(videoShelf);
        content.addView(spotlight);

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
        // Edge-to-edge feed: do not reserve horizontal gutters around video posts.
        feed.setPadding(0,0,0,dp(10));
        renderPosts();
        content.addView(feed);
        refreshCurrentUserProfile();
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        // Trigger initial viewport evaluation so the first visible feed video starts automatically.
        scroll.post(()->{scroll.scrollBy(0,1);scroll.scrollBy(0,-1);});
    }
    private void loadOnlineFeed() {
        ApiClient.loadFeed(this,0,20,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                JSONArray items=response.optJSONArray("items");
                if(items==null || items.length()==0){ info("There are no posts in the online feed yet."); return; }
                LinearLayout list=column();
                for(int i=0;i<items.length();i++){
                    JSONObject post=items.optJSONObject(i); if(post==null) continue;
                    LinearLayout card=column(); card.setPadding(0,dp(10),0,dp(10)); card.setBackgroundColor(Color.WHITE);
                    LinearLayout postHeader=new LinearLayout(MainActivity.this);
                    postHeader.setGravity(android.view.Gravity.CENTER_VERTICAL); postHeader.setPadding(dp(12),dp(5),dp(12),dp(5));
                    TextView author=label(post.optString("name","RAVIKO Member"),16,blue,true);
                    postHeader.addView(author,new LinearLayout.LayoutParams(0,-2,1));
                    TextView menu=label("•••",22,Color.DKGRAY,true); menu.setPadding(dp(12),dp(4),dp(8),dp(4));
                    postHeader.addView(menu);
                    card.addView(postHeader);
                    TextView bodyText=label(post.optString("body",""),16,Color.BLACK,false);
                    menu.setOnClickListener(v->showOnlinePostMenu(post,bodyText));
                    bodyText.setPadding(dp(12),dp(4),dp(12),dp(8));
                    bodyText.setMaxLines(4); bodyText.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    card.addView(bodyText);
                    if(post.optString("body","").length()>150){
                        TextView expand=label("Show more",14,blue,true); expand.setPadding(dp(12),0,dp(12),dp(8)); card.addView(expand);
                        expand.setOnClickListener(v->{boolean more=bodyText.getMaxLines()==4;bodyText.setMaxLines(more?Integer.MAX_VALUE:4);bodyText.setEllipsize(more?null:android.text.TextUtils.TruncateAt.END);expand.setText(more?"Show less":"Show more");});
                    }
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
                                    image.setBackgroundColor(Color.WHITE);
                                    // Preserve the original photo aspect ratio at full feed width.
                                    card.addView(image,new LinearLayout.LayoutParams(-1,-2));
                                }
                            }
                            public void onError(String error){if(!isFinishing()&&!isDestroyed()) loading.setText("Media unavailable: "+error);}
                        });
                    }
                    TextView counts=label("♥ "+post.optInt("likeCount",0)+"   ·   👎 "+post.optInt("dislikeCount",0)+"   ·   Comments "+post.optInt("commentCount",0)+"   ·   Views "+post.optInt("viewsCount",0),13,Color.DKGRAY,false);
                    card.addView(counts);
                    LinearLayout primaryActions=new LinearLayout(MainActivity.this);
                    String viewerReaction=post.optString("viewerReaction","");
                    Button like=actionButton("♥ "+("like".equals(viewerReaction)?"Liked":"Like"),Color.rgb(232,241,251),Color.rgb(25,83,145));
                    Button dislike=actionButton("👎 "+("dislike".equals(viewerReaction)?"Disliked":"Dislike"),Color.rgb(247,239,239),Color.rgb(145,65,65));
                    like.setOnClickListener(v->onlineReaction(post.optLong("id"),"like",counts,like,dislike));
                    dislike.setOnClickListener(v->onlineReaction(post.optLong("id"),"dislike",counts,like,dislike));
                    Button comment=actionButton("Comment",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    comment.setOnClickListener(v->onlineComments(post.optLong("id")));
                    primaryActions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(dislike,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
                    card.addView(primaryActions);
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
                    cp.setMargins(0,dp(4),0,dp(4)); list.addView(card,cp);
                    View separator=new View(MainActivity.this); separator.setBackgroundColor(Color.rgb(225,228,232));
                    list.addView(separator,new LinearLayout.LayoutParams(-1,dp(7)));
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(list);
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO News Feed").setView(scroll)
                    .setPositiveButton("Close",null).show();
            }
            public void onError(String message){ info("Could not load online feed: "+message); }
        });
    }

    private boolean isOnlinePostSaved(long postId) {
        return prefs.getStringSet("raviko_saved_online_posts",new java.util.HashSet<String>()).contains(String.valueOf(postId));
    }
    private void toggleOnlinePostSaved(long postId) {
        java.util.Set<String> saved=new java.util.HashSet<>(prefs.getStringSet("raviko_saved_online_posts",new java.util.HashSet<String>()));
        String key=String.valueOf(postId);
        if(saved.contains(key)) saved.remove(key); else saved.add(key);
        prefs.edit().putStringSet("raviko_saved_online_posts",saved).apply();
        info(saved.contains(key)?"Post saved on this device.":"Post removed from Saved on this device.");
    }
    private void showOnlinePostMenu(JSONObject post,TextView bodyText) {
        long id=post.optLong("id"),ownerId=post.optLong("userId");
        String owner=post.optString("name","RAVIKO Member");
        boolean own=ownerId==currentUserId;
        String[] options={"Show more","Show less",isOnlinePostSaved(id)?"Unsave post":"Save post","Report post","Report to group admins","More options"};
        new AlertDialog.Builder(this).setItems(options,(dialog,which)->{
            if(which==0||which==1){ boolean show=which==0; bodyText.setMaxLines(show?Integer.MAX_VALUE:4); bodyText.setEllipsize(show?null:android.text.TextUtils.TruncateAt.END); }
            else if(which==2) toggleOnlinePostSaved(id);
            else if(which==3) reportOnlinePost(id);
            else if(which==4) reportOnlinePost(id);
            else if(which==5){
                java.util.ArrayList<String> more=new java.util.ArrayList<>();
                if(own){more.add("Edit post");more.add("Delete post");}
                else more.add("Block author");
                new AlertDialog.Builder(this).setTitle("More options").setItems(more.toArray(new String[0]),(d,n)->{
                    String selected=more.get(n);
                    if("Edit post".equals(selected)) editOnlinePost(id,post.optString("body",""));
                    else if("Delete post".equals(selected)) deleteOnlinePost(id);
                    else blockPerson(ownerId,owner);
                }).setNegativeButton("Cancel",null).show();
            }
        }).setNegativeButton("Close",null).show();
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

    private void onlineReaction(long postId,String reaction,TextView counts,Button like,Button dislike) {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to react to posts."); return; }
        JSONObject body=new JSONObject();
        try{body.put("reaction",reaction);}catch(Exception ignored){}
        ApiClient.request(this,"POST","/api/posts/"+postId+"/reaction",body,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                counts.setText("♥ "+result.optInt("likeCount",0)+"   ·   👎 "+result.optInt("dislikeCount",0)+"   ·   Reaction saved");
                like.setText("♥ "+(result.optBoolean("liked")?"Liked":"Like"));
                dislike.setText("👎 "+(result.optBoolean("disliked")?"Disliked":"Dislike"));
            }
            public void onError(String message){ info("Could not update reaction: "+message); }
        });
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
        String sourceName="";
        try(android.database.Cursor cursor=getContentResolver().query(source,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) {
                int index=cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if(index>=0 && cursor.getString(index)!=null) sourceName=cursor.getString(index).toLowerCase(java.util.Locale.ROOT);
            }
        } catch(Exception ignored) { }
        String mime=type==null?"":type.toLowerCase(java.util.Locale.ROOT);
        boolean video=mime.startsWith("video/") || sourceName.matches(".*\\.(mp4|m4v|mov|3gp|3gpp|webm|mkv|avi)$");
        String extension=".jpg";
        if(video) {
            if(sourceName.endsWith(".mov")) extension=".mov";
            else if(sourceName.endsWith(".3gp")||sourceName.endsWith(".3gpp")) extension=".3gp";
            else if(sourceName.endsWith(".webm")) extension=".webm";
            else if(sourceName.endsWith(".mkv")) extension=".mkv";
            else if(sourceName.endsWith(".avi")) extension=".avi";
            else extension=".mp4";
        } else if(sourceName.endsWith(".png")) extension=".png";
        else if(sourceName.endsWith(".webp")) extension=".webp";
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

    // Stop feed video audio immediately when the user navigates to another screen.
    private void pauseFeedAudio() {
        for (ExoPlayer player : feedVideoPlayers) {
            try {
                player.setPlayWhenReady(false);
                player.setVolume(0f);
            } catch (Exception ignored) {}
        }
    }

    private void updateFeedVideoPlayback(ScrollView scroll) {
        if (scroll == null || feedVideoPlayers.isEmpty()) return;
        // Fail closed: no audio unless the Activity and feed viewport are actually visible.
        android.graphics.Rect viewport = new android.graphics.Rect();
        boolean viewportVisible = hasWindowFocus()
                && getWindow().getDecorView().getWindowVisibility() == View.VISIBLE
                && scroll.isShown()
                && scroll.getGlobalVisibleRect(viewport);
        int best = -1;
        float bestVisible = 0f;
        if (viewportVisible) {
            for (int i = 0; i < feedVideoFrames.size() && i < feedVideoPlayers.size(); i++) {
                android.widget.FrameLayout frame = feedVideoFrames.get(i);
                android.graphics.Rect visibleFrame = new android.graphics.Rect();
                if (!frame.isShown() || frame.getWindowVisibility() != View.VISIBLE
                        || !frame.getGlobalVisibleRect(visibleFrame)) continue;
                if (!visibleFrame.intersect(viewport)) continue;
                long visibleArea = (long) visibleFrame.width() * visibleFrame.height();
                long totalArea = (long) Math.max(1, frame.getWidth()) * Math.max(1, frame.getHeight());
                float visibleFraction = visibleArea / (float) totalArea;
                if (visibleFraction > bestVisible) {
                    bestVisible = visibleFraction;
                    best = i;
                }
            }
        }
        boolean hasVisibleVideo = viewportVisible && best >= 0 && bestVisible >= 0.55f;
        for (int i = 0; i < feedVideoPlayers.size(); i++) {
            ExoPlayer player = feedVideoPlayers.get(i);
            boolean isActive = hasVisibleVideo && i == best;
            // Always mute first; then enable sound only on the one visible video.
            player.setVolume(0f);
            player.setPlayWhenReady(isActive);
            if (isActive) player.setVolume(1f);
        }
    }

    private void releasePlayers() {
        feedVideoFrames.clear();
        feedVideoPlayers.clear();
        for (VideoView preview : activePreviewViews) {
            try { preview.stopPlayback(); } catch (Exception ignored) {}
        }
        activePreviewViews.clear();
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
                @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize videoSize) {
                    if (videoSize.width <= 0 || videoSize.height <= 0) return;
                    // Match the feed frame to the source video's aspect ratio. This removes
                    // the black side bars on portrait clips without stretching or cropping them.
                    parent.post(() -> {
                        int frameWidth = parent.getWidth();
                        if (frameWidth <= 0) return;
                        float videoAspect = (videoSize.width * videoSize.pixelWidthHeightRatio)
                                / (float) videoSize.height;
                        if (videoAspect <= 0f) return;
                        int targetHeight = Math.max(dp(160),
                                Math.round(frameWidth / videoAspect));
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
        pauseFeedAudio();
        for (ExoPlayer player : activePlayers) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (activeFeedScroll != null) {
            activeFeedScroll.post(() -> updateFeedVideoPlayback(activeFeedScroll));
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            pauseFeedAudio();
        } else if (activeFeedScroll != null) {
            activeFeedScroll.post(() -> updateFeedVideoPlayback(activeFeedScroll));
        }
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

    private void refreshCurrentUserProfile() {
        if(ApiClient.getToken(this).isEmpty()) return;
        ApiClient.request(this,"GET","/api/profile",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject profile){
                currentUserId=profile.optLong("id",-1L);
                String name=profile.optString("name", "RAVIKO Member").trim();
                String avatar=profile.optString("avatarUrl", "").trim();
                if(name.isEmpty()) name="RAVIKO Member";
                boolean changed=!name.equals(currentUserName)||!avatar.equals(currentUserAvatarUrl);
                currentUserName=name;
                currentUserAvatarUrl=avatar;
                prefs.edit().putString("raviko_profile_name",name)
                    .putString("raviko_profile_avatar",avatar).apply();
                // Always redraw feed headers after the authoritative profile fetch.
                // The upload callback may already have updated the cached URL before this request returns.
                if(feed!=null) renderPosts();
            }
            public void onError(String error){
                android.util.Log.w("RAVIKO","Could not refresh current profile for post headers: "+error);
            }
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
            LinearLayout card = column(); card.setBackground(panelShape(Color.WHITE,18));
            boolean edgeToEdgeVideo = "video".equalsIgnoreCase(post.type) && post.media != null && !post.media.isEmpty();
            card.setPadding(edgeToEdgeVideo ? 0 : dp(12), edgeToEdgeVideo ? 0 : dp(10), edgeToEdgeVideo ? 0 : dp(12), edgeToEdgeVideo ? 0 : dp(10));
            if(edgeToEdgeVideo) card.setBackgroundColor(Color.BLACK);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1,-2);
            // A clearer separation between consecutive posts, without changing the feed layout.
            cp.setMargins(0,dp(16),0,dp(16));
            LinearLayout author=new LinearLayout(this); author.setGravity(android.view.Gravity.CENTER_VERTICAL);
            android.widget.FrameLayout avatarFrame=new android.widget.FrameLayout(this);
            avatarFrame.setBackground(panelShape(Color.rgb(24,119,242),30));
            avatarFrame.setClipToOutline(true);
            ImageView avatarPhoto=new ImageView(this);
            avatarPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatarFrame.addView(avatarPhoto,new android.widget.FrameLayout.LayoutParams(-1,-1));
            TextView avatarInitial=centeredLabel(
                    currentUserName.isEmpty()||"RAVIKO Member".equals(currentUserName)?"R":currentUserName.substring(0,1).toUpperCase(),
                    17,Color.WHITE,true);
            avatarInitial.setBackground(panelShape(Color.rgb(151,239,210),30));
            avatarFrame.addView(avatarInitial,new android.widget.FrameLayout.LayoutParams(-1,-1));
            if(!currentUserAvatarUrl.isEmpty()){
                avatarInitial.setVisibility(View.GONE);
                loadRemoteImage(avatarPhoto,currentUserAvatarUrl);
                avatarPhoto.setBackground(panelShape(Color.rgb(24,119,242),30));
                avatarPhoto.setClipToOutline(true);
            }
            author.addView(avatarFrame,new LinearLayout.LayoutParams(dp(46),dp(46)));
            LinearLayout identity=column(); identity.setPadding(dp(10),0,0,0);
            identity.addView(label(currentUserName,15,Color.rgb(28,35,45),true));
            identity.addView(label("Just now  ·  🌐",11,Color.rgb(105,113,125),false));
            author.addView(identity);
            TextView more=label("⋯",23,Color.rgb(90,98,108),true);
            more.setGravity(android.view.Gravity.CENTER);
            more.setContentDescription("Post options: Edit or Delete");
            more.setOnClickListener(v->showLocalPostOptions(post));
            author.addView(more,new LinearLayout.LayoutParams(dp(44),dp(44)));
            card.addView(author);
            String facebookUrl = extractFacebookUrl(post.body);
            String displayBody = post.body == null ? "" : post.body;
            if (!facebookUrl.isEmpty()) displayBody = displayBody.replace(facebookUrl, "").trim();
            if (!displayBody.isEmpty()) {
                TextView body=label(displayBody,16,Color.rgb(35,45,58),false);
                body.setPadding(3,12,3,12); card.addView(body);
            }
            if (post.media != null && !post.media.isEmpty()) {
                Uri mediaUri = Uri.parse(post.media);
                if ("video".equals(post.type)) {
                    // Feed autoplay: only the most-visible video plays, muted, while scrolling.
                    android.widget.FrameLayout videoFrame=new android.widget.FrameLayout(this);
                    videoFrame.setBackgroundColor(Color.BLACK);
                    videoFrame.setClipToOutline(true);
                    // Large portrait-first feed video, matching the supplied reference.
                    int screenHeight=getResources().getDisplayMetrics().heightPixels;
                    int videoWidth=getResources().getDisplayMetrics().widthPixels;
                    int videoHeight=Math.min((int)(videoWidth*16f/9f), (int)(screenHeight*0.78f));
                    videoHeight=Math.max(dp(420),videoHeight);
                    // Match the device's full available width exactly; remove all card/feed side insets.
                    LinearLayout.LayoutParams videoParams=new LinearLayout.LayoutParams(-1,videoHeight);
                    videoParams.setMargins(0,0,0,0);
                    videoFrame.setLayoutParams(videoParams);
                    PlayerView inlinePlayerView=new PlayerView(this);
                    inlinePlayerView.setUseController(false);
                    // Fill the full feed width like Instagram; crop excess frame edges instead of showing side bars.
                    inlinePlayerView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
                    videoFrame.addView(inlinePlayerView,new android.widget.FrameLayout.LayoutParams(-1,-1));
                    ExoPlayer inlinePlayer=new ExoPlayer.Builder(this).build();
                    activePlayers.add(inlinePlayer);
                    feedVideoFrames.add(videoFrame);
                    feedVideoPlayers.add(inlinePlayer);
                    inlinePlayerView.setPlayer(inlinePlayer);
                    inlinePlayer.setMediaItem(MediaItem.fromUri(mediaUri));
                    inlinePlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
                    // Start silent. The visibility manager enables sound only after confirming this video is on-screen.
                    inlinePlayer.setVolume(0f);
                    inlinePlayer.setPlayWhenReady(false);
                    inlinePlayer.addListener(new Player.Listener(){
                        @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize size){
                            if(size.width<=0||size.height<=0) return;
                            videoFrame.post(()->{
                                int available=videoFrame.getWidth();
                                if(available<=0) return;
                                float ratio=(size.width*size.pixelWidthHeightRatio)/(float)size.height;
                                if(ratio<=0f) return;
                                int desired=Math.max(dp(220),Math.min((int)(getResources().getDisplayMetrics().heightPixels*0.72f),
                                        Math.round(available/ratio)));
                                android.view.ViewGroup.LayoutParams params=videoFrame.getLayoutParams();
                                if(params!=null&&params.height!=desired){params.height=desired;videoFrame.setLayoutParams(params);}
                            });
                        }
                    });
                    inlinePlayer.prepare();
                    TextView soundToggle=centeredLabel("🔊",14,Color.WHITE,true);
                    soundToggle.setBackground(panelShape(0x99000000,18));
                    android.widget.FrameLayout.LayoutParams soundParams=new android.widget.FrameLayout.LayoutParams(dp(42),dp(36),android.view.Gravity.TOP|android.view.Gravity.RIGHT);
                    soundParams.setMargins(0,dp(8),dp(8),0);
                    videoFrame.addView(soundToggle,soundParams);
                    soundToggle.setOnClickListener(v->{
                        boolean muted=inlinePlayer.getVolume()==0f;
                        inlinePlayer.setVolume(muted?1f:0f);
                        soundToggle.setText(muted?"🔊":"🔇");
                    });

                    // Reels-style creator strip over the video, with RAVIKO identity.
                    LinearLayout creatorOverlay=new LinearLayout(this);
                    creatorOverlay.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    creatorOverlay.setPadding(dp(12),dp(10),dp(12),dp(10));
                    creatorOverlay.setBackgroundColor(0x55000000);
                    TextView creatorAvatar=centeredLabel(
                            currentUserName.isEmpty()?"R":currentUserName.substring(0,1).toUpperCase(),
                            15,Color.WHITE,true);
                    creatorAvatar.setBackground(panelShape(Color.rgb(30,105,145),24));
                    creatorOverlay.addView(creatorAvatar,new LinearLayout.LayoutParams(dp(38),dp(38)));
                    TextView creatorName=label(currentUserName,14,Color.WHITE,true);
                    creatorName.setPadding(dp(9),0,dp(8),0);
                    creatorOverlay.addView(creatorName,new LinearLayout.LayoutParams(0,-2,1));
                    Button follow=actionButton("Follow",0x66FFFFFF,Color.WHITE);
                    follow.setTextSize(12);
                    follow.setOnClickListener(v->searchPeople());
                    creatorOverlay.addView(follow,new LinearLayout.LayoutParams(dp(82),dp(36)));
                    android.widget.FrameLayout.LayoutParams creatorParams=
                            new android.widget.FrameLayout.LayoutParams(-1,-2,android.view.Gravity.TOP);
                    videoFrame.addView(creatorOverlay,creatorParams);

                    String videoCaption=post.body==null?"":post.body.trim();
                    if(!videoCaption.isEmpty()){
                        TextView caption=label(videoCaption,16,Color.WHITE,true);
                        caption.setMaxLines(3);
                        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        caption.setPadding(dp(14),dp(12),dp(60),dp(16));
                        caption.setShadowLayer(3f,1f,1f,Color.BLACK);
                        android.widget.FrameLayout.LayoutParams captionParams=
                                new android.widget.FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM);
                        videoFrame.addView(caption,captionParams);
                    }
                    // Show fullscreen in the Activity's existing window. A Dialog creates
                    // another window; moving a SurfaceView across windows can crash on some devices.
                    View.OnClickListener openFullscreen = v -> {
                        for (ExoPlayer otherPlayer : activePlayers) {
                            if (otherPlayer != inlinePlayer) {
                                try { otherPlayer.pause(); } catch (Exception ignored) {}
                            }
                        }
                        try {
                            openFeedVideoFullscreen(post, inlinePlayer, inlinePlayerView, videoFrame);
                        } catch (RuntimeException error) {
                            android.util.Log.e("RAVIKO", "Fullscreen video launch failed", error);
                            Toast.makeText(MainActivity.this,
                                    "Video could not be opened: " + error.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    };
                    videoFrame.setOnClickListener(openFullscreen);
                    inlinePlayerView.setOnClickListener(openFullscreen);
                    card.addView(videoFrame);
                } else {
                    ImageView image = new ImageView(this);
                    image.setImageURI(mediaUri);
                    image.setAdjustViewBounds(true);
                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    image.setBackgroundColor(Color.WHITE);
                    image.setCropToPadding(false);
                    // Let the full photo height follow its actual aspect ratio, like a social feed.
                    card.addView(image, new LinearLayout.LayoutParams(-1, -2));
                }
            } else if (!facebookUrl.isEmpty()) {
                addFacebookVideoPreview(card, facebookUrl);
            }
            View divider=new View(this); divider.setBackgroundColor(Color.rgb(235,239,244));
            LinearLayout.LayoutParams dividerParams=new LinearLayout.LayoutParams(-1,1);
            dividerParams.topMargin=dp(6); dividerParams.bottomMargin=dp(2); card.addView(divider,dividerParams);
            LinearLayout actions = new LinearLayout(this);
            actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
            actions.setPadding(dp(10),dp(4),dp(10),dp(4));
            actions.setBackgroundColor(Color.WHITE);
            TextView like=centeredLabel(post.liked ? "♥\nLike" : "♡\nLike",20,
                    post.liked?Color.rgb(225,45,90):Color.rgb(55,60,68),true);
            TextView dislike=centeredLabel("👎\nDislike",18,
                    post.disliked?Color.rgb(35,105,190):Color.rgb(55,60,68),false);
            TextView comment=centeredLabel("▢\nComment",19,Color.rgb(55,60,68),false);
            TextView share=centeredLabel("➤\nShare",19,Color.rgb(55,60,68),false);
            TextView[] actionItems={like,dislike,comment,share};
            for(TextView item:actionItems){
                item.setBackgroundColor(Color.TRANSPARENT);
                item.setClickable(true);
                item.setFocusable(true);
                item.setTextSize(11);
                item.setLineSpacing(0f,0.9f);
                LinearLayout.LayoutParams actionParams=new LinearLayout.LayoutParams(0,dp(54),1);
                actionParams.setMargins(dp(3),0,dp(3),0);
                actions.addView(item,actionParams);
            }
            like.setOnClickListener(v -> {
                post.liked = !post.liked;
                if(post.liked) post.disliked = false;
                like.setText(post.liked ? "♥\nLike" : "♡\nLike");
                like.setTextColor(post.liked?Color.rgb(225,45,90):Color.rgb(55,60,68));
                dislike.setTextColor(post.disliked?Color.rgb(35,105,190):Color.rgb(55,60,68));
                savePosts();
            });
            dislike.setOnClickListener(v -> {
                post.disliked = !post.disliked;
                if(post.disliked) post.liked = false;
                dislike.setTextColor(post.disliked?Color.rgb(35,105,190):Color.rgb(55,60,68));
                like.setText(post.liked ? "♥\nLike" : "♡\nLike");
                like.setTextColor(post.liked?Color.rgb(225,45,90):Color.rgb(55,60,68));
                savePosts();
            });
            comment.setOnClickListener(v -> info("Comments will be available when an online server is connected."));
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
            card.addView(actions); feed.addView(card,cp);
        }
    }

    // Fullscreen overlay hosted in the same Activity window to avoid SurfaceView
    // reparenting across Dialog windows (a cause of immediate playback crashes).
    private void openFeedVideoFullscreen(Post post, ExoPlayer player, PlayerView playerView,
                                          android.widget.FrameLayout origin) {
        if (activeFullscreenOverlay != null) return;
        android.view.View contentView = findViewById(android.R.id.content);
        if (!(contentView instanceof android.widget.FrameLayout)) {
            throw new IllegalStateException("Fullscreen container is unavailable");
        }
        android.widget.FrameLayout content = (android.widget.FrameLayout) contentView;
        android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        overlay.setBackgroundColor(Color.BLACK);
        android.view.ViewParent parent = playerView.getParent();
        if (parent instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) parent).removeView(playerView);
        }
        playerView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
        overlay.addView(playerView, new android.widget.FrameLayout.LayoutParams(-1, -1));
        content.addView(overlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        activeFullscreenOverlay = overlay;
        activeFullscreenPlayerView = playerView;
        activeFullscreenOrigin = origin;
        activeFullscreenPlayer = player;
        player.play();

        android.widget.LinearLayout top = new android.widget.LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        top.setBackgroundColor(0x55000000);
        android.widget.TextView back = label("‹", 36, Color.WHITE, true);
        top.addView(back, new android.widget.LinearLayout.LayoutParams(dp(52), dp(52)));
        android.widget.TextView title = label("RAVIKO", 16, Color.WHITE, true);
        top.addView(title);
        overlay.addView(top, new android.widget.FrameLayout.LayoutParams(-1, -2,
                android.view.Gravity.TOP));
        back.setOnClickListener(v -> closeFeedVideoFullscreen());

        android.widget.LinearLayout rail = new android.widget.LinearLayout(this);
        rail.setOrientation(android.widget.LinearLayout.VERTICAL);
        rail.setGravity(android.view.Gravity.CENTER);
        rail.setPadding(dp(3), dp(8), dp(3), dp(8));
        rail.setBackgroundColor(0x33000000);
        android.widget.TextView like = label(post.liked ? "♥\nLiked" : "♡\nLike", 13, Color.WHITE, true);
        android.widget.TextView dislike = label("👎\nDislike", 12, Color.WHITE, true);
        android.widget.TextView comment = label("💬\nComment", 12, Color.WHITE, true);
        android.widget.TextView share = label("➦\nShare", 12, Color.WHITE, true);
        android.widget.TextView save = label(isVideoSaved(post) ? "▣\nSaved" : "▢\nSave", 12, Color.WHITE, true);
        for (android.widget.TextView item : new android.widget.TextView[]{like, dislike, comment, share, save}) {
            item.setGravity(android.view.Gravity.CENTER);
            rail.addView(item, new android.widget.LinearLayout.LayoutParams(dp(68), dp(62)));
        }
        overlay.addView(rail, new android.widget.FrameLayout.LayoutParams(dp(72), -2,
                android.view.Gravity.RIGHT | android.view.Gravity.CENTER_VERTICAL));
        like.setOnClickListener(v -> {
            post.liked = !post.liked;
            like.setText(post.liked ? "♥\nLiked" : "♡\nLike");
            savePosts();
        });
        dislike.setOnClickListener(v -> info("Dislike selected."));
        comment.setOnClickListener(v -> showLocalVideoCommentDialog(post));
        share.setOnClickListener(v -> shareVideo(Uri.parse(post.media), post.body));
        save.setOnClickListener(v -> {
            toggleVideoSaved(post);
            save.setText(isVideoSaved(post) ? "▣\nSaved" : "▢\nSave");
        });

        android.widget.LinearLayout bottom = new android.widget.LinearLayout(this);
        bottom.setOrientation(android.widget.LinearLayout.VERTICAL);
        bottom.setPadding(dp(14), dp(24), dp(84), dp(14));
        bottom.setBackgroundColor(0x88000000);
        bottom.addView(label("●  RAVIKO Member", 15, Color.WHITE, true));
        bottom.addView(label(post.body == null || post.body.trim().isEmpty()
                ? "RAVIKO video" : post.body, 14, Color.WHITE, false));
        overlay.addView(bottom, new android.widget.FrameLayout.LayoutParams(-1, -2,
                android.view.Gravity.BOTTOM));
        int oldFlags = getWindow().getDecorView().getSystemUiVisibility();
        overlay.setTag(oldFlags);
        getWindow().getDecorView().setSystemUiVisibility(
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void closeFeedVideoFullscreen() {
        if (activeFullscreenOverlay == null) return;
        android.widget.FrameLayout overlay = activeFullscreenOverlay;
        PlayerView playerView = activeFullscreenPlayerView;
        android.widget.FrameLayout origin = activeFullscreenOrigin;
        ExoPlayer player = activeFullscreenPlayer;
        android.view.View contentView = findViewById(android.R.id.content);
        if (playerView != null && playerView.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) playerView.getParent()).removeView(playerView);
        }
        if (playerView != null && origin != null) {
            playerView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            origin.addView(playerView, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        if (contentView instanceof android.widget.FrameLayout) {
            ((android.widget.FrameLayout) contentView).removeView(overlay);
        }
        Object flags = overlay.getTag();
        if (flags instanceof Integer) getWindow().getDecorView().setSystemUiVisibility((Integer) flags);
        activeFullscreenOverlay = null;
        activeFullscreenPlayerView = null;
        activeFullscreenOrigin = null;
        activeFullscreenPlayer = null;
        if (player != null) try { player.play(); } catch (Exception ignored) {}
    }

    @Override public void onBackPressed() {
        if (activeFullscreenOverlay != null) {
            closeFeedVideoFullscreen();
            return;
        }
        super.onBackPressed();
    }

    // Standalone entry point for video previews outside the feed.
    private void openFullscreenVideo(Post post) {
        openFullscreenVideo(post, null, null, null);
    }

    // Reuse the feed decoder while showing the tapped video full-screen.
    private void openFullscreenVideo(Post post, ExoPlayer existingPlayer,
                                     PlayerView existingView, android.widget.FrameLayout origin) {
        if (post == null || post.media == null || post.media.trim().isEmpty()) {
            info("Video is not available.");
            return;
        }
        final Uri mediaUri = Uri.parse(post.media);
        final android.app.Dialog dialog = new android.app.Dialog(
                this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);

        // Use the entire dialog stage for the opened video, not a source-sized preview.
        stage.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        final boolean reusingFeedPlayer = existingPlayer != null && existingView != null && origin != null;
        final ExoPlayer player;
        final PlayerView fullScreenPlayerView;
        if (reusingFeedPlayer) {
            player = existingPlayer;
            fullScreenPlayerView = existingView;
            android.view.ViewParent oldParent = fullScreenPlayerView.getParent();
            if (oldParent instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) oldParent).removeView(fullScreenPlayerView);
            }
            stage.addView(fullScreenPlayerView, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            player.play();
        } else {
            player = createVideoPlayer(mediaUri, stage, true);
            fullScreenPlayerView =
                    stage.getChildCount() > 0 && stage.getChildAt(0) instanceof PlayerView
                            ? (PlayerView) stage.getChildAt(0) : null;
        }
        if (fullScreenPlayerView != null) {
            fullScreenPlayerView.setResizeMode(
                    androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            fullScreenPlayerView.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.Gravity.CENTER));
        }

        // Top navigation: back, search and overflow.
        android.widget.LinearLayout top = new android.widget.LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));
        top.setBackgroundColor(0x55000000);
        android.widget.TextView back = label("‹", 34, Color.WHITE, true);
        android.widget.TextView search = label("⌕", 27, Color.WHITE, true);
        android.widget.TextView more = label("⋯", 30, Color.WHITE, true);
        top.addView(back, new android.widget.LinearLayout.LayoutParams(0, dp(48), 1));
        top.addView(search, new android.widget.LinearLayout.LayoutParams(dp(48), dp(48)));
        top.addView(more, new android.widget.LinearLayout.LayoutParams(dp(48), dp(48)));
        android.widget.FrameLayout.LayoutParams topParams = new android.widget.FrameLayout.LayoutParams(
                -1, -2, android.view.Gravity.TOP);
        stage.addView(top, topParams);
        back.setOnClickListener(v -> dialog.dismiss());
        search.setOnClickListener(v -> { dialog.dismiss(); searchPeople(); });
        more.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setItems(new String[]{"Share video", "Save video", "Report"}, (d, which) -> {
                    if (which == 0) shareVideo(mediaUri, post.body);
                    else if (which == 1) toggleVideoSaved(post);
                    else info("Report will be available with server moderation.");
                }).show());

        // Right-side interaction rail.
        android.widget.LinearLayout rail = new android.widget.LinearLayout(this);
        rail.setOrientation(android.widget.LinearLayout.VERTICAL);
        rail.setGravity(android.view.Gravity.CENTER);
        rail.setPadding(dp(3), dp(8), dp(3), dp(8));
        rail.setBackgroundColor(0x33000000);
        android.widget.TextView like = label(post.liked ? "♥\nLiked" : "👍\nLike", 13, Color.WHITE, true);
        final String dislikeKey = "raviko_disliked_" + videoLocalKey(post);
        final boolean[] disliked = {prefs.getBoolean(dislikeKey, false)};
        android.widget.TextView dislike = label(disliked[0] ? "👎\nDisliked" : "👎\nDislike", 12, Color.WHITE, true);
        android.widget.TextView comment = label("💬\nComment", 12, Color.WHITE, true);
        android.widget.TextView share = label("➦\nForward", 12, Color.WHITE, true);
        android.widget.TextView save = label(isVideoSaved(post) ? "▣\nSaved" : "▢\nSave", 12, Color.WHITE, true);
        for (android.widget.TextView item : new android.widget.TextView[]{like, dislike, comment, share, save}) {
            item.setGravity(android.view.Gravity.CENTER);
            rail.addView(item, new android.widget.LinearLayout.LayoutParams(dp(68), dp(62)));
        }
        android.widget.FrameLayout.LayoutParams railParams = new android.widget.FrameLayout.LayoutParams(
                dp(72), -2, android.view.Gravity.RIGHT | android.view.Gravity.CENTER_VERTICAL);
        stage.addView(rail, railParams);
        like.setOnClickListener(v -> {
            post.liked = !post.liked;
            if (post.liked && disliked[0]) {
                disliked[0] = false;
                prefs.edit().putBoolean(dislikeKey, false).apply();
                dislike.setText("👎\nDislike");
            }
            like.setText(post.liked ? "♥\nLiked" : "👍\nLike");
            savePosts();
        });
        dislike.setOnClickListener(v -> {
            disliked[0] = !disliked[0];
            if (disliked[0] && post.liked) {
                post.liked = false;
                savePosts();
                like.setText("👍\nLike");
            }
            prefs.edit().putBoolean(dislikeKey, disliked[0]).apply();
            dislike.setText(disliked[0] ? "👎\nDisliked" : "👎\nDislike");
        });
        comment.setOnClickListener(v -> showLocalVideoCommentDialog(post));
        share.setOnClickListener(v -> shareVideo(mediaUri, post.body));
        save.setOnClickListener(v -> {
            toggleVideoSaved(post);
            save.setText(isVideoSaved(post) ? "▣\nSaved" : "▢\nSave");
        });

        // Creator, caption and comment composer at the bottom.
        android.widget.LinearLayout bottom = new android.widget.LinearLayout(this);
        bottom.setOrientation(android.widget.LinearLayout.VERTICAL);
        bottom.setPadding(dp(12), dp(30), dp(84), dp(12));
        bottom.setBackgroundColor(0x99000000);
        android.widget.TextView creator = label("●  RAVIKO Member   ·   Follow", 15, Color.WHITE, true);
        creator.setOnClickListener(v -> toggleLocalFollow());
        android.widget.TextView caption = label(
                post.body == null || post.body.trim().isEmpty() ? "RAVIKO video" : post.body,
                14, Color.WHITE, false);
        bottom.addView(creator);
        bottom.addView(caption);
        android.widget.LinearLayout composer = new android.widget.LinearLayout(this);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFFDDDDDD);
        input.setHint("Add a comment…");
        input.setBackground(panelShape(0x55333333, 22));
        composer.addView(input, new android.widget.LinearLayout.LayoutParams(0, dp(44), 1));
        android.widget.TextView send = label("➤", 20, Color.WHITE, true);
        send.setGravity(android.view.Gravity.CENTER);
        composer.addView(send, new android.widget.LinearLayout.LayoutParams(dp(44), dp(44)));
        send.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (!value.isEmpty()) {
                saveLocalVideoComment(post, value);
                input.setText("");
                info("Comment saved on this device.");
            }
        });
        bottom.addView(composer);
        android.widget.FrameLayout.LayoutParams bottomParams = new android.widget.FrameLayout.LayoutParams(
                -1, -2, android.view.Gravity.BOTTOM);
        stage.addView(bottom, bottomParams);

        // The dialog root must fill the entire display; the one-argument overload
        // can measure this FrameLayout to the height of its overlay controls.
        dialog.setContentView(stage, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setOnDismissListener(d -> {
            if (reusingFeedPlayer) {
                if (fullScreenPlayerView.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) fullScreenPlayerView.getParent()).removeView(fullScreenPlayerView);
                }
                fullScreenPlayerView.setResizeMode(
                        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                origin.addView(fullScreenPlayerView, new android.widget.FrameLayout.LayoutParams(-1, -1));
                try { player.play(); } catch (Exception ignored) {}
            } else if (player != null) {
                activePlayers.remove(player);
                try { player.stop(); } catch (Exception ignored) {}
                try { player.release(); } catch (Exception ignored) {}
            }
        });
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            stage.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            if (fullScreenPlayerView != null) {
                fullScreenPlayerView.setResizeMode(
                        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                fullScreenPlayerView.requestLayout();
            }
            stage.requestLayout();
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            window.getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                    | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private String videoLocalKey(Post post) {
        return Integer.toHexString((post.media + "|" + post.body).hashCode());
    }

    private boolean isVideoSaved(Post post) {
        return prefs.getStringSet("raviko_saved_video_keys", new java.util.HashSet<String>())
                .contains(videoLocalKey(post));
    }

    private void toggleVideoSaved(Post post) {
        java.util.Set<String> saved = new java.util.HashSet<>(
                prefs.getStringSet("raviko_saved_video_keys", new java.util.HashSet<String>()));
        String key = videoLocalKey(post);
        if (saved.contains(key)) saved.remove(key); else saved.add(key);
        prefs.edit().putStringSet("raviko_saved_video_keys", saved).apply();
        info(saved.contains(key) ? "Video saved on this device." : "Video removed from Saved.");
    }

    private void toggleLocalFollow() {
        boolean followed = prefs.getBoolean("raviko_local_creator_followed", false);
        prefs.edit().putBoolean("raviko_local_creator_followed", !followed).apply();
        info(!followed ? "Following RAVIKO Member on this device." : "Unfollowed on this device.");
    }

    private void saveLocalVideoComment(Post post, String comment) {
        try {
            String key = "raviko_video_comments_" + videoLocalKey(post);
            JSONArray comments = new JSONArray(prefs.getString(key, "[]"));
            JSONObject item = new JSONObject();
            item.put("text", comment);
            item.put("createdAt", System.currentTimeMillis());
            comments.put(item);
            prefs.edit().putString(key, comments.toString()).apply();
        } catch (Exception ex) {
            info("Could not save comment.");
        }
    }

    private void showLocalVideoCommentDialog(Post post) {
        EditText input = new EditText(this);
        input.setHint("Write a comment");
        new AlertDialog.Builder(this).setTitle("Comment")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Send", (d, which) -> {
                    String value = input.getText().toString().trim();
                    if (!value.isEmpty()) {
                        saveLocalVideoComment(post, value);
                        info("Comment saved on this device.");
                    }
                }).show();
    }

    private void showLocalPostOptions(Post post) {
        if(post==null) return;
        new AlertDialog.Builder(this).setTitle("Post options")
            .setItems(new String[]{"Edit","Delete"},(dialog,which)->{
                if(which==0) editLocalPost(post);
                else if(which==1) deleteLocalPost(post);
            }).show();
    }

    private void editLocalPost(Post post) {
        EditText body=new EditText(this);
        body.setHint("Post text or caption");
        body.setMinLines(2);
        body.setText(post.body==null?"":post.body);
        new AlertDialog.Builder(this).setTitle("Edit your post").setView(body)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(dialog,which)->{
                String updated=body.getText().toString().trim();
                if(updated.isEmpty() && (post.media==null||post.media.isEmpty())){
                    info("Post cannot be empty."); return;
                }
                if(post.onlineId>0 && !ApiClient.getToken(this).isEmpty()){
                    JSONObject payload=new JSONObject();
                    try{payload.put("body",updated);}catch(Exception ignored){}
                    ApiClient.request(this,"PATCH","/api/posts/"+post.onlineId,payload,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){post.body=updated;savePosts();renderPosts();info("Post updated.");}
                        public void onError(String error){info("Could not update post: "+error);}
                    });
                } else {
                    post.body=updated; savePosts(); renderPosts();
                    info("Post updated on this device.");
                }
            }).show();
    }

    private void deleteLocalPost(Post post) {
        new AlertDialog.Builder(this).setTitle("Delete this post?")
            .setMessage(post.onlineId>0
                ?"This will delete your post from RAVIKO. This cannot be undone."
                :"This post is saved only on this device. It will be removed from this device.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",(dialog,which)->{
                if(post.onlineId>0 && !ApiClient.getToken(this).isEmpty()){
                    ApiClient.request(this,"DELETE","/api/posts/"+post.onlineId,null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){posts.remove(post);savePosts();renderPosts();info("Post deleted.");}
                        public void onError(String error){info("Could not delete post: "+error);}
                    });
                } else {
                    posts.remove(post);savePosts();renderPosts();info("Post removed from this device.");
                }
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
                    android.app.ProgressDialog uploadProgress = new android.app.ProgressDialog(MainActivity.this);
                    uploadProgress.setTitle("Publishing your post");
                    uploadProgress.setMessage("Uploading video… Please keep RAVIKO open.");
                    uploadProgress.setCancelable(false);
                    uploadProgress.setIndeterminate(true);
                    uploadProgress.show();
                    ApiClient.uploadMedia(this,mediaToUpload,new ApiClient.Callback(){
                        public void onSuccess(JSONObject uploaded){
                            String mediaId=uploaded.optString("id","");
                            String publishedBody=body;
                            uploadProgress.setMessage("Upload complete. Publishing your post…");
                            ApiClient.createTextPost(MainActivity.this,publishedBody,mediaId,new ApiClient.Callback(){
                                public void onSuccess(JSONObject result){
                                    uploadProgress.dismiss();
                                    posts.add(0,new Post(body,mediaToUpload.toString(),localType,false,result.optLong("id",0L))); savePosts(); showHome();
                                    info("Media uploaded and post published.");
                                }
                                public void onError(String error){
                                    uploadProgress.dismiss();
                                    info("Media uploaded, but the post was not published: "+error+" | Media ID: "+mediaId);
                                }
                            });
                        }
                        public void onError(String error){
                            uploadProgress.dismiss();
                            info("Could not upload media: "+error+"\nThe file will remain saved on this device.");
                        }
                    });
                } else if (!ApiClient.getToken(this).isEmpty()) {
                    ApiClient.createTextPost(this,body,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ posts.add(0,new Post(body,"","",false,result.optLong("id",0L))); savePosts(); showHome(); info("Post published online."); }
                        public void onError(String message){ info("Could not publish post online: "+message+"\nThe post will be saved in the local demo."); posts.add(0,new Post(body,"","",false)); savePosts(); showHome(); }
                    });
                } else {
                    posts.add(0,new Post(body,pendingMedia==null?"":pendingMedia.toString(),pendingType,false));
                    savePosts(); showHome();
                    if(pendingMedia!=null) info("Media is saved on this device. Log in and connect to a server to upload it online.");
                }
            }).show();
    }
    private void pickProfilePhoto() {
        if (ApiClient.getToken(this).isEmpty()) { info("Please log in to change your profile photo."); return; }
        pickingProfilePhoto = true;
        // Use the system document picker for a stable read grant from Gallery,
        // Google Photos, Files and cloud-backed photo providers.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(Intent.createChooser(intent, "Choose RAVIKO profile photo"), PICK_MEDIA); }
        catch (android.content.ActivityNotFoundException ex) { pickingProfilePhoto = false; info("No photo picker is available."); }
    }

    private void uploadProfilePhoto(Uri selected) {
        info("Uploading your profile photo...");
        ApiClient.uploadMedia(this, selected, new ApiClient.Callback() {
            public void onSuccess(JSONObject uploaded) {
                String mediaUrl = uploaded.optString("url", "");
                if (mediaUrl.isEmpty()) { info("Photo uploaded, but the server did not return its address."); return; }
                JSONObject body = new JSONObject();
                try { body.put("avatarUrl", mediaUrl); } catch (Exception ignored) {}
                ApiClient.request(MainActivity.this, "PATCH", "/api/profile", body, true, new ApiClient.Callback() {
                    public void onSuccess(JSONObject result) {
                        // Persist the URL returned by media upload immediately so the
                        // current feed can render the avatar without waiting for another GET.
                        currentUserAvatarUrl = mediaUrl;
                        prefs.edit().putString("raviko_profile_avatar", mediaUrl).apply();
                        showHome();
                        refreshCurrentUserProfile();
                        if (feed != null) renderPosts();
                        info("Profile photo updated. Your photo is now applied to your posts.");
                    }
                    public void onError(String error) { info("Photo uploaded, but profile photo could not be saved: " + error); }
                });
            }
            public void onError(String error) { info("Could not upload profile photo: " + error); }
        });
    }

    private void pickMedia(String mime) {
        // Use Android's standard content picker so users select media for RAVIKO
        // instead of being sent to an external app's "Open with" viewer.
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(Intent.createChooser(intent,
                    "Select photo or video for RAVIKO"), PICK_MEDIA);
        } catch (android.content.ActivityNotFoundException ex) {
            info("No file picker is available. Please install or enable Files by Google.");
        }
    }
    private void recordVideo() {
        Intent intent = new Intent(android.provider.MediaStore.ACTION_VIDEO_CAPTURE);
        if (intent.resolveActivity(getPackageManager()) != null) startActivityForResult(intent, RECORD_VIDEO);
        else info("No video recording app is available on this phone.");
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == PICK_MEDIA || requestCode == RECORD_VIDEO) {
            Uri selected=data.getData();
            if (requestCode == PICK_MEDIA && pickingProfilePhoto) {
                pickingProfilePhoto = false;
                if (selected != null) {
                    try {
                        int grantFlags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                        if ((data.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0)
                            getContentResolver().takePersistableUriPermission(selected, grantFlags);
                    } catch (SecurityException ignored) { }
                    uploadProfilePhoto(selected);
                }
                return;
            }
            if(selected==null) { info("The selected media could not be opened."); return; }
            String mime=requestCode==RECORD_VIDEO?"video/mp4":getContentResolver().getType(selected);
            String selectedName="";
            try(android.database.Cursor cursor=getContentResolver().query(selected,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
                if(cursor!=null && cursor.moveToFirst()) {
                    int index=cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if(index>=0 && cursor.getString(index)!=null) selectedName=cursor.getString(index).toLowerCase(java.util.Locale.ROOT);
                }
            } catch(Exception ignored) { }
            boolean selectedVideo=(mime!=null&&mime.toLowerCase(java.util.Locale.ROOT).startsWith("video/"))
                    || selectedName.matches(".*\\.(mp4|m4v|mov|3gp|3gpp|webm|mkv|avi)$");
            pendingType=selectedVideo?"video":"image";
            try {
                pendingMedia=copyMediaIntoAppStorage(selected,mime);
                info(pendingType.equals("video") ? "Video copied safely into RAVIKO. You can now publish it." : "Photo copied safely into RAVIKO. You can now publish it.");
            } catch(Exception ex) {
                pendingMedia=null;
                info("Could not import media: "+ex.getMessage());
            }
            if(creatingStory && pendingMedia!=null) { creatingStory=false; publishStoryDialog(); }
        }
    }
    private void savePosts() {
        JSONArray array = new JSONArray();
        try {
            for (Post p : posts) {
                JSONObject o = new JSONObject();
                o.put("body", p.body); o.put("media", p.media); o.put("type", p.type); o.put("liked", p.liked); o.put("disliked", p.disliked); o.put("onlineId",p.onlineId);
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
                Post loaded = new Post(o.optString("body"), o.optString("media"), o.optString("type"), o.optBoolean("liked"),o.optLong("onlineId",0L));
                loaded.disliked = o.optBoolean("disliked");
                posts.add(loaded);
            }
        } catch (Exception ignored) { posts.clear(); }
    }
    private void showVideos() {
        base("RAVIKO Videos");
        root.addView(label("Reels & Videos",20,blue,true));
        Button create=actionButton("＋ Create Video Post",blue,Color.WHITE);
        create.setOnClickListener(v->composePost());
        root.addView(create,new LinearLayout.LayoutParams(-1,-2));
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=column();
        list.setPadding(dp(10),dp(8),dp(10),dp(8));
        int count=0;
        for(Post post:posts){
            if(!"video".equals(post.type)||post.media==null||post.media.isEmpty()) continue;
            count++;
            LinearLayout card=column();
            card.setPadding(dp(10),dp(10),dp(10),dp(10));
            card.setBackground(panelShape(Color.WHITE,16));
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);
            cardParams.bottomMargin=dp(12);
            card.addView(label("RAVIKO Member · Saved on this device",13,Color.DKGRAY,true));
            if(post.body!=null&&!post.body.isEmpty())
                card.addView(label(post.body,14,Color.BLACK,false));
            android.widget.FrameLayout preview=new android.widget.FrameLayout(this);
            preview.setBackgroundColor(Color.BLACK);
            preview.setClipToOutline(true);
            ImageView poster=new ImageView(this);
            poster.setBackgroundColor(Color.BLACK);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap thumbnail=getVideoThumbnail(Uri.parse(post.media));
            if(thumbnail!=null) poster.setImageBitmap(thumbnail);
            preview.addView(poster,new android.widget.FrameLayout.LayoutParams(-1,-1));
            TextView play=centeredLabel("▶",34,Color.WHITE,true);
            play.setBackground(panelShape(0xCC000000,50));
            preview.addView(play,new android.widget.FrameLayout.LayoutParams(dp(68),dp(68),android.view.Gravity.CENTER));
            preview.setOnClickListener(v->openFullscreenVideo(post));
            play.setOnClickListener(v->openFullscreenVideo(post));
            card.addView(preview,new LinearLayout.LayoutParams(-1,dp(300)));
            TextView hint=label("Tap to watch full screen",12,Color.GRAY,false);
            hint.setGravity(android.view.Gravity.CENTER);
            card.addView(hint);
            Button share=actionButton("Share Video",Color.rgb(235,241,249),Color.rgb(25,65,110));
            share.setOnClickListener(v->shareVideo(Uri.parse(post.media),post.body));
            card.addView(share,new LinearLayout.LayoutParams(-1,-2));
            list.addView(card,cardParams);
        }
        if(count==0) list.addView(label("No local videos yet. Choose a video from your gallery or record one to create a post.",15,Color.DKGRAY,false));
        scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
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
        android.widget.FrameLayout avatarFrame=new android.widget.FrameLayout(this);
        avatarFrame.setBackground(panelShape(Color.WHITE,40));
        avatarFrame.setClipToOutline(true);
        TextView avatarInitial=label(
                currentUserName==null || currentUserName.trim().isEmpty() ? "R" :
                        currentUserName.trim().substring(0,1).toUpperCase(),
                30,Color.rgb(20,55,98),true);
        avatarInitial.setGravity(android.view.Gravity.CENTER);
        avatarFrame.addView(avatarInitial,new android.widget.FrameLayout.LayoutParams(-1,-1));
        ImageView avatarPhoto=new ImageView(this);
        avatarPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarFrame.addView(avatarPhoto,new android.widget.FrameLayout.LayoutParams(-1,-1));
        if(currentUserAvatarUrl!=null && !currentUserAvatarUrl.trim().isEmpty()) {
            loadRemoteImage(avatarPhoto,currentUserAvatarUrl);
            avatarInitial.setVisibility(View.GONE);
        }
        LinearLayout.LayoutParams avatarSize=new LinearLayout.LayoutParams(dp(76),dp(76));
        avatarSize.bottomMargin=10;
        avatarSize.gravity=android.view.Gravity.CENTER_HORIZONTAL;
        hero.addView(avatarFrame,avatarSize);
        // Fetch the signed-in user's saved profile photo so the circle reflects the server profile,
        // not merely the local post image selected in the feed.
        if(!ApiClient.getToken(this).isEmpty()) {
            ApiClient.request(this,"GET","/api/profile",null,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject profile) {
                    String name=profile.optString("name","RAVIKO Member").trim();
                    String url=profile.optString("avatarUrl","").trim();
                    if(name.isEmpty()) name="RAVIKO Member";
                    currentUserName=name;
                    currentUserAvatarUrl=url;
                    prefs.edit().putString("raviko_profile_name",name)
                        .putString("raviko_profile_avatar",url).apply();
                    avatarInitial.setText(name.substring(0,1).toUpperCase());
                    if(!url.isEmpty()) {
                        avatarInitial.setVisibility(View.GONE);
                        loadRemoteImage(avatarPhoto,url);
                    } else {
                        avatarPhoto.setImageDrawable(null);
                        avatarInitial.setVisibility(View.VISIBLE);
                    }
                }
                public void onError(String error) {
                    android.util.Log.w("RAVIKO","Could not load profile avatar: "+error);
                }
            });
        }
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
        addProfileAction(actions,"Change Profile Photo","Upload a photo to show beside your name",()->pickProfilePhoto());
        addProfileAction(actions,"Online Profile","View photo, bio, and followers",()->loadOnlineProfile());
        addProfileAction(actions,"Edit Profile","Update your name and bio",()->editOnlineProfile());
        addProfileAction(actions,"Find People & Follow","Connect with new people",()->searchPeople());
        addProfileAction(actions,"My Chats & Messages","Open private conversations",()->loadChats());
        addProfileAction(actions,"New Group Chat","Create your group",()->createGroupChatDialog());
        addProfileAction(actions,"Friend Requests","View Incoming Requests",()->loadFriendRequests());
        addProfileAction(actions,"Sent Friend Requests","View or cancel pending requests",()->loadSentFriendRequests());
        addProfileAction(actions,"Blocked Members","View or unblock blocked members",()->loadBlockedMembers());
        addProfileAction(actions,"Notifications","See updates about new activity",()->loadNotifications());
        addProfileAction(actions,"Creator Professional Dashboard","View followers, posts, and monetization status",()->creatorDashboard());
        addProfileAction(actions,"RAVIKO Feature Center","Explore available tools and upcoming social modules",()->featureCenter());
        addProfileAction(actions,"Advanced RAVIKO Features","Smart Feed, Communities, Badges and Translation",()->advancedFeatures());
        addProfileAction(actions,"Server Settings","Configure and test your online connection",()->serverSettings());
        addProfileAction(actions,"Clear Demo Posts","Delete only local posts saved on this device",()->new AlertDialog.Builder(this)
            .setMessage("Do you want to delete all local demo posts?")
            .setNegativeButton("No",null).setPositiveButton("Yes",(d,w)->{posts.clear();savePosts();showHome();}).show());
        content.addView(actions);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
    }

    private void createStory() {
        if(ApiClient.getToken(this).isEmpty()){ info("Log in to publish a story."); return; }
        new AlertDialog.Builder(this).setTitle("Create a RAVIKO Story")
            .setItems(new String[]{"Choose a photo","Choose a video"},(d,which)->{
                pendingMedia=null; pendingType=""; creatingStory=true;
                pickMedia(which==0?"image/*":"video/*");
            }).setNegativeButton("Cancel",null).show();
    }

    private void publishStoryDialog() {
        if(pendingMedia==null){ info("Choose a photo or video first."); return; }
        EditText caption=new EditText(this); caption.setHint("Add a caption (optional)"); caption.setMaxLines(3);
        new AlertDialog.Builder(this).setTitle("Publish Story").setMessage("Your story will be available to your followers for 24 hours.")
            .setView(caption).setNegativeButton("Cancel",(d,w)->{pendingMedia=null;pendingType="";})
            .setPositiveButton("Share Story",(d,w)->{
                Uri media=pendingMedia; pendingMedia=null;
                ApiClient.uploadMedia(this,media,new ApiClient.Callback(){
                    public void onSuccess(JSONObject uploaded){
                        JSONObject body=new JSONObject();
                        try{body.put("mediaId",uploaded.optString("id",""));body.put("caption",caption.getText().toString().trim());}catch(Exception ignored){}
                        ApiClient.request(MainActivity.this,"POST","/api/stories",body,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject story){info("Your RAVIKO story is saved until you delete it.");loadStories();}
                            public void onError(String error){info("Photo/video uploaded, but story could not be published: "+error);}
                        });
                    }
                    public void onError(String error){info("Story upload failed: "+error);}
                });
            }).show();
    }

    private void loadStories() {
        if(ApiClient.getToken(this).isEmpty()){info("Log in to view stories.");return;}
        ApiClient.request(this,"GET","/api/stories",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){info("No active stories yet. Create the first RAVIKO story.");return;}
                ArrayList<JSONObject> stories=new ArrayList<>(); ArrayList<String> labels=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject story=rows.optJSONObject(i); if(story==null)continue;
                    stories.add(story); String name=story.optString("name","RAVIKO Member");
                    String caption=story.optString("caption","");
                    labels.add(name+(caption.isEmpty()?"":" · "+caption)+"  ·  "+story.optString("mediaType","media").replace("image/","").replace("video/","").toUpperCase(java.util.Locale.ROOT));
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Stories")
                    .setItems(labels.toArray(new String[0]),(dialog,index)->openStory(stories.get(index)))
                    .setPositiveButton("Refresh",(dialog,which)->loadStories()).setNegativeButton("Close",null).show();
            }
            public void onError(String error){info("Could not load stories: "+error);}
        });
    }

    private void openStory(JSONObject story) {
        String mediaId=story.optString("mediaId","");
        if(mediaId.isEmpty()){info("Story media is unavailable.");return;}
        ApiClient.downloadMedia(this,mediaId,new ApiClient.MediaFileCallback(){
            public void onSuccess(File file){
                String type=story.optString("mediaType","");
                LinearLayout panel=column(); panel.setPadding(dp(8),dp(8),dp(8),dp(8));
                panel.setBackgroundColor(Color.BLACK);
                TextView caption=label(story.optString("caption",""),14,Color.WHITE,true);
                panel.addView(caption);
                if(type.startsWith("video/")){
                    VideoView video=new VideoView(MainActivity.this);
                    panel.addView(video,new LinearLayout.LayoutParams(-1,dp(420)));
                    video.setVideoURI(Uri.fromFile(file)); video.setMediaController(new android.widget.MediaController(MainActivity.this));
                    video.setOnPreparedListener(player->{player.setLooping(true);video.start();});
                } else {
                    ImageView image=new ImageView(MainActivity.this); image.setAdjustViewBounds(true); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    image.setImageBitmap(BitmapFactory.decodeFile(file.getAbsolutePath()));
                    panel.addView(image,new LinearLayout.LayoutParams(-1,dp(460)));
                }
                new AlertDialog.Builder(MainActivity.this).setTitle(story.optString("name","RAVIKO Story"))
                    .setView(panel).setPositiveButton("Close",null).show();
            }
            public void onError(String error){info("Could not open story: "+error);}
        });
    }

    private void openMarketplace() {
        if(ApiClient.getToken(this).isEmpty()){info("Log in to use Marketplace.");return;}
        new AlertDialog.Builder(this).setTitle("RAVIKO Marketplace")
            .setItems(new String[]{"Browse items","Sell an item","My listings"},(d,which)->{
                if(which==0) browseMarketplace();
                else if(which==1) createMarketplaceListing();
                else myMarketplaceListings();
            }).setNegativeButton("Close",null).show();
    }
    private void browseMarketplace() {
        ApiClient.request(this,"GET","/api/marketplace/listings",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray items=result.optJSONArray("items"); if(items==null||items.length()==0){info("No active listings yet. Be the first to sell.");return;}
                ArrayList<JSONObject> rows=new ArrayList<>(); ArrayList<String> labels=new ArrayList<>();
                for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x==null)continue;rows.add(x);
                    labels.add(x.optString("title")+" · ₹"+String.format(java.util.Locale.US,"%.2f",x.optLong("priceMinor")/100.0)+" · "+x.optString("city")+" · "+x.optString("sellerName"));}
                new AlertDialog.Builder(MainActivity.this).setTitle("Marketplace")
                    .setItems(labels.toArray(new String[0]),(dialog,index)->sendMarketplaceInterest(rows.get(index)))
                    .setPositiveButton("Refresh",(dialog,w)->browseMarketplace()).setNegativeButton("Close",null).show();
            }
            public void onError(String error){info("Marketplace could not load: "+error);}
        });
    }
    private void sendMarketplaceInterest(JSONObject listing) {
        EditText message=new EditText(this); message.setHint("Ask the seller a question (optional)");
        new AlertDialog.Builder(this).setTitle("Contact seller").setView(message)
            .setNegativeButton("Cancel",null).setPositiveButton("Send interest",(d,w)->{
                JSONObject body=new JSONObject();try{body.put("message",message.getText().toString().trim());}catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/marketplace/listings/"+listing.optLong("id")+"/interest",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){info("Your interest has been sent to the seller.");}
                    public void onError(String error){info("Could not contact seller: "+error);}
                });
            }).show();
    }
    private void createMarketplaceListing() {
        LinearLayout form=column(); EditText title=new EditText(this);title.setHint("Item title");
        EditText desc=new EditText(this);desc.setHint("Description");desc.setMinLines(2);
        EditText price=new EditText(this);price.setHint("Price in ₹");price.setInputType(8194);
        EditText category=new EditText(this);category.setHint("Category (e.g. furniture)");
        EditText city=new EditText(this);city.setHint("City");
        form.addView(title);form.addView(desc);form.addView(price);form.addView(category);form.addView(city);
        new AlertDialog.Builder(this).setTitle("Sell an item").setView(form).setNegativeButton("Cancel",null)
            .setPositiveButton("Publish listing",(d,w)->{
                try{
                    String name=title.getText().toString().trim(); double rupees=Double.parseDouble(price.getText().toString().trim());
                    if(name.isEmpty()||rupees<0){info("Enter an item title and a valid price.");return;}
                    JSONObject body=new JSONObject();body.put("title",name);body.put("description",desc.getText().toString().trim());
                    body.put("priceMinor",Math.round(rupees*100));body.put("category",category.getText().toString().trim());body.put("city",city.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/marketplace/listings",body,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){info("Your item is now listed on RAVIKO Marketplace.");}
                        public void onError(String error){info("Listing could not be published: "+error);}
                    });
                }catch(Exception ex){info("Enter a valid price, for example 1250.00");}
            }).show();
    }
    private void myMarketplaceListings() {
        ApiClient.request(this,"GET","/api/marketplace/mine",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");if(rows==null||rows.length()==0){info("You have not listed any items yet.");return;}
                ArrayList<JSONObject> items=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
                for(int i=0;i<rows.length();i++){JSONObject x=rows.optJSONObject(i);if(x!=null){items.add(x);labels.add(x.optString("title")+" · "+x.optString("status"));}}
                new AlertDialog.Builder(MainActivity.this).setTitle("My Marketplace Listings")
                    .setItems(labels.toArray(new String[0]),(dialog,index)->{
                        JSONObject x=items.get(index);String next="sold".equals(x.optString("status"))?"active":"sold";
                        JSONObject body=new JSONObject();try{body.put("status",next);}catch(Exception ignored){}
                        ApiClient.request(MainActivity.this,"PATCH","/api/marketplace/listings/"+x.optLong("id")+"/status",body,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject res){info("Listing status changed to "+next+".");myMarketplaceListings();}
                            public void onError(String error){info("Could not update listing: "+error);}
                        });
                    }).setNegativeButton("Close",null).show();
            }
            public void onError(String error){info("Could not load your listings: "+error);}
        });
    }
    private void openEvents() {
        if(ApiClient.getToken(this).isEmpty()){info("Log in to use Events.");return;}
        new AlertDialog.Builder(this).setTitle("RAVIKO Events")
            .setItems(new String[]{"Discover upcoming events","Create an event","Past events"},(d,which)->{
                if(which==1)createEvent();else listEvents(which==2?"past":"upcoming");
            }).setNegativeButton("Close",null).show();
    }
    private void listEvents(String range) {
        ApiClient.request(this,"GET","/api/events?range="+range,null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");if(rows==null||rows.length()==0){info("No events found.");return;}
                ArrayList<JSONObject> items=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
                for(int i=0;i<rows.length();i++){JSONObject x=rows.optJSONObject(i);if(x!=null){items.add(x);labels.add(x.optString("title")+" · "+x.optString("city")+" · "+x.optString("startsAt"));}}
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Events")
                    .setItems(labels.toArray(new String[0]),(dialog,index)->{
                        JSONObject event=items.get(index);String[] choices={"Going","Interested","Not going"};
                        new AlertDialog.Builder(MainActivity.this).setTitle(event.optString("title"))
                            .setMessage(event.optString("description")+"\n"+event.optString("venue")+" · "+event.optString("city"))
                            .setItems(choices,(dd,choice)->{
                                String response=choice==0?"going":choice==1?"interested":"not_going";
                                JSONObject body=new JSONObject();try{body.put("response",response);}catch(Exception ignored){}
                                ApiClient.request(MainActivity.this,"PUT","/api/events/"+event.optLong("id")+"/rsvp",body,true,new ApiClient.Callback(){
                                    public void onSuccess(JSONObject res){info("Your event response is saved: "+response);}
                                    public void onError(String error){info("Could not RSVP: "+error);}
                                });
                            }).setNegativeButton("Close",null).show();
                    }).setNegativeButton("Close",null).show();
            }
            public void onError(String error){info("Events could not load: "+error);}
        });
    }
    private void createEvent() {
        LinearLayout form=column();EditText title=new EditText(this);title.setHint("Event title");
        EditText desc=new EditText(this);desc.setHint("Description");
        EditText venue=new EditText(this);venue.setHint("Venue");
        EditText city=new EditText(this);city.setHint("City");
        EditText starts=new EditText(this);starts.setHint("Start: YYYY-MM-DDTHH:MM:SS");
        EditText ends=new EditText(this);ends.setHint("End (optional): YYYY-MM-DDTHH:MM:SS");
        form.addView(title);form.addView(desc);form.addView(venue);form.addView(city);form.addView(starts);form.addView(ends);
        new AlertDialog.Builder(this).setTitle("Create an Event").setView(form).setNegativeButton("Cancel",null)
            .setPositiveButton("Publish Event",(d,w)->{
                JSONObject body=new JSONObject();try{
                    body.put("title",title.getText().toString().trim());body.put("description",desc.getText().toString().trim());
                    body.put("venue",venue.getText().toString().trim());body.put("city",city.getText().toString().trim());
                    body.put("startsAt",starts.getText().toString().trim());body.put("endsAt",ends.getText().toString().trim());
                    body.put("visibility","public");
                }catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/events",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){info("Your event has been published on RAVIKO.");}
                    public void onError(String error){info("Event could not be published: "+error);}
                });
            }).show();
    }

    private void featureCenter() {
        LinearLayout panel=column(); panel.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout hero=column(); hero.setPadding(dp(16),dp(15),dp(16),dp(15));
        hero.setBackground(panelShape(Color.rgb(18,54,70),18));
        hero.addView(label("RAVIKO Social Hub",20,Color.WHITE,true));
        hero.addView(label("A growing social network with its own identity. Choose a live feature or explore what is being built.",13,Color.rgb(220,241,238),false));
        panel.addView(hero);
        panel.addView(label("Available now",17,Color.rgb(25,48,76),true));
        addProfileAction(panel,"People & Connections","Search members, follow people and manage friend requests",()->searchPeople());
        addProfileAction(panel,"Private & Group Chats","Open conversations and create group chats",()->loadChats());
        addProfileAction(panel,"Communities","Join communities and take part in discussions",()->loadCommunities());
        addProfileAction(panel,"Notifications & Activity","Review updates and mark notifications as read",()->loadNotifications());
        addProfileAction(panel,"Creator Studio","View creator metrics and monetization eligibility",()->creatorDashboard());
        addProfileAction(panel,"Smart Feed & Interests","Personalized discovery, interests, badges and translation",()->advancedFeatures());
        addProfileAction(panel,"Marketplace","Browse listings, post an item and receive buyer interest",()->openMarketplace());
        addProfileAction(panel,"Events","Discover events, create meetups and RSVP",()->openEvents());
        panel.addView(label("Not yet available",17,Color.rgb(25,48,76),true));
        String[][] planned={
            {"Live Video","Not implemented yet — requires live-stream ingest, playback and moderation services"},
            {"Voice & Video Calls","Not implemented yet — requires WebRTC media and call-signalling services"},
            {"Groups","Dedicated group feeds and member roles are still in development"},
            {"Saved Items","Save posts, videos and marketplace listings — not implemented yet"},
            {"Privacy & Safety Center","Additional audience and account controls are still in development"}
        };
        for(String[] item:planned){
            LinearLayout card=column(); card.setPadding(dp(13),dp(10),dp(13),dp(10));
            card.setBackground(panelShape(Color.rgb(246,248,250),14));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(6);
            card.addView(label(item[0],15,Color.rgb(38,51,67),true));
            card.addView(label(item[1],12,Color.rgb(104,116,130),false));
            TextView status=label("Not implemented · not available to use",11,Color.rgb(139,91,35),true); status.setPadding(0,dp(4),0,0);
            card.addView(status); panel.addView(card,lp);
        }
        ScrollView scroll=new ScrollView(this); scroll.addView(panel);
        new AlertDialog.Builder(this).setTitle("RAVIKO Feature Center").setView(scroll).setPositiveButton("Close",null).show();
    }
    private void advancedFeatures() {
        if(ApiClient.getToken(this).isEmpty()){info("Log in to use advanced RAVIKO features.");return;}
        new AlertDialog.Builder(this).setTitle("RAVIKO Advanced Features")
            .setItems(new String[]{"AI Smart Feed","My Interests","Smart Communities","Creator Rewards & Badges","AI Text Translation"},(d,which)->{
                if(which==0) loadRecommendedPosts();
                else if(which==1) saveUserInterests();
                else if(which==2) loadCommunities();
                else if(which==3) loadBadges();
                else checkTranslation();
            }).setNegativeButton("Close",null).show();
    }
    private void loadRecommendedPosts() {
        ApiClient.request(this,"GET","/api/discovery/feed?page=0&size=20",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject r){JSONArray a=r.optJSONArray("items");StringBuilder b=new StringBuilder("Personalized suggestions\\n\\n");
                if(a!=null)for(int i=0;i<a.length();i++){JSONObject p=a.optJSONObject(i);if(p!=null)b.append(p.optString("name","Member")).append(": ").append(p.optString("body","")).append("\\n\\n");}
                if(a==null||a.length()==0)b.append("No recommended posts yet.");
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Smart Feed").setMessage(b.toString()).setPositiveButton("OK",null).show();}
            public void onError(String e){info("Smart Feed: "+e);}
        });
    }
    private void saveUserInterests() {
        EditText input=new EditText(this);input.setHint("technology, music, education, Agra");
        new AlertDialog.Builder(this).setTitle("Your Interests").setMessage("Enter topics separated by commas (up to 20).").setView(input)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                JSONArray a=new JSONArray();for(String s:input.getText().toString().split(",")){if(!s.trim().isEmpty()&&a.length()<20)a.put(s.trim());}
                JSONObject body=new JSONObject();try{body.put("interests",a);}catch(Exception ignored){}
                ApiClient.request(this,"PUT","/api/discovery/interests",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject r){info("Interests saved. Smart Feed will use these topics.");}
                    public void onError(String e){info("Could not save interests: "+e);}
                });
            }).show();
    }
    private void loadCommunities() {
        ApiClient.request(this,"GET","/api/communities",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject r){
                JSONArray a=r.optJSONArray("items");
                LinearLayout panel=column(); panel.setPadding(12,10,12,10);
                Button create=actionButton("+ Create Community",Color.rgb(25,91,155),Color.WHITE);
                create.setOnClickListener(v->createCommunity());
                panel.addView(create);
                if(a==null||a.length()==0) panel.addView(label("No public communities yet. Create the first one.",14,Color.DKGRAY,false));
                else for(int i=0;i<a.length();i++){
                    JSONObject g=a.optJSONObject(i); if(g==null)continue;
                    long id=g.optLong("id"); String name=g.optString("name","Community");
                    LinearLayout item=column(); item.setPadding(12,10,12,10);
                    item.setBackground(panelShape(Color.rgb(245,248,252),14));
                    item.addView(label(name,16,Color.rgb(25,48,76),true));
                    item.addView(label(g.optString("topic")+" · "+g.optInt("memberCount")+" members",12,Color.GRAY,false));
                    Button action=actionButton(g.optBoolean("joined")?"Open Discussion":"Join Community",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    action.setOnClickListener(v->{
                        if(g.optBoolean("joined")) openCommunity(id,name);
                        else ApiClient.request(MainActivity.this,"POST","/api/communities/"+id+"/join",new JSONObject(),true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject x){info("Joined community.");openCommunity(id,name);}
                            public void onError(String e){info("Could not join: "+e);}
                        });
                    });
                    item.addView(action); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=8;panel.addView(item,lp);
                }
                ScrollView scroll=new ScrollView(MainActivity.this);scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Smart Communities").setView(scroll).setNegativeButton("Close",null).show();
            }
            public void onError(String e){info("Communities: "+e);}
        });
    }
    private void createCommunity(){
        LinearLayout p=column();
        EditText name=new EditText(this);name.setHint("Community name");
        EditText topic=new EditText(this);topic.setHint("Topic (e.g. technology)");
        EditText description=new EditText(this);description.setHint("Description");
        EditText city=new EditText(this);city.setHint("City (optional)");
        p.addView(name);p.addView(topic);p.addView(description);p.addView(city);
        new AlertDialog.Builder(this).setTitle("Create Community").setView(p).setNegativeButton("Cancel",null)
          .setPositiveButton("Create",(d,w)->{
            JSONObject body=new JSONObject();
            try{body.put("name",name.getText().toString().trim());body.put("topic",topic.getText().toString().trim());body.put("description",description.getText().toString().trim());body.put("city",city.getText().toString().trim());body.put("visibility","public");}catch(Exception ignored){}
            ApiClient.request(this,"POST","/api/communities",body,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject r){info("Community created.");loadCommunities();}
                public void onError(String e){info("Could not create community: "+e);}
            });
          }).show();
    }
    private void openCommunity(long id,String name){
        ApiClient.request(this,"GET","/api/communities/"+id+"/posts",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject r){
                JSONArray a=r.optJSONArray("items");
                StringBuilder b=new StringBuilder();
                if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);if(x!=null)b.append(x.optString("name","Member")).append(": ").append(x.optString("body")).append("\\n\\n");}
                if(b.length()==0)b.append("No discussions yet. Start the conversation.");
                EditText post=new EditText(MainActivity.this);post.setHint("Write to this community");post.setMinLines(2);
                LinearLayout p=column();p.addView(label(b.toString(),14,Color.DKGRAY,false));p.addView(post);
                new AlertDialog.Builder(MainActivity.this).setTitle(name).setView(p)
                  .setNeutralButton("Leave Community",(d,w)->{
                    new AlertDialog.Builder(MainActivity.this).setMessage("Leave this community? If you are the owner, it can only be deleted when you are its only member.")
                      .setNegativeButton("Cancel",null).setPositiveButton("Leave",(confirm,cw)->
                        ApiClient.request(MainActivity.this,"DELETE","/api/communities/"+id+"/leave",null,true,new ApiClient.Callback(){
                          public void onSuccess(JSONObject result){info(result.optBoolean("deleted")?"Your empty community was deleted.":"You left the community.");loadCommunities();}
                          public void onError(String error){info("Could not leave community: "+error);}
                        })).show();
                  }).setNegativeButton("Close",null)
                  .setPositiveButton("Post",(d,w)->{
                    JSONObject body=new JSONObject();try{body.put("body",post.getText().toString().trim());}catch(Exception ignored){}
                    ApiClient.request(MainActivity.this,"POST","/api/communities/"+id+"/posts",body,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject x){info("Your community post was published.");openCommunity(id,name);}
                        public void onError(String e){info("Could not publish: "+e);}
                    });
                  }).show();
            }
            public void onError(String e){info("Could not open discussion: "+e);}
        });
    }
    private void loadBadges() {
        ApiClient.request(this,"GET","/api/creator/badges",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject r){JSONArray a=r.optJSONArray("items");StringBuilder b=new StringBuilder("Creator badges\\n\\n");
                if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);if(x!=null)b.append("🏅 ").append(x.optString("code")).append("\\n");}
                if(a==null||a.length()==0||a.length()==0)b.append("No badges earned yet. Cash rewards are not enabled.");
                b.append("\\nBadges are recognition only; cash rewards are not live.");
                new AlertDialog.Builder(MainActivity.this).setTitle("Creator Rewards").setMessage(b.toString()).setPositiveButton("OK",null).show();}
            public void onError(String e){info("Creator badges: "+e);}
        });
    }
    private void checkTranslation() {
        ApiClient.request(this,"GET","/api/translation/status",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject r){info("Translation provider configured: "+r.optBoolean("configured")+"\\nVideo subtitles ready: "+r.optBoolean("videoSubtitlePipelineReady")+"\\n"+r.optString("message"));}
            public void onError(String e){info("Translation status: "+e);}
        });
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
                long watchSeconds=metrics.optLong("watchTimeSeconds",0);
                String watchTime=String.format(java.util.Locale.US,"%02d h %02d m",watchSeconds/3600,(watchSeconds%3600)/60);
                String[][] values={
                    {"Posts",String.valueOf(metrics.optInt("posts",0))},
                    {"Followers",String.valueOf(metrics.optInt("followers",0))},
                    {"Following",String.valueOf(metrics.optInt("following",0))},
                    {"Likes Received",String.valueOf(metrics.optInt("likesReceived",0))},
                    {"Comments Received",String.valueOf(metrics.optInt("commentsReceived",0))},
                    {"Unique Views",String.valueOf(metrics.optInt("uniqueViews",0))},
                    {"Qualified Daily Views",String.valueOf(metrics.optInt("qualifiedDailyViews",0))},
                    {"Total Watch Time",watchTime}
                };
                for(String[] pair:values){
                    LinearLayout line=new LinearLayout(MainActivity.this);
                    line.setPadding(12,9,12,9); line.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    line.setBackground(panelShape(Color.WHITE,12));
                    line.addView(label(pair[0],14,Color.DKGRAY,false),new LinearLayout.LayoutParams(0,-2,1));
                    line.addView(label(pair[1],15,blue,true));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=5; panel.addView(line,lp);
                }
                panel.addView(label("Monetization",17,Color.rgb(25,48,76),true));
                String status=data.optString("monetizationStatus","not_launched").replace('_',' ');
                panel.addView(label("Status: "+status,15,Color.rgb(150,85,25),true));
                panel.addView(label("RAVIKO monetization is not live. Views and watch-time shown here are development metrics only; they do not generate creator income.",13,Color.DKGRAY,false));
                panel.addView(label("Paid balance: ₹"+(earnings.optLong("paidMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label("Pending balance: ₹"+(earnings.optLong("pendingMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                String serverMessage=data.optString("message","");
                if(!serverMessage.isEmpty()) panel.addView(label(serverMessage,12,Color.GRAY,false));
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
                Button eligibility=actionButton("Check Creator Eligibility",Color.rgb(235,241,249),Color.rgb(25,65,110));
                eligibility.setOnClickListener(v->{
                    eligibility.setEnabled(false);
                    ApiClient.request(MainActivity.this,"GET","/api/creator/eligibility",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){
                            StringBuilder details=new StringBuilder();
                            details.append("Status: ").append(result.optString("status","unknown")).append("\n\n");
                            details.append(result.optString("message",""));
                            JSONArray requirements=result.optJSONArray("requirements");
                            if(requirements!=null && requirements.length()>0){
                                details.append("\n\nRequirements:");
                                for(int i=0;i<requirements.length();i++) details.append("\n• ").append(requirements.optString(i));
                            }
                            new AlertDialog.Builder(MainActivity.this).setTitle("Creator Eligibility")
                                .setMessage(details.toString()).setPositiveButton("OK",null).show();
                            eligibility.setEnabled(true);
                        }
                        public void onError(String error){ eligibility.setEnabled(true); info("Eligibility check failed: "+error); }
                    });
                });
                panel.addView(eligibility);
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
        if(imageUrl==null || imageUrl.trim().isEmpty()) return;
        String resolvedUrl = imageUrl.startsWith("https://") ? imageUrl
                : (imageUrl.startsWith("/") && !ApiClient.getBaseUrl(this).isEmpty()
                    ? ApiClient.getBaseUrl(this) + imageUrl : "");
        if (resolvedUrl.isEmpty()) return;
        new Thread(()->{
            HttpURLConnection connection=null;
            try{
                connection=(HttpURLConnection)new URL(resolvedUrl).openConnection();
                connection.setConnectTimeout(7000); connection.setReadTimeout(7000);
                connection.setInstanceFollowRedirects(true);
                String token = ApiClient.getToken(MainActivity.this);
                if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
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
                avatar.setHint("Profile Photo URL (optional)"); avatar.setText(p.optString("avatarUrl",""));
                Button uploadPhoto=actionButton("Upload Profile Photo",blue,Color.WHITE);
                uploadPhoto.setOnClickListener(v->{ info("Choose a photo to upload to your RAVIKO profile."); });
                Spinner visibility=new Spinner(MainActivity.this);
                String[] visibilityOptions={"Public","Followers Only","Private"};
                ArrayAdapter<String> visibilityAdapter=new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_item,visibilityOptions);
                visibilityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); visibility.setAdapter(visibilityAdapter);
                String currentVisibility=p.optString("visibility","public"); visibility.setSelection("private".equals(currentVisibility)?2:("followers".equals(currentVisibility)?1:0));
                EditText cover=new EditText(MainActivity.this); cover.setSingleLine(true);
                cover.setHint("Cover Photo HTTPS URL"); cover.setText(p.optString("coverUrl",""));
                panel.addView(name); panel.addView(bio); panel.addView(uploadPhoto); panel.addView(avatar); panel.addView(cover);
                panel.addView(label("Who can see your profile?",14,Color.DKGRAY,true)); panel.addView(visibility);
                AlertDialog dialog=new AlertDialog.Builder(MainActivity.this).setTitle("Edit Profile")
                    .setMessage("Choose Upload Profile Photo to select a picture from your phone. You can also paste a photo URL.")
                    .setView(panel).setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                        JSONObject body=new JSONObject();
                        try{
                            body.put("name",name.getText().toString().trim());
                            body.put("bio",bio.getText().toString().trim());
                            String chosenAvatar = avatar.getText().toString().trim();
                            // An empty Edit Profile field must not erase a photo uploaded
                            // through the dedicated photo picker.
                            if (chosenAvatar.isEmpty()) chosenAvatar = p.optString("avatarUrl", currentUserAvatarUrl);
                            body.put("avatarUrl",chosenAvatar);
                            body.put("coverUrl",cover.getText().toString().trim());
                            body.put("visibility",visibility.getSelectedItemPosition()==2?"private":(visibility.getSelectedItemPosition()==1?"followers":"public"));
                        } catch(Exception ignored){}
                        ApiClient.request(MainActivity.this,"PATCH","/api/profile",body,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){
                                currentUserName=name.getText().toString().trim();
                                currentUserAvatarUrl=avatar.getText().toString().trim();
                                if (currentUserAvatarUrl.isEmpty()) currentUserAvatarUrl=p.optString("avatarUrl", currentUserAvatarUrl);
                                prefs.edit().putString("raviko_profile_name",currentUserName)
                                    .putString("raviko_profile_avatar",currentUserAvatarUrl).apply();
                                info("Your profile information and selected profile photo have been updated.");
                                showProfile();
                            }
                            public void onError(String error){ info("Could not update profile: "+error); }
                        });
                    }).create();
                uploadPhoto.setOnClickListener(v->{ dialog.dismiss(); pickProfilePhoto(); });
                dialog.show();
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

    private void loadSentFriendRequests() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view sent requests."); return; }
        ApiClient.request(this,"GET","/api/users/friend-requests/sent",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("You have no pending sent requests."); return; }
                ArrayList<JSONObject> requests=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject item=rows.optJSONObject(i);
                    if(item!=null){ requests.add(item); names.add(item.optString("receiverName","Member")+"  ·  Request #"+item.optLong("id")); }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Sent Friend Requests")
                    .setItems(names.toArray(new String[0]),(d,index)->{
                        JSONObject selected=requests.get(index);
                        long id=selected.optLong("id");
                        new AlertDialog.Builder(MainActivity.this).setTitle(selected.optString("receiverName","Member"))
                            .setMessage("Cancel this pending friend request?")
                            .setNegativeButton("Keep",null).setPositiveButton("Cancel Request",(dialog,which)->
                                ApiClient.request(MainActivity.this,"DELETE","/api/users/friend-requests/"+id,null,true,new ApiClient.Callback(){
                                    public void onSuccess(JSONObject response){ info("Friend request cancelled."); loadSentFriendRequests(); }
                                    public void onError(String error){ info("Could not cancel request: "+error); }
                                })).show();
                    }).setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load sent requests: "+error); }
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

    private void loadChats() {
        if(ApiClient.getToken(this).isEmpty()){ info("Please log in to view chats."); return; }
        ApiClient.request(this,"GET","/api/chats",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){
                    new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO Chats")
                        .setMessage("No conversations yet. You can create a group chat.")
                        .setPositiveButton("Create Group",(d,w)->createGroupChat())
                        .setNegativeButton("Close",null).show(); return;
                }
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
                        long chatId=selected.optLong("id");
                        String chatTitle=selected.optString("title","RAVIKO Chat");
                        if("group".equals(selected.optString("type"))){
                            new AlertDialog.Builder(MainActivity.this).setTitle(chatTitle)
                                .setItems(new String[]{"Open chat","Group members","Rename group","Add members","Leave group"},(dd,choice)->{
                                    if(choice==0)openChat(chatId,chatTitle);
                                    else if(choice==1)showGroupMembers(chatId);
                                    else if(choice==2)renameGroupChat(chatId);
                                    else if(choice==3)addGroupMembers(chatId);
                                    else leaveGroupChat(chatId);
                                }).setNegativeButton("Close",null).show();
                        } else openChat(chatId,chatTitle);
                    }).setPositiveButton("Create Group",(d,w)->createGroupChat())
                    .setNeutralButton("Refresh",(d,w)->loadChats()).setNegativeButton("Close",null).show();
            }
            public void onError(String error){ info("Could not load chats: "+error); }
        });
    }

    private void createGroupChat() {
        LinearLayout form=column(); EditText title=new EditText(this);title.setHint("Group name");
        EditText ids=new EditText(this);ids.setHint("Member user IDs separated by commas");ids.setInputType(2);
        form.addView(title);form.addView(ids);
        new AlertDialog.Builder(this).setTitle("Create Group Chat").setMessage("Add at least one member. Find the member's numeric user ID in their profile.")
            .setView(form).setNegativeButton("Cancel",null).setPositiveButton("Create",(d,w)->{
                try{
                    JSONArray members=new JSONArray();String raw=ids.getText().toString().trim();
                    for(String part:raw.split(",")){String v=part.trim();if(!v.isEmpty())members.put(Long.parseLong(v));}
                    JSONObject body=new JSONObject();body.put("memberIds",members);body.put("title",title.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/chats",body,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){info("Group chat created.");loadChats();}
                        public void onError(String error){info("Could not create group: "+error);}
                    });
                }catch(Exception ex){info("Enter valid numeric member IDs separated by commas.");}
            }).show();
    }
    private void showGroupMembers(long chatId) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/members",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){info("No members found.");return;}
                ArrayList<JSONObject> members=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject x=rows.optJSONObject(i);
                    if(x!=null){
                        members.add(x);
                        names.add(x.optString("name","Member")+"  ·  ID "+x.optLong("id"));
                    }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Group Members · Select to manage")
                    .setItems(names.toArray(new String[0]),(dialog,index)->{
                        JSONObject selected=members.get(index);
                        long userId=selected.optLong("id");
                        String memberName=selected.optString("name","Member");
                        new AlertDialog.Builder(MainActivity.this).setTitle(memberName)
                            .setItems(new String[]{"Remove member"},(d,choice)->
                                new AlertDialog.Builder(MainActivity.this).setTitle("Remove "+memberName+"?")
                                    .setMessage("Only the group creator can remove another member. The server will verify permission.")
                                    .setNegativeButton("Cancel",null)
                                    .setPositiveButton("Remove",(confirm,w)->
                                        ApiClient.request(MainActivity.this,"DELETE","/api/chats/"+chatId+"/members/"+userId,null,true,new ApiClient.Callback(){
                                            public void onSuccess(JSONObject response){info("Member removed from group.");showGroupMembers(chatId);}
                                            public void onError(String error){info("Could not remove member: "+error);}
                                        })).show()
                            ).setNegativeButton("Close",null).show();
                    }).setNegativeButton("Close",null).show();
            }
            public void onError(String error){info("Could not load group members: "+error);}
        });
    }
    private void renameGroupChat(long chatId) {
        EditText title=new EditText(this);title.setHint("New group name");
        new AlertDialog.Builder(this).setTitle("Rename Group").setView(title).setNegativeButton("Cancel",null)
            .setPositiveButton("Save",(d,w)->{JSONObject body=new JSONObject();try{body.put("title",title.getText().toString().trim());}catch(Exception ignored){}
                ApiClient.request(this,"PATCH","/api/chats/"+chatId+"/title",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){info("Group name updated.");loadChats();}
                    public void onError(String error){info("Could not rename group: "+error);}
                });
            }).show();
    }
    private void addGroupMembers(long chatId) {
        EditText ids=new EditText(this);ids.setHint("Member IDs separated by commas");ids.setInputType(2);
        new AlertDialog.Builder(this).setTitle("Add Group Members").setView(ids).setNegativeButton("Cancel",null)
            .setPositiveButton("Add",(d,w)->{try{JSONArray members=new JSONArray();for(String part:ids.getText().toString().split(",")){String v=part.trim();if(!v.isEmpty())members.put(Long.parseLong(v));}
                JSONObject body=new JSONObject();body.put("memberIds",members);
                ApiClient.request(this,"POST","/api/chats/"+chatId+"/members",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){info("Group members added.");}
                    public void onError(String error){info("Could not add members: "+error);}
                });
            }catch(Exception ex){info("Enter valid numeric member IDs.");}}).show();
    }
    private void leaveGroupChat(long chatId) {
        new AlertDialog.Builder(this).setTitle("Leave Group?").setMessage("You will no longer receive messages from this group.")
            .setNegativeButton("Cancel",null).setPositiveButton("Leave",(d,w)->{
                ApiClient.request(this,"POST","/api/chats/"+chatId+"/leave",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){info("You left the group.");loadChats();}
                    public void onError(String error){info("Could not leave group: "+error);}
                });
            }).show();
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
        Handler refreshHandler=new Handler(Looper.getMainLooper());
        final Runnable[] refreshTask=new Runnable[1];
        refreshTask[0]=new Runnable(){
            public void run(){
                if(!dialog.isShowing()) return;
                ApiClient.request(MainActivity.this,"GET","/api/chats/"+chatId+"/messages?limit=50",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        JSONArray latest=result.optJSONArray("items");
                        StringBuilder updated=new StringBuilder();
                        if(latest!=null) for(int i=latest.length()-1;i>=0;i--){
                            JSONObject item=latest.optJSONObject(i);
                            if(item!=null) updated.append(item.optString("senderName","Member")).append(": ")
                                .append(item.optString("body","")).append("\\n\\n");
                        }
                        String value=updated.length()==0?"Start this conversation.\\nSend your first message.":updated.toString();
                        if(!value.contentEquals(messages.getText())){
                            messages.setText(value);
                            scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                        }
                    }
                    public void onError(String error){ android.util.Log.w("RAVIKO","Chat refresh failed: "+error); }
                });
                if(dialog.isShowing()) refreshHandler.postDelayed(this,4000);
            }
        };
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
        dialog.setOnDismissListener(ignored -> refreshHandler.removeCallbacks(refreshTask[0]));
        dialog.show();
        refreshHandler.postDelayed(refreshTask[0],4000);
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
        panel.addView(label("Enter the HTTPS address of your deployed RAVIKO API server. Save & Test checks the connection before you use online accounts and media.",14,Color.DKGRAY,false));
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
                        info("Account created and logged in."); showProfile();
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