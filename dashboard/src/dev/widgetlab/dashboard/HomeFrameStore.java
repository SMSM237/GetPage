package dev.widgetlab.dashboard;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.AtomicFile;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class HomeFrameStore {
    private static final long RETENTION_MS = 2 * 60_000L;
    private static final int READ_GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private final Context context;

    HomeFrameStore(Context context) {
        this.context = context;
    }

    static String defaultHome(Context context) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo info = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null || "android".equals(info.activityInfo.packageName)) return null;
        return info.activityInfo.packageName;
    }

    HomeFrame store(WidgetRenderSize size, LiveWidgetView.Preview preview, boolean useFiles, int inlinePixels) {
        if (useFiles) {
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (!preview.bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) throw new IOException("PNG encode failed");
                byte[] image = bytes.toByteArray();
                String key = sha256(image);
                File dir = directory(context);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Could not open home frame storage");
                File dest = new File(dir, key + ".png");
                if (!dest.isFile()) {
                    AtomicFile target = new AtomicFile(dest);
                    FileOutputStream stream = target.startWrite();
                    try {
                        stream.write(image);
                        target.finishWrite(stream);
                    } catch (IOException error) {
                        target.failWrite(stream);
                        throw error;
                    }
                }
                return new HomeFrame(size, preview, uri(context, key), null);
            } catch (IOException | NoSuchAlgorithmException error) {
                Log.w("GetPage", "home_frame_storage_failed");
            }
        }
        Bitmap bitmap = preview.bitmap;
        double scale = Math.min(1, Math.sqrt(inlinePixels / (double) bitmap.getWidth() / bitmap.getHeight()));
        if (scale < 1) {
            bitmap = Bitmap.createScaledBitmap(bitmap, Math.max(1,(int)(bitmap.getWidth() * scale)),
                    Math.max(1,(int)(bitmap.getHeight() * scale)), true);
        }
        return new HomeFrame(size, preview, null, bitmap);
    }

    Bitmap editBitmap(HomeFrame frame) {
        if (frame.image == null) return frame.fallback;
        File file = file(context, frame.image);
        if (file == null) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        // The editor lazily decodes visible tiles only. Use the same pixels the launcher received.
        options.inScaled = false;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    void share(String home, Set<Uri> images) {
        SharedPreferences prefs = context.getSharedPreferences("home_frame_grants", Context.MODE_PRIVATE);
        String previous = prefs.getString("launcher", null);
        if (!Objects.equals(previous, home)) {
            if (previous != null) {
                File[] files = directory(context).listFiles();
                if (files != null) for (File file : files) {
                    if (file.getName().matches("[0-9a-f]{64}\\.png")) {
                        try {
                            context.revokeUriPermission(previous, fileUri(file), READ_GRANT);
                        } catch (RuntimeException error) {
                            Log.d("GetPage", "home_frame_revoke_deferred");
                        }
                    }
                }
            }
            prefs.edit().putString("launcher", home).apply();
        }
        if (home == null) return;
        for (Uri uri : images) context.grantUriPermission(home, uri, READ_GRANT);
    }

    void clear() {
        prune(java.util.Collections.emptySet(), Long.MAX_VALUE);
    }

    void prune(Set<Uri> retained) {
        prune(retained, System.currentTimeMillis() - RETENTION_MS);
    }

    private void prune(Set<Uri> retained, long expiration) {
        File[] files = directory(context).listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.getName().matches("[0-9a-f]{64}\\.png") || file.lastModified() > expiration) continue;
            Uri uri = fileUri(file);
            if (retained.contains(uri)) continue;
            try {
                context.revokeUriPermission(uri, READ_GRANT);
            } catch (RuntimeException error) {
                Log.d("GetPage", "home_frame_revoke_deferred");
            }
            if (!file.delete()) Log.w("GetPage", "home_frame_prune_deferred");
        }
    }

    private Uri fileUri(File file) {
        return uri(context, file.getName().substring(0, 64));
    }

    private static Uri uri(Context context, String key) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".frames")
                .appendPath("frame").appendPath(key).build();
    }

    static File file(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())
                || uri.getQuery() != null || uri.getFragment() != null) return null;
        List<String> path = uri.getPathSegments();
        if (context == null || !Objects.equals(context.getPackageName() + ".frames", uri.getAuthority())
                || path.size() != 2 || !"frame".equals(path.get(0)) || !path.get(1).matches("[0-9a-f]{64}")) return null;
        if (!uri(context, path.get(1)).equals(uri)) return null;
        return new File(directory(context), path.get(1) + ".png");
    }

    private static File directory(Context context) {
        return new File(context.getFilesDir(), "home_frames");
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder text = new StringBuilder(hash.length * 2);
        for (byte value : hash) text.append(HEX[(value >>> 4) & 15]).append(HEX[value & 15]);
        return text.toString();
    }
}
