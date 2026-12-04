package com.statecraft.core;

import java.util.UUID;

/** Команды администратора (в игре — только для операторов, в консоли — всем). */
public final class Admin {
    public static final long MAX_MONEY = 1_000_000_000_000L;

    private final Game g;

    Admin(Game g) {
        this.g = g;
    }

    private Result noPlayer(String name) {
        return Result.bad("Игрок «" + Fmt.clean(name) + "» не найден (он должен хоть раз зайти на сервер).");
    }

    // ------------------------------------------------------------------ деньги

    public Result give(Caller c, String player, long amount) {
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        if (amount <= 0 || amount > MAX_MONEY) return Result.bad("Сумма должна быть от 1 до " + Fmt.num(MAX_MONEY) + ".");
        z.balance = Math.min(MAX_MONEY, z.balance + amount);
        g.toPlayer(z.id, Fmt.GREEN + "Администратор начислил вам " + g.money(amount) + ".");
        return Result.good("Игроку " + Fmt.h(z.name) + " начислено " + Fmt.h(g.money(amount)) + ". Теперь у него " + g.money(z.balance) + ".");
    }

    public Result take(Caller c, String player, long amount) {
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        if (amount <= 0 || amount > MAX_MONEY) return Result.bad("Сумма должна быть от 1 до " + Fmt.num(MAX_MONEY) + ".");
        z.balance = Math.max(0, z.balance - amount);
        g.toPlayer(z.id, Fmt.RED + "Администратор списал с вас " + g.money(amount) + ".");
        return Result.good("У игрока " + Fmt.h(z.name) + " списано " + Fmt.h(g.money(amount)) + ". Теперь у него " + g.money(z.balance) + ".");
    }

    public Result setBalance(Caller c, String player, long amount) {
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        if (amount < 0 || amount > MAX_MONEY) return Result.bad("Сумма должна быть от 0 до " + Fmt.num(MAX_MONEY) + ".");
        z.balance = amount;
        return Result.good("Баланс игрока " + Fmt.h(z.name) + " теперь " + Fmt.h(g.money(amount)) + ".");
    }

    /** Положить в казну нации или города (отрицательная сумма — забрать). */
    public Result fund(Caller c, Model.OwnerType type, String realmName, long amount) {
        if (amount == 0 || Math.abs(amount) > MAX_MONEY) return Result.bad("Сумма должна быть ненулевой и не больше " + Fmt.num(MAX_MONEY) + " по модулю.");
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationByName(realmName);
            if (n == null) return Result.bad("Нация «" + Fmt.clean(realmName) + "» не найдена.");
            if (n.treasury + amount < 0) return Result.bad("В казне только " + g.money(n.treasury) + ".");
            n.treasury = Math.min(MAX_MONEY, n.treasury + amount);
            return Result.good("Казна нации " + Fmt.h(n.name) + " теперь " + Fmt.h(g.money(n.treasury)) + ".");
        }
        Model.City ct = g.cityByName(realmName);
        if (ct == null) return Result.bad("Город «" + Fmt.clean(realmName) + "» не найден.");
        if (ct.treasury + amount < 0) return Result.bad("В казне только " + g.money(ct.treasury) + ".");
        ct.treasury = Math.min(MAX_MONEY, ct.treasury + amount);
        return Result.good("Казна города " + Fmt.h(ct.name) + " теперь " + Fmt.h(g.money(ct.treasury)) + ".");
    }

    // ------------------------------------------------------------------ государства и города

    public Result disbandNation(Caller c, String name) {
        Model.Nation n = g.nationByName(name);
        if (n == null) return Result.bad("Нация «" + Fmt.clean(name) + "» не найдена.");
        g.realms.disbandNation(n, "решение администратора");
        return Result.good("Нация " + Fmt.h(n.name) + " распущена.");
    }

    public Result disbandCity(Caller c, String name) {
        Model.City ct = g.cityByName(name);
        if (ct == null) return Result.bad("Город «" + Fmt.clean(name) + "» не найден.");
        g.realms.disbandCity(ct, "решение администратора");
        return Result.good("Город " + Fmt.h(ct.name) + " распущен.");
    }

    public Result setLeader(Caller c, String nationName, String player) {
        Model.Nation n = g.nationByName(nationName);
        if (n == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        if (!g.isMember(n, z.id)) return Result.bad(z.name + " не является гражданином нации " + n.name + ".");
        if (z.id.equals(n.leader)) return Result.bad(z.name + " уже правитель.");
        g.politics.forceLeader(n, z.id);
        return Result.good(z.name + " назначен(а) правителем нации " + Fmt.h(n.name) + ".");
    }

    public Result setMayor(Caller c, String cityName, String player) {
        Model.City ct = g.cityByName(cityName);
        if (ct == null) return Result.bad("Город «" + Fmt.clean(cityName) + "» не найден.");
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        if (z.cityId == null || z.cityId != ct.id) return Result.bad(z.name + " не живёт в городе " + ct.name + ".");
        ct.mayor = z.id;
        g.toCity(ct.id, Fmt.YELLOW + "Администратор назначил мэром " + z.name + ".");
        return Result.good(z.name + " назначен(а) мэром города " + Fmt.h(ct.name) + ".");
    }

    /** Убирает игрока из нации, города и партии. */
    public Result expel(Caller c, String player) {
        Model.Citizen z = g.citizenByName(player);
        if (z == null) return noPlayer(player);
        Model.Nation n = g.nation(z.nationId);
        Model.City ct = g.city(z.cityId);
        if (n == null && ct == null && z.partyId == null) return Result.bad(z.name + " ни в чём не состоит.");
        if (n != null) g.realms.removeFromNation(z, n);
        if (ct != null && g.w.cities.containsKey(ct.id)) g.realms.removeFromCity(z, ct);
        z.partyId = null;
        g.toPlayer(z.id, Fmt.RED + "Администратор исключил вас из нации, города и партии.");
        return Result.good(z.name + " исключён(а) из нации, города и партии.");
    }

    // ------------------------------------------------------------------ земля

    public Result unclaimHere(Caller c) {
        if (!c.player() || !c.hasChunk()) return Result.bad("Эту команду нужно выполнять в игре, в Верхнем мире, Незере или Энде.");
        String key = Territory.key(c.dim(), c.cx(), c.cz());
        String owner = g.land.ownerOf(key);
        if (owner == null) return Result.bad("Этот чанк никому не принадлежит.");
        g.w.claims.remove(key);
        return Result.good("Чанк освобождён (был: " + owner + ").");
    }

    public Result claimHere(Caller c, Model.OwnerType type, String realmName) {
        if (!c.player() || !c.hasChunk()) return Result.bad("Эту команду нужно выполнять в игре, в Верхнем мире, Незере или Энде.");
        String key = Territory.key(c.dim(), c.cx(), c.cz());
        String owner = g.land.ownerOf(key);
        if (owner != null) return Result.bad("Чанк уже занят: " + owner + ". Сначала освободите его: /statecraft admin unclaim");
        long id;
        String name;
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationByName(realmName);
            if (n == null) return Result.bad("Нация «" + Fmt.clean(realmName) + "» не найдена.");
            id = n.id;
            name = n.name;
        } else {
            Model.City ct = g.cityByName(realmName);
            if (ct == null) return Result.bad("Город «" + Fmt.clean(realmName) + "» не найден.");
            id = ct.id;
            name = ct.name;
        }
        g.land.setClaim(key, type, id);
        return Result.good("Чанк передан: " + Fmt.h(name) + " (без списания денег и без проверки лимита).");
    }

    public Result bypass(Caller c) {
        if (!c.player()) return Result.bad("Режим обхода защиты — только для игроков.");
        UUID id = c.id();
        if (g.w.bypass.remove(id)) return Result.good("Обход защиты территорий " + Fmt.RED + "выключен" + Fmt.WHITE + ".");
        g.w.bypass.add(id);
        return Result.good("Обход защиты территорий " + Fmt.GREEN + "включён" + Fmt.WHITE + ": вы можете строить и ломать везде.");
    }

    // ------------------------------------------------------------------ политика

    public Result peace(Caller c, String a, String b) {
        Model.Nation na = g.nationByName(a);
        Model.Nation nb = g.nationByName(b);
        if (na == null) return Result.bad("Нация «" + Fmt.clean(a) + "» не найдена.");
        if (nb == null) return Result.bad("Нация «" + Fmt.clean(b) + "» не найдена.");
        Model.Relation r = g.diplo.relation(na.id, nb.id);
        if (r == null) return Result.bad("Между этими нациями нет ни союза, ни пакта, ни войны.");
        g.w.relations.values().remove(r);
        g.toAll(Fmt.GOLD + "Администратор разорвал отношения между нациями " + Fmt.h(na.name) + " и " + Fmt.h(nb.name) + " (" + r.type.title + ").");
        return Result.silent();
    }

    public Result election(Caller c, String nationName) {
        Model.Nation n = g.nationByName(nationName);
        if (n == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        if (!n.government.elective()) return Result.bad("В нации " + n.name + " форма правления «" + n.government.title + "» — выборов нет.");
        if (n.election != null) return Result.bad("Выборы в этой нации уже идут.");
        g.politics.startElection(n, "назначены администратором");
        return Result.good("Выборы в нации " + Fmt.h(n.name) + " начались.");
    }

    // ------------------------------------------------------------------ служебное

    public Result stats(Caller c) {
        return Result.good(Fmt.GOLD + "Statecraft — сводка:\n" + Fmt.GRAY
                + "Игроков в базе: " + Fmt.WHITE + g.w.citizens.size() + Fmt.GRAY + ", онлайн: " + Fmt.WHITE + g.online.size() + "\n" + Fmt.GRAY
                + "Наций: " + Fmt.WHITE + g.w.nations.size() + Fmt.GRAY + ", городов: " + Fmt.WHITE + g.w.cities.size()
                + Fmt.GRAY + ", партий: " + Fmt.WHITE + g.w.parties.size() + "\n" + Fmt.GRAY
                + "Занятых чанков: " + Fmt.WHITE + g.w.claims.size() + Fmt.GRAY + ", договоров и войн: " + Fmt.WHITE + g.w.relations.size()
                + Fmt.GRAY + ", голосований: " + Fmt.WHITE + g.w.proposals.size());
    }

    /** Перечитать config/statecraft.json без перезапуска сервера. */
    public Result reload(Caller c, Config fresh) {
        g.cfg.copyFrom(fresh);
        if (fresh.loadError != null) return Result.bad("Не удалось прочитать конфиг, оставлены значения по умолчанию: " + fresh.loadError);
        return Result.good("Настройки перечитаны.");
    }
}
