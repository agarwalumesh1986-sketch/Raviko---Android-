package com.raviko.social;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Small asynchronous client for the RAVIKO REST API.
 * The server URL is deliberately configurable; no fake production URL is embedded.
 */
public final class ApiClient {
    private static final String PREFS = "raviko_api";
    private static final String BASE_URL = "base_url";
    private static final String TOKEN = "session_token";
    private static final int TIMEOUT_MS = 15000;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onSuccess(JSONObject response);
        void onError(String message);
    }
    public interface MediaFileCallback {
        void onSuccess(java.io.File file);
        void onError(String message);
    }

    public static void downloadMedia(Context context,String mediaId,MediaFileCallback callback) {
        String base=getBaseUrl(context), token=getToken(context);
        if(base.isEmpty()||token.isEmpty()){ if(callback!=null) MAIN.post(()->callback.onError("Log in and connect to a server to view media.")); return; }
        EXECUTOR.execute(()->{
            HttpURLConnection connection=null;
            try {
                connection=(HttpURLConnection)new URL(base+"/api/media/"+mediaId).openConnection();
                connection.setConnectTimeout(TIMEOUT_MS); connection.setReadTimeout(60000);
                connection.setRequestProperty("Authorization","Bearer "+token);
                int status=connection.getResponseCode();
                if(status<200||status>=300) throw new IllegalStateException("Could not load media (HTTP "+status+")");
                java.io.File target=java.io.File.createTempFile("raviko_"+mediaId,".media",context.getCacheDir());
                try(InputStream in=connection.getInputStream();java.io.FileOutputStream out=new java.io.FileOutputStream(target)){
                    byte[] buffer=new byte[8192]; int n; long total=0;
                    while((n=in.read(buffer))!=-1){total+=n;if(total>25L*1024*1024)throw new IllegalStateException("Media exceeds 25 MB.");out.write(buffer,0,n);}
                }
                if(callback!=null) MAIN.post(()->callback.onSuccess(target));
            } catch(Exception e){String message=e.getMessage()==null?"Could not download media.":e.getMessage();if(callback!=null) MAIN.post(()->callback.onError(message));}
            finally{if(connection!=null)connection.disconnect();}
        });
    }

    private ApiClient() { }

    public static void setBaseUrl(Context context, String value) {
        String url = value == null ? "" : value.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(BASE_URL, url).apply();
    }

    public static String getBaseUrl(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(BASE_URL, "");
    }

    public static void saveToken(Context context, String token) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(TOKEN, token == null ? "" : token).apply();
    }

    public static String getToken(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(TOKEN, "");
    }

    public static void clearToken(Context context) {
        saveToken(context, "");
    }

    public static void health(Context context, Callback callback) {
        request(context, "GET", "/api/health", null, false, callback);
    }

    public static void register(Context context, String name, String email,
                                String password, Callback callback) {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name);
            body.put("email", email);
            body.put("password", password);
        } catch (Exception e) {
            deliverError(callback, "Could not prepare registration data.");
            return;
        }
        request(context, "POST", "/api/auth/register", body, false, callback);
    }

    public static void login(Context context, String email, String password, Callback callback) {
        JSONObject body = new JSONObject();
        try {
            body.put("email", email);
            body.put("password", password);
        } catch (Exception e) {
            deliverError(callback, "Could not prepare login data.");
            return;
        }
        request(context, "POST", "/api/auth/login", body, false, callback);
    }

    public static void loadFeed(Context context, int page, int size, Callback callback) {
        request(context, "GET", "/api/posts?page=" + Math.max(0, page)
                + "&size=" + Math.max(1, Math.min(size, 50)), null, false, callback);
    }

    public static void createTextPost(Context context, String text, Callback callback) {
        createTextPost(context,text,null,callback);
    }

    public static void createTextPost(Context context, String text, String mediaId, Callback callback) {
        JSONObject body = new JSONObject();
        try {
            body.put("body", text);
            if(mediaId!=null && !mediaId.isEmpty()) body.put("mediaId",mediaId);
        } catch (Exception e) {
            deliverError(callback, "Could not prepare post.");
            return;
        }
        request(context, "POST", "/api/posts", body, true, callback);
    }

    public static String mediaUrl(Context context,String mediaId) {
        return getBaseUrl(context)+"/api/media/"+mediaId;
    }

    public static void uploadMedia(Context context, android.net.Uri uri, Callback callback) {
        String base = getBaseUrl(context);
        String token = getToken(context);
        if (base.isEmpty()) { deliverError(callback, "Set the RAVIKO server HTTPS address first."); return; }
        if (token.isEmpty()) { deliverError(callback, "Please log in to upload media."); return; }
        if (!base.startsWith("https://") && !base.startsWith("http://10.0.2.2")
                && !base.startsWith("http://localhost")) {
            deliverError(callback, "For security, use an HTTPS server address."); return;
        }
        EXECUTOR.execute(() -> {
            HttpURLConnection connection = null;
            String boundary = "RavikoBoundary" + java.util.UUID.randomUUID().toString().replace("-", "");
            try {
                String mime = context.getContentResolver().getType(uri);
                if (mime == null) mime = "application/octet-stream";
                String name = "upload";
                try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (index >= 0) name = cursor.getString(index);
                    }
                }
                URL url = new URL(base + "/api/media");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(120000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                try (OutputStream out = connection.getOutputStream();
                     InputStream in = context.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IllegalStateException("Could not read the selected file.");
                    String header = "--" + boundary + "\r\n"
                            + "Content-Disposition: form-data; name=\"file\"; filename=\"" + name.replace("\"", "") + "\"\r\n"
                            + "Content-Type: " + mime + "\r\n\r\n";
                    out.write(header.getBytes(StandardCharsets.UTF_8));
                    byte[] buffer = new byte[8192]; int count; long total = 0;
                    while ((count = in.read(buffer)) != -1) {
                        total += count;
                        if (total > 25L * 1024 * 1024) throw new IllegalStateException("File exceeds 25 MB.");
                        out.write(buffer, 0, count);
                    }
                    out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder responseText = new StringBuilder();
                if (stream != null) try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line; while ((line = reader.readLine()) != null) responseText.append(line);
                }
                JSONObject result = responseText.length() == 0 ? new JSONObject() : new JSONObject(responseText.toString());
                if (status >= 200 && status < 300) deliverSuccess(callback, result);
                else deliverError(callback, result.optString("message", "Media upload failed (HTTP " + status + ")"));
            } catch (Exception e) {
                deliverError(callback, e.getMessage() == null ? "Could not upload media." : e.getMessage());
            } finally { if (connection != null) connection.disconnect(); }
        });
    }


    public static void createStory(Context context, String caption, String mediaId, String visibility, Callback callback) {
        JSONObject body = new JSONObject();
        try {
            body.put("caption", caption == null ? "" : caption);
            if (mediaId != null && !mediaId.isEmpty()) body.put("mediaId", mediaId);
            if (visibility != null && !visibility.isEmpty()) body.put("visibility", visibility);
        } catch (Exception e) { deliverError(callback, "Could not prepare story."); return; }
        request(context, "POST", "/api/stories", body, true, callback);
    }

    public static void loadStories(Context context, Callback callback) {
        request(context, "GET", "/api/stories", null, true, callback);
    }

    public static void loadMyStories(Context context, Callback callback) {
        request(context, "GET", "/api/stories/mine", null, true, callback);
    }

    public static void deleteStory(Context context, long storyId, Callback callback) {
        request(context, "DELETE", "/api/stories/" + storyId, null, true, callback);
    }

    public static void request(Context context, String method, String path, JSONObject body,
                               boolean authenticated, Callback callback) {
        String base = getBaseUrl(context);
        if (base.isEmpty()) {
            deliverError(callback, "Set the RAVIKO server HTTPS address first. The app is currently in local demo mode.");
            return;
        }
        if (!base.startsWith("https://") && !base.startsWith("http://10.0.2.2")
                && !base.startsWith("http://localhost")) {
            deliverError(callback, "For security, use an HTTPS server address.");
            return;
        }

        String token = getToken(context);
        EXECUTOR.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(base + path);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod(method);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestProperty("Accept", "application/json");
                if (body != null) {
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                }
                if (authenticated) {
                    if (token.isEmpty()) throw new IllegalStateException("Please log in first.");
                    connection.setRequestProperty("Authorization", "Bearer " + token);
                }

                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 300
                        ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder responseText = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) responseText.append(line);
                    }
                }
                JSONObject result;
                if (responseText.length() == 0) {
                    result = new JSONObject();
                } else if (responseText.charAt(0) == '[') {
                    result = new JSONObject().put("items", new org.json.JSONArray(responseText.toString()));
                } else {
                    result = new JSONObject(responseText.toString());
                }
                if (status >= 200 && status < 300) {
                    deliverSuccess(callback, result);
                } else {
                    String message = result.optString("message",
                            result.optString("error", "The server rejected the request (HTTP " + status + ")"));
                    deliverError(callback, message);
                }
            } catch (Exception e) {
                String message = e.getMessage() == null
                        ? "Could not connect to the server." : e.getMessage();
                deliverError(callback, message);
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private static void deliverSuccess(Callback callback, JSONObject response) {
        if (callback != null) MAIN.post(() -> callback.onSuccess(response));
    }

    private static void deliverError(Callback callback, String message) {
        if (callback != null) MAIN.post(() -> callback.onError(message));
    }
}
