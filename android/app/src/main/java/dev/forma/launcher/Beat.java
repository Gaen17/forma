package dev.forma.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

import java.util.Arrays;
import java.util.List;

/**
 * The music drawings, made by the graphics chip on a surface of their own behind the see-through page: a drawing inside
 * the page makes Android compose the whole page again. The formulas are those of LOOKS in index.html, so whoever draws
 * looks the same. It only exists while there is sound to follow; the page draws every other moment.
 */
@SuppressLint("ViewConstructor")
final class Beat extends SurfaceView implements SurfaceHolder.Callback {
    /** What the page has to know. Called on the main thread. */
    interface Page {
        void drawing(boolean here);
    }

    private static final List<String> LOOKS = Arrays.asList("bars", "wave", "pulse", "vinyl", "tape", "rain", "cover");
    /** Rows of dots wanted, and the rows each drawing was measured in. */
    private static final int[][] ROWS = {{16, 16}, {19, 19}, {19, 12}, {23, 13}, {21, 13}, {18, 18}, {28, 28}};
    private static final int FRAME = 33, SILENT = 700, PICTURE = 72;
    private static final String VERTEX = "#version 300 es\nin vec2 at;void main(){gl_Position=vec4(at,0.,1.);}";
    private static final String FRAGMENT = "#version 300 es\nprecision highp float;out vec4 ink;\n"
            + "uniform vec2 area,start,cells,dots;uniform float step,q,t,e,rows;uniform int look;uniform vec3 color,song;uniform float level[16],drop[73];uniform sampler2D cover;\n"
            + "const float PI=3.14159265;\n"
            + "float one(float v){return clamp(v,0.,1.);}\n"
            + "float b(float p){float i=one(p)*15.;int k=int(i);return mix(level[k],level[min(k+1,15)],i-float(k));}\n"
            + "float line(float x,float c,float r){float p=one(x/max(1.,c-1.)),w=p*PI*2.;return (r-1.)/2.+(r-2.)*.6*e*(sin(w*2.2+t*4.2)*b(.08)*.45+sin(w*4.7-t*6.1)*b(.38)*.42+sin(w*8.3+t*8.7)*b(.75)*.34)*pow(max(0.,sin(PI*p)),.8);}\n"
            + "float strength(float x,float y,float c,float r){\n"
            + " if(look==0){float n=max(1.,floor((c+1.)/3.)),i=floor((x+.01)/3.);if(x-i*3.>1.5||i>=n)return -1.;return one(1.+(r-1.)*min(1.,b(i/max(1.,n-1.))*1.15)*e-(r-1.-y));}\n"
            + " if(look==1){float a=line(x-.5,c,r),m=line(x,c,r),z=line(x+.5,c,r);return one(1.1-max(max(min(a,min(m,z))-y,y-max(a,max(m,z))),0.));}\n"
            + " if(look==2){float d=length(vec2(x-(c-1.)/2.,y-(r-1.)/2.)),far=d/(c*.56),s=max(0.,sin(d*1.05-t*4.6));return one(max(1.-d*(.75-b(0.)*.4*e),s*s*e*(1.-far)*(.35+b(far)*1.1)));}\n"
            + " if(look==3){float u=x-(c-1.)/2.,v=y-(r-1.)/2.,d=length(vec2(u,v)),R=min(c,r)/2.;if(d>R)return -1.;if(d<R*.09)return 0.;if(d<R*.36)return 1.;return one(.08+.6*pow(abs(cos(atan(v,u)-t*2.2)),7.)+b((d/R-.36)/.64)*.5*e);}\n"
            + " if(look==4){float W=min(c,21.),u=x-(c-1.)/2.,v=y-(r-1.)/2.,a=floor(W/2.);if(abs(u)>a+.1||abs(v)>5.1)return -1.;if(abs(u)>a-.6||abs(v)>4.4)return .95;\n"
            + "  float reel=a*.48,p=abs(u)-reel,d=length(vec2(p,v+.5));if(d<2.7)return d<.6?0.:cos(3.*(atan(v+.5,u-sign(u)*reel)-t*2.4))>.1?1.:.22;return v>3.2&&abs(u)<a*.72?.12+.88*b((u/(a*.72)+1.)/2.)*e:.04;}\n"
            + " if(look==5){float h=drop[int(x+.5)],p=fract(t*(.45+h*.5)+h*3.-y/r+4.);return one((1.-p*1.7)*e*(.3+b(h)*1.2));}\n"
            + " float n=min(c,r),u=(x-(c-n)/2.+.5)/n,v=(y-(r-n)/2.+.5)/n;if(u<0.||u>1.||v<0.||v>1.)return -1.;float d=length(vec2(u-.5,v-.5))*1.4;return one(.25+.7*abs(sin(d*song.x+song.y*u*3.)*cos(v*song.z))*(.5+b(d)*e));\n"
            + "}\n"
            + "void main(){vec2 p=vec2(gl_FragCoord.x,area.y-gl_FragCoord.y);ink=vec4(0.);\n"
            + " if(look==7){float side=min(area.x,area.y),cell=side/rows;vec2 s=(p-(area-side)/2.)/cell;if(min(s.x,s.y)<0.||max(s.x,s.y)>=rows)return;vec2 at=floor(s);\n"
            + "  vec3 own=texelFetch(cover,ivec2((at+.5)/rows*72.),0).rgb;float light=sqrt(dot(own,vec3(.3,.59,.11))),far=length(p-area/2.)/(side/2.*1.42);\n"
            + "  float a=one((.37+.13*light-length(s-at-.5))*cell+.5)*(1.-.62*e*(1.-min(1.,b(far)*1.35)));ink=vec4(own*a,a);return;}\n"
            + " vec2 at=floor((p-start)/step+.5);if(min(at.x,at.y)<0.||at.x>=dots.x||at.y>=dots.y)return;\n"
            + " float v=strength(at.x*q,at.y*q,cells.x,cells.y);if(v<0.)return;float a=one(step*(.3+.13*v)-length(p-start-at*step)+.5)*(.18+.82*v);ink=vec4(color*a,a);}";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Page page;
    // Main thread
    private boolean placed, wanted;
    private String place = "";
    private final Runnable leave = () -> setVisibility(GONE);
    // Shared with the drawing thread
    private final float[] heard = new float[16];
    private volatile long heardAt;
    private volatile int look;
    private volatile float density = 1, rows = PICTURE;
    private volatile float[] color = {1, 1, 1}, song = {0, 0, 0};
    private volatile Bitmap cover;
    // The drawing thread, one for each time the surface exists
    private HandlerThread thread;
    private Handler pen;
    private Drawing drawing;
    private float time = 2;

    Beat(Context context, Page page) {
        super(context);
        this.page = page;
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        getHolder().addCallback(this);
        setVisibility(GONE);
    }

    /** Where the page leaves room for the drawing, in pixels, or no width to take the place back. */
    void place(int x, int y, int w, int h, String name, int rgb, float a, float b, float c, float scale, Bitmap picture) {
        placed = w > 0 && h > 0 && LOOKS.contains(name);
        if (!placed) {
            stop();
            return;
        }
        String now = x + " " + y + " " + w + " " + h;
        if (!now.equals(place)) {
            FrameLayout.LayoutParams spot = new FrameLayout.LayoutParams(w, h);
            spot.setMargins(x, y, 0, 0);
            setLayoutParams(spot);
            place = now;
        }
        density = scale;
        rows = Math.min(PICTURE, Math.max(24, Math.round(Math.min(w, h) / scale / 2.2f)));
        color = new float[]{(rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f};
        song = new float[]{a, b, c};
        cover = picture;
        look = name.equals("cover") && picture != null ? 7 : LOOKS.indexOf(name);
    }

    boolean placed() {
        return placed;
    }

    /** Sixteen levels of what the phone plays, not all silent. */
    void hear(float[] levels) {
        synchronized (heard) {
            // Rise at once, fall gently, like a meter.
            for (int i = 0; i < heard.length; i++) heard[i] = Math.max(levels[i], heard[i] * .72f);
        }
        heardAt = SystemClock.uptimeMillis();
        if (wanted) return;
        wanted = true;
        main.removeCallbacks(leave);
        setVisibility(VISIBLE);
        if (drawing != null) pen.post(drawing); // still there from a moment ago
    }

    /** The page draws again. */
    private void stop() {
        wanted = false;
        main.removeCallbacks(leave);
        setVisibility(GONE);
    }

    /** The sound ended and the drawing came to rest: the page puts its own on top before this one goes. */
    private void rest() {
        if (!wanted) return;
        wanted = false;
        page.drawing(false);
        main.postDelayed(leave, 150);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        thread = new HandlerThread("Beat");
        thread.start();
        pen = new Handler(thread.getLooper());
        drawing = new Drawing(holder, pen);
        pen.post(drawing);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        pen.post(drawing.ink::close); // it has to let go of the surface before this returns
        thread.quitSafely();
        try {
            thread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread = null;
        pen = null;
        drawing = null;
    }

    private final class Drawing implements Runnable {
        private final SurfaceHolder holder;
        private final Handler pen;
        private final Ink ink = new Ink();
        private final float[] level = new float[16];
        private float energy;
        private long last;
        private Bitmap shown;
        private boolean open, told;
        private int areaAt, startAt, cellsAt, dotsAt, stepAt, qAt, tAt, eAt, rowsAt, lookAt, colorAt, songAt, levelAt;

        Drawing(SurfaceHolder holder, Handler pen) {
            this.holder = holder;
            this.pen = pen;
        }

        @Override
        public void run() {
            pen.removeCallbacks(this); // one round at a time
            try {
                if (!open) open();
                draw();
            } catch (RuntimeException e) {
                Log.w("Forma", "Cannot draw music", e);
                main.post(() -> {
                    if (drawing != this) return; // it only lost a surface that was going away
                    placed = false; // the page goes on by itself
                    page.drawing(false);
                    stop();
                });
            }
        }

        private void open() {
            ink.open(holder.getSurface(), true, false, VERTEX, FRAGMENT);
            areaAt = ink.uniform("area");
            startAt = ink.uniform("start");
            cellsAt = ink.uniform("cells");
            dotsAt = ink.uniform("dots");
            stepAt = ink.uniform("step");
            qAt = ink.uniform("q");
            tAt = ink.uniform("t");
            eAt = ink.uniform("e");
            rowsAt = ink.uniform("rows");
            lookAt = ink.uniform("look");
            colorAt = ink.uniform("color");
            songAt = ink.uniform("song");
            levelAt = ink.uniform("level");
            // Each column of rain has its own character. The chip's sine is too rough to work it out the same as the page.
            float[] drops = new float[73];
            for (int i = 0; i < drops.length; i++) drops[i] = (float) (Math.abs(Math.sin(i * 91.7) * 437.5) % 1);
            GLES20.glUniform1fv(ink.uniform("drop"), drops.length, drops, 0);
            int[] texture = new int[1];
            GLES20.glGenTextures(1, texture, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0]);
            for (int side : new int[]{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER}) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, side, GLES20.GL_NEAREST);
            open = true;
        }

        private void draw() {
            long now = SystemClock.uptimeMillis(), passed = last == 0 ? FRAME : now - last;
            last = now;
            boolean sound = now - heardAt < SILENT;
            energy += ((sound ? 1 : 0) - energy) * Math.min(1, passed / 180f);
            time += Math.min(passed, 80) / 1000f * energy;
            synchronized (heard) {
                for (int i = 0; i < level.length; i++) level[i] += (heard[i] - level[i]) * .6f; // smooth between two hearings
            }
            Bitmap picture = cover;
            if (picture != null && picture != shown) GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0);
            shown = picture;

            int[] size = ink.size();
            int kind = look, base = Math.min(kind, 6);
            float w = size[0] / density, h = size[1] / density, step = Math.max(h / ROWS[base][0], w / 72), q = ROWS[base][1] / (float) ROWS[base][0];
            float down = Math.max(1, (float) Math.floor(h / step)), across = Math.max(1, (float) Math.floor(w / step));
            GLES20.glViewport(0, 0, size[0], size[1]);
            GLES20.glUniform2f(areaAt, size[0], size[1]);
            GLES20.glUniform2f(startAt, (w - (across - 1) * step) / 2 * density, (h - (down - 1) * step) / 2 * density);
            GLES20.glUniform2f(cellsAt, (across - 1) * q + 1, (down - 1) * q + 1);
            GLES20.glUniform2f(dotsAt, across, down);
            GLES20.glUniform1f(stepAt, step * density);
            GLES20.glUniform1f(qAt, q);
            GLES20.glUniform1f(tAt, time);
            GLES20.glUniform1f(eAt, energy);
            GLES20.glUniform1f(rowsAt, rows);
            GLES20.glUniform1i(lookAt, kind);
            GLES20.glUniform3fv(colorAt, 1, color, 0);
            GLES20.glUniform3fv(songAt, 1, song, 0);
            GLES20.glUniform1fv(levelAt, level.length, level, 0);
            ink.fill();
            Ink.check(ink.show(), "frame");
            if (!told) main.post(() -> {
                if (wanted && drawing == this) page.drawing(true);
            });
            told = true;
            if (!sound && energy < .01f) {
                told = false;
                last = 0;
                main.post(() -> {
                    if (drawing == this) rest();
                });
            } else pen.postDelayed(this, Math.max(1, FRAME - (SystemClock.uptimeMillis() - now)));
        }
    }
}
