package local.ai.anywhere;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.widget.SeekBar;

/** Native range input. Android handles touch, keyboard increments and accessibility actions. */
final class ReasoningSeekBar extends SeekBar {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final AppPalette palette;
    private final float unit;
    private final Shader standardFill;
    private final Shader peakFill;
    private final Matrix transform = new Matrix();
    private ValueAnimator movement;
    private float position;
    private String level;
    private boolean dragging;

    ReasoningSeekBar(Context context, AppPalette palette, int maximum, int initial, String level) {
        super(context);
        this.palette = palette;
        this.level = level;
        if (palette.isObsidianMist) {
            standardFill = new LinearGradient(0, 0, 1, 0,
                    palette.day ? DesignTokens.LIGHT_SECONDARY : DesignTokens.DARK_SECONDARY,
                    palette.day ? DesignTokens.LIGHT_INK : DesignTokens.DARK_INK, Shader.TileMode.CLAMP);
            peakFill = new LinearGradient(0, 0, 1, 0,
                    palette.glow,
                    palette.day ? DesignTokens.LIGHT_INK : DesignTokens.DARK_INK, Shader.TileMode.CLAMP);
        } else {
            standardFill = new LinearGradient(0, 0, 1, 0, 0xff347af1, 0xff488efc, Shader.TileMode.CLAMP);
            peakFill = new LinearGradient(0, 0, 1, 0, 0xff544fe6, palette.day ? 0xff9244bb : 0xffc792ea, Shader.TileMode.CLAMP);
        }
        unit = getResources().getDisplayMetrics().density;
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        int inset = Math.round(14 * unit);
        setPadding(inset, 0, inset, 0);
        setMinimumHeight(Math.round(48 * unit));
        setContentDescription("推理强度");
        setMax(maximum);
        setKeyProgressIncrement(1);
        setProgress(initial);
        position = initial;
    }

    static boolean isPeak(String level) {
        return "xhigh".equals(level) || "max".equals(level) || "ultra".equals(level);
    }

    void trackTouch(boolean active) { dragging = active; }

    void showLevel(String selected) {
        level = selected;
        if (movement != null) movement.cancel();
        if (!dragging && isShown() && ValueAnimator.areAnimatorsEnabled() && position != getProgress()) {
            movement = ValueAnimator.ofFloat(position, getProgress());
            movement.setDuration(110);
            movement.addUpdateListener(frame -> {
                position = (float) frame.getAnimatedValue();
                invalidate();
            });
            movement.start();
        } else {
            position = getProgress();
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        float left = getPaddingLeft(), travel = getWidth() - left - getPaddingRight();
        if (travel <= 0) return;
        float cy = getHeight() / 2f, radius = 9 * unit, thumb = 11 * unit;
        float x = left + (getMax() == 0 ? 0 : position / getMax()) * travel;
        boolean peak = isPeak(level);
        paint.setColor(palette.isObsidianMist ? palette.track : (palette.day ? 0xffdbe1ea : 0xff293547));
        canvas.drawRoundRect(left - thumb, cy - radius, left + travel + thumb, cy + radius, radius, radius, paint);
        Shader fill = peak ? peakFill : standardFill;
        transform.setScale(x - left + thumb, 1);
        transform.postTranslate(left - thumb, 0);
        fill.setLocalMatrix(transform);
        paint.setColor(Color.WHITE);
        paint.setShader(fill);
        canvas.drawRoundRect(left - thumb, cy - radius, x, cy + radius, radius, radius, paint);
        paint.setShader(null);
        if (!palette.isObsidianMist && ("ultra".equals(level) || "max".equals(level))) {
            paint.setColor("ultra".equals(level) ? 0xccffffff : 0x88ffffff);
            for (int i = 0; left + (i * 19 + 5) * unit < x - thumb; i++) {
                canvas.drawCircle(left + (i * 19 + 5) * unit, cy + ((i * 7) % 11 - 5) * unit, .85f * unit, paint);
            }
        }
        for (int i = 0; i <= getMax(); i++) {
            float tick = left + (getMax() == 0 ? 0 : (float) i / getMax()) * travel;
            paint.setColor(tick <= x ? (palette.isObsidianMist ? palette.primaryCtaInk : 0x99403065) : palette.tertiary);
            canvas.drawCircle(tick, cy, 1.5f * unit, paint);
        }
        paint.setColor(isFocused() ? palette.glow : (palette.isObsidianMist ? palette.glowHalo : 0x44303650));
        canvas.drawCircle(x, cy, thumb + (isFocused() ? 2.5f : 1.5f) * unit, paint);
        paint.setColor(palette.isObsidianMist && palette.day ? DesignTokens.LIGHT_INK : Color.WHITE);
        canvas.drawCircle(x, cy, thumb, paint);
    }

    @Override protected void onDetachedFromWindow() {
        if (movement != null) movement.cancel();
        super.onDetachedFromWindow();
    }
}
