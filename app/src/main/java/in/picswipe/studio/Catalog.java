package in.picswipe.studio;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.MediaStore.Images.Media;
import android.util.*;
import android.widget.ImageView;

import java.util.*;
import java.util.concurrent.*;

final class Catalog {
    static final class Photo {
        final Uri uri;
        final String folder, album, name;
        final boolean video;
        final long duration;
        final long date, bytes, expires, modified;

        Photo(Cursor c, boolean video) {
            this.video = video;
            duration = video ? c.getLong(10) : 0;
            String volume = c.getString(1);
            uri =
                    ContentUris.withAppendedId(
                            video
                                    ? MediaStore.Video.Media.getContentUri(
                                            volume == null ? "external" : volume)
                                    : Media.getContentUri(volume == null ? "external" : volume),
                            c.getLong(0));
            name = c.getString(2) == null ? "Photo" : c.getString(2);
            String b = c.getString(3);
            album = b == null || b.trim().isEmpty() ? "Other" : b;
            folder = volume + "/" + (c.isNull(4) ? album : c.getString(4));
            long taken = c.getLong(5);
            date = taken > 0 ? taken : c.getLong(6) * 1000L;
            bytes = c.getLong(7);
            expires = c.getLong(8) * 1000L;
            modified = c.getLong(9);
        }

        public String toString() {
            return uri.toString();
        }
    }

    static final class Album {
        final String key, label;
        final ArrayList<Photo> photos = new ArrayList<>();

        Album(Photo p) {
            key = p.folder;
            label = p.album;
        }

        int rank() {
            if ("camera".equalsIgnoreCase(label)) return 0;
            if (label.toLowerCase(Locale.ROOT).replace(" ", "").startsWith("screenrecord"))
                return 1;
            if (label.toLowerCase(Locale.ROOT).replace(" ", "").startsWith("screenshot")) return 1;
            return 2;
        }
    }

    final ArrayList<Photo> all = new ArrayList<>();
    final ArrayList<Album> albums = new ArrayList<>();
    final Map<String, Album> byKey = new HashMap<>();

    static Catalog read(
            ContentResolver resolver,
            boolean bin,
            boolean video,
            boolean readPhotos,
            boolean readVideos) {
        Catalog result = new Catalog();
        Bundle args = new Bundle();
        args.putInt(
                MediaStore.QUERY_ARG_MATCH_TRASHED,
                bin ? MediaStore.MATCH_ONLY : MediaStore.MATCH_EXCLUDE);
        args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE);
        for (boolean clips : new boolean[] {false, true}) {
            if (!bin && clips != video || clips && !readVideos || !clips && !readPhotos) continue;
            String[] columns = {
                Media._ID,
                Media.VOLUME_NAME,
                Media.DISPLAY_NAME,
                Media.BUCKET_DISPLAY_NAME,
                Media.RELATIVE_PATH,
                Media.DATE_TAKEN,
                Media.DATE_ADDED,
                Media.SIZE,
                Media.DATE_EXPIRES,
                Media.DATE_MODIFIED,
                MediaStore.MediaColumns.DURATION
            };
            try (Cursor c =
                    resolver.query(
                            clips
                                    ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                    : Media.EXTERNAL_CONTENT_URI,
                            columns,
                            args,
                            null)) {
                if (c == null) throw new IllegalStateException("No media provider");
                while (c.moveToNext()) result.all.add(new Photo(c, clips));
            }
        }
        result.all.sort(
                (a, b) -> {
                    int cmp = Long.compare(bin ? b.expires : b.date, bin ? a.expires : a.date);
                    return cmp != 0
                            ? cmp
                            : Long.compare(ContentUris.parseId(b.uri), ContentUris.parseId(a.uri));
                });
        if (!bin)
            for (Photo p : result.all) {
                Album a = result.byKey.get(p.folder);
                if (a == null) {
                    a = new Album(p);
                    result.byKey.put(p.folder, a);
                    result.albums.add(a);
                }
                a.photos.add(p);
            }
        result.albums.sort(Comparator.comparingInt(Album::rank));
        return result;
    }

    /** Bound bitmap memory separately from lightweight catalog records. */
    static final class Images {
        final ContentResolver resolver;
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService full = Executors.newSingleThreadExecutor();
        final ThreadPoolExecutor thumbnails =
                new ThreadPoolExecutor(
                        3,
                        3,
                        12L,
                        TimeUnit.SECONDS,
                        new LinkedBlockingQueue<Runnable>(90),
                        new ThreadPoolExecutor.DiscardOldestPolicy());
        final LruCache<String, Bitmap> cache;
        final int maxSide;
        volatile boolean closed;
        volatile Future<?> warm;

        void prime(Photo next) {
            if (warm != null) warm.cancel(false);
            if (next == null || closed) return;
            String key = next.uri + "@" + next.modified + ":0";
            if (cache.get(key) != null) return;
            warm =
                    full.submit(
                            () -> {
                                try {
                                    if (cache.get(key) != null || closed) return;
                                    Bitmap b = decode(next, maxSide);
                                    if (!closed && b.getAllocationByteCount() < cache.maxSize() / 2)
                                        cache.put(key, b);
                                } catch (Exception ignored) {
                                } catch (OutOfMemoryError error) {
                                    clear();
                                }
                            });
        }

        Images(Context context) {
            resolver = context.getApplicationContext().getContentResolver();
            DisplayMetrics m = context.getResources().getDisplayMetrics();
            long heap = Runtime.getRuntime().maxMemory();
            maxSide =
                    Math.min(
                            heap < 200L * 1024 * 1024 ? 1900 : 2800,
                            Math.max(1500, Math.max(m.widthPixels, m.heightPixels)));
            cache =
                    new LruCache<String, Bitmap>((int) Math.min(96L * 1024 * 1024, heap / 4)) {
                        protected int sizeOf(String k, Bitmap b) {
                            return b.getAllocationByteCount();
                        }
                    };
        }

        void clear() {
            cache.evictAll();
        }

        void close() {
            closed = true;
            full.shutdownNow();
            thumbnails.shutdownNow();
            clear();
        }

        void bind(ImageView v, Photo p, int size, Runnable failed) {
            bind(v, p, size, failed, null);
        }

        void bind(ImageView v, Photo p, int size, Runnable failed, Runnable ready) {
            String key = p.uri + "@" + p.modified + ":" + size;
            Object token = new Object();
            v.setTag(R.id.photo_key, token);
            Future<?> previous = v.getTag() instanceof Future ? (Future<?>) v.getTag() : null;
            if (previous != null) previous.cancel(false);
            v.setImageDrawable(null);
            Bitmap hit = cache.get(key);
            if (hit != null) {
                v.setImageBitmap(hit);
                v.setTag(null);
                if (ready != null) ready.run();
                return;
            }
            FutureTask<Void> job =
                    new FutureTask<Void>(
                            () -> {
                                Bitmap bitmap = null;
                                try {
                                    bitmap = cache.get(key);
                                    if (bitmap == null) {
                                        if (size > 0) {
                                            try {
                                                bitmap =
                                                        resolver.loadThumbnail(
                                                                p.uri, new Size(size, size), null);
                                            } catch (Exception ignored) {
                                            }
                                        }
                                        if (bitmap == null)
                                            bitmap = decode(p, size > 0 ? size : maxSide);
                                        if (!closed && bitmap != null) cache.put(key, bitmap);
                                    }
                                } catch (Exception | OutOfMemoryError ex) {
                                    if (ex instanceof OutOfMemoryError) clear();
                                }
                                final Bitmap image = bitmap;
                                main.post(
                                        () -> {
                                            if (closed || v.getTag(R.id.photo_key) != token) return;
                                            v.setTag(null);
                                            if (image != null) {
                                                v.setImageBitmap(image);
                                                if (ready != null) ready.run();
                                            } else if (failed != null) failed.run();
                                        });
                                return null;
                            });
            v.setTag(job);
            (size > 0 ? thumbnails : full).execute(job);
        }

        Bitmap decode(Photo p, int limit) throws Exception {
            if (p.video) {
                int bound = Math.min(limit, 960);
                try {
                    return resolver.loadThumbnail(p.uri, new Size(bound, bound), null);
                } catch (Exception ex) {
                    try (android.content.res.AssetFileDescriptor descriptor =
                                    resolver.openAssetFileDescriptor(p.uri, "r");
                            android.media.MediaMetadataRetriever meta =
                                    new android.media.MediaMetadataRetriever()) {
                        meta.setDataSource(descriptor.getFileDescriptor());
                        Bitmap frame =
                                meta.getScaledFrameAtTime(
                                        0,
                                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                        bound,
                                        bound);
                        if (frame == null) throw new java.io.IOException("no preview");
                        return frame;
                    }
                }
            }
            return ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(resolver, p.uri),
                    (decoder, info, src) -> {
                        Size s = info.getSize();
                        int w = s.getWidth(), h = s.getHeight();
                        int side = Math.max(w, h);
                        if (side > limit)
                            decoder.setTargetSize(
                                    Math.max(1, (int) ((long) w * limit / side)),
                                    Math.max(1, (int) ((long) h * limit / side)));
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
        }
    }
}
