package app.danielthemaniel.patches.applemusic.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads covers from the web, Apple Music's artwork provider or its resources. */
final class Images {
    private final Context context;
    private final Runnable loaded;
    private final int size;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final Set<String> asked = new HashSet<>(); // running or failed: not asked for again
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(24 << 20) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
        @Override protected void entryRemoved(boolean evicted, String key, Bitmap old, Bitmap value) { if (evicted) asked.remove(key); }
    };

    /** [loaded] runs on the main thread after each new picture. */
    Images(Context context, int size, Runnable loaded) {
        this.context = context.getApplicationContext();
        this.size = size;
        this.loaded = loaded;
    }

    /** The picture if it is here already; otherwise null, and it is fetched. Main thread only. */
    Bitmap get(String url) {
        Bitmap here = cache.get(url);
        if (here != null || workers.isShutdown() || !asked.add(url)) return here;
        workers.execute(() -> {
            Bitmap result = null;
            try { result = square(load(context, url, size)); }
            catch (Exception | OutOfMemoryError error) { CarLog.w("Picture failed", error); }
            Bitmap bitmap = result;
            if (bitmap != null) main.post(() -> { cache.put(url, bitmap); loaded.run(); });
        });
        return null;
    }

    void close() { workers.shutdownNow(); main.removeCallbacksAndMessages(null); }

    static Bitmap load(Context context, String url, int size) throws Exception {
        Uri uri = Uri.parse(url);
        if ("android.resource".equals(uri.getScheme())) return resource(context, uri, size);
        boolean web = "https".equals(uri.getScheme()) || "http".equals(uri.getScheme());
        HttpURLConnection connection = web ? (HttpURLConnection) new URL(url).openConnection() : null;
        if (web) { connection.setConnectTimeout(10000); connection.setReadTimeout(15000); }
        try (InputStream input = web ? connection.getInputStream() : context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new FileNotFoundException(url);
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            for (int count; (count = input.read(buffer)) > 0; ) data.write(buffer, 0, count);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data.toByteArray(), 0, data.size(), options);
            options.inSampleSize = 1;
            while (Math.min(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= size) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data.toByteArray(), 0, data.size(), options);
        } finally { if (web) connection.disconnect(); }
    }

    /** android.resource://package/number or android.resource://package/type/name */
    private static Bitmap resource(Context context, Uri uri, int size) throws FileNotFoundException {
        java.util.List<String> path = uri.getPathSegments();
        int id = path.size() == 1 ? Integer.parseInt(path.get(0)) : path.size() == 2 ? Style.resource(context, path.get(1), path.get(0)) : 0;
        Drawable drawable = id == 0 ? null : context.getDrawable(id);
        if (drawable == null) throw new FileNotFoundException(uri.toString());
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, size, size);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    static Bitmap square(Bitmap source) {
        if (source == null || source.getWidth() == source.getHeight()) return source;
        int side = Math.min(source.getWidth(), source.getHeight());
        return Bitmap.createBitmap(source, (source.getWidth() - side) / 2, (source.getHeight() - side) / 2, side, side);
    }
}
