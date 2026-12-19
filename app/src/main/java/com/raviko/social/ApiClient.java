package com.raviko.social;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.IOException;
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
    // Previously deployed RAVIKO Render API; users can still override it in Server Settings.
    private static final String DEFAULT_BASE_URL = "https://raviko-api.onrender.com";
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
                    while((n=in.read(buffer))!=-1){total+=n;if(total>100L*1024*1024)throw new IllegalStateException("Video exceeds 100 MB. Please choose a smaller video.");out.write(buffer,0,n);}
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
                .getString(BASE_URL, DEFAULT_BASE_URL);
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
                + "&size=" + Math.max(1, Math.min(size, 50)), null, true, callback);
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

    private static InputStream openMediaInputStream(Context context, android.net.Uri uri) throws IOException {
        if (uri == null) throw new IOException("No media selected.");
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            String path = uri.getPath();
            if (path == null || path.isEmpty()) throw new IOException("Selected media file path is missing.");
            return new java.io.FileInputStream(new java.io.File(path));
        }
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Could not read the selected media file.");
        return stream;
    }

    public static void uploadMedia(Context context, android.net.Uri uri, Callback callback) {
        String base = getBaseUrl(context), token = getToken(context);
        if (base.isEmpty()) { deliverError(callback, "Set the RAVIKO server HTTPS address first."); return; }
        if (token.isEmpty()) { deliverError(callback, "Please log in to upload media."); return; }
        if (!base.startsWith("https://") && !base.startsWith("http://10.0.2.2") && !base.startsWith("http://localhost")) {
            deliverError(callback, "For security, use an HTTPS server address."); return;
        }
        EXECUTOR.execute(() -> {
            HttpURLConnection connection = null;
            java.io.File normalizedImage = null;
            String boundary = "RavikoBoundary" + java.util.UUID.randomUUID().toString().replace("-", "");
            try {
                String name = "upload";
                String mime = null;
                // File URIs are private copies created by RAVIKO. ContentResolver.getType()
                // does not support file:// on Android and can abort the upload immediately.
                // Read the MIME from ContentResolver only for content:// providers.
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    String path = uri.getLastPathSegment();
                    if (path != null) name = path;
                } else if ("content".equalsIgnoreCase(uri.getScheme())) {
                    mime = context.getContentResolver().getType(uri);
                }
                if (mime == null || mime.isEmpty() || "application/octet-stream".equalsIgnoreCase(mime)) {
                    String lower = name.toLowerCase(java.util.Locale.ROOT);
                    if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) mime = "video/mp4";
                    else if (lower.endsWith(".mov")) mime = "video/quicktime";
                    else if (lower.endsWith(".3gp") || lower.endsWith(".3gpp")) mime = "video/3gpp";
                    else if (lower.endsWith(".webm")) mime = "video/webm";
                    else if (lower.endsWith(".mkv")) mime = "video/x-matroska";
                    else if (lower.endsWith(".avi")) mime = "video/x-msvideo";
                    else if (lower.endsWith(".png")) mime = "image/png";
                    else if (lower.endsWith(".webp")) mime = "image/webp";
                    else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mime = "image/jpeg";
                }
                // RAVIKO copies gallery selections to a private file:// URI before upload.
                // ContentResolver.query(file://...) is not supported by every Android provider
                // and can abort the upload before any bytes reach the server. Query only content://.
                if ("content".equalsIgnoreCase(uri.getScheme())) {
                    try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                            new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor != null && cursor.moveToFirst()) {
                            int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                            if (index >= 0 && cursor.getString(index) != null) name = cursor.getString(index);
                        }
                    }
                }
                // Re-check MIME after the display name is resolved.
                String lowerName = name.toLowerCase(java.util.Locale.ROOT);
                if (mime == null || mime.isEmpty() || "application/octet-stream".equalsIgnoreCase(mime)) {
                    if (lowerName.endsWith(".mp4") || lowerName.endsWith(".m4v")) mime = "video/mp4";
                    else if (lowerName.endsWith(".mov")) mime = "video/quicktime";
                    else if (lowerName.endsWith(".3gp") || lowerName.endsWith(".3gpp")) mime = "video/3gpp";
                    else if (lowerName.endsWith(".webm")) mime = "video/webm";
                    else if (lowerName.endsWith(".mkv")) mime = "video/x-matroska";
                    else if (lowerName.endsWith(".avi")) mime = "video/x-msvideo";
                    else if (lowerName.endsWith(".png")) mime = "image/png";
                    else if (lowerName.endsWith(".webp")) mime = "image/webp";
                    else if (lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")) mime = "image/jpeg";
                }
                boolean image = (mime != null && mime.toLowerCase(java.util.Locale.ROOT).startsWith("image/"))
                        || name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp|heic|heif|gif|bmp)$");
                InputStream uploadStream;
                long uploadSize = -1L;
                if (image) {
                    android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (InputStream probe = openMediaInputStream(context, uri)) {
                        if (probe == null) throw new IllegalStateException("Could not read the selected photo.");
                        android.graphics.BitmapFactory.decodeStream(probe, null, bounds);
                    }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                        throw new IllegalStateException("This photo format cannot be decoded on this device.");
                    android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                    int sample = 1;
                    while (bounds.outWidth / sample > 2560 || bounds.outHeight / sample > 2560) sample *= 2;
                    opts.inSampleSize = sample;
                    android.graphics.Bitmap bitmap;
                    try (InputStream source = openMediaInputStream(context, uri)) {
                        if (source == null) throw new IllegalStateException("Could not read the selected photo.");
                        bitmap = android.graphics.BitmapFactory.decodeStream(source, null, opts);
                    }
                    if (bitmap == null) throw new IllegalStateException("Could not convert this photo to JPEG.");
                    normalizedImage = java.io.File.createTempFile("raviko_upload_", ".jpg", context.getCacheDir());
                    try (java.io.FileOutputStream fileOut = new java.io.FileOutputStream(normalizedImage)) {
                        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fileOut))
                            throw new IllegalStateException("Could not convert this photo to JPEG.");
                    } finally { bitmap.recycle(); }
                    mime = "image/jpeg"; name = "raviko-photo.jpg";
                    uploadSize = normalizedImage.length();
                    uploadStream = new java.io.FileInputStream(normalizedImage);
                } else {
                    if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                    if ("file".equalsIgnoreCase(uri.getScheme())) {
                        String path = uri.getPath();
                        if (path != null) uploadSize = new java.io.File(path).length();
                    } else if ("content".equalsIgnoreCase(uri.getScheme())) {
                        try (android.database.Cursor sizeCursor = context.getContentResolver().query(
                                uri, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
                            if (sizeCursor != null && sizeCursor.moveToFirst()) {
                                int sizeIndex = sizeCursor.getColumnIndex(android.provider.OpenableColumns.SIZE);
                                if (sizeIndex >= 0 && !sizeCursor.isNull(sizeIndex))
                                    uploadSize = sizeCursor.getLong(sizeIndex);
                            }
                        } catch (Exception ignored) { }
                    }
                    uploadStream = openMediaInputStream(context, uri);
                }
                URL url = new URL(base + "/api/media");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(300000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                String header = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"file\"; filename=\"" + name.replace("\"", "") + "\"\r\n"
                        + "Content-Type: " + mime + "\r\n\r\n";
                byte[] headerBytes = header.getBytes(StandardCharsets.UTF_8);
                byte[] footerBytes = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
                // Gallery media is copied into RAVIKO's private app storage before
                // upload, so its file length is known and stable. Use fixed-length
                // multipart streaming for videos as well; some hosting/proxy paths
                // reject chunked multipart request bodies.
                if (uploadSize >= 0 && uploadSize <= 100L * 1024 * 1024) {
                    connection.setFixedLengthStreamingMode(headerBytes.length + uploadSize + footerBytes.length);
                } else {
                    connection.setChunkedStreamingMode(64 * 1024);
                }
                try (OutputStream out = connection.getOutputStream(); InputStream in = uploadStream) {
                    if (in == null) throw new IllegalStateException("Could not read the selected file.");
                    out.write(headerBytes);
                    byte[] buffer = new byte[64 * 1024]; int count; long total = 0;
                    while ((count = in.read(buffer)) != -1) {
                        total += count;
                        if (total > 100L * 1024 * 1024) throw new IllegalStateException("File exceeds 100 MB. Please choose a smaller file.");
                        out.write(buffer, 0, count);
                    }
                    if (uploadSize >= 0 && total != uploadSize)
                        throw new IllegalStateException("The selected file changed while uploading. Please select it again.");
                    out.write(footerBytes);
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
            } finally {
                if (connection != null) connection.disconnect();
                if (normalizedImage != null) normalizedImage.delete();
            }
        });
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
                // Render free services may need extra time to wake from sleep.
                // Give authentication requests a longer window without changing other API timeouts.
                int requestTimeout = path.startsWith("/api/auth/") ? 120000 : TIMEOUT_MS;
                connection.setConnectTimeout(requestTimeout);
                connection.setReadTimeout(requestTimeout);
                connection.setRequestProperty("Accept", "application/json");
                if (authenticated) {
                    if (token.isEmpty()) throw new IllegalStateException("Please log in first.");
                    connection.setRequestProperty("Authorization", "Bearer " + token);
                }
                if (body != null) {
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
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
                String rawResponse=responseText.toString().trim();
                if (rawResponse.isEmpty()) {
                    result = new JSONObject();
                } else if (rawResponse.startsWith("[")) {
                    result = new JSONObject().put("items", new org.json.JSONArray(rawResponse));
                } else if (rawResponse.startsWith("{")) {
                    result = new JSONObject(rawResponse);
                } else {
                    // Render/proxy errors can be HTML (for example, a full database or
                    // unavailable service). Do not surface a confusing JSON parser error.
                    String preview=rawResponse.replaceAll("\\s+"," ");
                    if(preview.length()>240) preview=preview.substring(0,240);
                    String message="Server returned a non-JSON response (HTTP "+status+"). "+preview;
                    if(status>=200 && status<300) deliverError(callback,message);
                    else deliverError(callback,message);
                    return;
                }
                if (status >= 200 && status < 300) {
                    deliverSuccess(callback, result);
                } else {
                    // A 401 means the saved bearer token is no longer valid (for example,
                    // after a server/database reset). Clear it so the user can sign in again
                    // instead of repeatedly retrying profile and feed actions with a stale token.
                    if (status == HttpURLConnection.HTTP_UNAUTHORIZED && authenticated) {
                        clearToken(context);
                    }
                    String message = result.optString("message",
                            result.optString("error", "The server rejected the request (HTTP " + status + ")"));
                    if (status == HttpURLConnection.HTTP_UNAUTHORIZED && authenticated) {
                        message = "Your session has expired. Please log in again.";
                    }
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
