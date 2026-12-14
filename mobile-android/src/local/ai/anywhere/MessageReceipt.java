package local.ai.anywhere;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Delivery marks are part of the outgoing bubble and can be rebuilt from its receipt. */
final class MessageReceipt extends View {
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0, 0, .58f, 1);
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path first = new Path(), second = new Path(), drawn = new Path();
    private final PathMeasure measure;
    private final boolean received;
    private final long changedAt;
    private final boolean reduced;

    private MessageReceipt(Context context, boolean received, long changedAt, int color) {
        super(context);
        this.received = received;
        this.changedAt = changedAt;
        reduced = Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0;
        setContentDescription(received ? "对方已收到" : "已发出");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(1.5f);
        first.moveTo(0, 4.125f); first.lineTo(3.25f, 7.5f); first.lineTo(8.84f, .375f);
        second.moveTo(4.94f, 5.55f); second.lineTo(7.41f, 7.5f); second.lineTo(13, .375f);
        measure = new PathMeasure(received ? second : first, false);
    }

    static void append(LinearLayout bubble, String time, boolean received, long changedAt, int ink) {
        append(bubble, time, received, changedAt, ink, "");
    }

    static void append(LinearLayout bubble, String time, boolean received, long changedAt, int ink, String phase) {
        boolean done = "已完成".equals(phase);
        if (!phase.isEmpty() && !done) time = time.isEmpty() ? phase : time + "  " + phase;
        Context context = bubble.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout footer = new LinearLayout(context);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (!time.isEmpty()) {
            TextView stamp = new TextView(context);
            stamp.setText(time);
            stamp.setTextSize(10.5f);
            stamp.setTextColor(ink);
            footer.addView(stamp);
        }
        LinearLayout.LayoutParams icon = new LinearLayout.LayoutParams(Math.round(20 * density), Math.round(16 * density));
        if (!time.isEmpty()) icon.setMarginStart(Math.round(3 * density));
        if (!"正在发送".equals(phase)) {
            MessageReceipt mark = new MessageReceipt(context, done || received, changedAt, done ? 0xff27aa78 : ink);
            if (done) mark.setContentDescription(phase);
            footer.addView(mark, icon);
        }
        bubble.addView(footer, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override protected void onDraw(Canvas canvas) {
        long age = System.currentTimeMillis() - changedAt;
        boolean animating = !reduced && age >= 0 && age < (received ? 340 : 820);
        float density = getResources().getDisplayMetrics().density;
        canvas.save();
        canvas.translate(getWidth() - (received ? 16 : 12) * density, getHeight() / 2f - 4 * density);
        canvas.scale(density, density);
        if (received) canvas.drawPath(first, ink);
        if (animating && !received) {
            float scale = Math.max(.1f, SendFlightButton.Spring.response(age / 1000d, .34, .56));
            canvas.scale(scale, scale, 5, 4);
        }
        if (animating && age < 340) {
            drawn.reset();
            measure.getSegment(0, measure.getLength() * EASE_OUT.getInterpolation(age / 340f), drawn, true);
            canvas.drawPath(drawn, ink);
        } else canvas.drawPath(received ? second : first, ink);
        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }
}
