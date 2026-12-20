package com.mosaic.gallery;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads the photo list, makes thumbnails and keeps them cached.
 *
 * Every photo gets a tiny 32x32 "mini" that is saved to disk, so the zoomed-out
 * mosaic appears instantly on the next launch. Bigger versions are loaded only
 * for the photos on screen and kept in a memory cache.
 */
final class Store {
    static final int MINI = 32;
    static final int MINI_BYTES = MINI * MINI * 2;   // RGB_565
    static final long VIEWER = 7;                     // cache slot used by the full-screen viewer
    private static final int MAGIC = 0x4D53430A;

    final ContentResolver cr;
    final ConcurrentHashMap<Long, byte[]> minis = new ConcurrentHashMap<>();
    final byte[] blank = new byte[MINI_BYTES];
    final LruCache<Long, Bitmap> cache;
    private final File file;
    private volatile boolean dirty;

    Store(Context c) {
        cr = c.getContentResolver();
        file = new File(c.getCacheDir(), "minis.bin");
        int max = (int) Math.min(Runtime.getRuntime().maxMemory() / 3, 320L << 20);
        cache = new LruCache<Long, Bitmap>(max) {
            @Override
            protected int sizeOf(Long key, Bitmap b) {
                return b.getAllocationByteCount();
            }
        };
    }

    static long key(long id, long slot) {
        return id * 8 + slot;
    }

    /** Folder where the app saves its Instagram slides; kept out of the mosaic. */
    static final String OUT_DIR = "Pictures/Mosaic";

    /** All photos on the phone, oldest first. */
    static ArrayList<Photo> query(ContentResolver cr) {
        ArrayList<Photo> out = new ArrayList<>();
        Uri coll = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {"_id", "datetaken", "date_added", "date_modified", "_display_name", "bucket_display_name"};
        String sel = "(relative_path IS NULL OR relative_path NOT LIKE ?)";
        String[] args = {OUT_DIR + "%"};
        try (Cursor c = cr.query(coll, proj, sel, args, null)) {
            if (c == null) return out;
            int ci = c.getColumnIndexOrThrow("_id");
            int ct = c.getColumnIndexOrThrow("datetaken");
            int ca = c.getColumnIndexOrThrow("date_added");
            int cm = c.getColumnIndexOrThrow("date_modified");
            int cn = c.getColumnIndexOrThrow("_display_name");
            int cb = c.getColumnIndexOrThrow("bucket_display_name");
            while (c.moveToNext()) {
                long id = c.getLong(ci);
                long taken = c.isNull(ct) ? 0 : c.getLong(ct);
                long added = c.getLong(ca) * 1000L, mod = c.getLong(cm) * 1000L;
                String name = c.isNull(cn) ? "" : c.getString(cn);
                String album = c.isNull(cb) ? "Other" : c.getString(cb);
                out.add(new Photo(id, Dates.best(taken, added, mod, name), ContentUris.withAppendedId(coll, id), album));
            }
        } catch (Exception e) {
            // permission revoked mid-query or provider hiccup: show what we have
        }
        out.sort((a, b) -> a.date != b.date ? Long.compare(a.date, b.date) : Long.compare(a.id, b.id));
        return out;
    }

    /** Centre-crops a bitmap into dst, like CSS object-fit: cover. */
    static void cover(Canvas c, Bitmap b, RectF dst, Paint p, Rect tmp) {
        int bw = b.getWidth(), bh = b.getHeight();
        float k = Math.min(bw / dst.width(), bh / dst.height());
        int sw = Math.max(1, Math.round(dst.width() * k));
        int sh = Math.max(1, Math.round(dst.height() * k));
        int sx = (bw - sw) / 2, sy = (bh - sh) / 2;
        tmp.set(sx, sy, sx + sw, sy + sh);
        c.drawBitmap(b, tmp, dst, p);
    }

    /** 32x32 RGB_565 pixels for the overview, or null if the photo can't be read. */
    byte[] makeMini(Photo p) {
        try {
            Bitmap t = cr.loadThumbnail(p.uri, new Size(96, 96), null);
            if (t.getConfig() == Bitmap.Config.HARDWARE) t = t.copy(Bitmap.Config.ARGB_8888, false);
            Bitmap m = Bitmap.createBitmap(MINI, MINI, Bitmap.Config.RGB_565);
            cover(new Canvas(m), t, new RectF(0, 0, MINI, MINI), new Paint(Paint.FILTER_BITMAP_FLAG), new Rect());
            ByteBuffer bb = ByteBuffer.allocate(MINI_BYTES);
            m.copyPixelsToBuffer(bb);
            t.recycle();
            m.recycle();
            dirty = true;
            return bb.array();
        } catch (Throwable e) {
            return null;
        }
    }

    /** A version whose shorter side is about `target` pixels. */
    Bitmap loadDetail(Photo p, int target) throws IOException {
        if (target <= 512) {
            int box = target * 3 / 2;
            return cr.loadThumbnail(p.uri, new Size(box, box), null);
        }
        return decode(p, target, false);
    }

    /** Decodes the real photo, scaled down by a power of two so `side` stays near target. */
    Bitmap decode(Photo p, int target, boolean longSide) throws IOException {
        ImageDecoder.Source src = ImageDecoder.createSource(cr, p.uri);
        return ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            int ref = longSide ? Math.max(w, h) : Math.min(w, h);
            int sample = 1;
            while (ref / (sample * 2) >= target * 0.8f) sample *= 2;
            dec.setTargetSampleSize(sample);
        });
    }

    /** Biggest version of this photo already in memory, or null. */
    Bitmap best(long id) {
        Bitmap b = cache.get(key(id, VIEWER));
        for (int k = 4; k >= 0 && b == null; k--) b = cache.get(key(id, k));
        return b;
    }

    void loadMinis() {
        if (!file.exists()) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 1 << 16))) {
            if (in.readInt() != MAGIC) return;
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                long id = in.readLong();
                byte[] b = new byte[MINI_BYTES];
                in.readFully(b);
                minis.put(id, b);
            }
        } catch (IOException e) {
            // a broken cache just means thumbnails get made again
        }
    }

    synchronized void saveMinis(List<Photo> keep) {
        if (!dirty) return;
        dirty = false;
        File tmp = new File(file.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16))) {
            ArrayList<byte[]> data = new ArrayList<>();
            ArrayList<Long> ids = new ArrayList<>();
            for (Photo p : keep) {
                byte[] b = minis.get(p.id);
                if (b != null) { ids.add(p.id); data.add(b); }
            }
            o.writeInt(MAGIC);
            o.writeInt(ids.size());
            for (int i = 0; i < ids.size(); i++) {
                o.writeLong(ids.get(i));
                o.write(data.get(i));
            }
        } catch (IOException e) {
            tmp.delete();
            dirty = true;
            return;
        }
        if (!tmp.renameTo(file)) dirty = true;
    }
}
