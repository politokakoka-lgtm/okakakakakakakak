package com.statecraft.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Центральный объект ядра: состояние мира, настройки, часы и общие помощники.
 * Не зависит от Minecraft — поэтому логику можно проверять обычными тестами.
 */
public final class Game {
    public interface Clock {
        long now();
    }

    public final WorldState w;
    public final Config cfg;
    public final Clock clock;

    /** Игроки онлайн. Обновляется слоем Minecraft раз в секунду. */
    public final Set<UUID> online = new LinkedHashSet<>();

    private final List<Notice> outbox = new ArrayList<>();
    /** Временные приглашения и заявки: ключ -> время истечения. Не сохраняются. */
    final Map<String, Long> pending = new HashMap<>();

    public final Realms realms;
    public final Economy econ;
    public final Territory land;
    public final Politics politics;
    public final Diplomacy diplo;
    public final Parties parties;
    public final Admin admin;
    public final Ticker ticker;
    public final Photos photos;

    public Game(WorldState w, Config cfg, Clock clock) {
        this.w = w;
        this.cfg = cfg;
        this.clock = clock;
        this.realms = new Realms(this);
        this.econ = new Economy(this);
        this.land = new Territory(this);
        this.politics = new Politics(this);
        this.diplo = new Diplomacy(this);
        this.parties = new Parties(this);
        this.admin = new Admin(this);
        this.ticker = new Ticker(this);
        this.photos = new Photos(this);
    }

    public long now() {
        return clock.now();
    }

    // ------------------------------------------------------------------ профили игроков

    public Model.Citizen ensureCitizen(UUID id, String name) {
        Model.Citizen z = w.citizens.get(id);
        long now = now();
        if (z == null) {
            z = new Model.Citizen();
            z.id = id;
            z.name = name == null ? "?" : name;
            z.balance = cfg.startingBalance;
            z.firstSeen = now;
            w.citizens.put(id, z);
        } else if (name != null && !name.equals(z.name)) {
            z.name = name;
        }
        z.lastSeen = now;
        return z;
    }

    public Model.Citizen me(Caller c) {
        if (!c.player()) {
            // консоль: временный профиль, в базу он не попадает
            Model.Citizen z = new Model.Citizen();
            z.id = c.id();
            z.name = c.name();
            z.firstSeen = now();
            z.lastSeen = z.firstSeen;
            return z;
        }
        return ensureCitizen(c.id(), c.name());
    }

    public Model.Citizen citizen(UUID id) {
        return id == null ? null : w.citizens.get(id);
    }

    /** Поиск игрока по нику (без учёта регистра) среди всех, кого мод когда-либо видел. */
    public Model.Citizen citizenByName(String name) {
        String k = Fmt.norm(name);
        if (k.isEmpty()) return null;
        for (Model.Citizen z : w.citizens.values()) {
            if (Fmt.norm(z.name).equals(k)) return z;
        }
        return null;
    }

    public String nameOf(UUID id) {
        Model.Citizen z = citizen(id);
        return z == null ? "?" : z.name;
    }

    // ------------------------------------------------------------------ поиск сущностей

    public Model.Nation nation(Long id) {
        return id == null ? null : w.nations.get(id);
    }

    public Model.City city(Long id) {
        return id == null ? null : w.cities.get(id);
    }

    public Model.Party party(Long id) {
        return id == null ? null : w.parties.get(id);
    }

    public Model.Nation nationOf(UUID player) {
        Model.Citizen z = citizen(player);
        return z == null ? null : nation(z.nationId);
    }

    public Model.City cityOf(UUID player) {
        Model.Citizen z = citizen(player);
        return z == null ? null : city(z.cityId);
    }

    public Model.Party partyOf(UUID player) {
        Model.Citizen z = citizen(player);
        return z == null ? null : party(z.partyId);
    }

    public Model.Nation nationByName(String name) {
        String k = Fmt.norm(name);
        if (k.isEmpty()) return null;
        for (Model.Nation n : w.nations.values()) {
            if (Fmt.norm(n.name).equals(k)) return n;
        }
        return null;
    }

    public Model.City cityByName(String name) {
        String k = Fmt.norm(name);
        if (k.isEmpty()) return null;
        for (Model.City c : w.cities.values()) {
            if (Fmt.norm(c.name).equals(k)) return c;
        }
        return null;
    }

    public Model.Party partyByName(long nationId, String name) {
        String k = Fmt.norm(name);
        if (k.isEmpty()) return null;
        for (Model.Party p : w.parties.values()) {
            if (p.nationId == nationId && Fmt.norm(p.name).equals(k)) return p;
        }
        return null;
    }

    // ------------------------------------------------------------------ составы

    public List<Model.Citizen> members(Model.Nation n) {
        List<Model.Citizen> out = new ArrayList<>();
        for (Model.Citizen z : w.citizens.values()) {
            if (z.nationId != null && z.nationId == n.id) out.add(z);
        }
        return out;
    }

    public List<Model.Citizen> residents(Model.City c) {
        List<Model.Citizen> out = new ArrayList<>();
        for (Model.Citizen z : w.citizens.values()) {
            if (z.cityId != null && z.cityId == c.id) out.add(z);
        }
        return out;
    }

    public List<Model.Citizen> partyMembers(Model.Party p) {
        List<Model.Citizen> out = new ArrayList<>();
        for (Model.Citizen z : w.citizens.values()) {
            if (z.partyId != null && z.partyId == p.id) out.add(z);
        }
        return out;
    }

    public List<Model.City> citiesOf(Model.Nation n) {
        List<Model.City> out = new ArrayList<>();
        for (Model.City c : w.cities.values()) {
            if (c.nationId != null && c.nationId == n.id) out.add(c);
        }
        return out;
    }

    public boolean isMember(Model.Nation n, UUID u) {
        Model.Citizen z = citizen(u);
        return z != null && z.nationId != null && z.nationId == n.id;
    }

    // ------------------------------------------------------------------ права

    public boolean isLeader(Model.Nation n, UUID u) {
        return n != null && u != null && u.equals(n.leader);
    }

    /** Правитель или любой министр. */
    public boolean isOfficial(Model.Nation n, UUID u) {
        return n != null && (isLeader(n, u) || n.ministers.containsKey(u));
    }

    /** Правитель или министр с нужным портфелем. */
    public boolean can(Model.Nation n, UUID u, Model.Portfolio p) {
        return n != null && (isLeader(n, u) || n.ministers.get(u) == p);
    }

    // ------------------------------------------------------------------ форматирование и проверки

    public String money(long n) {
        String cur = Fmt.plural(n, cfg.currencyOne, cfg.currencyFew, cfg.currencyMany);
        return Fmt.num(n) + " " + cur;
    }

    /** Возвращает текст ошибки или null, если название допустимо. */
    public String checkName(String name) {
        if (name == null || name.isEmpty()) return "Укажите название.";
        if (name.length() < cfg.minNameLength || name.length() > cfg.maxNameLength) {
            return "Название должно быть длиной от " + cfg.minNameLength + " до " + cfg.maxNameLength + " символов.";
        }
        if (!Fmt.validNameChars(name)) {
            return "В названии можно использовать только буквы, цифры, «_» и «-» (без пробелов).";
        }
        return null;
    }

    // ------------------------------------------------------------------ рассылка

    public void toPlayer(UUID id, String text) {
        outbox.add(new Notice(Notice.Kind.PLAYER, 0, id, text));
    }

    public void toNation(long nationId, String text) {
        outbox.add(new Notice(Notice.Kind.NATION, nationId, null, text));
    }

    public void toOfficials(long nationId, String text) {
        outbox.add(new Notice(Notice.Kind.NATION_OFFICIALS, nationId, null, text));
    }

    public void toCity(long cityId, String text) {
        outbox.add(new Notice(Notice.Kind.CITY, cityId, null, text));
    }

    public void toParty(long partyId, String text) {
        outbox.add(new Notice(Notice.Kind.PARTY, partyId, null, text));
    }

    public void toAll(String text) {
        outbox.add(new Notice(Notice.Kind.ALL, 0, null, text));
    }

    /** Забирает накопленные уведомления. */
    public List<Notice> drain() {
        if (outbox.isEmpty()) return List.of();
        List<Notice> copy = new ArrayList<>(outbox);
        outbox.clear();
        return copy;
    }

    /** Кто из игроков онлайн должен получить это уведомление. */
    public Set<UUID> recipients(Notice n) {
        Set<UUID> out = new LinkedHashSet<>();
        switch (n.kind()) {
            case PLAYER -> {
                if (online.contains(n.player())) out.add(n.player());
            }
            case ALL -> out.addAll(online);
            case NATION -> {
                for (UUID u : online) {
                    Model.Citizen z = w.citizens.get(u);
                    if (z != null && z.nationId != null && z.nationId == n.id()) out.add(u);
                }
            }
            case NATION_OFFICIALS -> {
                Model.Nation nat = w.nations.get(n.id());
                if (nat != null) {
                    for (UUID u : online) {
                        if (isOfficial(nat, u)) out.add(u);
                    }
                }
            }
            case CITY -> {
                for (UUID u : online) {
                    Model.Citizen z = w.citizens.get(u);
                    if (z != null && z.cityId != null && z.cityId == n.id()) out.add(u);
                }
            }
            case PARTY -> {
                for (UUID u : online) {
                    Model.Citizen z = w.citizens.get(u);
                    if (z != null && z.partyId != null && z.partyId == n.id()) out.add(u);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ временные записи

    void putPending(String key, long ttlMs) {
        pending.put(key, now() + ttlMs);
    }

    boolean hasPending(String key) {
        Long until = pending.get(key);
        if (until == null) return false;
        if (until < now()) {
            pending.remove(key);
            return false;
        }
        return true;
    }

    void removePending(String key) {
        pending.remove(key);
    }
}
