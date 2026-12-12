package com.raviko.social;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ClipData;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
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
            posts.add(new Post("नमस्ते! RAVIKO पर आपका स्वागत है। अपनी पहली पोस्ट साझा करें।", "", "", false));
            savePosts();
        }
        showHome();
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
        root = column(); root.setBackgroundColor(Color.rgb(244,247,251));
        LinearLayout header = new LinearLayout(this); header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(18,14,18,14); header.setBackgroundColor(Color.WHITE);
        TextView brand = label("RAVIKO",25,Color.rgb(20,45,82),true);
        brand.setPadding(4,0,4,0);
        TextView subtitle = label("जुड़ें • साझा करें • आगे बढ़ें",12,Color.rgb(105,119,139),false);
        subtitle.setPadding(5,2,5,0);
        header.addView(brand); header.addView(subtitle);
        root.addView(header); setContentView(root);
    }
    private void addNav() {
        LinearLayout nav = new LinearLayout(this); nav.setBackgroundColor(Color.WHITE);
        nav.setPadding(5,7,5,7);
        String[] names = {"⌂  होम","▶  वीडियो","＋  पोस्ट","☺  प्रोफाइल"};
        for (String item : names) {
            final String name=item.substring(3);
            Button b = actionButton(item,Color.WHITE,Color.rgb(35,65,105));
            b.setTextSize(11);
            b.setOnClickListener(v -> {
                if (name.equals("होम")) showHome();
                else if (name.equals("वीडियो")) showVideos();
                else if (name.equals("पोस्ट")) composePost();
                else showProfile();
            });
            nav.addView(b, new LinearLayout.LayoutParams(0,-2,1));
        }
        root.addView(nav);
    }
    private void showHome() {
        base("RAVIKO");
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = column(); content.setPadding(12,12,12,12);
        LinearLayout welcome = column(); welcome.setPadding(16,16,16,16);
        welcome.setBackground(panelShape(Color.rgb(20,55,98),22));
        welcome.addView(label("आपकी दुनिया, आपकी कम्युनिटी",20,Color.WHITE,true));
        welcome.addView(label("दोस्तों से जुड़ें और अपनी पसंद की बातें साझा करें।",13,Color.rgb(224,235,248),false));
        Button create = actionButton("＋  नई पोस्ट बनाएँ",Color.rgb(255,255,255),Color.rgb(20,55,98));
        create.setOnClickListener(v -> composePost());
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2); cp.topMargin=14;
        welcome.addView(create,cp); content.addView(welcome);
        LinearLayout shortcuts=new LinearLayout(this); shortcuts.setPadding(0,10,0,10);
        Button online=actionButton("↻  फ़ीड रीफ़्रेश",Color.rgb(224,237,251),Color.rgb(25,85,150));
        online.setOnClickListener(v->loadOnlineFeed());
        Button account=actionButton("◎  अकाउंट",Color.rgb(232,244,239),Color.rgb(25,105,75));
        account.setOnClickListener(v->accountDialog());
        shortcuts.addView(online,new LinearLayout.LayoutParams(0,-2,1));
        shortcuts.addView(account,new LinearLayout.LayoutParams(0,-2,1));
        content.addView(shortcuts);
        TextView heading=label("आपकी पोस्ट",18,Color.rgb(25,45,70),true);
        heading.setPadding(5,8,5,4); content.addView(heading);
        feed=column(); renderPosts(); content.addView(feed);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); addNav();
    }
    private void loadOnlineFeed() {
        ApiClient.loadFeed(this,0,20,new ApiClient.Callback(){
            public void onSuccess(JSONObject response) {
                JSONArray items=response.optJSONArray("items");
                if(items==null || items.length()==0){ info("अभी ऑनलाइन फ़ीड में कोई पोस्ट नहीं है।"); return; }
                LinearLayout list=column();
                for(int i=0;i<items.length();i++){
                    JSONObject post=items.optJSONObject(i); if(post==null) continue;
                    LinearLayout card=column(); card.setPadding(14,12,14,12); card.setBackground(panelShape(Color.WHITE,18));
                    card.addView(label(post.optString("name","RAVIKO सदस्य"),16,blue,true));
                    card.addView(label(post.optString("body",""),16,Color.BLACK,false));
                    String mediaId=post.optString("mediaId","");
                    String mediaType=post.optString("mediaType","");
                    if(!mediaId.isEmpty()) {
                        TextView loading=label("मीडिया लोड हो रहा है…",13,Color.DKGRAY,false);
                        card.addView(loading);
                        ApiClient.downloadMedia(MainActivity.this,mediaId,new ApiClient.MediaFileCallback(){
                            public void onSuccess(java.io.File file){
                                if(isFinishing()||isDestroyed()) return;
                                card.removeView(loading);
                                if(mediaType.startsWith("video/")){
                                    VideoView video=new VideoView(MainActivity.this);
                                    video.setVideoPath(file.getAbsolutePath());
                                    card.addView(video,new LinearLayout.LayoutParams(-1,520));
                                    Button play=new Button(MainActivity.this);play.setText("▶ वीडियो चलाएँ");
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
                                    video.setOnCompletionListener(mp->{stopWatch.run();play.setText("▶ वीडियो चलाएँ");});
                                    play.setOnClickListener(v->{
                                        if(video.isPlaying()){
                                            video.pause();stopWatch.run();play.setText("▶ वीडियो चलाएँ");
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
                                            video.start();play.setText("Ⅱ वीडियो रोकें");
                                        }
                                    });
                                    card.addView(play);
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
                            public void onError(String error){if(!isFinishing()&&!isDestroyed()) loading.setText("मीडिया उपलब्ध नहीं: "+error);}
                        });
                    }
                    TextView counts=label("♥ "+post.optInt("likeCount",0)+"   ·   टिप्पणियाँ "+post.optInt("commentCount",0)+"   ·   व्यूज "+post.optInt("viewsCount",0),13,Color.DKGRAY,false);
                    card.addView(counts);
                    LinearLayout primaryActions=new LinearLayout(MainActivity.this);
                    Button like=actionButton("♥ पसंद",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    like.setOnClickListener(v->onlineLike(post.optLong("id"),counts));
                    Button comment=actionButton("टिप्पणी",Color.rgb(232,241,251),Color.rgb(25,83,145));
                    comment.setOnClickListener(v->onlineComments(post.optLong("id")));
                    primaryActions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
                    primaryActions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
                    card.addView(primaryActions);
                    LinearLayout secondaryActions=new LinearLayout(MainActivity.this);
                    Button report=actionButton("रिपोर्ट",Color.rgb(247,247,247),Color.DKGRAY);
                    Button block=actionButton("लेखक Block",Color.rgb(255,239,239),Color.rgb(150,55,55));
                    Button edit=actionButton("संपादित",Color.rgb(247,247,247),Color.DKGRAY);
                    Button delete=actionButton("हटाएँ",Color.rgb(255,239,239),Color.rgb(160,45,45));
                    long postOwnerId=post.optLong("userId");
                    String postOwnerName=post.optString("name","RAVIKO सदस्य");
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
                new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO ऑनलाइन फ़ीड").setView(scroll)
                    .setPositiveButton("बंद",null).show();
            }
            public void onError(String message){ info("ऑनलाइन फ़ीड नहीं खुली: "+message); }
        });
    }

    private void editOnlinePost(long postId,String currentBody) {
        if(ApiClient.getToken(this).isEmpty()){ info("पोस्ट बदलने के लिए पहले लॉगिन करें।"); return; }
        EditText body=new EditText(this); body.setHint("पोस्ट का टेक्स्ट"); body.setMinLines(2); body.setText(currentBody);
        new AlertDialog.Builder(this).setTitle("अपनी पोस्ट संपादित करें").setView(body)
            .setNegativeButton("रद्द",null).setPositiveButton("सेव",(d,w)->{
                String value=body.getText().toString().trim();
                if(value.isEmpty()){ info("पोस्ट खाली नहीं हो सकती।"); return; }
                JSONObject payload=new JSONObject();
                try{payload.put("body",value);}catch(Exception ignored){}
                ApiClient.request(this,"PATCH","/api/posts/"+postId,payload,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("पोस्ट अपडेट हो गई।"); loadOnlineFeed(); }
                    public void onError(String error){ info("पोस्ट अपडेट नहीं हुई: "+error); }
                });
            }).show();
    }

    private void deleteOnlinePost(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("पोस्ट हटाने के लिए पहले लॉगिन करें।"); return; }
        new AlertDialog.Builder(this).setTitle("अपनी पोस्ट हटाएँ?")
            .setMessage("आप केवल अपनी पोस्ट हटा सकते हैं। यह कार्रवाई वापस नहीं होगी।")
            .setNegativeButton("रद्द",null).setPositiveButton("हटाएँ",(d,w)->
                ApiClient.request(this,"DELETE","/api/posts/"+postId,null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("पोस्ट हटा दी गई।"); loadOnlineFeed(); }
                    public void onError(String error){ info("पोस्ट नहीं हटी: "+error); }
                })).show();
    }

    private void reportOnlinePost(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("पोस्ट रिपोर्ट करने के लिए पहले लॉगिन करें।"); return; }
        EditText reason=new EditText(this); reason.setHint("रिपोर्ट का कारण लिखें");
        new AlertDialog.Builder(this).setTitle("पोस्ट रिपोर्ट करें").setView(reason)
            .setNegativeButton("रद्द",null).setPositiveButton("भेजें",(d,w)->{
                String value=reason.getText().toString().trim();
                if(value.isEmpty()){ info("कृपया रिपोर्ट का कारण लिखें।"); return; }
                JSONObject body=new JSONObject();
                try{body.put("reason",value);}catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/posts/"+postId+"/report",body,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("आपकी रिपोर्ट मॉडरेशन के लिए भेज दी गई है।"); }
                    public void onError(String error){ info("रिपोर्ट नहीं भेजी गई: "+error); }
                });
            }).show();
    }

    private void onlineLike(long postId, TextView counts) {
        if(ApiClient.getToken(this).isEmpty()){ info("ऑनलाइन लाइक करने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"POST","/api/posts/"+postId+"/like",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                counts.setText("♥ "+result.optInt("likeCount",0)+"   ·   लाइक अपडेट हुआ");
            }
            public void onError(String message){ info("लाइक अपडेट नहीं हुआ: "+message); }
        });
    }

    private void onlineComments(long postId) {
        if(ApiClient.getToken(this).isEmpty()){ info("कमेंट देखने/करने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/posts/"+postId+"/comments?page=0&size=30",null,false,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                StringBuilder text=new StringBuilder();
                if(rows!=null) for(int i=0;i<rows.length();i++){
                    JSONObject c=rows.optJSONObject(i); if(c!=null) text.append(c.optString("name","सदस्य")).append(": ").append(c.optString("body","")).append("\n\n");
                }
                showCommentComposer(postId,text.toString());
            }
            public void onError(String message){ info("कमेंट लोड नहीं हुए: "+message); }
        });
    }

    private void showCommentComposer(long postId,String existing) {
        LinearLayout panel=column();
        TextView comments=label(existing.isEmpty()?"अभी कोई टिप्पणी नहीं है।":existing,14,Color.DKGRAY,false);
        ScrollView scroll=new ScrollView(this); scroll.addView(comments);
        EditText input=new EditText(this); input.setHint("अपनी टिप्पणी लिखें");
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); panel.addView(input);
        new AlertDialog.Builder(this).setTitle("टिप्पणियाँ").setView(panel)
            .setNegativeButton("बंद",null).setPositiveButton("भेजें",(d,w)->{
                String body=input.getText().toString().trim();
                if(body.isEmpty()) return;
                JSONObject data=new JSONObject();
                try{data.put("body",body);}catch(Exception ignored){}
                ApiClient.request(this,"POST","/api/posts/"+postId+"/comments",data,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("आपकी टिप्पणी प्रकाशित हो गई।"); }
                    public void onError(String message){ info("टिप्पणी नहीं भेजी गई: "+message); }
                });
            }).show();
    }

    private void renderPosts() {
        feed.removeAllViews();
        if(posts.isEmpty()) {
            LinearLayout empty=column(); empty.setPadding(22,28,22,28);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setBackground(panelShape(Color.WHITE,18));
            empty.addView(label("अभी कोई पोस्ट नहीं है",17,Color.rgb(35,55,80),true));
            empty.addView(label("अपनी पहली पोस्ट साझा करके शुरुआत करें।",13,Color.GRAY,false));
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
            identity.addView(label("RAVIKO सदस्य",14,Color.rgb(28,48,72),true));
            identity.addView(label("इस डिवाइस पर सेव",11,Color.rgb(125,137,151),false));
            author.addView(identity); card.addView(author);
            if (post.body != null && !post.body.isEmpty()) {
                TextView body=label(post.body,16,Color.rgb(35,45,58),false);
                body.setPadding(3,12,3,12); card.addView(body);
            }
            if (post.media != null && !post.media.isEmpty()) {
                Uri mediaUri = Uri.parse(post.media);
                if ("video".equals(post.type)) {
                    VideoView video = new VideoView(this);
                    video.setVideoURI(mediaUri);
                    card.addView(video, new LinearLayout.LayoutParams(-1, 420));
                    Button play = actionButton("▶  वीडियो चलाएँ",Color.rgb(232,240,249),Color.rgb(30,75,125));
                    play.setOnClickListener(v -> video.start()); card.addView(play);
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
            Button like = actionButton(post.liked ? "♥ पसंद आया" : "♡ पसंद",Color.WHITE,post.liked?Color.rgb(205,55,85):Color.rgb(70,85,105));
            like.setOnClickListener(v -> { post.liked = !post.liked; like.setText(post.liked ? "♥ पसंद आया" : "♡ पसंद"); savePosts(); });
            Button comment = actionButton("◯ टिप्पणी",Color.WHITE,Color.rgb(70,85,105));
            comment.setOnClickListener(v -> info("कमेंट सुविधा ऑनलाइन सर्वर जुड़ने के बाद उपलब्ध होगी।"));
            Button share = actionButton("↗ शेयर",Color.WHITE,Color.rgb(70,85,105));
            share.setOnClickListener(v -> {
                if ("video".equals(post.type) && post.media != null && !post.media.isEmpty()) {
                    shareVideo(Uri.parse(post.media), post.body);
                } else {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, (post.body == null ? "RAVIKO post" : post.body) + "\nRAVIKO");
                    startActivity(Intent.createChooser(send, "पोस्ट शेयर करें"));
                }
            });
            actions.addView(like,new LinearLayout.LayoutParams(0,-2,1));
            actions.addView(comment,new LinearLayout.LayoutParams(0,-2,1));
            actions.addView(share,new LinearLayout.LayoutParams(0,-2,1));
            card.addView(actions); feed.addView(card,cp);
        }
    }
    private void composePost() {
        pendingMedia = null; pendingType = "";
        EditText input = new EditText(this); input.setHint("आप क्या साझा करना चाहते हैं?");
        input.setMinLines(2);
        LinearLayout panel = column(); panel.addView(input);
        Button photo = new Button(this); photo.setText("गैलरी से फोटो चुनें");
        photo.setOnClickListener(v -> pickMedia("image/*"));
        Button video = new Button(this); video.setText("गैलरी से वीडियो चुनें");
        video.setOnClickListener(v -> pickMedia("video/*"));
        Button record = new Button(this); record.setText("मोबाइल कैमरे से वीडियो रिकॉर्ड करें");
        record.setOnClickListener(v -> recordVideo());
        panel.addView(photo); panel.addView(video); panel.addView(record);
        new AlertDialog.Builder(this).setTitle("नई पोस्ट").setView(panel)
            .setNegativeButton("रद्द",null)
            .setPositiveButton("पोस्ट करें",(d,w)->{
                String body=input.getText().toString().trim();
                if (body.isEmpty() && pendingMedia == null) { info("पोस्ट में टेक्स्ट, फोटो या वीडियो जोड़ें।"); return; }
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
                                    info("मीडिया सर्वर पर अपलोड हुआ और पोस्ट प्रकाशित हुई।");
                                }
                                public void onError(String error){ info("मीडिया अपलोड हो गया, लेकिन पोस्ट प्रकाशित नहीं हुई: "+error+" | मीडिया ID: "+mediaId); }
                            });
                        }
                        public void onError(String error){ info("मीडिया ऑनलाइन अपलोड नहीं हुआ: "+error+"\nफाइल इस डिवाइस पर सेव रहेगी।"); }
                    });
                } else if (!ApiClient.getToken(this).isEmpty()) {
                    ApiClient.createTextPost(this,body,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ posts.add(0,new Post(body,"","",false)); savePosts(); showHome(); info("पोस्ट ऑनलाइन प्रकाशित हो गई।"); }
                        public void onError(String message){ info("ऑनलाइन पोस्ट नहीं हुई: "+message+"\nपोस्ट को स्थानीय डेमो में सेव किया जाएगा।"); posts.add(0,new Post(body,"","",false)); savePosts(); showHome(); }
                    });
                } else {
                    posts.add(0,new Post(body,pendingMedia==null?"":pendingMedia.toString(),pendingType,false));
                    savePosts(); showHome();
                    if(pendingMedia!=null) info("मीडिया इस डिवाइस पर सेव है; ऑनलाइन अपलोड के लिए लॉगिन और सर्वर कनेक्शन जरूरी है।");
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
        else info("इस मोबाइल में वीडियो रिकॉर्ड करने वाला कैमरा ऐप उपलब्ध नहीं है।");
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == PICK_MEDIA) {
            pendingMedia=data.getData();
            try { getContentResolver().takePersistableUriPermission(pendingMedia, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Exception ignored) { }
            String type=getContentResolver().getType(pendingMedia);
            pendingType=(type != null && type.startsWith("video/")) ? "video" : "image";
            info(pendingType.equals("video") ? "वीडियो चुना गया। पोस्ट करने के बाद यह डिवाइस में सेव पोस्ट के रूप में रहेगा।" : "फोटो चुनी गई। पोस्ट करने के बाद यह डिवाइस में सेव पोस्ट के रूप में रहेगी।");
        } else if (requestCode == RECORD_VIDEO) {
            pendingMedia=data.getData();
            pendingType="video";
            if (pendingMedia != null) info("कैमरे से वीडियो रिकॉर्ड हो गया। अब पोस्ट करें।");
            else info("कैमरा रिकॉर्डिंग का वीडियो URI नहीं मिला। कृपया गैलरी से वीडियो चुनें।");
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
        base("RAVIKO Videos");
        root.addView(label("वीडियो फ़ीड",20,blue,true));
        Button create=new Button(this); create.setText("＋ वीडियो पोस्ट बनाएँ");
        create.setOnClickListener(v->composePost()); root.addView(create);
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=column();
        int count=0;
        for(Post post:posts){
            if(!"video".equals(post.type)||post.media==null||post.media.isEmpty()) continue;
            count++;
            LinearLayout card=column(); card.setBackgroundColor(Color.WHITE);
            card.addView(label("RAVIKO सदस्य · इस डिवाइस पर सेव",13,Color.DKGRAY,true));
            if(post.body!=null&&!post.body.isEmpty()) card.addView(label(post.body,15,Color.BLACK,false));
            VideoView video=new VideoView(this);
            video.setVideoURI(Uri.parse(post.media));
            card.addView(video,new LinearLayout.LayoutParams(-1,520));
            Button play=new Button(this); play.setText("▶ वीडियो चलाएँ");
            play.setOnClickListener(v->{ if(video.isPlaying()) video.pause(); else video.start(); });
            card.addView(play);
            Button share=new Button(this); share.setText("वीडियो WhatsApp पर शेयर करें");
            share.setOnClickListener(v->shareVideo(Uri.parse(post.media),post.body));
            card.addView(share);
            list.addView(card,new LinearLayout.LayoutParams(-1,-2));
            View gap=new View(this); list.addView(gap,new LinearLayout.LayoutParams(1,10));
        }
        if(count==0) list.addView(label("अभी कोई स्थानीय वीडियो पोस्ट नहीं है। गैलरी से वीडियो चुनकर या कैमरे से रिकॉर्ड करके पोस्ट बनाएँ।",15,Color.DKGRAY,false));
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
        base("मेरी प्रोफाइल");
        ScrollView scroll=new ScrollView(this);
        LinearLayout content=column(); content.setPadding(14,14,14,14);
        LinearLayout hero=column(); hero.setPadding(18,18,18,18);
        hero.setBackground(panelShape(Color.rgb(20,55,98),22));
        TextView avatar=label("R",30,Color.rgb(20,55,98),true);
        avatar.setGravity(android.view.Gravity.CENTER);
        avatar.setBackground(panelShape(Color.WHITE,40));
        LinearLayout.LayoutParams avatarSize=new LinearLayout.LayoutParams(76,76);
        avatarSize.bottomMargin=10; hero.addView(avatar,avatarSize);
        hero.addView(label("आपका RAVIKO स्पेस",20,Color.WHITE,true));
        hero.addView(label("अपनी पहचान बनाएँ, लोगों से जुड़ें और अपनी कम्युनिटी बढ़ाएँ।",13,Color.rgb(224,235,248),false));
        content.addView(hero);
        TextView section=label("अकाउंट और प्रोफाइल",18,Color.rgb(25,45,70),true);
        section.setPadding(3,14,3,5); content.addView(section);
        LinearLayout actions=column();
        addProfileAction(actions,"लॉगिन / नया अकाउंट",ApiClient.getToken(this).isEmpty()?"RAVIKO में शामिल हों":"अकाउंट लॉगआउट",()->{
            if(ApiClient.getToken(this).isEmpty()) accountDialog();
            else new AlertDialog.Builder(this).setMessage("क्या आप RAVIKO से लॉगआउट करना चाहते हैं?")
                .setNegativeButton("नहीं",null).setPositiveButton("हाँ",(d,w)->
                    ApiClient.request(this,"POST","/api/auth/logout",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ApiClient.clearToken(MainActivity.this);info("लॉगआउट हो गया।");showProfile();}
                        public void onError(String message){ApiClient.clearToken(MainActivity.this);info("इस डिवाइस से लॉगआउट कर दिया। सर्वर संदेश: "+message);showProfile();}
                    })).show();
        });
        addProfileAction(actions,"ऑनलाइन प्रोफाइल","फोटो, परिचय और फॉलोअर्स देखें",()->loadOnlineProfile());
        addProfileAction(actions,"प्रोफाइल संपादित करें","नाम और परिचय अपडेट करें",()->editOnlineProfile());
        addProfileAction(actions,"लोग खोजें और Follow करें","नए लोगों से जुड़ें",()->searchPeople());
        addProfileAction(actions,"मेरी चैट और संदेश","निजी बातचीत खोलें",()->loadChats());
        addProfileAction(actions,"नया ग्रुप चैट","अपना ग्रुप बनाएँ",()->createGroupChatDialog());
        addProfileAction(actions,"Friend Requests","आने वाली रिक्वेस्ट देखें",()->loadFriendRequests());
        addProfileAction(actions,"Blocked Members","ब्लॉक किए गए सदस्यों को देखें या Unblock करें",()->loadBlockedMembers());
        addProfileAction(actions,"नोटिफिकेशन","नई गतिविधियों की सूचना देखें",()->loadNotifications());
        addProfileAction(actions,"Creator Professional Dashboard","फॉलोअर्स, पोस्ट और Monetization स्थिति देखें",()->creatorDashboard());
        addProfileAction(actions,"सर्वर सेटिंग","ऑनलाइन कनेक्शन सेट और जाँचें",()->serverSettings());
        addProfileAction(actions,"डेमो पोस्ट साफ करें","केवल इस डिवाइस की स्थानीय पोस्ट हटाएँ",()->new AlertDialog.Builder(this)
            .setMessage("क्या आप सभी स्थानीय डेमो पोस्ट हटाना चाहते हैं?")
            .setNegativeButton("नहीं",null).setPositiveButton("हाँ",(d,w)->{posts.clear();savePosts();showHome();}).show());
        content.addView(actions);
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addNav();
    }
    private void creatorDashboard() {
        if(ApiClient.getToken(this).isEmpty()){ info("Creator Dashboard देखने के लिए पहले लॉगिन करें।"); return; }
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
                hero.addView(label("आपकी प्रोफाइल और कंटेंट की प्रगति",13,Color.rgb(220,233,248),false));
                panel.addView(hero);
                panel.addView(label("आपके आँकड़े",17,Color.rgb(25,48,76),true));
                String[][] values={
                    {"पोस्ट",String.valueOf(metrics.optInt("posts",0))},
                    {"फॉलोअर्स",String.valueOf(metrics.optInt("followers",0))},
                    {"फॉलोइंग",String.valueOf(metrics.optInt("following",0))},
                    {"मिले Likes",String.valueOf(metrics.optInt("likesReceived",0))},
                    {"कुल यूनिक व्यूज",String.valueOf(metrics.optInt("uniqueViews",0))},
                    {"मिली टिप्पणियाँ",String.valueOf(metrics.optInt("commentsReceived",0))}
                };
                for(String[] pair:values){
                    LinearLayout line=new LinearLayout(MainActivity.this);
                    line.setPadding(12,9,12,9); line.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    line.setBackground(panelShape(Color.WHITE,12));
                    line.addView(label(pair[0],14,Color.DKGRAY,false),new LinearLayout.LayoutParams(0,-2,1));
                    line.addView(label(pair[1],16,blue,true));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=5; panel.addView(line,lp);
                }
                panel.addView(label("Monetization स्थिति",17,Color.rgb(25,48,76),true));
                panel.addView(label("अभी शुरू नहीं हुई",15,Color.rgb(150,85,25),true));
                panel.addView(label("RAVIKO पर views से कमाई, Stars और payouts अभी चालू नहीं हैं। कोई नकली कमाई या अनुमानित भुगतान नहीं दिखाया जा रहा है।",13,Color.DKGRAY,false));
                panel.addView(label("भुगतान की गई राशि: ₹"+(earnings.optLong("paidMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                panel.addView(label("लंबित राशि: ₹"+(earnings.optLong("pendingMinorUnits",0)/100.0),14,Color.DKGRAY,false));
                if(!data.optBoolean("creatorMode",false)){
                    Button enable=actionButton("Creator Mode चालू करें",Color.rgb(25,91,155),Color.WHITE);
                    enable.setOnClickListener(v->{
                        enable.setEnabled(false);
                        ApiClient.request(MainActivity.this,"POST","/api/creator/enable",new JSONObject(),true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){ info("Creator Mode चालू हो गया।"); creatorDashboard(); }
                            public void onError(String error){ enable.setEnabled(true); info("Creator Mode चालू नहीं हुआ: "+error); }
                        });
                    });
                    panel.addView(enable);
                } else {
                    panel.addView(label("Creator Mode चालू है",13,Color.rgb(35,120,75),true));
                }
                ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                new AlertDialog.Builder(MainActivity.this).setTitle("Creator Dashboard")
                    .setView(scroll).setPositiveButton("बंद",null).show();
            }
            public void onError(String error){ info("Creator Dashboard नहीं खुला: "+error); }
        });
    }

    private void loadOnlineProfile() {
        if(ApiClient.getToken(this).isEmpty()){ info("प्रोफाइल देखने के लिए पहले लॉगिन करें।"); return; }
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
                panel.addView(label("नाम: "+p.optString("name",""),17,Color.BLACK,true));
                panel.addView(label("ईमेल: "+p.optString("email",""),14,Color.DKGRAY,false));
                panel.addView(label("परिचय: "+p.optString("bio",""),15,Color.DKGRAY,false));
                panel.addView(label("फॉलोअर्स: "+p.optInt("followersCount",0)+"   ·   फॉलोइंग: "+p.optInt("followingCount",0)+"   ·   पोस्ट: "+p.optInt("postsCount",0),14,Color.DKGRAY,false));
                new AlertDialog.Builder(MainActivity.this).setTitle("मेरी ऑनलाइन प्रोफाइल")
                    .setView(panel).setPositiveButton("ठीक है",null).show();
            }
            public void onError(String error){ info("प्रोफाइल लोड नहीं हुई: "+error); }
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
        if(ApiClient.getToken(this).isEmpty()){ info("प्रोफाइल बदलने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/profile",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject p){
                LinearLayout panel=column();
                EditText name=new EditText(MainActivity.this); name.setSingleLine(true);
                name.setHint("आपका नाम"); name.setText(p.optString("name",""));
                EditText bio=new EditText(MainActivity.this); bio.setHint("अपने बारे में लिखें (500 अक्षर तक)");
                bio.setMinLines(2); bio.setText(p.optString("bio",""));
                EditText avatar=new EditText(MainActivity.this); avatar.setSingleLine(true);
                avatar.setHint("प्रोफाइल फोटो का HTTPS लिंक"); avatar.setText(p.optString("avatarUrl",""));
                Spinner visibility=new Spinner(MainActivity.this);
                String[] visibilityOptions={"सार्वजनिक (Public)","केवल फॉलोअर्स (Followers)","निजी (Private)"};
                ArrayAdapter<String> visibilityAdapter=new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_item,visibilityOptions);
                visibilityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); visibility.setAdapter(visibilityAdapter);
                String currentVisibility=p.optString("visibility","public"); visibility.setSelection("private".equals(currentVisibility)?2:("followers".equals(currentVisibility)?1:0));
                EditText cover=new EditText(MainActivity.this); cover.setSingleLine(true);
                cover.setHint("कवर फोटो का HTTPS लिंक"); cover.setText(p.optString("coverUrl",""));
                panel.addView(name); panel.addView(bio); panel.addView(avatar); panel.addView(cover);
                panel.addView(label("प्रोफाइल कौन देख सकता है?",14,Color.DKGRAY,true)); panel.addView(visibility);
                new AlertDialog.Builder(MainActivity.this).setTitle("प्रोफाइल संपादित करें")
                    .setMessage("फोटो लिंक अभी URL के रूप में सेव होंगे; सीधे फोटो अपलोड की सुविधा आगे जोड़ी जाएगी।")
                    .setView(panel).setNegativeButton("रद्द",null).setPositiveButton("सेव",(d,w)->{
                        JSONObject body=new JSONObject();
                        try{
                            body.put("name",name.getText().toString().trim());
                            body.put("bio",bio.getText().toString().trim());
                            body.put("avatarUrl",avatar.getText().toString().trim());
                            body.put("coverUrl",cover.getText().toString().trim());
                            body.put("visibility",visibility.getSelectedItemPosition()==2?"private":(visibility.getSelectedItemPosition()==1?"followers":"public"));
                        } catch(Exception ignored){}
                        ApiClient.request(MainActivity.this,"PATCH","/api/profile",body,true,new ApiClient.Callback(){
                            public void onSuccess(JSONObject result){ info("आपकी प्रोफाइल जानकारी और फोटो लिंक अपडेट हो गए।"); }
                            public void onError(String error){ info("प्रोफाइल अपडेट नहीं हुई: "+error); }
                        });
                    }).show();
            }
            public void onError(String error){ info("प्रोफाइल नहीं खुली: "+error); }
        });
    }

    private void searchPeople() {
        if(ApiClient.getToken(this).isEmpty()){ info("लोग खोजने के लिए पहले लॉगिन करें।"); return; }
        EditText query=new EditText(this); query.setSingleLine(true); query.setHint("नाम या ईमेल के कम से कम 2 अक्षर");
        new AlertDialog.Builder(this).setTitle("RAVIKO पर लोग खोजें").setView(query)
            .setNegativeButton("बंद",null).setPositiveButton("खोजें",(d,w)->{
                String q=query.getText().toString().trim();
                if(q.length()<2){ info("कम से कम 2 अक्षर लिखें।"); return; }
                try {
                    String encoded=java.net.URLEncoder.encode(q,"UTF-8");
                    ApiClient.request(this,"GET","/api/users/search?q="+encoded+"&limit=20",null,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){
                            JSONArray rows=result.optJSONArray("items");
                            if(rows==null||rows.length()==0){ info("कोई सदस्य नहीं मिला।"); return; }
                            ArrayList<JSONObject> users=new ArrayList<>();
                            ArrayList<String> names=new ArrayList<>();
                            for(int i=0;i<rows.length();i++){
                                JSONObject u=rows.optJSONObject(i);
                                if(u!=null){ users.add(u); names.add(u.optString("name","RAVIKO सदस्य")+"  ·  ID "+u.optLong("id")); }
                            }
                            new AlertDialog.Builder(MainActivity.this).setTitle("सदस्य चुनें")
                                .setItems(names.toArray(new String[0]),(dialog,index)->showPersonActions(users.get(index))).setNegativeButton("बंद",null).show();
                        }
                        public void onError(String error){ info("खोज नहीं हो सकी: "+error); }
                    });
                } catch(Exception e){ info("खोज शब्द तैयार नहीं हुआ।"); }
            }).show();
    }

    private void showPersonActions(JSONObject person) {
        long id=person.optLong("id");
        String name=person.optString("name","सदस्य");
        new AlertDialog.Builder(this).setTitle(name)
            .setItems(new String[]{"Follow करें","Friend Request भेजें","संदेश भेजें","इस सदस्य को Block करें"},(d,which)->{
                if(which==0) followPerson(id); else if(which==1) sendFriendRequest(id);
                else if(which==2) startDirectChat(id,name); else blockPerson(id,name);
            }).setNegativeButton("बंद",null).show();
    }

    private void followPerson(long id) {
        ApiClient.request(this,"POST","/api/users/"+id+"/follow",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("अब आप इस सदस्य को Follow कर रहे हैं।"); }
            public void onError(String error){ info("Follow नहीं हो सका: "+error); }
        });
    }

    private void sendFriendRequest(long id) {
        ApiClient.request(this,"POST","/api/users/"+id+"/friend-request",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("Friend Request भेज दी गई।"); }
            public void onError(String error){ info("Friend Request नहीं भेजी गई: "+error); }
        });
    }

    private void loadFriendRequests() {
        if(ApiClient.getToken(this).isEmpty()){ info("Friend Requests देखने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/users/friend-requests",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("अभी कोई pending Friend Request नहीं है।"); return; }
                ArrayList<JSONObject> requests=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject item=rows.optJSONObject(i);
                    if(item!=null){ requests.add(item); names.add(item.optString("senderName","सदस्य")+"  ·  Request #"+item.optLong("id")); }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Friend Requests")
                    .setItems(names.toArray(new String[0]),(d,index)->respondFriendRequest(requests.get(index)))
                    .setNegativeButton("बंद",null).show();
            }
            public void onError(String error){ info("Friend Requests नहीं मिलीं: "+error); }
        });
    }

    private void respondFriendRequest(JSONObject request) {
        long id=request.optLong("id");
        String name=request.optString("senderName","सदस्य");
        new AlertDialog.Builder(this).setTitle(name+" की रिक्वेस्ट")
            .setItems(new String[]{"Accept करें","Decline करें"},(d,which)->{
                String action=which==0?"accept":"decline";
                ApiClient.request(this,"POST","/api/users/friend-requests/"+id+"/"+action,null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info(which==0?"Friend Request स्वीकार कर ली।":"Friend Request अस्वीकार कर दी।"); }
                    public void onError(String error){ info("कार्रवाई नहीं हुई: "+error); }
                });
            }).setNegativeButton("बंद",null).show();
    }

    private void createGroupChatDialog() {
        if(ApiClient.getToken(this).isEmpty()){ info("ग्रुप बनाने के लिए पहले लॉगिन करें।"); return; }
        LinearLayout panel=column();
        EditText title=new EditText(this); title.setHint("ग्रुप का नाम");
        EditText ids=new EditText(this); ids.setHint("सदस्य ID, कॉमा से अलग करें (जैसे 12,15)");
        ids.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        panel.addView(title); panel.addView(ids);
        new AlertDialog.Builder(this).setTitle("नया ग्रुप चैट").setView(panel)
            .setNegativeButton("रद्द",null).setPositiveButton("बनाएँ",(d,w)->{
                try {
                    JSONArray members=new JSONArray();
                    for(String part:ids.getText().toString().split(",")){
                        String value=part.trim(); if(!value.isEmpty()) members.put(Long.parseLong(value));
                    }
                    if(members.length()<2){ info("ग्रुप के लिए कम से कम दो अन्य सदस्य ID डालें।"); return; }
                    JSONObject payload=new JSONObject(); payload.put("memberIds",members);
                    payload.put("title",title.getText().toString().trim());
                    ApiClient.request(this,"POST","/api/chats",payload,true,new ApiClient.Callback(){
                        public void onSuccess(JSONObject result){ info("ग्रुप चैट बन गया।"); openChat(result.optLong("id"),result.optString("title","RAVIKO ग्रुप")); }
                        public void onError(String error){ info("ग्रुप नहीं बना: "+error); }
                    });
                } catch(Exception e){ info("सदस्य ID सही संख्या में लिखें, जैसे 12,15"); }
            }).show();
    }

    private void loadBlockedMembers() {
        if(ApiClient.getToken(this).isEmpty()){ info("Blocked Members देखने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/users/blocked",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("आपने अभी किसी सदस्य को Block नहीं किया है।"); return; }
                ArrayList<JSONObject> members=new ArrayList<>();
                ArrayList<String> names=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject member=rows.optJSONObject(i);
                    if(member!=null){
                        members.add(member);
                        names.add(member.optString("name","RAVIKO सदस्य")+"  ·  ID "+member.optLong("id"));
                    }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Blocked Members")
                    .setItems(names.toArray(new String[0]),(dialog,index)->{
                        JSONObject selected=members.get(index);
                        long id=selected.optLong("id");
                        String name=selected.optString("name","RAVIKO सदस्य");
                        new AlertDialog.Builder(MainActivity.this).setTitle(name)
                            .setMessage("क्या आप इस सदस्य को Unblock करना चाहते हैं?")
                            .setNegativeButton("रद्द",null)
                            .setPositiveButton("Unblock",(d,w)->
                                ApiClient.request(MainActivity.this,"DELETE","/api/users/"+id+"/block",null,true,new ApiClient.Callback(){
                                    public void onSuccess(JSONObject response){ info("सदस्य Unblock कर दिया गया।"); loadBlockedMembers(); }
                                    public void onError(String error){ info("Unblock नहीं हुआ: "+error); }
                                })).show();
                    }).setPositiveButton("रीफ़्रेश",(dialog,which)->loadBlockedMembers())
                    .setNegativeButton("बंद",null).show();
            }
            public void onError(String error){ info("Blocked Members की सूची नहीं मिली: "+error); }
        });
    }

    private void blockPerson(long id,String name) {
        new AlertDialog.Builder(this).setTitle(name+" को Block करें?")
            .setMessage("Block करने पर यह सदस्य आपको Follow नहीं कर पाएगा और आपकी आपसी Follow/Friend Request हट जाएगी।")
            .setNegativeButton("रद्द",null).setPositiveButton("Block",(d,w)->
                ApiClient.request(this,"POST","/api/users/"+id+"/block",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("सदस्य Block कर दिया गया।"); }
                    public void onError(String error){ info("Block नहीं हुआ: "+error); }
                })).show();
    }

    private void startDirectChat(long userId,String name) {
        if(ApiClient.getToken(this).isEmpty()){ info("संदेश भेजने के लिए पहले लॉगिन करें।"); return; }
        JSONObject body=new JSONObject();
        try { JSONArray members=new JSONArray(); members.put(userId); body.put("memberIds",members); }
        catch(Exception ignored){}
        ApiClient.request(this,"POST","/api/chats",body,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                long chatId=result.optLong("id");
                if(chatId>0) openChat(chatId,name); else info("चैट नहीं खुल सकी।");
            }
            public void onError(String error){ info("चैट शुरू नहीं हुई: "+error); }
        });
    }

    private void loadChats() {
        if(ApiClient.getToken(this).isEmpty()){ info("चैट देखने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/chats",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                if(rows==null||rows.length()==0){ info("अभी कोई चैट नहीं है। किसी सदस्य को खोजकर संदेश भेजें।"); return; }
                ArrayList<JSONObject> chats=new ArrayList<>();
                ArrayList<String> titles=new ArrayList<>();
                for(int i=0;i<rows.length();i++){
                    JSONObject chat=rows.optJSONObject(i);
                    if(chat!=null){
                        chats.add(chat);
                        String title=chat.optString("title","");
                        if(title.isEmpty()) title="चैट #"+chat.optLong("id");
                        String last=chat.optString("lastMessage","");
                        titles.add(title+(last.isEmpty()?"":"\n"+last));
                    }
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("आपकी चैट")
                    .setItems(titles.toArray(new String[0]),(d,index)->{
                        JSONObject selected=chats.get(index);
                        openChat(selected.optLong("id"),selected.optString("title","RAVIKO चैट"));
                    }).setPositiveButton("रीफ्रेश", (d,w)->loadChats()).setNegativeButton("बंद",null).show();
            }
            public void onError(String error){ info("चैट लोड नहीं हुई: "+error); }
        });
    }

    private void openChat(long chatId,String title) {
        ApiClient.request(this,"GET","/api/chats/"+chatId+"/messages?limit=50",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){
                JSONArray rows=result.optJSONArray("items");
                StringBuilder history=new StringBuilder();
                if(rows!=null) for(int i=rows.length()-1;i>=0;i--){
                    JSONObject m=rows.optJSONObject(i);
                    if(m!=null) history.append(m.optString("senderName","सदस्य")).append(": ")
                        .append(m.optString("body","")).append("\n\n");
                }
                showChatComposer(chatId,title,history.toString());
            }
            public void onError(String error){ info("संदेश लोड नहीं हुए: "+error); }
        });
    }

    private void showChatComposer(long chatId,String title,String history) {
        LinearLayout panel=column(); panel.setPadding(12,10,12,10);
        LinearLayout heading=column(); heading.setPadding(14,12,14,12);
        heading.setBackground(panelShape(Color.rgb(20,55,98),16));
        heading.addView(label(title,17,Color.WHITE,true));
        heading.addView(label("RAVIKO निजी बातचीत",12,Color.rgb(220,233,248),false));
        panel.addView(heading);
        TextView messages=label(history.isEmpty()?"यह बातचीत शुरू करें।\nअपना पहला संदेश भेजें।":history,14,Color.rgb(45,58,75),false);
        messages.setPadding(12,12,12,12);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.addView(messages);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,0,1);
        sp.topMargin=8; sp.bottomMargin=8; panel.addView(scroll,sp);
        LinearLayout composer=new LinearLayout(this); composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        EditText input=new EditText(this); input.setHint("अपना संदेश लिखें…"); input.setMinLines(1); input.setMaxLines(4);
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        Button send=actionButton("भेजें  ➤",Color.rgb(25,91,155),Color.WHITE);
        composer.addView(send); panel.addView(composer);
        final AlertDialog dialog=new AlertDialog.Builder(this).setTitle("RAVIKO चैट")
            .setView(panel).setNegativeButton("बंद",null)
            .setNeutralButton("↻ रीफ़्रेश",(d,w)->openChat(chatId,title)).create();
        send.setOnClickListener(v->{
            String body=input.getText().toString().trim();
            if(body.isEmpty()) return;
            send.setEnabled(false);
            JSONObject payload=new JSONObject();
            try{payload.put("body",body);}catch(Exception ignored){}
            ApiClient.request(this,"POST","/api/chats/"+chatId+"/messages",payload,true,new ApiClient.Callback(){
                public void onSuccess(JSONObject result){ dialog.dismiss(); info("संदेश भेज दिया गया।"); openChat(chatId,title); }
                public void onError(String error){ send.setEnabled(true); info("संदेश नहीं भेजा गया: "+error); }
            });
        });
        dialog.show();
    }

    private void loadNotifications() {
        if(ApiClient.getToken(this).isEmpty()){ info("सूचनाएँ देखने के लिए पहले लॉगिन करें।"); return; }
        ApiClient.request(this,"GET","/api/notifications/unread-count",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject count){
                ApiClient.request(MainActivity.this,"GET","/api/notifications?page=0&size=50",null,true,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        JSONArray rows=result.optJSONArray("items");
                        LinearLayout panel=column(); panel.setPadding(14,12,14,12);
                        int unread=count.optInt("unreadCount",0);
                        LinearLayout summary=column(); summary.setPadding(16,14,16,14);
                        summary.setBackground(panelShape(Color.rgb(20,55,98),18));
                        summary.addView(label("आपकी गतिविधियाँ",19,Color.WHITE,true));
                        summary.addView(label("नई सूचनाएँ: "+unread,13,Color.rgb(225,235,248),false));
                        panel.addView(summary);
                        Button markAll=actionButton("✓  सभी को पढ़ा हुआ करें",Color.rgb(225,238,250),Color.rgb(25,75,130));
                        markAll.setOnClickListener(v->markAllNotificationsRead());
                        LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-1,-2); mp.topMargin=10; panel.addView(markAll,mp);
                        if(rows==null||rows.length()==0){
                            LinearLayout empty=column(); empty.setPadding(18,25,18,25);
                            empty.setGravity(android.view.Gravity.CENTER);
                            empty.addView(label("आप पूरी तरह अपडेट हैं",16,Color.rgb(35,55,80),true));
                            empty.addView(label("नई गतिविधियाँ यहाँ दिखाई देंगी।",13,Color.GRAY,false));
                            panel.addView(empty);
                        } else {
                            for(int i=0;i<rows.length();i++){
                                JSONObject n=rows.optJSONObject(i); if(n==null) continue;
                                final long notificationId=n.optLong("id");
                                boolean read=n.optBoolean("isRead",false);
                                LinearLayout item=column(); item.setPadding(13,11,13,11);
                                item.setBackground(panelShape(read?Color.WHITE:Color.rgb(239,246,253),15));
                                TextView status=label(read?"पढ़ी गई":"● नई सूचना",11,read?Color.GRAY:Color.rgb(30,105,175),true);
                                status.setPadding(2,0,2,4);
                                item.addView(status);
                                item.addView(label(n.optString("message","नई सूचना"),14,Color.rgb(35,48,65),false));
                                if(!read){
                                    Button readButton=actionButton("पढ़ लिया",Color.WHITE,Color.rgb(30,90,150));
                                    readButton.setOnClickListener(v->markNotificationRead(notificationId));
                                    item.addView(readButton);
                                }
                                LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,-2);
                                ip.topMargin=7; panel.addView(item,ip);
                            }
                        }
                        ScrollView scroll=new ScrollView(MainActivity.this); scroll.addView(panel);
                        new AlertDialog.Builder(MainActivity.this).setTitle("RAVIKO नोटिफिकेशन")
                            .setView(scroll).setNegativeButton("बंद",null).show();
                    }
                    public void onError(String error){ info("सूचनाएँ नहीं मिलीं: "+error); }
                });
            }
            public void onError(String error){ info("नई सूचनाओं की गिनती नहीं मिली: "+error); }
        });
    }

    private void markNotificationRead(long id) {
        ApiClient.request(this,"POST","/api/notifications/"+id+"/read",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("सूचना पढ़ी गई।"); loadNotifications(); }
            public void onError(String error){ info("सूचना अपडेट नहीं हुई: "+error); }
        });
    }

    private void markAllNotificationsRead() {
        ApiClient.request(this,"POST","/api/notifications/read-all",null,true,new ApiClient.Callback(){
            public void onSuccess(JSONObject result){ info("सभी सूचनाएँ पढ़ी गईं।"); loadNotifications(); }
            public void onError(String error){ info("सूचनाएँ अपडेट नहीं हुईं: "+error); }
        });
    }

    private void serverSettings() {
        EditText url = new EditText(this);
        url.setSingleLine(true); url.setHint("https://आपका-सर्वर-पता");
        url.setText(ApiClient.getBaseUrl(this));
        LinearLayout panel = column();
        panel.addView(label("अपने RAVIKO API सर्वर का HTTPS पता डालें। अभी कोई सर्वर तैनात नहीं है, इसलिए काल्पनिक पता न डालें।",14,Color.DKGRAY,false));
        panel.addView(url);
        new AlertDialog.Builder(this).setTitle("RAVIKO सर्वर सेटिंग").setView(panel)
            .setNegativeButton("बंद",null).setPositiveButton("सेव और जाँच",(d,w)->{
                String value=url.getText().toString().trim();
                ApiClient.setBaseUrl(this,value);
                if(value.isEmpty()){ info("सर्वर पता खाली है। ऐप स्थानीय डेमो मोड में रहेगा।"); return; }
                ApiClient.health(this,new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){ info("सर्वर कनेक्शन सफल: "+result.optString("status","ok")); }
                    public void onError(String message){ info("सर्वर जाँच नहीं हो सकी: "+message); }
                });
            }).show();
    }

    private void accountDialog() {
        new AlertDialog.Builder(this).setTitle("RAVIKO अकाउंट")
            .setItems(new String[]{"लॉगिन","नया अकाउंट बनाएँ"},(d,which)->{
                if(which==0) loginDialog(); else registerDialog();
            }).setNegativeButton("रद्द",null).show();
    }

    private void loginDialog() {
        LinearLayout panel=column();
        EditText email=new EditText(this); email.setHint("ईमेल"); email.setSingleLine(true);
        email.setInputType( android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS );
        EditText password=new EditText(this); password.setHint("पासवर्ड"); password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(email); panel.addView(password);
        new AlertDialog.Builder(this).setTitle("RAVIKO लॉगिन").setView(panel)
            .setNegativeButton("रद्द",null).setPositiveButton("लॉगिन",(d,w)->{
                ApiClient.login(this,email.getText().toString().trim(),password.getText().toString(),new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        ApiClient.saveToken(MainActivity.this,result.optString("token",""));
                        info("लॉगिन सफल।"); showProfile();
                    }
                    public void onError(String message){ info("लॉगिन नहीं हुआ: "+message); }
                });
            }).show();
    }

    private void registerDialog() {
        LinearLayout panel=column();
        EditText name=new EditText(this); name.setHint("आपका नाम"); name.setSingleLine(true);
        EditText email=new EditText(this); email.setHint("ईमेल"); email.setSingleLine(true);
        email.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password=new EditText(this); password.setHint("कम से कम 8 अक्षर का पासवर्ड"); password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(name); panel.addView(email); panel.addView(password);
        new AlertDialog.Builder(this).setTitle("नया RAVIKO अकाउंट").setView(panel)
            .setNegativeButton("रद्द",null).setPositiveButton("रजिस्टर",(d,w)->{
                ApiClient.register(this,name.getText().toString().trim(),email.getText().toString().trim(),password.getText().toString(),new ApiClient.Callback(){
                    public void onSuccess(JSONObject result){
                        ApiClient.saveToken(MainActivity.this,result.optString("token",""));
                        info("अकाउंट बन गया और लॉगिन हो गया।"); showProfile();
                    }
                    public void onError(String message){ info("रजिस्ट्रेशन नहीं हुआ: "+message); }
                });
            }).show();
    }

    private void shareVideo(Uri sourceUri, String caption) {
        try {
            File shareDir = new File(getCacheDir(), "raviko-share");
            if (!shareDir.exists() && !shareDir.mkdirs()) throw new java.io.IOException("शेयर फ़ोल्डर नहीं बन पाया");
            File videoFile = new File(shareDir, "RAVIKO-video.mp4");
            try (InputStream input = getContentResolver().openInputStream(sourceUri);
                 OutputStream output = new java.io.FileOutputStream(videoFile)) {
                if (input == null) throw new java.io.IOException("वीडियो पढ़ा नहीं जा सका");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            Uri shareUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", videoFile);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("video/mp4");
            send.putExtra(Intent.EXTRA_STREAM, shareUri);
            send.putExtra(Intent.EXTRA_TEXT, (caption == null ? "" : caption) + (caption == null || caption.trim().isEmpty() ? "RAVIKO" : "\\nRAVIKO"));
            send.setClipData(ClipData.newUri(getContentResolver(), "RAVIKO वीडियो", shareUri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "वीडियो WhatsApp पर शेयर करें"));
        } catch (Exception e) {
            info("वीडियो शेयर नहीं हो सका: " + e.getMessage());
        }
    }

    private void info(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton("ठीक है",null).show();
    }
}