package org.parano1d.courier;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Random;

/**
 * The Terminal appearance's native parts (the design notes §1 and handoff-android-1127):
 * its palette for the system bars, and the lock / open-wallet screen with the emblem in a glowing ring, "Parano1d" and
 * "W A L L E T", over dim flowing code. The page's own Terminal styling lives in app.css (data-look="terminal").
 */
final class TerminalLook {
    private TerminalLook() {}

    // Palette: normal, then Parano1d mode (orange).
    static int paper(boolean orange) { return orange ? 0xFF13100C : 0xFF0C1311; }
    static int panel(boolean orange) { return orange ? 0xFF1D1712 : 0xFF121C18; }
    static int ink(boolean orange) { return orange ? 0xFFFFF3E6 : 0xFFEEF5F0; }
    static int muted(boolean orange) { return orange ? 0xFFC2AF9B : 0xFF8EA39A; }
    static int accent(boolean orange) { return orange ? 0xFFFF9B36 : 0xFF72F0A8; }
    static int outline(boolean orange) { return orange ? 0xFF3D3024 : 0xFF26352E; }

    static boolean selected(Context context) { return "terminal".equals(context.getSharedPreferences("interface", Context.MODE_PRIVATE).getString("theme", "system")); }

    /**
     * Puts an already built lock screen over the flowing code and gives it the Terminal header and colours. The lock
     * screen's own controls (code field, Unlock, Forgot) are unchanged; only their colours and the logo change.
     */
    static View wrapLock(Activity activity, View built, boolean orange) {
        float dp = activity.getResources().getDisplayMetrics().density;
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackgroundColor(paper(orange));
        CodeRain rain = new CodeRain(activity, accent(orange));
        frame.addView(rain, new FrameLayout.LayoutParams(-1, -1));
        clearBackgrounds(built, 3);
        LinearLayout panel = firstPanel(built);
        if (panel != null) {
            for (int i = 0; i < panel.getChildCount(); i++) {
                if (panel.getChildAt(i) instanceof ImageView) { panel.removeViewAt(i); panel.addView(header(activity, orange), i, new LinearLayout.LayoutParams(-1, -2)); break; }
            }
            recolor(panel, orange, dp);
        }
        frame.addView(built, new FrameLayout.LayoutParams(-1, -1));
        return frame;
    }

    private static void clearBackgrounds(View view, int depth) {
        view.setBackground(null);
        if (depth > 0 && view instanceof ViewGroup && !(view instanceof Button)) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) if (group.getChildAt(i) instanceof ViewGroup && !(group.getChildAt(i) instanceof Button)) clearBackgrounds(group.getChildAt(i), depth - 1);
        }
    }
    private static LinearLayout firstPanel(View view) {
        if (view instanceof LinearLayout) return (LinearLayout) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) { LinearLayout found = firstPanel(((ViewGroup) view).getChildAt(i)); if (found != null) return found; }
        return null;
    }
    /** Primary buttons take the accent with dark text; text takes the Terminal ink and secondary colours. */
    private static void recolor(ViewGroup group, boolean orange, float dp) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof Button) {
                Button button = (Button) child;
                if (button.getBackground() instanceof RippleDrawable && ((RippleDrawable) button.getBackground()).getNumberOfLayers() > 0
                        && ((RippleDrawable) button.getBackground()).getDrawable(0) instanceof GradientDrawable) {
                    GradientDrawable shape = new GradientDrawable(); shape.setColor(accent(orange)); shape.setCornerRadius(14 * dp);
                    button.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x280C1311), shape, null));
                    button.setTextColor(paper(orange));
                } else button.setTextColor(accent(orange));
            } else if (child instanceof TextView) {
                TextView text = (TextView) child;
                if (text instanceof android.widget.EditText) text.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent(orange)));
                int current = text.getCurrentTextColor();
                if (current == Color.rgb(255, 155, 54)) continue; // error text stays orange
                text.setTextColor(Color.alpha(current) < 250 ? muted(orange) : ink(orange));
                text.setHintTextColor(Color.argb(110, Color.red(muted(orange)), Color.green(muted(orange)), Color.blue(muted(orange))));
            } else if (child instanceof ViewGroup) recolor((ViewGroup) child, orange, dp);
        }
    }

    /** The emblem in a glowing accent ring with two faint outer rings, then "Parano1d" and "W A L L E T". */
    static View header(Context context, boolean orange) {
        float dp = context.getResources().getDisplayMetrics().density;
        LinearLayout column = new LinearLayout(context); column.setOrientation(LinearLayout.VERTICAL); column.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout emblem = new FrameLayout(context);
        emblem.addView(new Rings(context, accent(orange)), new FrameLayout.LayoutParams(-1, -1));
        ImageView mark = new ImageView(context); mark.setImageResource(R.drawable.parano1d_emblem); mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int markSize = Math.round(76 * dp);
        emblem.addView(mark, new FrameLayout.LayoutParams(markSize, markSize, Gravity.CENTER));
        int ring = Math.round(150 * dp);
        LinearLayout.LayoutParams emblemLayout = new LinearLayout.LayoutParams(ring, ring); emblemLayout.bottomMargin = Math.round(10 * dp);
        column.addView(emblem, emblemLayout);
        TextView name = new TextView(context); name.setText(I18n.t("Parano1d")); name.setTextColor(ink(orange)); name.setGravity(Gravity.CENTER);
        name.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL)); name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46); name.setIncludeFontPadding(false);
        name.setMaxLines(1); name.setAutoSizeTextTypeUniformWithConfiguration(24, 46, 1, TypedValue.COMPLEX_UNIT_SP);
        column.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView wallet = new TextView(context); wallet.setText(I18n.t("WALLET")); wallet.setContentDescription(I18n.t("Wallet")); wallet.setTextColor(accent(orange)); wallet.setGravity(Gravity.CENTER);
        wallet.setTypeface(Typeface.MONOSPACE, Typeface.BOLD); wallet.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13); wallet.setLetterSpacing(0.6f);
        LinearLayout.LayoutParams walletLayout = new LinearLayout.LayoutParams(-1, -2); walletLayout.topMargin = Math.round(6 * dp); walletLayout.bottomMargin = Math.round(18 * dp);
        column.addView(wallet, walletLayout);
        return column;
    }

    /** Three rings: the inner one glows in the accent colour, the two outer ones are faint. Decoration only. */
    static final class Rings extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); private final int accent;
        Rings(Context context, int accent) { super(context); this.accent = accent; setLayerType(LAYER_TYPE_SOFTWARE, null); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            float dp = getResources().getDisplayMetrics().density, cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(accent); paint.setAlpha(40); paint.setStrokeWidth(1 * dp); paint.clearShadowLayer(); canvas.drawCircle(cx, cy, r - 1 * dp, paint);
            paint.setAlpha(70); canvas.drawCircle(cx, cy, r * 0.82f, paint);
            paint.setAlpha(255); paint.setStrokeWidth(2.5f * dp); paint.setShadowLayer(14 * dp, 0, 0, accent); canvas.drawCircle(cx, cy, r * 0.62f, paint);
            paint.clearShadowLayer(); paint.setStyle(Paint.Style.FILL); paint.setColor(accent); paint.setAlpha(18); canvas.drawCircle(cx, cy, r * 0.6f, paint);
        }
    }

    /**
     * Dim columns of made-up characters behind the lock screen, about 15 frames a second. Decoration only: no touch,
     * no accessibility, never wallet data. Still frame when animations are off, in Battery Saver, or when not shown.
     */
    static final class CodeRain extends View {
        private static final char[] GLYPHS = "0123456789ABCDEF<>/{}[]=+*#:;$%&".toCharArray();
        private static final float MAX_ALPHA = 0.42f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Random random = new Random();
        private final int accent;
        private float cell; private float[] head; private float[] speed; private int[] trail; private char[][] chars;
        private boolean running;
        private final Runnable frame = new Runnable() { @Override public void run() { if (!running) return; step(); invalidate(); postDelayed(this, 66); } };

        CodeRain(Context context, int accent) {
            super(context); this.accent = accent;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); setClickable(false); setFocusable(false);
            paint.setTypeface(Typeface.MONOSPACE);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event) { return false; }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            cell = 16 * getResources().getDisplayMetrics().density; paint.setTextSize(cell * 0.82f);
            int columns = Math.max(1, (int) (w / cell)), rows = Math.max(1, (int) (h / cell) + 1);
            head = new float[columns]; speed = new float[columns]; trail = new int[columns]; chars = new char[columns][rows];
            for (int c = 0; c < columns; c++) {
                head[c] = random.nextInt(rows * 2) - rows; speed[c] = 0.25f + random.nextFloat() * 0.75f; trail[c] = 6 + random.nextInt(14);
                for (int r = 0; r < rows; r++) chars[c][r] = GLYPHS[random.nextInt(GLYPHS.length)];
            }
            update();
        }
        private void step() {
            if (head == null) return;
            int rows = chars[0].length;
            for (int c = 0; c < head.length; c++) {
                head[c] += speed[c];
                if (head[c] - trail[c] > rows) { head[c] = -random.nextInt(rows / 2 + 1); speed[c] = 0.25f + random.nextFloat() * 0.75f; trail[c] = 6 + random.nextInt(14); }
                if (random.nextInt(6) == 0) chars[c][random.nextInt(rows)] = GLYPHS[random.nextInt(GLYPHS.length)];
            }
        }
        @Override protected void onDraw(Canvas canvas) {
            if (head == null) return;
            int rows = chars[0].length;
            for (int c = 0; c < head.length; c++) {
                int top = (int) head[c];
                for (int k = 0; k <= trail[c]; k++) {
                    int r = top - k; if (r < 0 || r >= rows) continue;
                    float fade = k == 0 ? 1f : 0.55f * (1f - (float) k / (trail[c] + 1));
                    paint.setColor(accent); paint.setAlpha(Math.round(255 * MAX_ALPHA * fade));
                    canvas.drawText(chars[c], r, 1, c * cell + cell * 0.18f, (r + 1) * cell, paint);
                }
            }
        }
        private boolean animationsAllowed() {
            float scale = Settings.Global.getFloat(getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            PowerManager power = getContext().getSystemService(PowerManager.class);
            return scale > 0f && (power == null || !power.isPowerSaveMode());
        }
        private void update() {
            boolean should = isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown() && hasWindowFocus() && animationsAllowed();
            if (should == running) return;
            running = should; removeCallbacks(frame);
            if (running) post(frame);
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); update(); }
        @Override protected void onDetachedFromWindow() { running = false; removeCallbacks(frame); super.onDetachedFromWindow(); }
        @Override protected void onWindowVisibilityChanged(int visibility) { super.onWindowVisibilityChanged(visibility); update(); }
        @Override protected void onVisibilityChanged(View changed, int visibility) { super.onVisibilityChanged(changed, visibility); update(); }
        @Override public void onWindowFocusChanged(boolean focus) { super.onWindowFocusChanged(focus); update(); }
    }
}
