package fr.roaddeck.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** Paints the existing top mask. The mask retains its reveal action and touch bounds. */
final class NetworkSignalView extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float scale;
    private LinearGradient tint;
    private OverlayPalette palette;
    private NetworkSignal sample = NetworkSignal.unavailable();

    NetworkSignalView(Context context) {
        this(context, OverlayPalette.read(context));
    }

    NetworkSignalView(Context context, OverlayPalette initial) {
        super(context);
        palette = initial;
        scale = getResources().getDisplayMetrics().density;
        ink.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ink.setStrokeCap(Paint.Cap.ROUND);
    }

    NetworkSignal sample() { return sample; }

    void show(NetworkSignal next) {
        if (sample.level == next.level && sample.label.equals(next.label)) return;
        sample = next;label=concise(next);
        invalidate();
    }

    private PlaybackSpectrum output;
    private final float[] values=new float[PlaybackSpectrum.BANDS],smooth=new float[PlaybackSpectrum.BANDS];
    private long lastFrame;
    private String label="Réseau";
    private final Runnable playbackCheck=new Runnable(){
        @Override public void run(){
            if(!isAttachedToWindow())return;
            boolean live=PlaybackSpectrum.playing()&&isShown()&&getWindowVisibility()==VISIBLE;
            if(live&&PlaybackSpectrum.enabled(getContext())){
                if(output==null)output=new PlaybackSpectrum(getContext());
            }else stopCapture();
            if(live)postInvalidateOnAnimation();
            postDelayed(this,450);
        }
    };
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        lastFrame=0;post(playbackCheck);
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(playbackCheck);stopCapture();
        super.onDetachedFromWindow();
    }
    private void stopCapture(){if(output!=null){output.close();output=null;}}

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        refreshTint(width);
    }
    void applyPalette(OverlayPalette next) {
        palette = next;
        refreshTint(getWidth());
        invalidate();
    }
    private void refreshTint(int width) {
        if (width > 0) tint = new LinearGradient(.28f*width, 0, .72f*width, 0,
                palette.spectrum, null, Shader.TileMode.CLAMP);
    }

    private static String concise(NetworkSignal sample){
        if("unknown".equals(sample.type))return "Réseau ?";
        if("offline".equals(sample.type))return "Hors ligne";
        String[] parts=sample.label.split("   ·   ");
        String level=(parts.length>1&&sample.level>=0)?parts[1]:parts[0];
        return sample.validated?level:level+" !";
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w=getWidth(), h=getHeight();
        if(h<2||w<32*scale)return;
        long now=android.os.SystemClock.elapsedRealtime();
        boolean playing=PlaybackSpectrum.playing();
        boolean real=playing&&output!=null&&output.latest(values);
        drawStrip(canvas,w,h,now,playing,real);
    }
    void drawStrip(Canvas canvas,float w,float h,long now,boolean playing,boolean real){
        float unit=Math.min(scale,h/18f), center=h*.5f;
        float size=Math.max(1f,Math.min(12f*unit,h*.61f));
        ink.setTextSize(size);
        boolean warn="offline".equals(sample.type)||!sample.validated||(sample.level>=0&&sample.level<=25);
        float width=ink.measureText(label);
        boolean text=w>=310*unit;
        float left=w-10*unit-(text?width:0)-1.65f*size;
        float radius=Math.min(Math.min(.233f*w,278*unit),left-w/2-12*unit);
        if(radius>20*unit){
            float pitch=radius/values.length;
            float dt=lastFrame==0?32f:Math.max(1f,Math.min(85f,now-lastFrame));
            lastFrame=now;
            float attack=1-(float)Math.exp(-dt/45f),release=1-(float)Math.exp(-dt/165f);
            boolean settling=false;
            ink.setShader(tint);ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(Math.max(1,Math.min(3.2f*unit,pitch*.58f)));
            double t=now*.001;
            for(int i=0;i<values.length;i++){
                float envelope=1f-.62f*i/values.length;
                // When no bins are available, use an ambient playing/paused indicator only.
                float target=!playing?0:real?values[i]:(float)(.37+.20*Math.sin(t*4.6-.41*i)+.14*Math.sin(t*6.8+.65*i));
                smooth[i]+=(target-smooth[i])*(target>smooth[i]?attack:release);
                if(smooth[i]>.014f)settling=true;
                float level=Math.max(0,Math.min(1,smooth[i]))*envelope;
                ink.setAlpha(Math.min(255,(int)(76+level*370)));
                float half=Math.max(.2f,(h*.42f-ink.getStrokeWidth()/2)*level);
                float x=(i+.5f)*pitch;
                canvas.drawLine(w/2+x,center-half,w/2+x,center+half,ink);
                canvas.drawLine(w/2-x,center-half,w/2-x,center+half,ink);
            }
            ink.setShader(null);ink.setAlpha(255);
            if((settling||playing)&&isAttachedToWindow())postInvalidateOnAnimation();
        }
        icon(canvas,left+.55f*size,center,size,warn?0xffffba85:palette.network);
        if(text){
            ink.setStyle(Paint.Style.FILL);ink.setColor(warn?0xffefb892:palette.networkText);
            canvas.drawText(label,w-10*unit-width,center-.5f*(ink.ascent()+ink.descent()),ink);
        }
        // The API 29 software rasterizer can round antialiased gradient-edge alpha
        // down by one. Seal those pixels against the opaque background as well.
        canvas.drawColor(palette.background,android.graphics.PorterDuff.Mode.DST_OVER);
    }

    private void icon(Canvas canvas, float x, float y, float s, int color) {
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(s * .12f);
        if ("wifi".equals(sample.type)) {
            y += s * .36f;
            for (float r = .38f * s; r < .83f * s; r += .34f * s) {
                canvas.drawArc(x - r, y - r, x + r, y + r, 224, 92, false, ink);
            }
            ink.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y, .115f * s, ink);
        } else if ("mobile".equals(sample.type) && sample.level >= 0) {
            ink.setStrokeWidth(s * .16f);
            for (int i = 0; i < 4; i++) {
                ink.setColor(i * 25 < sample.level ? color : palette.emptyColumn);
                float column = x + (i - 1.5f) * .265f * s;
                canvas.drawLine(column, y + s * .34f, column, y + s * (.26f - .21f * i), ink);
            }
        } else {
            canvas.drawCircle(x, y, s * .4f, ink);
            if ("offline".equals(sample.type)) {
                float d = s * .28f;
                canvas.drawLine(x - d, y + d, x + d, y - d, ink);
            }
        }
    }
}
