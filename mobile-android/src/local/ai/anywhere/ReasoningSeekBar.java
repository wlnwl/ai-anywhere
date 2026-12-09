package local.ai.anywhere;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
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
    private final Shader steady;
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
        int start = palette.isObsidianMist
                ? (palette.day ? 0xFF6B9EC4 : 0xFF5D819B)
                : palette.accent;
        int end = palette.glow;
        steady = new LinearGradient(0, 0, 1, 0, start, end, Shader.TileMode.CLAMP);
        peakFill = new LinearGradient(0, 0, 1, 0, end, palette.primaryCtaFill, Shader.TileMode.CLAMP);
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
        paint.setColor(palette.track);
        canvas.drawRoundRect(left - thumb, cy - radius, left + travel + thumb, cy + radius, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit);
        paint.setColor(palette.rim);
        canvas.drawRoundRect(left - thumb, cy - radius, left + travel + thumb, cy + radius, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        Shader fill = peak ? peakFill : steady;
        transform.setScale(Math.max(1f, x - left + thumb), 1);
        transform.postTranslate(left - thumb, 0);
        fill.setLocalMatrix(transform);
        paint.setColor(palette.primaryCtaFill);
        paint.setShader(fill);
        canvas.drawRoundRect(left - thumb, cy - radius, x, cy + radius, radius, radius, paint);
        paint.setShader(null);
        for (int i = 0; i <= getMax(); i++) {
            float tick = left + (getMax() == 0 ? 0 : (float) i / getMax()) * travel;
            paint.setColor(tick <= x ? ChatSurfaceUi.withAlpha(palette.primaryCtaInk, 150) : palette.tertiary);
            canvas.drawCircle(tick, cy, 1.5f * unit, paint);
        }
        if (isFocused() || dragging) {
            paint.setColor(palette.glowHalo);
            canvas.drawCircle(x, cy, thumb + 2.5f * unit, paint);
        }
        paint.setColor(palette.primaryCtaFill);
        canvas.drawCircle(x, cy, thumb, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit);
        paint.setColor(palette.rim);
        canvas.drawCircle(x, cy, thumb, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDetachedFromWindow() {
        if (movement != null) movement.cancel();
        super.onDetachedFromWindow();
    }
}
