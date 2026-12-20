package com.mosaic.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;

/** iOS-style segmented control: a grey capsule with a sliding white pill. */
public class Segmented extends View {

    public interface Listener { void onPick(int i); }

    private final String[] labels;
    private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tpb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float dens, inset, hgt;
    private float segW, pillX;
    private int sel = -1;
    private ValueAnimator anim;
    Listener ls;

    public Segmented(Context c, String[] labels) {
        super(c);
        this.labels = labels;
        dens = getResources().getDisplayMetrics().density;
        float sp = getResources().getDisplayMetrics().scaledDensity;
        inset = 3 * dens;
        hgt = 38 * dens;
        bgP.setColor(c.getColor(R.color.seg_bg));
        pillP.setColor(c.getColor(R.color.seg_pill));
        pillP.setShadowLayer(4 * dens, 0, 1.5f * dens, 0x2E000000);
        tp.setColor(c.getColor(R.color.label));
        tp.setTextSize(14 * sp);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tp.setTextAlign(Paint.Align.CENTER);
        tpb.set(tp);
        tpb.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        float max = 0;
        for (String l : labels) max = Math.max(max, tpb.measureText(l));
        segW = max + 30 * dens;
        setElevation(6 * dens);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension((int) Math.ceil(segW * labels.length + inset * 2), (int) Math.ceil(hgt));
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight();
        r.set(0, 0, getWidth(), h);
        c.drawRoundRect(r, h / 2, h / 2, bgP);
        if (sel >= 0) {
            r.set(inset + pillX, inset, inset + pillX + segW, h - inset);
            c.drawRoundRect(r, (h - inset * 2) / 2, (h - inset * 2) / 2, pillP);
        }
        Paint.FontMetrics fm = tp.getFontMetrics();
        float base = h / 2 - (fm.ascent + fm.descent) / 2;
        for (int i = 0; i < labels.length; i++) {
            c.drawText(labels[i], inset + segW * i + segW / 2, base, i == sel ? tpb : tp);
        }
    }

    /** Highlight a segment without calling the listener. */
    void select(int i, boolean animate) {
        if (i == sel) return;
        final float from = pillX, to = segW * i;
        boolean first = sel < 0;
        sel = i;
        if (anim != null) anim.cancel();
        if (!animate || first) {
            pillX = to;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(220);
        anim.setInterpolator(new PathInterpolator(.3f, 0f, .1f, 1f));
        anim.addUpdateListener(a -> {
            pillX = from + (to - from) * (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            int i = (int) ((e.getX() - inset) / segW);
            i = Math.max(0, Math.min(labels.length - 1, i));
            select(i, true);
            if (ls != null) ls.onPick(i);
        }
        return true;
    }
}
