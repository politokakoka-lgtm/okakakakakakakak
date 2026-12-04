package com.statecraft.core;

/**
 * Палитра карт Minecraft: 61 базовый цвет × 4 яркости = 244 оттенка.
 * Байт пикселя карты = номер базового цвета × 4 + номер яркости.
 * Не зависит от Minecraft: таблица цветов записана здесь.
 */
public final class MapPalette {
    private MapPalette() {}

    /** Базовые цвета карт (индекс = номер цвета в игре). Нулевой — «прозрачный», его не используем. */
    private static final int[][] BASE = {
            {0, 0, 0},
            {127, 178, 56}, {247, 233, 163}, {199, 199, 199}, {255, 0, 0}, {160, 160, 255},
            {167, 167, 167}, {0, 124, 0}, {255, 255, 255}, {164, 168, 184}, {151, 109, 77},
            {112, 112, 112}, {64, 64, 255}, {143, 119, 72}, {255, 252, 245}, {216, 127, 51},
            {178, 76, 216}, {102, 153, 216}, {229, 229, 51}, {127, 204, 25}, {242, 127, 165},
            {76, 76, 76}, {153, 153, 153}, {76, 127, 153}, {127, 63, 178}, {51, 76, 178},
            {102, 76, 51}, {102, 127, 51}, {153, 51, 51}, {25, 25, 25}, {250, 238, 77},
            {92, 219, 213}, {74, 128, 255}, {0, 217, 58}, {129, 86, 49}, {112, 2, 0},
            {209, 177, 161}, {159, 82, 36}, {149, 87, 108}, {112, 108, 138}, {186, 133, 36},
            {103, 117, 53}, {160, 77, 78}, {57, 41, 35}, {135, 107, 98}, {87, 92, 92},
            {122, 73, 88}, {76, 62, 92}, {76, 50, 35}, {76, 82, 42}, {142, 60, 46},
            {37, 22, 16}, {189, 48, 49}, {148, 63, 97}, {92, 25, 29}, {22, 126, 134},
            {58, 142, 140}, {86, 44, 62}, {20, 180, 133}, {100, 100, 100}, {216, 175, 147},
            {127, 167, 150},
    };

    /** Множители яркости в порядке номеров 0..3: тёмный, обычный, светлый, самый тёмный. */
    private static final int[] SHADE = {180, 220, 255, 135};

    /** Первый и последний используемый байт палитры. */
    public static final int FIRST = 4;
    public static final int LAST = BASE.length * 4 - 1;

    private static final int[] R = new int[256];
    private static final int[] G = new int[256];
    private static final int[] B = new int[256];

    static {
        for (int i = FIRST; i <= LAST; i++) {
            int[] base = BASE[i >> 2];
            int m = SHADE[i & 3];
            R[i] = base[0] * m / 255;
            G[i] = base[1] * m / 255;
            B[i] = base[2] * m / 255;
        }
    }

    public static int red(int index) {
        return R[index & 0xFF];
    }

    public static int green(int index) {
        return G[index & 0xFF];
    }

    public static int blue(int index) {
        return B[index & 0xFF];
    }

    /** Упакованный цвет 0xRRGGBB для байта палитры. */
    public static int rgb(int index) {
        int i = index & 0xFF;
        return (R[i] << 16) | (G[i] << 8) | B[i];
    }

    /** Ближайший к (r, g, b) оттенок палитры; возвращает номер 4..247. */
    public static int nearest(int r, int g, int b) {
        int best = FIRST;
        long bestD = Long.MAX_VALUE;
        for (int i = FIRST; i <= LAST; i++) {
            int dr = r - R[i];
            int dg = g - G[i];
            int db = b - B[i];
            int rmean = (r + R[i]) >> 1;
            // «красное среднее»: дешёвая оценка воспринимаемой разницы цветов
            long d = (long) (512 + rmean) * dr * dr + 1024L * dg * dg + (long) (767 - rmean) * db * db;
            if (d < bestD) {
                bestD = d;
                best = i;
                if (d == 0) break;
            }
        }
        return best;
    }
}
