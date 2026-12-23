package com.factorynative;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES30;
import android.opengl.GLUtils;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Draws the GPU test's scene (BenchScene) in OpenGL ES 3.0: the game's pictures as textures, a moment's sprites as one
 * instance buffer, drawn into a buffer of the screen's size as many times as asked, then shown. On the GL thread but
 * for pixels() and half().
 */
final class BenchPainter implements BenchScene.Pictures {
    private final File gfx;  // the game's base/graphics
    private int prog, vao, quad, inst, fbo, fboTex, uView, w, h;
    private FloatBuffer data = ByteBuffer.allocateDirect(4 * 12 * 8192).order(ByteOrder.nativeOrder()).asFloatBuffer();

    BenchPainter(File gfx) {
        this.gfx = gfx;
    }

    /** A new context: the program and the buffers (what an old one had is gone with it). */
    void start() {
        fbo = 0;
        prog = program();
        uView = GLES30.glGetUniformLocation(prog, "view");
        int[] b = new int[2];
        GLES30.glGenBuffers(2, b, 0);
        quad = b[0];
        inst = b[1];
        float[] q = {0, 0, 1, 0, 0, 1, 1, 1};
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quad);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, q.length * 4, FloatBuffer.wrap(q), GLES30.GL_STATIC_DRAW);
        int[] va = new int[1];
        GLES30.glGenVertexArrays(1, va, 0);
        vao = va[0];
        GLES30.glBindVertexArray(vao);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, inst);
        for (int i = 0; i < 3; i++) {
            GLES30.glEnableVertexAttribArray(1 + i);
            GLES30.glVertexAttribPointer(1 + i, 4, GLES30.GL_FLOAT, false, 48, i * 16);
            GLES30.glVertexAttribDivisor(1 + i, 1);
        }
    }

    /** The screen's size: the buffer the scene is drawn into. */
    void resize(int width, int height) {
        w = width;
        h = height;
        GLES30.glViewport(0, 0, w, h);
        if (fbo != 0) {
            GLES30.glDeleteFramebuffers(1, new int[] {fbo}, 0);
            GLES30.glDeleteTextures(1, new int[] {fboTex}, 0);
        }
        int[] t = new int[1];
        GLES30.glGenTextures(1, t, 0);
        fboTex = t[0];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex);
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h);
        GLES30.glGenFramebuffers(1, t, 0);
        fbo = t[0];
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    }

    /** The scene's sprites of now drawn `passes` times and waited for. */
    void draw(BenchScene scene, int passes) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        upload(scene);  // once; the passes only draw them
        for (int i = 0; i < passes; i++) {
            GLES30.glClearColor(0, 0, 0, 1);
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
            for (BenchScene.Sheet s : scene.order) draw(scene, s);
        }
        GLES30.glFinish();
    }

    /** What was drawn, onto the screen. */
    void show() {
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fbo);
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0);
        GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    }

    private Bitmap read(String path, int y, int rows) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        String f = new File(gfx, path).getPath();
        Bitmap bm;
        if (rows > 0) {
            BitmapFactory.Options size = new BitmapFactory.Options();
            size.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f, size);
            try {
                android.graphics.BitmapRegionDecoder d = android.graphics.BitmapRegionDecoder.newInstance(f, false);
                bm = d.decodeRegion(new android.graphics.Rect(0, y, size.outWidth, y + rows), o);
                d.recycle();
            } catch (java.io.IOException e) {
                throw new IllegalStateException(path, e);
            }
        } else bm = BitmapFactory.decodeFile(f, o);
        if (bm == null) throw new IllegalStateException("no " + path);
        return bm;
    }

    @Override
    public BenchScene.Sheet sheet(String path, int y, int rows) {
        BenchScene.Sheet s = new BenchScene.Sheet();
        texture(s, read(path, y, rows), true);
        return s;
    }

    @Override
    public BenchScene.Sheet solid() {
        Bitmap bm = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        bm.eraseColor(0xFFFFFFFF);
        BenchScene.Sheet s = new BenchScene.Sheet();
        texture(s, bm, false);
        return s;
    }

    @Override
    public int[] pixels(String path, int y, int rows) {
        Bitmap bm = read(path, y, rows);
        int bw = bm.getWidth(), bh = bm.getHeight();
        int[] o = new int[2 + bw * bh];
        o[0] = bw;
        o[1] = bh;
        bm.getPixels(o, 2, bw, 0, 0, bw, bh);
        bm.recycle();
        return o;
    }

    @Override
    public int[] half(String path) {
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inScaled = false;
        opt.inSampleSize = 2;
        Bitmap bm = BitmapFactory.decodeFile(new File(gfx, path).getPath(), opt);
        if (bm == null) throw new IllegalStateException("no " + path);
        int bw = bm.getWidth(), bh = bm.getHeight();
        int[] o = new int[2 + bw * bh];
        o[0] = bw;
        o[1] = bh;
        bm.getPixels(o, 2, bw, 0, 0, bw, bh);
        bm.recycle();
        return o;
    }

    @Override
    public BenchScene.Sheet make(int mw, int mh, int[] px) {
        BenchScene.Sheet s = new BenchScene.Sheet();
        texture(s, Bitmap.createBitmap(px, mw, mh, Bitmap.Config.ARGB_8888), true);
        return s;
    }

    /** The bitmap into the sheet's texture (made at the first time), premultiplied alpha, as the game draws. */
    void texture(BenchScene.Sheet s, Bitmap bm, boolean mips) {
        s.w = bm.getWidth();
        s.h = bm.getHeight();
        if (s.tex == 0) {
            int[] t = new int[1];
            GLES30.glGenTextures(1, t, 0);
            s.tex = t[0];
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, s.tex);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, mips ? GLES30.GL_LINEAR_MIPMAP_LINEAR : GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bm, 0);
        if (mips) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        bm.recycle();
    }

    /** All sheets' sprites of this frame into the instance buffer, once. */
    private void upload(BenchScene scene) {
        int n = 0;
        for (BenchScene.Sheet s : scene.sheets) n += s.batch.size();
        if (data.capacity() < n * 12) data = ByteBuffer.allocateDirect(4 * 12 * n).order(ByteOrder.nativeOrder()).asFloatBuffer();
        data.clear();
        int at = 0;
        for (BenchScene.Sheet s : scene.sheets) {
            s.first = at;
            for (float[] f : s.batch) data.put(f);
            at += s.batch.size();
        }
        data.flip();
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, inst);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, Math.max(48, n * 48), n > 0 ? data : null, GLES30.GL_STREAM_DRAW);
    }

    private void draw(BenchScene scene, BenchScene.Sheet s) {
        int n = s.batch.size();
        if (n == 0) return;
        GLES30.glUseProgram(prog);
        GLES30.glUniform4f(uView, 2f / scene.tilesW, -2f / scene.tilesH, -1f, 1f);
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, s.tex);
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, inst);
        for (int i = 0; i < 3; i++)  // its sprites in the buffer (GLES 3.0 has no base instance)
            GLES30.glVertexAttribPointer(1 + i, 4, GLES30.GL_FLOAT, false, 48, s.first * 48 + i * 16);
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, n);
    }

    private int program() {
        String vs = "#version 300 es\n"
                + "layout(location=0) in vec2 q; layout(location=1) in vec4 dst; layout(location=2) in vec4 uv;"
                + "layout(location=3) in vec4 ex; uniform vec4 view; out vec2 tc; out float al; out float fl;"
                + "flat out vec3 dye;"
                + "void main(){ vec2 c = dst.xy + dst.zw * 0.5; vec2 p = (q - 0.5) * dst.zw;"
                + " float s = sin(ex.x), k = cos(ex.x); p = vec2(p.x * k - p.y * s, p.x * s + p.y * k);"
                + " vec2 w = c + p; gl_Position = vec4(w * view.xy + view.zw, 0.0, 1.0);"
                + " tc = mix(uv.xy, uv.zw, q); al = ex.y; fl = ex.z;"
                + " int d = int(ex.w); dye = vec3(d >> 16, d >> 8 & 255, d & 255) / 255.0; }";
        String fs = "#version 300 es\nprecision mediump float; uniform sampler2D tex; in vec2 tc; in float al;"
                + "in float fl; flat in vec3 dye; out vec4 o; void main(){ vec4 c = texture(tex, tc);"
                + " if (fl > 2.5) c = vec4(0.62, 0.36, 0.16, 1.0);"  // a copper wire
                + " else if (fl > 1.5) c.rgb *= dye;"  // tree leaves, the engineers' clothes
                + " o = (fl > 0.5 && fl < 1.5) ? vec4(0.0, 0.0, 0.0, c.a * 0.55) * al : c * al; }";
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vs));
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, fs));
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES30.glGetProgramInfoLog(p));
        return p;
    }

    private int shader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES30.glGetShaderInfoLog(s));
        return s;
    }
}
