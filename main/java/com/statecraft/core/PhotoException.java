package com.statecraft.core;

/** Понятная игроку причина, почему фото не удалось получить или преобразовать. */
public final class PhotoException extends Exception {
    private static final long serialVersionUID = 1L;

    public PhotoException(String message) {
        super(message);
    }

    public PhotoException(String message, Throwable cause) {
        super(message, cause);
    }
}
