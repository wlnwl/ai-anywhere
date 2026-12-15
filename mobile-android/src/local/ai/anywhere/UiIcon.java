package local.ai.anywhere;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Native line icons drawn at the same optical size across the chat controls. */
final class UiIcon extends Drawable {
    enum Shape { SESSIONS, MORE, TERMINAL, SEND, DOT, CHEVRON_DOWN, BACK, SEARCH, REFRESH, GLOBE, PAPERCLIP, PLUS, MICROPHONE }

    private final Shape shape;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF arcBounds = new RectF();

    UiIcon(Shape shape, int color) {
        this.shape = shape;
        paint.setColor(color);
        paint.setStrokeWidth(DesignTokens.ICON_STROKE_PX);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        if (shape == Shape.TERMINAL) {
            path.moveTo(4.5f, 6.5f);
            path.lineTo(10, 12);
            path.lineTo(4.5f, 17.5f);
            path.moveTo(13, 17.5f);
            path.lineTo(19.5f, 17.5f);
        } else if (shape == Shape.SEND) {
            path.moveTo(7, 11);
            path.lineTo(12, 6);
            path.lineTo(17, 11);
            path.moveTo(12, 6);
            path.lineTo(12, 18);
        } else if (shape == Shape.CHEVRON_DOWN) {
            path.moveTo(6.5f, 9.5f);
            path.lineTo(12, 15);
            path.lineTo(17.5f, 9.5f);
        } else if (shape == Shape.BACK) {
            path.moveTo(14.5f, 6.5f);
            path.lineTo(9, 12);
            path.lineTo(14.5f, 17.5f);
        } else if (shape == Shape.SEARCH) {
            path.moveTo(15.6f, 15.6f);
            path.lineTo(19.5f, 19.5f);
        } else if (shape == Shape.REFRESH) {
            path.moveTo(18.5f, 5.5f);
            path.lineTo(18.5f, 10f);
            path.lineTo(14f, 10f);
        } else if (shape == Shape.GLOBE) {
            path.moveTo(4.5f, 12f);
            path.lineTo(19.5f, 12f);
        } else if (shape == Shape.PLUS) {
            path.moveTo(4.5f, 12);
            path.lineTo(19.5f, 12);
            path.moveTo(12, 4.5f);
            path.lineTo(12, 19.5f);
        } else if (shape == Shape.MICROPHONE) {
            path.addRoundRect(8.75f, 2.5f, 15.25f, 14.5f, 3.25f, 3.25f, Path.Direction.CW);
            path.addArc(5, 4, 19, 18, 0, 180);
            path.moveTo(12, 18);
            path.lineTo(12, 21.5f);
            path.moveTo(9, 21.5f);
            path.lineTo(15, 21.5f);
        } else if (shape == Shape.PAPERCLIP) {
            path.moveTo(16.5f, 8.5f);
            path.lineTo(9.8f, 15.2f);
            path.quadTo(8.2f, 16.8f, 6.6f, 15.2f);
            path.quadTo(5f, 13.6f, 6.6f, 12f);
            path.lineTo(14.2f, 4.4f);
            path.quadTo(16.8f, 1.8f, 19.4f, 4.4f);
            path.quadTo(22f, 7f, 19.4f, 9.6f);
            path.lineTo(11.6f, 17.4f);
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        int saved = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        if (shape == Shape.MORE || shape == Shape.DOT) {
            paint.setStyle(Paint.Style.FILL);
            if (shape == Shape.DOT) canvas.drawCircle(12, 12, 10, paint);
            else {
                canvas.drawCircle(6, 12, 1.45f, paint);
                canvas.drawCircle(12, 12, 1.45f, paint);
                canvas.drawCircle(18, 12, 1.45f, paint);
            }
        } else {
            paint.setStyle(Paint.Style.STROKE);
            if (shape == Shape.SESSIONS) {
                canvas.drawRoundRect(3.5f, 5, 20.5f, 19, 2.75f, 2.75f, paint);
                canvas.drawLine(10, 5, 10, 19, paint);
            } else if (shape == Shape.SEARCH) {
                canvas.drawCircle(10.8f, 10.8f, 6f, paint);
                canvas.drawPath(path, paint);
            } else if (shape == Shape.REFRESH) {
                arcBounds.set(5.5f, 5.5f, 18.5f, 18.5f);
                canvas.drawArc(arcBounds, 28f, 292f, false, paint);
                canvas.drawPath(path, paint);
            } else if (shape == Shape.GLOBE) {
                canvas.drawCircle(12f, 12f, 7.5f, paint);
                arcBounds.set(8.4f, 4.5f, 15.6f, 19.5f);
                canvas.drawOval(arcBounds, paint);
                canvas.drawPath(path, paint);
            } else {
                canvas.drawPath(path, paint);
            }
        }
        canvas.restoreToCount(saved);
    }

    @Override public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
