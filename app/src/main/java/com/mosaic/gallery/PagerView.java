package com.mosaic.gallery;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-screen single photo: swipe sideways for next/previous, pinch or double-tap to zoom, swipe down to close. */
public class PagerView extends View {

    public interface Listener {
        void onIndex(int i);
        void onClose();
        void onTapChrome();
    }

    private final Store st;
    Listener ls;
    private ArrayList<Photo> photos = new ArrayList<>();
    int idx;

    private float off, drag, z = 1, tx, ty, flingX, flingY;
    private int mode;                 // 0 none, 1 paging, 2 dismissing
    private boolean immersive;        // chrome hidden: black background like iOS
    private ValueAnimator anim;

    private final int bgColor;
    private final float dens;
    private final int target;
    private final Paint pf = new Paint(Paint.FILTER_BITMAP_FLAG), pbg = new Paint();
    private final RectF drect = new RectF();
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Set<Long> inflight = ConcurrentHashMap.newKeySet();
    private final ScaleGestureDetector sg;
    private final GestureDetector gd;

    public PagerView(Context c, Store st) {
        super(c);
        this.st = st;
        dens = getResources().getDisplayMetrics().density;
        bgColor = c.getColor(R.color.bg);
        target = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);

        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float nz = Math.max(1f, Math.min(6f, z * d.getScaleFactor()));
                float r = nz / z, fx = d.getFocusX() - getWidth() / 2f, fy = d.getFocusY() - getHeight() / 2f;
                tx = fx - (fx - tx) * r;
                ty = fy - (fy - ty) * r;
                z = nz;
                clampPan();
                invalidate();
                return true;
            }
        });
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                if (anim != null) anim.cancel();
                flingX = flingY = 0;
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (sg.isInProgress() || e2.getPointerCount() > 1) return true;
                if (z > 1.02f) {
                    tx -= dx;
                    ty -= dy;
                    clampPan();
                } else {
                    if (mode == 0) mode = Math.abs(dx) >= Math.abs(dy) ? 1 : 2;
                    if (mode == 1) off -= dx;
                    else drag = Math.max(-40 * dens, drag - dy);
                }
                invalidate();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                flingX = vx;
                flingY = vy;
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                immersive = !immersive;
                invalidate();
                if (ls != null) ls.onTapChrome();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                final float z0 = z, x0 = tx, y0 = ty;
                final float z1, x1, y1;
                if (z > 1.02f) { z1 = 1; x1 = 0; y1 = 0; }
                else {
                    z1 = 2.5f;
                    x1 = (getWidth() / 2f - e.getX()) * (z1 - 1);
                    y1 = (getHeight() / 2f - e.getY()) * (z1 - 1);
                }
                animate(v -> {
                    z = z0 + (z1 - z0) * v;
                    tx = x0 + (x1 - x0) * v;
                    ty = y0 + (y1 - y0) * v;
                    if (v >= 1f) clampPan();
                }, null);
                return true;
            }
        });
    }

    boolean isImmersive() { return immersive; }

    void show(ArrayList<Photo> list, int i) {
        photos = list;
        idx = i;
        off = drag = tx = ty = 0;
        z = 1;
        mode = 0;
        immersive = false;
        request(i);
        request(i + 1);
        request(i - 1);
        invalidate();
    }

    private void request(int i) {
        if (i < 0 || i >= photos.size()) return;
        final Photo p = photos.get(i);
        final long k = Store.key(p.id, Store.VIEWER);
        if (st.cache.get(k) != null || !inflight.add(k)) return;
        ex.execute(() -> {
            try {
                Bitmap b = st.decode(p, target, true);
                if (b != null) st.cache.put(k, b);
            } catch (Throwable t) {
                // unreadable photo: the low-res version stays on screen
            }
            inflight.remove(k);
            postInvalidateOnAnimation();
        });
    }

    private float fitW(Bitmap b) {
        return b.getWidth() * Math.min(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
    }

    private float fitH(Bitmap b) {
        return b.getHeight() * Math.min(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
    }

    private void clampPan() {
        Bitmap b = idx < photos.size() ? st.best(photos.get(idx).id) : null;
        if (b == null || z <= 1.001f) { tx = ty = 0; return; }
        float mx = Math.max(0, (fitW(b) * z - getWidth()) / 2), my = Math.max(0, (fitH(b) * z - getHeight()) / 2);
        tx = Math.max(-mx, Math.min(mx, tx));
        ty = Math.max(-my, Math.min(my, ty));
    }

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        float fade = 1 - Math.min(1, Math.abs(drag) / (H * 0.4f));
        pbg.setColor(immersive ? 0xFF000000 : bgColor);
        pbg.setAlpha((int) (255 * fade));
        c.drawRect(0, 0, W, H, pbg);
        float gap = 24 * dens;
        for (int k = -1; k <= 1; k++) {
            int i = idx + k;
            if (i < 0 || i >= photos.size()) continue;
            Bitmap b = st.best(photos.get(i).id);
            if (b == null) continue;
            float dw = fitW(b), dh = fitH(b);
            float cx = W / 2 + k * (W + gap) + off, cy = H / 2;
            if (k == 0) {
                float sc = z * (1 - Math.min(.3f, Math.max(0, drag) / H * .6f));
                dw *= sc;
                dh *= sc;
                cx += tx;
                cy += ty + drag;
            }
            drect.set(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2);
            c.drawBitmap(b, null, drect, pf);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        gd.onTouchEvent(e);
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) settle();
        return true;
    }

    private void settle() {
        final float W = getWidth(), gap = 24 * dens;
        if (mode == 1) {
            int dir = 0;
            if (off < -W * .25f || flingX < -900) dir = 1;
            else if (off > W * .25f || flingX > 900) dir = -1;
            if (idx + dir < 0 || idx + dir >= photos.size()) dir = 0;
            final int d = dir;
            final float o0 = off, o1 = -d * (W + gap);
            animate(v -> off = o0 + (o1 - o0) * v, () -> {
                if (d != 0) {
                    idx += d;
                    off = 0;
                    z = 1;
                    tx = ty = 0;
                    request(idx + d);
                    request(idx);
                    if (ls != null) ls.onIndex(idx);
                }
            });
        } else if (mode == 2) {
            if (drag > getHeight() * .15f || flingY > 1500) {
                if (ls != null) ls.onClose();
            } else {
                final float d0 = drag;
                animate(v -> drag = d0 * (1 - v), null);
            }
        }
        mode = 0;
    }

    private interface Step { void at(float v); }

    private void animate(final Step step, final Runnable end) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(280);
        anim.setInterpolator(new PathInterpolator(.3f, 0f, .1f, 1f));
        anim.addUpdateListener(a -> {
            step.at((float) a.getAnimatedValue());
            invalidate();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) {
                    step.at(1f);
                    if (end != null) end.run();
                    invalidate();
                }
            }
        });
        anim.start();
    }

    void shutdown() {
        ex.shutdownNow();
    }
}
