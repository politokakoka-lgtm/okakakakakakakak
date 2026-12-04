package com.statecraft.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Настройки мода. Файл: config/statecraft.json (создаётся сам при первом запуске). */
public final class Config {
    // --- Валюта и доходы ---
    public String currencyOne = "монета";
    public String currencyFew = "монеты";
    public String currencyMany = "монет";
    public long startingBalance = 1000;
    /** Сколько монет в час получает игрок за время, проведённое на сервере. */
    public long incomePerHour = 600;
    /** Как часто выплачивается доход (минуты онлайна). */
    public int incomeIntervalMinutes = 10;
    /** Показывать игроку сообщение при каждой выплате дохода. */
    public boolean incomeMessages = true;

    // --- Цены ---
    public long nationCreateCost = 2000;
    public long cityCreateCost = 500;
    public long partyCreateCost = 200;
    public long nationClaimCost = 100;
    public long cityClaimCost = 50;

    // --- Территории ---
    public int nationBaseClaims = 10;
    public int nationClaimsPerMember = 10;
    public int cityBaseClaims = 5;
    public int cityClaimsPerMember = 5;
    public boolean requireAdjacentClaims = true;
    public boolean borderMessages = true;

    // --- Названия ---
    public int minNameLength = 3;
    public int maxNameLength = 20;

    // --- Налоги ---
    public int maxTaxPercent = 40;

    // --- Политика ---
    public int termLengthDays = 7;
    public int electionDurationMinutes = 15;
    public int proposalDurationMinutes = 15;
    public int maxOpenProposals = 5;
    public int inviteExpireMinutes = 5;
    public int offerExpireMinutes = 30;

    // --- Войны ---
    public int warPrepMinutes = 10;
    /** Во время войны жители воюющей нации могут ломать и строить на землях противника. */
    public boolean warGriefing = true;

    // --- Перевороты ---
    public int coupWindowMinutes = 10;
    public double coupSupportFraction = 0.5;
    public int minMembersForCoup = 3;
    public int coupCooldownMinutes = 60;

    // --- Защита земель ---
    /** Нельзя выливать лаву на занятых землях и рядом с ними (даже своим); вёдрами посторонних защищает приват. */
    public boolean banLavaInClaims = true;
    /** Нельзя ставить и поджигать TNT на занятых землях и рядом с ними; активированный TNT там исчезает. */
    public boolean banTntInClaims = true;

    // --- Фотографии (карты в рамках) ---
    /** Включить команду /photo. */
    public boolean photosEnabled = true;
    /** Разрешить загрузку по ссылке http/https. Если выключено — только файлы из папки config/statecraft/photos. */
    public boolean photoUrlEnabled = true;
    /** Цена одной карты (плитки 128×128) из баланса игрока; 0 — бесплатно. */
    public long photoCostPerTile = 10;
    /** Самый большой набор: карт в ширину, в высоту и всего. */
    public int photoMaxCols = 6;
    public int photoMaxRows = 6;
    public int photoMaxTiles = 16;
    /** Сколько карт использовать, когда размер не указан и мод подбирает его сам. */
    public int photoAutoMaxTiles = 6;
    /** Сколько фотографий может держать один игрок (удалить лишнее: /photo delete). */
    public int photoMaxPerPlayer = 10;
    /** Пауза между загрузками одного игрока. */
    public int photoCooldownSeconds = 20;
    /** Самый большой файл для скачивания, килобайт. */
    public int photoMaxDownloadKb = 8192;
    /** Картинки больше этого числа пикселей отклоняются (защита памяти сервера). */
    public long photoMaxSourcePixels = 64_000_000L;
    /** Таймаут скачивания, секунд. */
    public int photoTimeoutSeconds = 20;
    /** Разрешённые сайты (например i.imgur.com); пусто — любые публичные. Поддомены разрешены вместе с сайтом. */
    public java.util.List<String> photoAllowedHosts = new java.util.ArrayList<>();
    /** Сглаживание цветов (дизеринг): фото выглядят лучше, но с «зерном». */
    public boolean photoDither = true;

    // --- Прочее ---
    public boolean announceFoundings = true;
    /** Приветствие игрока при входе на сервер. */
    public boolean welcomeMessage = true;

    public transient String loadError;

    private void sanitize() {
        if (currencyOne == null) currencyOne = "монета";
        if (currencyFew == null) currencyFew = "монеты";
        if (currencyMany == null) currencyMany = "монет";
        incomeIntervalMinutes = Math.max(1, incomeIntervalMinutes);
        minNameLength = Math.max(1, minNameLength);
        maxNameLength = Math.max(minNameLength, Math.min(32, maxNameLength));
        maxTaxPercent = Math.max(0, Math.min(100, maxTaxPercent));
        termLengthDays = Math.max(1, termLengthDays);
        electionDurationMinutes = Math.max(1, electionDurationMinutes);
        proposalDurationMinutes = Math.max(1, proposalDurationMinutes);
        maxOpenProposals = Math.max(1, maxOpenProposals);
        inviteExpireMinutes = Math.max(1, inviteExpireMinutes);
        offerExpireMinutes = Math.max(1, offerExpireMinutes);
        warPrepMinutes = Math.max(0, warPrepMinutes);
        coupWindowMinutes = Math.max(1, coupWindowMinutes);
        coupSupportFraction = Math.max(0.1, Math.min(1.0, coupSupportFraction));
        minMembersForCoup = Math.max(2, minMembersForCoup);
        coupCooldownMinutes = Math.max(0, coupCooldownMinutes);
        photoCostPerTile = Math.max(0, Math.min(1_000_000L, photoCostPerTile));
        photoMaxCols = Math.max(1, Math.min(16, photoMaxCols));
        photoMaxRows = Math.max(1, Math.min(16, photoMaxRows));
        photoMaxTiles = Math.max(1, Math.min(64, photoMaxTiles));
        photoAutoMaxTiles = Math.max(1, Math.min(photoMaxTiles, photoAutoMaxTiles));
        photoMaxPerPlayer = Math.max(1, photoMaxPerPlayer);
        photoCooldownSeconds = Math.max(0, photoCooldownSeconds);
        photoMaxDownloadKb = Math.max(64, Math.min(65_536, photoMaxDownloadKb));
        photoMaxSourcePixels = Math.max(1_000_000L, Math.min(400_000_000L, photoMaxSourcePixels));
        photoTimeoutSeconds = Math.max(3, Math.min(120, photoTimeoutSeconds));
        if (photoAllowedHosts == null) photoAllowedHosts = new java.util.ArrayList<>();
    }

    /** Копирует все публичные настройки из другого экземпляра (для /statecraft admin reload). */
    public void copyFrom(Config other) {
        for (java.lang.reflect.Field f : Config.class.getFields()) {
            int mod = f.getModifiers();
            if (java.lang.reflect.Modifier.isStatic(mod) || java.lang.reflect.Modifier.isTransient(mod)
                    || java.lang.reflect.Modifier.isFinal(mod)) {
                continue;
            }
            try {
                f.set(this, f.get(other));
            } catch (IllegalAccessException ignored) {
                // публичные поля всегда доступны
            }
        }
    }

    /** Читает файл; если его нет — создаёт с настройками по умолчанию. Ошибки не бросает. */
    public static Config load(Path file) {
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        try {
            Config c = null;
            if (Files.exists(file)) {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                c = gson.fromJson(json, Config.class);
            }
            if (c == null) c = new Config();
            c.sanitize();
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            // перезаписываем, чтобы в файле появились новые параметры после обновления мода
            Files.writeString(file, gson.toJson(c), StandardCharsets.UTF_8);
            return c;
        } catch (Exception e) {
            Config c = new Config();
            c.loadError = e.toString();
            return c;
        }
    }
}
