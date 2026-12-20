package com.mosaic.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The zoomable grid. Works like a map:
 *  - zoomed far out it draws a few big "overview" bitmaps made of 32px minis;
 *  - closer in it draws each photo, swapping in sharper versions for what's on screen;
 *  - all the way in, one photo fills the screen.
 * Coordinates: one cell = one unit. Screen px = (world - cam) * s.
 */
public class MosaicView extends View {

    public interface Listener {
        void onCamera();
        void onOpen(int index);
        void onProgress(int done, int total);
    }

    static final int OV = Store.MINI;     // px per cell inside the overview bitmaps
    static final int PERT = 64;           // cells per overview bitmap side
    static final int[] BUCKETS = {128, 256, 512, 1024, 2048};

    private static final class Req {
        final Photo p; final int b; final float d;
        Req(Photo p, int b, float d) { this.p = p; this.b = b; this.d = d; }
    }

    final Store st;
    Listener ls;
    ArrayList<Photo> photos = new ArrayList<>();
    int cols = 1, rows = 1;
    float camX, camY, s = 1;
    private boolean laidOut;

    // overview bitmaps for the current layout
    private Bitmap[] tiles = new Bitmap[0];
    private int tcols, trows;
    private boolean[] painted = new boolean[0], claimed = new boolean[0];
    private final AtomicInteger left = new AtomicInteger();

    // work queue shared with the loader threads
    private final Object q = new Object();
    private int gen, seq;
    private final ArrayDeque<Integer> visMini = new ArrayDeque<>();
    private final HashMap<Long, Req> want = new HashMap<>();
    private final HashSet<Long> loading = new HashSet<>();
    private final Set<Long> failed = Collections.synchronizedSet(new HashSet<>());
    volatile boolean alive = true;

    private final Paint pf = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pfill = new Paint();
    private final Rect srect = new Rect();
    private final RectF drect = new RectF();
    private final int bg, ph;
    private final float dens;

    // motion
    private float vx, vy;
    private long lastT;
    private ValueAnimator anim;
    private final ScaleGestureDetector sg;
    private final GestureDetector gd;

    public MosaicView(Context c, Store st) {
        super(c);
        this.st = st;
        dens = getResources().getDisplayMetrics().density;
        bg = c.getColor(R.color.bg);
        ph = c.getColor(R.color.cell);
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomAt(d.getFocusX(), d.getFocusY(), d.getScaleFactor());
                return true;
            }
        });
        sg.setQuickScaleEnabled(false);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                stopMotion();
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                camX += dx / s;
                camY += dy / s;
                clamp();
                changed();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float fvx, float fvy) {
                if (sg.isInProgress()) return false;
                vx = fvx;
                vy = fvy;
                lastT = SystemClock.uptimeMillis();
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                tap(e.getX(), e.getY());
                return true;
            }
        });
        for (int i = 0; i < 3; i++) {
            Thread t = new Thread(this::work, "mosaic-" + i);
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            t.start();
        }
    }

    /* ---------------- camera ---------------- */

    float fitS() { return Math.min(getWidth() / (float) cols, getHeight() / (float) rows) * 0.96f; }
    float oneS() { return Math.min(getWidth(), getHeight()) * 0.96f; }
    private float minS() { return fitS() * 0.8f; }
    private float maxS() { return Math.max(getWidth(), getHeight()) * 1.2f; }
    private float clampS(float v) { return Math.max(minS(), Math.min(maxS(), v)); }

    private void clamp() {
        if (photos.isEmpty() || getWidth() == 0 || !laidOut) return;
        s = clampS(s);
        float vw = getWidth() / s, vh = getHeight() / s;
        camX = cols <= vw ? (cols - vw) / 2 : Math.min(Math.max(camX, -vw * .3f), cols - vw * .7f);
        camY = rows <= vh ? (rows - vh) / 2 : Math.min(Math.max(camY, -vh * .3f), rows - vh * .7f);
    }

    private void changed() {
        postInvalidateOnAnimation();
        if (ls != null) ls.onCamera();
    }

    private void zoomAt(float px, float py, float f) {
        float ns = clampS(s * f);
        float wx = camX + px / s, wy = camY + py / s;
        s = ns;
        camX = wx - px / ns;
        camY = wy - py / ns;
        clamp();
        changed();
    }

    private void stopMotion() {
        vx = vy = 0;
        if (anim != null) { anim.cancel(); anim = null; }
    }

    /** Animate so that world point (cx, cy) ends up in the middle at scale ts. */
    void flyTo(float ts, final float cx, final float cy) {
        stopMotion();
        final float la = (float) Math.log(s), lb = (float) Math.log(clampS(ts));
        final float acx = camX + getWidth() / s / 2, acy = camY + getHeight() / s / 2;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(380);
        anim.setInterpolator(new PathInterpolator(.3f, 0f, .1f, 1f));
        anim.addUpdateListener(a -> {
            float k = (float) a.getAnimatedValue();
            s = (float) Math.exp(la + (lb - la) * k);
            camX = acx + (cx - acx) * k - getWidth() / s / 2;
            camY = acy + (cy - acy) * k - getHeight() / s / 2;
            if (k >= 1f) clamp();
            changed();
        });
        anim.start();
    }

    void zoomPreset(float ts) {
        flyTo(ts, camX + getWidth() / s / 2, camY + getHeight() / s / 2);
    }

    void fit() {
        s = fitS();
        camX = (cols - getWidth() / s) / 2;
        camY = (rows - getHeight() / s) / 2;
        changed();
    }

    void focusOn(int i) {
        if (i < 0 || i >= photos.size()) return;
        stopMotion();
        s = clampS(oneS());
        camX = (i % cols) + .5f - getWidth() / s / 2;
        camY = (i / cols) + .5f - getHeight() / s / 2;
        clamp();
        changed();
    }

    /** Index of the photo in the middle of the screen, or -1. */
    int centerIndex() {
        int c = (int) Math.floor(camX + getWidth() / s / 2), r = (int) Math.floor(camY + getHeight() / s / 2);
        int i = r * cols + c;
        return c >= 0 && c < cols && r >= 0 && i < photos.size() ? i : -1;
    }

    private void tap(float px, float py) {
        if (photos.isEmpty() || sg.isInProgress()) return;
        float wx = camX + px / s, wy = camY + py / s;
        int c = (int) Math.floor(wx), r = (int) Math.floor(wy), i = r * cols + c;
        if (c < 0 || c >= cols || r < 0 || i >= photos.size()) return;
        float one = oneS();
        if (s >= one * .8f) {
            if (ls != null) ls.onOpen(i);
            return;
        }
        float ns = Math.min(one, s * 3);
        if (ns >= one * .99f) flyTo(one, c + .5f, r + .5f);
        else flyTo(ns, wx - px / ns + getWidth() / ns / 2, wy - py / ns + getHeight() / ns / 2);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        gd.onTouchEvent(e);
        return true;
    }

    /* ---------------- layout ---------------- */

    void setPhotos(ArrayList<Photo> list) {
        boolean first = !laidOut;
        int oldCols = cols;
        photos = list;
        if (getWidth() == 0) return;          // onSizeChanged will finish the job
        relayout();
        if (first) fit();
        else if (cols != oldCols) fit();
        else { clamp(); changed(); }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (!laidOut && !photos.isEmpty()) {
            relayout();
            fit();
        } else {
            clamp();
            changed();
        }
    }

    private void relayout() {
        laidOut = true;
        int n = photos.size();
        cols = Math.max(1, (int) Math.round(Math.sqrt(n * (double) getWidth() / Math.max(1, getHeight()))));
        rows = Math.max(1, (n + cols - 1) / cols);
        synchronized (q) {
            gen++;
            seq = 0;
            visMini.clear();
            want.clear();
            tcols = (cols + PERT - 1) / PERT;
            trows = (rows + PERT - 1) / PERT;
            Bitmap[] nt = new Bitmap[tcols * trows];
            for (int ty = 0; ty < trows; ty++) {
                for (int tx = 0; tx < tcols; tx++) {
                    int cw = Math.min(PERT, cols - tx * PERT), ch = Math.min(PERT, rows - ty * PERT);
                    Bitmap b = Bitmap.createBitmap(cw * OV, ch * OV, Bitmap.Config.RGB_565);
                    b.eraseColor(ph);
                    nt[ty * tcols + tx] = b;
                }
            }
            tiles = nt;
            painted = new boolean[n];
            claimed = new boolean[n];
            left.set(n);
            q.notifyAll();
        }
        if (ls != null) ls.onProgress(0, n);
    }

    /* ---------------- loader threads ---------------- */

    private void work() {
        Bitmap tmp = Bitmap.createBitmap(OV, OV, Bitmap.Config.RGB_565);
        while (alive) {
            Req r = null;
            long rk = 0;
            int mi = -1, g, cc, tc, n;
            ArrayList<Photo> list;
            Bitmap[] tl;
            boolean[] pt;
            synchronized (q) {
                g = gen; list = photos; tl = tiles; pt = painted; cc = cols; tc = tcols; n = list.size();
                if (!want.isEmpty()) {
                    for (Map.Entry<Long, Req> en : want.entrySet()) {
                        if (r == null || en.getValue().d < r.d) { r = en.getValue(); rk = en.getKey(); }
                    }
                    want.remove(rk);
                    loading.add(rk);
                } else {
                    boolean[] cl = claimed;
                    while (!visMini.isEmpty()) {
                        int i = visMini.pollLast();
                        if (i < cl.length && !cl[i]) { cl[i] = true; mi = i; break; }
                    }
                    if (mi < 0) {
                        while (seq < cl.length) {
                            int i = seq++;
                            if (!cl[i]) { cl[i] = true; mi = i; break; }
                        }
                    }
                }
                if (r == null && mi < 0) {
                    try { q.wait(); } catch (InterruptedException e) { return; }
                    continue;
                }
            }

            if (r != null) {
                try {
                    Bitmap b = st.loadDetail(r.p, BUCKETS[r.b]);
                    if (b != null) st.cache.put(rk, b);
                    else failed.add(rk);
                } catch (Throwable t) {
                    failed.add(rk);
                }
                synchronized (q) { loading.remove(rk); }
                postInvalidateOnAnimation();
                continue;
            }

            if (mi >= n || mi >= pt.length) continue;
            Photo p = list.get(mi);
            byte[] m = st.minis.get(p.id);
            if (m == null) {
                m = st.makeMini(p);
                if (m != null) st.minis.put(p.id, m);
                else m = st.blank;
            }
            int c = mi % cc, rr = mi / cc;
            int ti = (rr / PERT) * tc + c / PERT;
            if (ti < tl.length) {
                Bitmap t = tl[ti];
                synchronized (t) {
                    tmp.copyPixelsFromBuffer(ByteBuffer.wrap(m));
                    new Canvas(t).drawBitmap(tmp, (c % PERT) * OV, (rr % PERT) * OV, null);
                }
            }
            pt[mi] = true;
            if (g == gen) {
                final int lft = left.decrementAndGet();
                if (lft % 50 == 0 && lft >= 0) {
                    final int total = n;
                    post(() -> { if (ls != null) ls.onProgress(total - lft, total); });
                }
                if (lft == 0) st.saveMinis(list);
            }
            postInvalidateOnAnimation();
        }
    }

    void shutdown() {
        alive = false;
        synchronized (q) { q.notifyAll(); }
    }

    /* ---------------- drawing ---------------- */

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(bg);
        int n = photos.size();
        if (n == 0 || !laidOut) return;

        if (vx != 0 || vy != 0) {
            long t = SystemClock.uptimeMillis();
            float dt = Math.min(0.032f, (t - lastT) / 1000f);
            lastT = t;
            camX -= vx * dt / s;
            camY -= vy * dt / s;
            float f = (float) Math.exp(-dt * 4.5);
            vx *= f;
            vy *= f;
            if (Math.hypot(vx, vy) < 25) vx = vy = 0;
            clamp();
            if (ls != null) ls.onCamera();
            postInvalidateOnAnimation();
        }

        float W = getWidth(), H = getHeight();
        int c0 = Math.max(0, (int) Math.floor(camX)), c1 = Math.min(cols, (int) Math.ceil(camX + W / s));
        int r0 = Math.max(0, (int) Math.floor(camY)), r1 = Math.min(rows, (int) Math.ceil(camY + H / s));
        if (c1 <= c0 || r1 <= r0) return;
        Bitmap[] tl = tiles;
        boolean[] pt = painted;
        ArrayList<Integer> vm = new ArrayList<>();
        HashMap<Long, Req> wn = new HashMap<>();

        if (s <= OV * 1.5f) {
            // far out: a handful of big overview bitmaps
            for (int ty = r0 / PERT; ty <= (r1 - 1) / PERT && ty < trows; ty++) {
                for (int tx = c0 / PERT; tx <= (c1 - 1) / PERT && tx < tcols; tx++) {
                    Bitmap t = tl[ty * tcols + tx];
                    float x = (tx * PERT - camX) * s, y = (ty * PERT - camY) * s;
                    drect.set(x, y, x + t.getWidth() / (float) OV * s, y + t.getHeight() / (float) OV * s);
                    c.drawBitmap(t, null, drect, pf);
                }
            }
            if ((long) (c1 - c0) * (r1 - r0) < 4000) {
                for (int r = r0; r < r1; r++)
                    for (int cc = c0; cc < c1; cc++) {
                        int i = r * cols + cc;
                        if (i < pt.length && !pt[i]) vm.add(i);
                    }
            }
        } else {
            // closer: draw each photo, using the sharpest version we have
            float gap = s > 24 ? Math.min(2 * dens, s * 0.025f) : 0;
            int bi = 0;
            while (bi < BUCKETS.length - 1 && BUCKETS[bi] < s * 0.85f) bi++;
            boolean detail = s > OV * 1.5f;
            float ccx = camX + W / s / 2, ccy = camY + H / s / 2;
            for (int r = r0; r < r1; r++) {
                for (int cc = c0; cc < c1; cc++) {
                    int i = r * cols + cc;
                    if (i >= n) break;
                    Photo p = photos.get(i);
                    float x = (cc - camX) * s, y = (r - camY) * s;
                    drect.set(Math.round(x), Math.round(y), Math.round(x + s) - gap, Math.round(y + s) - gap);
                    Bitmap b = null;
                    if (detail) {
                        long k = Store.key(p.id, bi);
                        b = st.cache.get(k);
                        if (b == null) {
                            for (int j = bi - 1; j >= 0 && b == null; j--) b = st.cache.get(Store.key(p.id, j));
                            for (int j = bi + 1; j < BUCKETS.length && b == null; j++) b = st.cache.get(Store.key(p.id, j));
                            if (!failed.contains(k)) {
                                float d = (float) Math.hypot(cc + .5f - ccx, r + .5f - ccy);
                                wn.put(k, new Req(p, bi, d));
                            }
                        }
                    }
                    if (b != null) {
                        Store.cover(c, b, drect, pf, srect);
                    } else if (i < pt.length && pt[i]) {
                        Bitmap t = tl[(r / PERT) * tcols + cc / PERT];
                        int sx = (cc % PERT) * OV, sy = (r % PERT) * OV;
                        srect.set(sx, sy, sx + OV, sy + OV);
                        c.drawBitmap(t, srect, drect, pf);
                    } else {
                        pfill.setColor(ph);
                        c.drawRect(drect, pfill);
                        vm.add(i);
                    }
                }
            }
        }

        synchronized (q) {
            want.clear();
            for (Map.Entry<Long, Req> e : wn.entrySet())
                if (!loading.contains(e.getKey())) want.put(e.getKey(), e.getValue());
            visMini.clear();
            visMini.addAll(vm);
            if (!want.isEmpty() || !visMini.isEmpty()) q.notifyAll();
        }
    }
}
