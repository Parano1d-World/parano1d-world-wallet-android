package org.parano1d.courier;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * iOS 66 cold scan screen (owner picked design C): a dashed viewfinder inside a thick ring. The ring is neon green
 * #38FF14, glowing, and fills as parts arrive; the percentage glows inside it; below, one segment per part lights as
 * that part arrives (drawn without gaps above 60 parts).
 */
final class ColdRingView extends View {
    static final int NEON = 0xFF38FF14;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint finder = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), textGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint segOn = new Paint(Paint.ANTI_ALIAS_FLAG), segOff = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private boolean[] parts = new boolean[0];

    ColdRingView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setLayerType(LAYER_TYPE_SOFTWARE, null); // blur (glow) needs a software layer
        float ring = 14 * density;
        track.setStyle(Paint.Style.STROKE); track.setStrokeWidth(ring); track.setColor(0x4038FF14);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(ring); arc.setColor(NEON); arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE); glow.setStrokeWidth(ring * 1.6f); glow.setColor(NEON); glow.setAlpha(150); glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setMaskFilter(new BlurMaskFilter(10 * density, BlurMaskFilter.Blur.NORMAL));
        finder.setStyle(Paint.Style.STROKE); finder.setStrokeWidth(2.5f * density); finder.setColor(0xCCFFFFFF);
        finder.setPathEffect(new DashPathEffect(new float[]{10 * density, 8 * density}, 0));
        text.setColor(NEON); text.setTextAlign(Paint.Align.CENTER); text.setTextSize(30 * density); text.setFakeBoldText(true);
        textGlow.set(text); textGlow.setMaskFilter(new BlurMaskFilter(8 * density, BlurMaskFilter.Blur.NORMAL));
        segOn.setColor(NEON); segOff.setColor(0x33FFFFFF);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // the "n of m parts" text below says the same
    }

    /** Which parts have arrived (index 0 = part 1). */
    void setParts(boolean[] arrived) { parts = arrived == null ? new boolean[0] : arrived.clone(); invalidate(); }
    float fraction() { if (parts.length == 0) return 0; int n = 0; for (boolean p : parts) if (p) n++; return n / (float) parts.length; }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), size = Math.min(w, h * 0.78f) * 0.78f, cx = w / 2, cy = h * 0.42f, r = size / 2;
        RectF circle = new RectF(cx - r, cy - r, cx + r, cy + r);
        canvas.drawOval(circle, track);
        float sweep = 360 * fraction();
        if (sweep > 0) { canvas.drawArc(circle, -90, sweep, false, glow); canvas.drawArc(circle, -90, sweep, false, arc); }
        float f = r * 0.62f; // dashed viewfinder inside the ring
        canvas.drawRoundRect(new RectF(cx - f, cy - f, cx + f, cy + f), 14 * density, 14 * density, finder);
        if (parts.length > 0) {
            String percent = Math.round(fraction() * 100) + "%";
            float ty = cy - r + 56 * density;
            canvas.drawText(percent, cx, ty, textGlow); canvas.drawText(percent, cx, ty, text);
            // One segment per part under the ring.
            float barW = size, barH = 8 * density, top = cy + r + 22 * density, left = cx - barW / 2;
            int n = parts.length; float gap = n > 60 ? 0 : 2 * density, seg = (barW - gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) {
                float x = left + i * (seg + gap);
                canvas.drawRect(x, top, x + Math.max(seg, 0.5f), top + barH, parts[i] ? segOn : segOff);
            }
        }
    }
}
