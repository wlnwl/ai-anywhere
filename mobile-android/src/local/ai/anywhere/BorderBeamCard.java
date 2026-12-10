package local.ai.anywhere;

import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/** The Stringers Border Beam on a real composer. Children retain their normal input handling. */
final class BorderBeamCard extends LinearLayout {
    private static final int SAMPLES = 360;
    private static final double PERIOD = 2.75, TAU = 2 * Math.PI;
    private static final float[][] PALETTES = {
            {.55f, 1f, 1f, .23f, .62f, 1f, .72f, .32f, 1f, 1f, .28f, .58f, 1f, .76f, .22f},
            {1f, .9f, .45f, 1f, .53f, .21f, 1f, .27f, .55f, .67f, .32f, 1f, .23f, .76f, 1f},
            {.72f, 1f, .48f, .18f, .91f, .58f, .14f, .8f, 1f, .46f, .42f, 1f, .99f, .36f, .78f}
    };
    private static final float[] COLOR_STOPS = {0f, .1f, .27f, .51f, .85f};
    private final float density;
    private final Beam beam = new Beam();
    private boolean framePending;
    private final Runnable nextFrame = () -> {
        framePending = false;
        beam.invalidateSelf();
    };
    private final float[] x = new float[SAMPLES + 1], y = new float[SAMPLES + 1];
    private final float[] palette = PALETTES[0].clone(), from = PALETTES[0].clone();
    private final ContentObserver motionSetting = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { updatePlayback(); }
    };
    private ViewGroup overlayHost;
    private boolean attached, visible, reduced, active, tracking, moved;
    private float downX, downY, grab;
    private double time, offset = .18, shown = .18, target = -1, switched = -10, tapped = -10;
    private long lastFrame;
    private int paletteIndex;
    private boolean taskRunning;
    private double travelSeconds, speed = Double.NaN;

    void setTaskRunning(boolean running) {
        taskRunning = running;
    }

    BorderBeamCard(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        overlayHost = (ViewGroup) getParent();
        overlayHost.getOverlay().add(beam);
        getContext().getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, motionSetting);
        updatePlayback();
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(nextFrame);
        framePending = false;
        getContext().getContentResolver().unregisterContentObserver(motionSetting);
        overlayHost.getOverlay().remove(beam);
        overlayHost = null;
        tracking = false;
        target = -1;
        super.onDetachedFromWindow();
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        visible = isVisible;
        updatePlayback();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        updatePlayback();
    }

    private void updatePlayback() {
        if (!attached) return;
        reduced = Settings.Global.getFloat(getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        active = visible && hasWindowFocus() && getWindowVisibility() == View.VISIBLE;
        lastFrame = 0;
        if (!active) { tracking = false; target = -1; }
        beam.invalidateSelf();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed) {
            beam.resize(getWidth() / density, getHeight() / density);
            int pad = Math.round(32 * density);
            beam.setBounds(left - pad, top - pad, right + pad, bottom + pad);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Start a gesture only where no editor, button or other child accepted the down event.
        boolean childHandled = super.dispatchTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = !childHandled;
            moved = false;
            downX = event.getX() / density;
            downY = event.getY() / density;
        }
        if (!tracking) return childHandled;
        float px = event.getX() / density, py = event.getY() / density;
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            tracking = false;
            target = -1;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (Math.hypot(px - downX, py - downY) > 6) moved = true;
            if (moved && !reduced) {
                int best = 0;
                float distance = Float.MAX_VALUE;
                for (int i = 0; i < SAMPLES; i++) {
                    float dx = px - x[i], dy = py - y[i], d = dx * dx + dy * dy;
                    if (d < distance) { best = i; distance = d; }
                }
                target = (double) best / SAMPLES;
            }
        } else if (action == MotionEvent.ACTION_UP) {
            if (!moved) {
                System.arraycopy(palette, 0, from, 0, palette.length);
                paletteIndex = (paletteIndex + 1) % PALETTES.length;
                switched = tapped = time;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                beam.invalidateSelf();
            }
            tracking = false;
            target = -1;
        }
        return true;
    }

    private static double fract(double t) { return t - Math.floor(t); }
    private static float unit(double n) { return (float) Math.max(0, Math.min(1, n)); }
    private static int alpha(int rgb, float a) { return (rgb & 0xffffff) | (Math.round(255 * unit(a)) << 24); }

    private void advance() {
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 0 : (now - lastFrame) * 1e-9;
        double dt = lastFrame == 0 ? .016667 : Math.min(.05, Math.max(0, elapsed));
        lastFrame = now;
        if (!reduced) {
            time += elapsed;
            // Integrate the rate change; keep the palette and tap effects on the real clock.
            double targetSpeed = taskRunning ? 1 : 1.0 / 3;
            double difference = Double.isNaN(speed) ? 0 : speed - targetSpeed;
            double decay = Math.exp(-5 * elapsed);
            travelSeconds += targetSpeed * elapsed + difference * (1 - decay) / 5;
            speed = targetSpeed + difference * decay;
            double u = travelSeconds / PERIOD, auto = u + .022 * Math.sin(TAU * u * 2);
            if (target >= 0) {
                double delta = target - fract(shown);
                shown += (delta - Math.floor(delta + .5)) * (1 - Math.exp(-dt * 11));
                offset = shown - auto;
                grab += (1 - grab) * (1 - Math.exp(-dt * 10));
            } else {
                shown = auto + offset;
                grab -= grab * (1 - Math.exp(-dt * 5));
            }
        }
        float k = reduced ? 1 : unit((time - switched) / .6), e = k*k*(3-2*k);
        for (int i = 0; i < palette.length; i++)
            palette[i] = from[i] + (PALETTES[paletteIndex][i] - from[i])*e;
    }

    private int color(float u) {
        int band = u < .1f ? 0 : u < .27f ? 1 : u < .51f ? 2 : 3;
        int a = band * 3, b = a + 3;
        float mix = unit((u - COLOR_STOPS[band]) / (COLOR_STOPS[band + 1] - COLOR_STOPS[band]));
        return Color.rgb(Math.round(255*(palette[a] + (palette[b] - palette[a])*mix)),
                Math.round(255*(palette[a+1] + (palette[b+1] - palette[a+1])*mix)),
                Math.round(255*(palette[a+2] + (palette[b+2] - palette[a+2])*mix)));
    }

    // A mesh wraps a pre-blurred, white stroke profile around the actual rounded composer.
    // Vertex colors carry the comet's falloff along arc length on every Android API we support.
    private static final class Stroke {
        final Bitmap profile;
        final float width, extent, power, opacity;
        final boolean hot;
        final float[] vertices = new float[4*(SAMPLES+1)];
        final int[] colors = new int[2*(SAMPLES+1)];
        Stroke(float width, float blur, float opacity, float power, boolean hot) {
            this.width = width; this.opacity = opacity; this.power = power; this.hot = hot;
            extent = width/2 + 3*blur;
            int h = 128;
            int[] pixels = new int[h*2];
            for (int row = 0; row < h; row++) {
                double d = ((row+.5)/h*2-1)*extent;
                float a = 1;
                if (blur > 0) {
                    double sum = 0;
                    for (int j = 0; j < 16; j++) {
                        double z = (d - ((j+.5)/16-.5)*width) / blur;
                        sum += Math.exp(-.5*z*z);
                    }
                    a = (float) (sum * width/(16*blur*Math.sqrt(2*Math.PI)));
                }
                pixels[2*row] = pixels[2*row+1] = alpha(Color.WHITE, a);
            }
            profile = Bitmap.createBitmap(pixels, 2, h, Bitmap.Config.ARGB_8888);
        }
    }

    private final class Beam extends Drawable {
        final Stroke[] strokes = {new Stroke(12,26,.62f,1.2f,false), new Stroke(5,9,.85f,1.35f,false),
                new Stroke(18,20,.48f,1.12f,false), new Stroke(1.6f,0,1,1.9f,true),
                new Stroke(2.6f,2.2f,.8f,2.6f,true)};
        final Path outline = new Path();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Matrix scale = new Matrix();
        float width, height, radius;
        int glowHead, glowMid, glowTail;
        RadialGradient headLight, innerLight, ambientLight;

        void resize(float w, float h) {
            width = w; height = h;
            if (w <= 0 || h <= 0) return;
            radius = Math.min(DesignTokens.RADIUS_PANEL, Math.min(w,h)/2);
            outline.reset();
            outline.addRoundRect(0, 0, w, h, radius, radius, Path.Direction.CW);
            PathMeasure path = new PathMeasure(outline, true);
            float length = path.getLength(), start = w/2 - radius;
            float[] p = new float[2], tangent = new float[2];
            // addRoundRect(CW) starts at the top-left arc's top tangent.
            path.getPosTan(0, p, tangent);
            if (Math.abs(p[0]-radius)>.1 || Math.abs(p[1])>.1) {
                // Platform path implementations can choose a different first corner.
                float best = Float.MAX_VALUE;
                for (int i = 0; i < SAMPLES; i++) {
                    float distance = length*i/SAMPLES;
                    path.getPosTan(distance,p,null);
                    float score = (float) Math.hypot(p[0]-w/2,p[1]);
                    if (score < best) { best=score; start=distance; }
                }
            }
            for (int i=0;i<=SAMPLES;i++) {
                path.getPosTan((start + length*(i%SAMPLES)/SAMPLES) % length,p,tangent);
                x[i]=p[0]; y[i]=p[1];
                for (Stroke stroke : strokes) {
                    int j=2*i, back=2*(SAMPLES+1)+j;
                    // Both sides use the same distance so the stroke core stays on the border.
                    float spread = Math.min(stroke.extent, radius);
                    float nx=tangent[1]*spread, ny=-tangent[0]*spread;
                    stroke.vertices[j]=p[0]+nx; stroke.vertices[j+1]=p[1]+ny;
                    stroke.vertices[back]=p[0]-nx; stroke.vertices[back+1]=p[1]-ny;
                }
            }
        }

        private void glow(Canvas canvas, RadialGradient shader, float hx, float hy, float r, float gain) {
            scale.setScale(r,r); scale.postTranslate(hx,hy); shader.setLocalMatrix(scale);
            paint.setShader(shader); paint.setColor(alpha(Color.WHITE,gain));
            canvas.drawCircle(hx,hy,r,paint); paint.setShader(null);
        }

        @Override public void draw(Canvas canvas) {
            if (!active || !isVisible() || width <= 0 || height <= 0 || !isShown()) return;
            advance();
            double phase=fract(shown);
            float k=reduced?0:unit(1-(time-tapped)/.9), flare=k*k;
            float boost=1+.35f*grab+.9f*flare, breathe=(float)(.5+.5*Math.sin(TAU*travelSeconds/PERIOD+1));
            int i=(int)(phase*SAMPLES);
            float f=(float)(phase*SAMPLES-i), hx=x[i]+(x[i+1]-x[i])*f, hy=y[i]+(y[i+1]-y[i])*f;
            int head=color(0), mid=color(.10f), tail=color(1);
            if (head!=glowHead || mid!=glowMid || tail!=glowTail) {
                glowHead=head; glowMid=mid; glowTail=tail;
                headLight = new RadialGradient(0,0,1,new int[]{alpha(head,.95f),alpha(mid,.38f),alpha(mid,.1f),alpha(mid,0)},new float[]{0,.16f,.45f,1},Shader.TileMode.CLAMP);
                innerLight = new RadialGradient(0,0,1,new int[]{alpha(mid,.2f),alpha(tail,.07f),alpha(tail,0)},new float[]{0,.4f,1},Shader.TileMode.CLAMP);
                ambientLight = new RadialGradient(0,0,1,new int[]{alpha(mid,.115f),alpha(tail,.042f),alpha(tail,0)},new float[]{0,.45f,1},Shader.TileMode.CLAMP);
            }
            int saved=canvas.save();
            canvas.clipRect(getBounds());
            canvas.translate(getLeft(),getTop()); canvas.scale(density,density);
            paint.setStyle(Paint.Style.FILL);
            int outside=canvas.save(); canvas.clipOutPath(outline);
            glow(canvas,ambientLight,hx,hy,230,boost); canvas.restoreToCount(outside);
            int inside=canvas.save(); canvas.clipPath(outline);
            glow(canvas,innerLight,hx,hy,150,boost); canvas.restoreToCount(inside);
            for (int layer=0;layer<strokes.length;layer++) {
                Stroke stroke=strokes[layer];
                for (int n=0;n<=SAMPLES;n++) {
                    double pos=phase-(double)(n%SAMPLES)/SAMPLES;
                    float u=(float)(fract(pos)/.36), ghost=(float)(fract(pos+.59)/.20);
                    int c=0;
                    if (u<1) c=alpha(color(stroke.hot?u:.25f+.75f*u), (float)Math.pow(1-u,stroke.power)*stroke.opacity*boost);
                    else if (ghost<1) {
                        double g=Math.sin(Math.PI*ghost);
                        c=alpha(color(.25f+.75f*ghost),(float)(g*g)*(.2f+.1f*breathe)*stroke.opacity*boost);
                    }
                    stroke.colors[n]=stroke.colors[n+SAMPLES+1]=c;
                }
                int save=canvas.save();
                if (layer<2) canvas.clipOutPath(outline);
                if (layer==2) canvas.clipPath(outline);
                paint.setColor(Color.WHITE);
                canvas.drawBitmapMesh(stroke.profile,SAMPLES,1,stroke.vertices,0,stroke.colors,0,paint);
                canvas.restoreToCount(save);
            }
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1);
            paint.setColor(alpha(mid,.05f+.04f*breathe+.5f*flare)); canvas.drawPath(outline,paint);
            paint.setStyle(Paint.Style.FILL);
            glow(canvas,headLight,hx,hy,20+8*grab+14*flare,1);
            if(k>0) {
                float expansion=(1-k*k*k)*26, blur=2+8*(1-k*k*k);
                paint.setStyle(Paint.Style.STROKE);
                for (int j=4;j>=0;j--) {
                    paint.setStrokeWidth(2+j*blur*.75f);
                    paint.setColor(alpha(mid,(float)(.7*Math.pow(k,1.6))*(j==0?.36f:.09f)));
                    canvas.drawRoundRect(-expansion,-expansion,width+expansion,height+expansion,radius+expansion,radius+expansion,paint);
                }
            }
            canvas.restoreToCount(saved);
            if (!reduced && !framePending) {
                framePending = true;
                postOnAnimation(nextFrame);
            }
        }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
    }
}
