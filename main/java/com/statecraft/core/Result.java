package com.statecraft.core;

/** Итог выполнения команды: успех или отказ с текстом для игрока. */
public record Result(boolean ok, String msg) {
    public static Result good(String m) {
        return new Result(true, m == null ? "" : m);
    }

    public static Result bad(String m) {
        return new Result(false, m == null ? "" : m);
    }

    /** Успех без собственного сообщения (игрок увидит рассылку). */
    public static Result silent() {
        return new Result(true, "");
    }
}
