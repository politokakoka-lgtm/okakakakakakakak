package com.statecraft.core;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Превращает картинку в плитки карт 128×128: читает файл, подбирает сетку,
 * масштабирует (без Graphics2D — только массивы пикселей), подбирает цвета палитры карт.
 * Не зависит от Minecraft.
 */
public final class PhotoCodec {
    private PhotoCodec() {}

    public static final int TILE = 128;
    /** Картинки больше этого числа пикселей читаются с пропуском точек: большего нам не нужно. */
    private static final long DECODE_TARGET_PIXELS = 4_000_000L;
    /** Верхняя граница пикселей после чтения — на случай, если формат игнорирует пропуск точек. */
    private static final long DECODED_HARD_LIMIT = 24_000_000L;

    public record Grid(int cols, int rows) {}

    // ------------------------------------------------------------------ чтение

    /** Читает картинку из байтов. Бросает PhotoException с понятным текстом. */
    public static BufferedImage decode(byte[] bytes, long maxSourcePixels) throws PhotoException {
        // поток в памяти: так не нужен ни временный файл, ни глобальные настройки ImageIO
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> it = ImageIO.getImageReaders(in);
            if (!it.hasNext()) {
                throw new PhotoException("Формат картинки не поддерживается. Подходят PNG, JPG, GIF и BMP (WebP не читается).");
            }
            ImageReader reader = it.next();
            try {
                reader.setInput(in, true, true);
                long w = reader.getWidth(0);
                long h = reader.getHeight(0);
                if (w <= 0 || h <= 0) throw new PhotoException("В картинке нет пикселей.");
                if (w * h > maxSourcePixels) {
                    throw new PhotoException("Картинка слишком большая (" + w + "×" + h + "). Уменьшите её и повторите.");
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int sub = 1;
                if (w * h > DECODE_TARGET_PIXELS) sub = (int) Math.ceil(Math.sqrt((double) (w * h) / DECODE_TARGET_PIXELS));
                if (sub > 1) param.setSourceSubsampling(sub, sub, 0, 0);
                BufferedImage img = reader.read(0, param);
                if (img == null) throw new PhotoException("Не удалось прочитать картинку.");
                if ((long) img.getWidth() * img.getHeight() > DECODED_HARD_LIMIT) {
                    throw new PhotoException("Картинка слишком большая. Уменьшите её и повторите.");
                }
                return img;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            throw new PhotoException("Не удалось прочитать картинку: " + shortMessage(e), e);
        }
    }

    private static String shortMessage(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) m = e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) + "…" : m;
    }

    // ------------------------------------------------------------------ сетка

    /**
     * Подбирает число карт по ширине и высоте, чтобы форма сетки была ближе всего к форме картинки.
     * Из равных вариантов берёт тот, где больше карт (больше деталей).
     */
    public static Grid autoGrid(int imgW, int imgH, PhotoLimits lim) {
        double aspect = (double) imgW / Math.max(1, imgH);
        Grid best = new Grid(1, 1);
        double bestScore = Double.MAX_VALUE;
        int bestTiles = 0;
        int cap = Math.min(lim.autoMaxTiles(), lim.maxTiles());
        for (int c = 1; c <= lim.maxCols(); c++) {
            for (int r = 1; r <= lim.maxRows(); r++) {
                int tiles = c * r;
                if (tiles > cap) continue;
                double score = Math.abs(Math.log(((double) c / r) / aspect));
                if (score < bestScore - 1e-9 || (Math.abs(score - bestScore) <= 1e-9 && tiles > bestTiles)) {
                    bestScore = score;
                    bestTiles = tiles;
                    best = new Grid(c, r);
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ преобразование

    /**
     * Рисует картинку на белом полотне cols×rows карт (с сохранением пропорций),
     * подбирает цвета палитры и режет на плитки по строкам: слева направо, сверху вниз.
     * Каждая плитка — 16384 байта, готовых для карты.
     */
    public static List<byte[]> render(BufferedImage src, int cols, int rows, boolean dither) {
        int cw = cols * TILE;
        int ch = rows * TILE;
        int[] canvas = compose(src, cw, ch);
        byte[] idx = quantize(canvas, cw, ch, dither);
        List<byte[]> tiles = new ArrayList<>(cols * rows);
        for (int ty = 0; ty < rows; ty++) {
            for (int tx = 0; tx < cols; tx++) {
                byte[] t = new byte[TILE * TILE];
                for (int y = 0; y < TILE; y++) {
                    System.arraycopy(idx, (ty * TILE + y) * cw + tx * TILE, t, y * TILE, TILE);
                }
                tiles.add(t);
            }
        }
        return tiles;
    }

    /** Белое полотно cw×ch с картинкой по центру; возвращает пиксели 0xRRGGBB. */
    static int[] compose(BufferedImage src, int cw, int ch) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        double scale = Math.min((double) cw / sw, (double) ch / sh);
        int tw = Math.max(1, Math.min(cw, (int) Math.round(sw * scale)));
        int th = Math.max(1, Math.min(ch, (int) Math.round(sh * scale)));
        int[] pixels = flatten(src);
        int[] scaled = resample(pixels, sw, sh, tw, th);
        int[] canvas = new int[cw * ch];
        java.util.Arrays.fill(canvas, 0xFFFFFF);
        int ox = (cw - tw) / 2;
        int oy = (ch - th) / 2;
        for (int y = 0; y < th; y++) {
            System.arraycopy(scaled, y * tw, canvas, (oy + y) * cw + ox, tw);
        }
        return canvas;
    }

    /** Пиксели картинки как 0xRRGGBB; прозрачность смешивается с белым. */
    static int[] flatten(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] out = new int[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                int a = p >>> 24;
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;
                if (a < 255) {
                    r = (r * a + 255 * (255 - a)) / 255;
                    g = (g * a + 255 * (255 - a)) / 255;
                    b = (b * a + 255 * (255 - a)) / 255;
                }
                out[y * w + x] = (r << 16) | (g << 8) | b;
            }
        }
        return out;
    }

    /**
     * Изменение размера: при уменьшении — усреднение по площади (аккуратно и без «лесенок»),
     * при увеличении — билинейная интерполяция.
     */
    static int[] resample(int[] src, int sw, int sh, int tw, int th) {
        if (sw == tw && sh == th) return src;
        int[] out = new int[tw * th];
        double kx = (double) sw / tw;
        double ky = (double) sh / th;
        if (kx > 1.0 || ky > 1.0) {
            for (int y = 0; y < th; y++) {
                double y0 = y * ky;
                double y1 = Math.min(sh, y0 + ky);
                for (int x = 0; x < tw; x++) {
                    double x0 = x * kx;
                    double x1 = Math.min(sw, x0 + kx);
                    out[y * tw + x] = boxAverage(src, sw, x0, x1, y0, y1);
                }
            }
        } else {
            for (int y = 0; y < th; y++) {
                double fy = Math.max(0, Math.min(sh - 1, (y + 0.5) * ky - 0.5));
                int y0 = (int) fy;
                int y1 = Math.min(sh - 1, y0 + 1);
                double wy = fy - y0;
                for (int x = 0; x < tw; x++) {
                    double fx = Math.max(0, Math.min(sw - 1, (x + 0.5) * kx - 0.5));
                    int x0 = (int) fx;
                    int x1 = Math.min(sw - 1, x0 + 1);
                    double wx = fx - x0;
                    out[y * tw + x] = lerp4(src[y0 * sw + x0], src[y0 * sw + x1], src[y1 * sw + x0], src[y1 * sw + x1], wx, wy);
                }
            }
        }
        return out;
    }

    private static int boxAverage(int[] src, int sw, double x0, double x1, double y0, double y1) {
        double sr = 0;
        double sg = 0;
        double sb = 0;
        double sum = 0;
        int iy0 = (int) y0;
        int iy1 = (int) Math.ceil(y1);
        int ix0 = (int) x0;
        int ix1 = (int) Math.ceil(x1);
        for (int y = iy0; y < iy1; y++) {
            double wy = Math.min(y + 1, y1) - Math.max(y, y0);
            if (wy <= 0) continue;
            for (int x = ix0; x < ix1; x++) {
                double wx = Math.min(x + 1, x1) - Math.max(x, x0);
                if (wx <= 0) continue;
                double w = wx * wy;
                int p = src[y * sw + x];
                sr += ((p >> 16) & 0xFF) * w;
                sg += ((p >> 8) & 0xFF) * w;
                sb += (p & 0xFF) * w;
                sum += w;
            }
        }
        if (sum <= 0) return 0xFFFFFF;
        return (clamp((int) Math.round(sr / sum)) << 16) | (clamp((int) Math.round(sg / sum)) << 8) | clamp((int) Math.round(sb / sum));
    }

    private static int lerp4(int a, int b, int c, int d, double wx, double wy) {
        int r = mix(a >> 16 & 0xFF, b >> 16 & 0xFF, c >> 16 & 0xFF, d >> 16 & 0xFF, wx, wy);
        int g = mix(a >> 8 & 0xFF, b >> 8 & 0xFF, c >> 8 & 0xFF, d >> 8 & 0xFF, wx, wy);
        int bl = mix(a & 0xFF, b & 0xFF, c & 0xFF, d & 0xFF, wx, wy);
        return (r << 16) | (g << 8) | bl;
    }

    private static int mix(int a, int b, int c, int d, double wx, double wy) {
        double top = a + (b - a) * wx;
        double bottom = c + (d - c) * wx;
        return clamp((int) Math.round(top + (bottom - top) * wy));
    }

    static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    /**
     * Подбор цветов палитры карт. С дизерингом Флойда—Стейнберга (ошибка переносится на соседей),
     * на всём полотне сразу — поэтому на стыках плиток нет швов.
     */
    static byte[] quantize(int[] rgb, int w, int h, boolean dither) {
        byte[] out = new byte[w * h];
        if (!dither) {
            for (int i = 0; i < out.length; i++) {
                int p = rgb[i];
                out[i] = (byte) MapPalette.nearest(p >> 16 & 0xFF, p >> 8 & 0xFF, p & 0xFF);
            }
            return out;
        }
        float[] curR = new float[w + 2];
        float[] curG = new float[w + 2];
        float[] curB = new float[w + 2];
        float[] nextR = new float[w + 2];
        float[] nextG = new float[w + 2];
        float[] nextB = new float[w + 2];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = rgb[y * w + x];
                float r = Math.max(0f, Math.min(255f, (p >> 16 & 0xFF) + curR[x + 1]));
                float g = Math.max(0f, Math.min(255f, (p >> 8 & 0xFF) + curG[x + 1]));
                float b = Math.max(0f, Math.min(255f, (p & 0xFF) + curB[x + 1]));
                int idx = MapPalette.nearest(Math.round(r), Math.round(g), Math.round(b));
                out[y * w + x] = (byte) idx;
                float er = r - MapPalette.red(idx);
                float eg = g - MapPalette.green(idx);
                float eb = b - MapPalette.blue(idx);
                curR[x + 2] += er * 7f / 16f;
                curG[x + 2] += eg * 7f / 16f;
                curB[x + 2] += eb * 7f / 16f;
                nextR[x] += er * 3f / 16f;
                nextG[x] += eg * 3f / 16f;
                nextB[x] += eb * 3f / 16f;
                nextR[x + 1] += er * 5f / 16f;
                nextG[x + 1] += eg * 5f / 16f;
                nextB[x + 1] += eb * 5f / 16f;
                nextR[x + 2] += er / 16f;
                nextG[x + 2] += eg / 16f;
                nextB[x + 2] += eb / 16f;
            }
            float[] t = curR; curR = nextR; nextR = t;
            t = curG; curG = nextG; nextG = t;
            t = curB; curB = nextB; nextB = t;
            java.util.Arrays.fill(nextR, 0f);
            java.util.Arrays.fill(nextG, 0f);
            java.util.Arrays.fill(nextB, 0f);
        }
        return out;
    }
}
