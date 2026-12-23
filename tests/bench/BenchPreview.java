package com.factorynative;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** The GPU test's scene (BenchScene) drawn on a PC: BenchPreview <base/graphics> <out prefix> <w> <h> <second>... */
public final class BenchPreview {
    static final List<BufferedImage> images = new ArrayList<>();
    static final Map<Long, BufferedImage> dyed = new HashMap<>();

    static BufferedImage read(String dir, String path, int y, int h) throws Exception {
        BufferedImage m = ImageIO.read(new File(dir, path));
        if (h > 0) m = m.getSubimage(0, y, m.getWidth(), h);
        BufferedImage o = new BufferedImage(m.getWidth(), m.getHeight(), BufferedImage.TYPE_INT_ARGB);
        o.createGraphics().drawImage(m, 0, 0, null);
        return o;
    }

    static BenchScene.Sheet sheet(BufferedImage m) {
        BenchScene.Sheet s = new BenchScene.Sheet();
        s.w = m.getWidth();
        s.h = m.getHeight();
        s.tex = images.size();
        images.add(m);
        return s;
    }

    /** A part of a sheet as the shader colours it: flag 1 a shadow, 2 in a colour, 3 a wire. */
    static BufferedImage part(BenchScene.Sheet s, int x, int y, int w, int h, int flag, int colour) {
        long key = ((((s.tex * 4099L + x) * 4099 + y) * 4099 + w) * 7 + flag) * 16777259L + colour;
        return dyed.computeIfAbsent(key, k -> {
            BufferedImage m = images.get(s.tex), o = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            for (int j = 0; j < h; j++)
                for (int i = 0; i < w; i++) {
                    int p = x + i < m.getWidth() && y + j < m.getHeight() ? m.getRGB(x + i, y + j) : 0, a = p >>> 24;
                    if (flag == 1) p = (int) (a * 0.55f) << 24;
                    else if (flag == 3) p = 0xFF9E5C29;
                    else if (flag == 2)
                        p = a << 24 | (p >> 16 & 255) * (colour >> 16 & 255) / 255 << 16 | (p >> 8 & 255) * (colour >> 8 & 255) / 255 << 8
                                | (p & 255) * (colour & 255) / 255;
                    o.setRGB(i, j, p);
                }
            return o;
        });
    }

    public static void main(String[] a) throws Exception {
        String dir = a[0];
        int w = Integer.parseInt(a[2]), h = Integer.parseInt(a[3]);
        BenchScene s = new BenchScene();
        int[] heard = new int[BenchScene.EVENTS];
        s.ear = (e, x) -> heard[e]++;
        BenchScene.Pictures pics = new BenchScene.Pictures() {
            @Override
            public BenchScene.Sheet sheet(String path, int y, int hh) {
                try {
                    return BenchPreview.sheet(read(dir, path, y, hh));
                } catch (Exception e) {
                    throw new IllegalStateException(path, e);
                }
            }

            @Override
            public BenchScene.Sheet solid() {
                BufferedImage m = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
                m.setRGB(0, 0, 0xFFFFFFFF);
                return BenchPreview.sheet(m);
            }

            @Override
            public int[] pixels(String path, int y, int hh) {
                try {
                    BufferedImage m = read(dir, path, y, hh);
                    int[] o = new int[2 + m.getWidth() * m.getHeight()];
                    o[0] = m.getWidth();
                    o[1] = m.getHeight();
                    m.getRGB(0, 0, o[0], o[1], o, 2, o[0]);
                    return o;
                } catch (Exception e) {
                    throw new IllegalStateException(path, e);
                }
            }

            @Override
            public int[] half(String path) {
                int[] f = pixels(path, 0, 0), o = new int[2 + (f[0] / 2) * (f[1] / 2)];
                o[0] = f[0] / 2;
                o[1] = f[1] / 2;
                for (int j = 0; j < o[1]; j++)
                    for (int i = 0; i < o[0]; i++) o[2 + j * o[0] + i] = f[2 + 2 * j * f[0] + 2 * i];
                return o;
            }

            @Override
            public BenchScene.Sheet make(int mw, int mh, int[] px) {
                BufferedImage m = new BufferedImage(mw, mh, BufferedImage.TYPE_INT_ARGB);
                m.setRGB(0, 0, mw, mh, px, 0, mw);
                return BenchPreview.sheet(m);
            }
        };
        s.load(pics);
        s.resize(w, h);
        long tb = System.nanoTime();
        s.fight.prepare(pics);
        while (s.fight.take(pics)) { }
        System.out.printf("biters ready %b in %d ms%n", s.fight.ready(), (System.nanoTime() - tb) / 1000000);
        long t0 = System.nanoTime();
        int[] g = s.paint();
        System.out.printf("ground painted in %d ms; %d trees, %d rocks%n", (System.nanoTime() - t0) / 1000000, s.trees.size(), s.rocks.size());
        BufferedImage gm = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        gm.setRGB(0, 0, w, h, g, 0, w);
        images.set(s.groundSheet().tex, gm);
        s.groundSheet().w = w;
        s.groundSheet().h = h;
        double t = 0;
        for (int k = 4; k < a.length; k++) {
            double at = Double.parseDouble(a[k]);
            for (; t < at; t += 1 / 60.0) s.step(1 / 60f);
            s.scene(t);
            BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D d = o.createGraphics();
            d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            float ppt = w / s.tilesW;
            double fill = 0;
            int n = 0, calls = 0;
            for (BenchScene.Sheet sh : s.order) {
                if (!sh.batch.isEmpty()) calls++;
                for (float[] q : sh.batch) {
                    double x0 = Math.max(0, q[0]), y0 = Math.max(0, q[1]), x1 = Math.min(s.tilesW, q[0] + q[2]), y1 = Math.min(s.tilesH, q[1] + q[3]);
                    if (x1 > x0 && y1 > y0) fill += (x1 - x0) * (y1 - y0) / (s.tilesW * s.tilesH);
                    n++;
                    int px = Math.round(q[4] * sh.w), py = Math.round(q[5] * sh.h), pw = Math.max(1, Math.round((q[6] - q[4]) * sh.w)),
                            ph = Math.max(1, Math.round((q[7] - q[5]) * sh.h));
                    BufferedImage m = part(sh, px, py, pw, ph, (int) q[10], (int) q[11]);
                    d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0, Math.min(1, q[9]))));
                    AffineTransform m2 = new AffineTransform();
                    m2.translate((q[0] + q[2] / 2) * ppt, (q[1] + q[3] / 2) * ppt);
                    m2.rotate(q[8]);
                    m2.scale(q[2] * ppt / pw, q[3] * ppt / ph);
                    m2.translate(-pw / 2.0, -ph / 2.0);
                    d.drawImage(m, m2, null);
                }
            }
            for (BenchScene.Sheet sh : s.sheets)
                if (!sh.batch.isEmpty() && !s.order.contains(sh)) System.out.println("a sheet with sprites is not drawn: " + sh.w + "x" + sh.h);
            ImageIO.write(o, "png", new File(a[1] + a[k] + ".png"));
            System.out.printf("%5.1f s: %d sprites, %d draws, fill %.3f screens, heard %s%n", at, n, calls, fill, java.util.Arrays.toString(heard) + " fight " + s.fight.count() + (s.fight.won ? " won" : ""));
        }
    }
}
