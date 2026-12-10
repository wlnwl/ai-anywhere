package local.ai.anywhere;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.view.animation.Transformation;
import android.widget.Button;
import android.widget.EditText;

/** Paper plane motion from Stringers' Send Micro Flight, driven by the actual message lifecycle. */
final class SendFlightButton extends Button {
    private static final PathInterpolator FLIGHT = new PathInterpolator(.32f,.04f,.24f,1);
    private static final PathInterpolator OUT = new PathInterpolator(0,0,.58f,1);
    private static final int SKY = 0xff8fa9ff, GREEN = 0xff34d399;
    private static final float[] STARS = trail();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint ghostPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path plane = new Path(), mark = new Path(), ticks = new Path(), partial = new Path();
    private final PathMeasure checkMeasure = new PathMeasure();
    private final float density;
    private final Flight flight = new Flight();
    private final Spring charge = new Spring(0), ready = new Spring(1), sent = new Spring(0);
    private final int[] rootXY = new int[2], buttonXY = new int[2];
    private final RadialGradient glow = new RadialGradient(0,0,17,
            new int[]{0xd92e5bff,0x612e5bff,0x002e5bff},new float[]{0,.45f,1},Shader.TileMode.CLAMP);
    private final LinearGradient litFill = new LinearGradient(-18,-18,18,18,0xff3a6bff,0xff5747f5,Shader.TileMode.CLAMP);
    private final Runnable frame = () -> { invalidate(); flight.invalidateSelf(); };
    private final Runnable abandonPress = this::cancelPress;
    private ViewGroup overlay;
    private boolean tracking, retry, docked, reduced, checkStarted;
    private float downX, downY, lightFrom, lightTo, ghostX, ghostY, ghostWidth, firstTick, secondTick;
    private int ink = Color.WHITE, idlePlate = 0xff222838;
    private long lightAt, launch, acknowledged, arrival;
    private String key = "", ghost = "";
    private EditText editor;

    SendFlightButton(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        plane.moveTo(21.7f,2.3f); plane.lineTo(2.6f,9.5f); plane.lineTo(9.6f,12.4f); plane.close();
        plane.moveTo(21.7f,2.3f); plane.lineTo(11.6f,14.4f); plane.lineTo(14.5f,21.4f); plane.close();
        mark.moveTo(-4.8f,.6f); mark.lineTo(-1.4f,4); mark.lineTo(4.9f,-3.7f);
        ticks.moveTo(0,4.125f); ticks.lineTo(3.25f,7.5f); ticks.lineTo(8.84f,.375f);
        ticks.moveTo(4.94f,5.55f); ticks.lineTo(7.41f,7.5f); ticks.lineTo(13,.375f);
        checkMeasure.setPath(ticks,false); firstTick=checkMeasure.getLength();
        checkMeasure.nextContour(); secondTick=checkMeasure.getLength();
        setStateListAnimator(null);
    }

    private static long now() { return SystemClock.uptimeMillis(); }
    private static float clamp(float v) { return Math.max(0,Math.min(1,v)); }
    private static int opacity(int c, float a) { return (c & 0xffffff) | (Math.round(255*clamp(a)) << 24); }
    private boolean reduceMotion() {
        return Settings.Global.getFloat(getContext().getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;
    }
    private float light(long at) { return lightFrom + (lightTo-lightFrom)*OUT.getInterpolation(clamp((at-lightAt)/240f)); }
    void appearance(AppPalette palette, boolean enabled, boolean retryMode) {
        retry=retryMode; ink=enabled?Color.WHITE:palette.tertiary; idlePlate=palette.panelSurface;
        float target=enabled?1:0;
        if (target!=lightTo) {
            long t=now(); lightFrom=reduceMotion()?target:light(t); lightTo=target; lightAt=t;
        }
        invalidate();
    }
    private void schedule() { removeCallbacks(frame); postOnAnimation(frame); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || retry) return super.onTouchEvent(event);
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracking=true; downX=event.getRawX(); downY=event.getRawY();
                getParent().requestDisallowInterceptTouchEvent(true);
                charge.to(1,.22,.7,now()); postDelayed(abandonPress,6000);
                setPressed(true); invalidate(); return true;
            case MotionEvent.ACTION_MOVE:
                if (tracking) {
                    float distance=(float)Math.hypot(event.getRawX()-downX,event.getRawY()-downY)/density;
                    charge.to(1+.9*Math.min(distance/70,1),.22,.7,now()); invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                boolean release=tracking;
                cancelPress();
                if (release && isEnabled()) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); performClick(); }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL: cancelPress(); return true;
            default: return tracking;
        }
    }
    private void cancelPress() {
        tracking=false; setPressed(false); removeCallbacks(abandonPress);
        if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
        charge.to(0,.3,.55,now()); invalidate();
    }
    @Override public void setEnabled(boolean enabled) {
        if (!enabled && tracking) cancelPress();
        super.setEnabled(enabled);
    }

    void begin(String id, EditText field, String preview) {
        if (id==null || id.isEmpty() || !isAttachedToWindow()) return;
        clear(); key=id; editor=field; launch=now(); reduced=reduceMotion(); docked=false;
        ready.snap(reduced?1:0); sent.snap(0); charge.to(0,.3,.55,launch);
        attachOverlay();
        if (overlay!=null) {
            if (!reduced && field!=null && preview!=null) {
                field.getLocationInWindow(buttonXY); overlay.getLocationInWindow(rootXY);
                ghostX=buttonXY[0]-rootXY[0]+field.getCompoundPaddingLeft();
                ghostY=buttonXY[1]-rootXY[1]+field.getBaseline();
                ghostWidth=field.getWidth()-field.getCompoundPaddingLeft()-field.getCompoundPaddingRight();
                ghostPaint.set(field.getPaint()); ghostPaint.setColor(field.getCurrentTextColor());
                ghost=TextUtils.ellipsize(preview.replace('\n',' '),ghostPaint,Math.max(0,ghostWidth),TextUtils.TruncateAt.END).toString();
            }
        }
        invalidate();
    }
    void confirm(String id) {
        if (key.isEmpty() || !key.equals(id) || acknowledged!=0) return;
        acknowledged=now();
        if (docked) { ready.snap(0); docked=false; attachOverlay(); }
        invalidate(); flight.invalidateSelf();
    }
    private void attachOverlay() {
        if (overlay==null && getRootView() instanceof ViewGroup) {
            overlay=(ViewGroup)getRootView();
            overlay.getOverlay().add(flight);
            flight.setBounds(0,0,overlay.getWidth(),overlay.getHeight());
        }
    }
    void reject(String id) { if (!key.isEmpty() && key.equals(id)) clear(); }
    void clear() {
        releaseOverlay(); launch=acknowledged=arrival=0; key=""; ghost=""; editor=null;
        docked=false; checkStarted=false; sent.snap(0); ready.snap(1); invalidate();
    }
    private void releaseOverlay() {
        if (overlay!=null) { overlay.getOverlay().remove(flight); overlay=null; }
    }
    @Override protected void onDetachedFromWindow() {
        cancelPress(); clear(); removeCallbacks(frame); super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        long t=now();
        if (retry && (launch==0 || isEnabled() && acknowledged==0)) {
            if (launch!=0 && !docked) {
                docked=true; ready.snap(1); releaseOverlay(); editor=null; ghost="";
            }
            super.onDraw(canvas);
            return;
        }
        float c=reduceMotion()?0:charge.at(t);
        long checkAt=reduced?acknowledged:Math.max(launch+320,acknowledged);
        if (acknowledged!=0 && !checkStarted && t>=checkAt) {
            checkStarted=true;
            if (reduced) { ready.snap(0); sent.snap(1); }
            else sent.to(1,.34,.56,t);
        }
        long dockAt=Math.max(launch+3280,acknowledged+2600);
        if (launch!=0 && t>=dockAt && !docked) {
            docked=true;
            if (reduced) { sent.snap(0); ready.snap(1); }
            else { sent.to(0,.4,.64,t); ready.to(1,.4,.64,t); }
        }
        float r=ready.at(t), success=sent.at(t), lit=light(t);
        int save=canvas.save(); canvas.translate(getWidth()/2f,getHeight()/2f); canvas.scale(density,density);
        float radius=Math.min(getWidth(),getHeight())/(2*density)-.6f;
        paint.setStyle(Paint.Style.FILL); paint.setColor(idlePlate);
        canvas.drawCircle(0,0,radius*(1-.06f*c),paint);
        paint.setShader(litFill); paint.setColor(opacity(Color.WHITE,lit));
        canvas.drawCircle(0,0,radius*(1-.06f*c),paint); paint.setShader(null);
        if (success>.001f) {
            paint.setColor(opacity(GREEN,.16f*success)); canvas.drawCircle(0,0,radius,paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(.75f); paint.setColor(opacity(GREEN,.55f*success));
            canvas.drawCircle(0,0,radius,paint);
        }
        if(r>.001f) {
            int rest=canvas.save(); canvas.translate(-11+(-1-3.4f*c+11)*r,11+(1+3.4f*c-11)*r);
            float scale=Math.max(.01f,.4f+(1-.1f*c-.4f)*r); canvas.scale(scale,scale); canvas.rotate(-18+(-4*c+18)*r);
            plane(canvas,ink,clamp(r)); canvas.restoreToCount(rest);
        }
        if (success>.001f) {
            float scale=Math.max(.01f,.2f+.8f*success);
            canvas.scale(scale,scale); canvas.rotate(-30*(1-success));
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2.3f);
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(opacity(GREEN,success)); canvas.drawPath(mark,paint);
        }
        canvas.restoreToCount(save);
        if (launch!=0 && docked && t>dockAt+1100) {
            releaseOverlay(); editor=null; ghost="";
            if(acknowledged!=0) clear();
        } else if (launch!=0 || charge.moving(t) || t<lightAt+240) schedule();
    }

    private void plane(Canvas canvas,int color,float a) {
        paint.setStyle(Paint.Style.FILL_AND_STROKE); paint.setStrokeWidth(1.1f);
        paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(opacity(color,a));
        canvas.scale(17f/24,17f/24); canvas.translate(-12,-12); canvas.drawPath(plane,paint);
    }
    private final class Flight extends Drawable {
        @Override public void draw(Canvas canvas) {
            if (overlay==null || launch==0) return;
            long age=now()-launch;
            int save=canvas.save(); overlay.getLocationInWindow(rootXY); getLocationInWindow(buttonXY);
            float x=buttonXY[0]-rootXY[0]+getWidth()/2f, y=buttonXY[1]-rootXY[1]+getHeight()/2f;
            if (!reduced && age<200 && editor!=null && editor.length()==0 && !ghost.isEmpty()) {
                float p=OUT.getInterpolation(clamp(age/200f)); ghostPaint.setAlpha(Math.round(255*(1-p)));
                canvas.drawText(ghost,ghostX,ghostY-20*density*p,ghostPaint);
            }
            canvas.translate(x,y); canvas.scale(density,density);
            // A right-aligned phone composer has little space on its outer side.
            float direction=x+69*density<=overlay.getWidth()?1:-1;
            if (!reduced && age<720) drawFlight(canvas,FLIGHT.getInterpolation(clamp(age/720f)),direction);
            if (acknowledged!=0 && !docked) {
                long elapsed=now()-Math.max(launch+680,acknowledged);
                if(elapsed>=0) drawTicks(canvas,reduced?1:OUT.getInterpolation(clamp(elapsed/340f)));
            }
            canvas.restoreToCount(save);
        }
        private void drawTicks(Canvas canvas,float p) {
            float end=(firstTick+secondTick)*p;
            partial.reset(); checkMeasure.setPath(ticks,false);
            checkMeasure.getSegment(0,Math.min(firstTick,end),partial,true);
            if(end>firstTick) { checkMeasure.nextContour(); checkMeasure.getSegment(0,end-firstTick,partial,true); }
            canvas.translate(-7,-Math.min(getHeight()/density,44)/2-10);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(1.5f); paint.setColor(SKY); canvas.drawPath(partial,paint);
        }
        private void drawFlight(Canvas canvas,float p,float direction) {
            if (p<=.001f) return;
            float radius=18*(1+.85f*p);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1); paint.setColor(opacity(SKY,(1-p)*.55f));
            canvas.drawCircle(0,0,radius,paint);
            float alpha=Math.min(1,(1-p)*2.4f)*.75f;
            paint.setColor(opacity(SKY,alpha)); paint.setStrokeWidth(1.5f); paint.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<STARS.length;i+=5) {
                if(STARS[i]<p-.46f || STARS[i]>p-.07f) continue;
                float dx=direction*STARS[i+3]*.75f,dy=STARS[i+4]*.75f;
                float x=direction*STARS[i+1],y=STARS[i+2];
                canvas.drawLine(x-dx,y-dy,x+dx,y+dy,paint);
            }
            float a=2*(1-p)*p,b=p*p;
            canvas.translate(direction*(40*a+52*b),-46*a-158*b);
            float lift=1+.2f*(float)Math.sin(p*Math.PI)-.38f*p; canvas.scale(lift,lift);
            float fade=p<.6f?1:clamp(1-(p-.6f)/.4f);
            paint.setStyle(Paint.Style.FILL); paint.setShader(glow); paint.setColor(opacity(Color.WHITE,fade));
            canvas.drawCircle(0,0,17,paint); paint.setShader(null);
            float turn=(float)Math.toDegrees(Math.atan2(-92*(1-p)-224*p,direction*(80*(1-p)+24*p)))+45;
            canvas.rotate(turn); canvas.translate(-1,1); plane(canvas,Color.WHITE,fade);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity(){ return PixelFormat.TRANSLUCENT; }
    }

    void arrive(String id,View bubble) {
        if (id==null || !id.equals(key) || launch==0 || reduced) return;
        long t=now();
        if (arrival==0) arrival=Math.max(launch+70,t);
        long age=t-arrival;
        if (age>830) return;
        Animation animation=new Animation() {
            @Override protected void applyTransformation(float progress,Transformation transformation) {
                float value=Spring.response(progress*.83,.44,.7);
                float scale=Math.max(.01f,.55f+.45f*value);
                transformation.setAlpha(clamp(value));
                transformation.getMatrix().setScale(scale,scale,bubble.getWidth(),bubble.getHeight());
                transformation.getMatrix().postTranslate(0,(1-value)*26*density);
            }
        };
        animation.setDuration(830); animation.setInterpolator(new LinearInterpolator());
        bubble.startAnimation(animation);
        animation.setStartTime(AnimationUtils.currentAnimationTimeMillis()-age);
    }

    private static float[] trail() {
        float[] distance=new float[401], xs=new float[401],ys=new float[401];
        for(int i=1;i<=400;i++) {
            float p=i/400f,a=2*(1-p)*p,b=p*p;
            xs[i]=40*a+52*b; ys[i]=-46*a-158*b;
            distance[i]=distance[i-1]+(float)Math.hypot(xs[i]-xs[i-1],ys[i]-ys[i-1]);
        }
        int count=(int)Math.ceil((distance[400]-.75)/6.5);
        float[] result=new float[count*5]; int i=0;
        for(int dot=0;dot<count;dot++){
            float s=.75f+6.5f*dot;
            while(i<400 && distance[i]<s)i++;
            float p=i/400f,dx=80*(1-p)+24*p,dy=-92*(1-p)-224*p;
            float length=(float)Math.hypot(dx,dy); int at=dot*5;
            result[at]=s/distance[400];result[at+1]=xs[i];result[at+2]=ys[i];result[at+3]=dx/length;result[at+4]=dy/length;
        }
        return result;
    }
    /** Analytic damped oscillator; retargeting a drag preserves its instantaneous velocity. */
    private static final class Spring {
        double start,target,velocity,omega=1,zeta=.7;
        long since;
        Spring(double initial) { snap(initial); }
        void snap(double v) { start=target=v;velocity=0;since=now(); }
        double sample(long t,boolean speed) {
            double age=Math.max(0,t-since)/1000.0,a=zeta*omega,b=omega*Math.sqrt(1-zeta*zeta);
            double d=start-target,k=(velocity+a*d)/b,cos=Math.cos(b*age),sin=Math.sin(b*age),exp=Math.exp(-a*age);
            return speed?exp*((k*b-a*d)*cos+(-d*b-a*k)*sin):target+exp*(d*cos+k*sin);
        }
        float at(long t) { return (float)sample(t,false); }
        boolean moving(long t) { return Math.abs(sample(t,false)-target)>.0005 || Math.abs(sample(t,true))>.005; }
        void to(double v,double response,double damping,long t) {
            double current=sample(t,false),speed=sample(t,true);
            start=current;target=v;velocity=speed;omega=2*Math.PI/response;zeta=damping;since=t;
        }
        static float response(double t,double response,double damping) {
            double omega=2*Math.PI/response,b=omega*Math.sqrt(1-damping*damping);
            return (float)(1-Math.exp(-damping*omega*t)*(Math.cos(b*t)+damping*omega/b*Math.sin(b*t)));
        }
    }
}
