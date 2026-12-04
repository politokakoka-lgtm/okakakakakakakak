package com.statecraft.core;

import java.util.List;

/**
 * Неизменяемая копия настроек фото. Загрузка идёт в другом потоке,
 * поэтому она получает копию, а не живой Config.
 */
public record PhotoLimits(
        long maxBytes,
        long maxSourcePixels,
        int timeoutSeconds,
        List<String> allowedHosts,
        boolean dither,
        int maxCols,
        int maxRows,
        int maxTiles,
        int autoMaxTiles) {

    public static PhotoLimits of(Config c) {
        return new PhotoLimits(
                c.photoMaxDownloadKb * 1024L,
                c.photoMaxSourcePixels,
                c.photoTimeoutSeconds,
                List.copyOf(c.photoAllowedHosts == null ? List.of() : c.photoAllowedHosts),
                c.photoDither,
                c.photoMaxCols,
                c.photoMaxRows,
                c.photoMaxTiles,
                c.photoAutoMaxTiles);
    }
}
