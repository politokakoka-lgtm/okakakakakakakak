package com.statecraft.core;

import java.util.List;
import java.util.UUID;

/** Раз в секунду: кто онлайн, доход за время игры, сроки выборов, голосований, переворотов и предложений. */
public final class Ticker {
    /** Игрок, который сейчас на сервере. */
    public record Online(UUID id, String name) {}

    private static final long MAX_STEP_MS = 10_000L;
    private static final long SLOW_EVERY_MS = 2_000L;

    private final Game g;
    private long last;
    private long lastSlow;

    Ticker(Game g) {
        this.g = g;
    }

    /** Вызывается слоем Minecraft примерно раз в секунду. */
    public void tick(List<Online> players) {
        long now = g.now();
        long dt = last == 0 ? 0 : Math.max(0, Math.min(now - last, MAX_STEP_MS));
        last = now;

        g.online.clear();
        long interval = g.cfg.incomeIntervalMinutes * 60_000L;
        for (Online o : players) {
            Model.Citizen z = g.ensureCitizen(o.id(), o.name());
            g.online.add(o.id());
            z.onlineMs += dt;
            while (z.onlineMs >= interval) {
                z.onlineMs -= interval;
                g.econ.payIncome(z);
            }
        }

        if (now - lastSlow >= SLOW_EVERY_MS) {
            lastSlow = now;
            g.politics.tick();
            g.diplo.expire();
            g.pending.values().removeIf(until -> until < now);
        }
    }
}
