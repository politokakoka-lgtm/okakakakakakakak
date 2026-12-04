package com.statecraft.core;

import java.util.Locale;

/** Мелкие помощники для текста. Цвета — стандартные коды Minecraft (знак параграфа). */
public final class Fmt {
    private Fmt() {}

    public static final String WHITE = "§f";
    public static final String GRAY = "§7";
    public static final String DGRAY = "§8";
    public static final String GOLD = "§6";
    public static final String YELLOW = "§e";
    public static final String RED = "§c";
    public static final String GREEN = "§a";
    public static final String DGREEN = "§2";
    public static final String AQUA = "§b";
    public static final String BLUE = "§9";

    /** Выделение: золотой текст, затем возврат к белому. */
    public static String h(Object o) {
        return GOLD + o + WHITE;
    }

    /** Убирает цветовые коды (для тестов и консоли). */
    public static String strip(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '§' && i + 1 < s.length()) {
                i++;
                continue;
            }
            b.append(ch);
        }
        return b.toString();
    }

    /** Русское склонение: 1 монета, 2 монеты, 5 монет. */
    public static String plural(long n, String one, String few, String many) {
        long a = Math.abs(n) % 100;
        long b = a % 10;
        if (a > 10 && a < 20) return many;
        if (b == 1) return one;
        if (b >= 2 && b <= 4) return few;
        return many;
    }

    /** Длительность в человекочитаемом виде. */
    public static String duration(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        if (s < 60) return s + " сек";
        long m = s / 60;
        if (m < 60) return m + " мин";
        long h = m / 60;
        if (h < 48) return h + " ч " + (m % 60) + " мин";
        return (h / 24) + " дн " + (h % 24) + " ч";
    }

    /** Нормализация для сравнения названий и имён. */
    public static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    /** Обрезает пробелы по краям. */
    public static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    /** Название: только буквы (в т.ч. русские), цифры, «_» и «-». */
    public static boolean validNameChars(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (!(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-')) return false;
        }
        return true;
    }

    /** Делит строку на первое слово и остаток: «Россия привет всем» -> [«Россия», «привет всем»]. */
    public static String[] splitFirst(String s) {
        String t = clean(s);
        int i = 0;
        while (i < t.length() && !Character.isWhitespace(t.charAt(i))) i++;
        String first = t.substring(0, i);
        String rest = t.substring(i).trim();
        return new String[] {first, rest};
    }

    /** Число с разделителями тысяч. */
    public static String num(long n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
    }
}
