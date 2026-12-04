package com.statecraft.core;

import java.util.UUID;

/** Сообщение, которое нужно разослать игрокам (ядро само ничего не отправляет). */
public record Notice(Kind kind, long id, UUID player, String text) {
    public enum Kind {
        /** Одному игроку (player). */
        PLAYER,
        /** Всем гражданам нации id. */
        NATION,
        /** Правителю и министрам нации id. */
        NATION_OFFICIALS,
        /** Жителям города id. */
        CITY,
        /** Членам партии id. */
        PARTY,
        /** Всем игрокам онлайн. */
        ALL
    }
}
