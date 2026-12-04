package com.statecraft.core;

import java.util.UUID;

/**
 * Кто выполняет команду и где стоит. dim: "o" — Верхний мир, "n" — Незер, "e" — Энд,
 * null — любое другое измерение (территории там не поддерживаются).
 */
public record Caller(UUID id, String name, String dim, int cx, int cz, boolean player) {
    public static final UUID CONSOLE_ID = new UUID(0L, 0L);

    public static Caller console() {
        return new Caller(CONSOLE_ID, "Консоль", null, 0, 0, false);
    }

    public boolean hasChunk() {
        return dim != null;
    }
}
