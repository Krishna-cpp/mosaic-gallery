package com.mosaic.gallery;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Size;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Turns a list of photos into Instagram carousel slides (1080x1350, 4:5).
 * Photos stay in date order: slide 1 is the oldest stretch, the last slide the newest.
 * Every slide is filled edge to edge; slide 1 gets the caption in big letters.
 */
final class PostMaker {
    static final int W = 1080, H = 1350;

    interface Progress { void on(int done, int total); }

    private PostMaker() {}

    static ArrayList<Uri> make(Store st, List<Photo> ps, int slides, String caption, Progress pr) throws IOException {
        int n = ps.size();
        slides = Math.max(1, Math.min(slides, n));
        ArrayList<Uri> out = new ArrayList<>();
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        Paint pf = new Paint(Paint.FILTER_BITMAP_FLAG);
        Rect sr = new Rect();
        RectF dr = new RectF();
        Bitmap tmp = Bitmap.createBitmap(Store.MINI, Store.MINI, Bitmap.Config.RGB_565);
        int done = 0;

        for (int s = 0; s < slides; s++) {
            int a = (int) ((long) n * s / slides), b = (int) ((long) n * (s + 1) / slides), k = b - a;
            // rows of slightly different widths so the slide is filled with no gaps
            int rows = Math.max(1, (int) Math.round(Math.sqrt(k * (double) H / W)));
            rows = Math.min(rows, k);
            int base = k / rows, extra = k % rows;
            float ch = H / (float) rows;
            Bitmap bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            c.drawColor(0xFF000000);

            int j = a;
            for (int r = 0; r < rows; r++) {
                int inRow = base + (r < extra ? 1 : 0);
                float cw = W / (float) inRow;
                int need = (int) Math.ceil(Math.max(cw, ch));
                for (int q = 0; q < inRow; q++, j++) {
                    Photo p = ps.get(j);
                    dr.set(Math.round(q * cw), Math.round(r * ch), Math.round((q + 1) * cw), Math.round((r + 1) * ch));
                    Bitmap t = null;
                    if (need > 36) {
                        try {
                            int box = Math.min(1024, need * 3 / 2);
                            t = st.cr.loadThumbnail(p.uri, new Size(box, box), null);
                            if (t.getConfig() == Bitmap.Config.HARDWARE) {
                                Bitmap sw = t.copy(Bitmap.Config.ARGB_8888, false);
                                t.recycle();
                                t = sw;
                            }
                        } catch (Throwable e) {
                            t = null;
                        }
                    }
                    if (t != null) {
                        Store.cover(c, t, dr, pf, sr);
                        t.recycle();
                    } else {
                        byte[] m = st.minis.get(p.id);
                        if (m == null) m = st.makeMini(p);
                        if (m != null) {
                            tmp.copyPixelsFromBuffer(ByteBuffer.wrap(m));
                            Store.cover(c, tmp, dr, pf, sr);
                        }
                    }
                    done++;
                    if (done % 10 == 0) pr.on(done, n);
                }
            }
            if (s == 0 && caption != null && !caption.trim().isEmpty()) drawCaption(c, caption.trim());
            out.add(save(st.cr, bm, "mosaic_" + stamp + "_" + String.format(Locale.US, "%02d", s + 1) + ".jpg"));
            bm.recycle();
        }
        pr.on(n, n);
        return out;
    }

    /** Big bold centred text, wrapped by word and shrunk until it fits, like the "semester dump" posts. */
    private static void drawCaption(Canvas c, String text) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        p.setTextAlign(Paint.Align.CENTER);
        String[] words = text.split("\\s+");
        float size = W * 0.2f;
        ArrayList<String> lines;
        while (true) {
            p.setTextSize(size);
            lines = wrap(p, words, W * 0.88f);
            float widest = 0;
            for (String l : lines) widest = Math.max(widest, p.measureText(l));
            if ((widest <= W * 0.88f && lines.size() * size * 1.02f <= H * 0.6f) || size < 30) break;
            size *= 0.92f;
        }
        p.setShadowLayer(size * 0.18f, 0, size * 0.03f, 0x99000000);
        Paint.FontMetrics fm = p.getFontMetrics();
        float lineH = size * 1.0f;
        float top = H / 2f - lineH * lines.size() / 2f;
        for (int i = 0; i < lines.size(); i++) {
            float mid = top + lineH * (i + 0.5f);
            c.drawText(lines.get(i), W / 2f, mid - (fm.ascent + fm.descent) / 2, p);
        }
    }

    private static ArrayList<String> wrap(Paint p, String[] words, float max) {
        ArrayList<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String t = cur.length() == 0 ? w : cur + " " + w;
            if (cur.length() == 0 || p.measureText(t) <= max) {
                cur.setLength(0);
                cur.append(t);
            } else {
                out.add(cur.toString());
                cur.setLength(0);
                cur.append(w);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private static Uri save(ContentResolver cr, Bitmap bm, String name) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Store.OUT_DIR);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IOException("Couldn't create " + name);
        try (OutputStream o = cr.openOutputStream(u)) {
            if (o == null || !bm.compress(Bitmap.CompressFormat.JPEG, 95, o)) throw new IOException("Couldn't write " + name);
        }
        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(u, v, null, null);
        return u;
    }
}
