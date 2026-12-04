package com.statecraft.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Жизненный цикл наций и городов: основание, вступление, выход, изгнание, роспуск, чаты, профили. */
public final class Realms {
    private final Game g;

    Realms(Game g) {
        this.g = g;
    }

    private static String invKey(char kind, long id, UUID u) {
        return "inv:" + kind + ":" + id + ":" + u;
    }

    private static String appKey(long cityId, long nationId) {
        return "app:" + cityId + ":" + nationId;
    }

    private long inviteTtl() {
        return g.cfg.inviteExpireMinutes * 60_000L;
    }

    private static String kv(String key, String value) {
        return Fmt.GRAY + key + ": " + Fmt.WHITE + value + "\n";
    }

    // ================================================================== НАЦИИ

    public Result createNation(Caller c, String rawName) {
        Model.Citizen me = g.me(c);
        String name = Fmt.clean(rawName);
        String err = g.checkName(name);
        if (err != null) return Result.bad(err);
        if (me.nationId != null) return Result.bad("Вы уже состоите в нации. Сначала выйдите: /nation leave");
        if (g.nationByName(name) != null) return Result.bad("Нация с таким названием уже существует.");
        if (!c.hasChunk()) return Result.bad("Основать нацию можно в Верхнем мире, Незере или Энде.");
        String key = Territory.key(c.dim(), c.cx(), c.cz());
        String owner = g.land.ownerOf(key);
        if (owner != null) return Result.bad("Эта земля уже занята: " + owner + ". Отойдите на свободную территорию.");
        long cost = g.cfg.nationCreateCost;
        if (me.balance < cost) {
            return Result.bad("Для основания нации нужно " + g.money(cost) + ", у вас " + g.money(me.balance) + ".");
        }

        me.balance -= cost;
        long now = g.now();
        Model.Nation n = new Model.Nation();
        n.id = g.w.newId();
        n.name = name;
        n.leader = me.id;
        n.createdAt = now;
        n.termStart = now;
        n.capital = new Model.ChunkRef(c.dim(), c.cx(), c.cz());
        g.w.nations.put(n.id, n);
        me.nationId = n.id;
        me.joinedNationAt = now;
        g.land.setClaim(key, Model.OwnerType.NATION, n.id);

        if (g.cfg.announceFoundings) {
            g.toAll(Fmt.GOLD + "★ Основана нация " + Fmt.h(name) + "! Правитель — " + Fmt.h(me.name) + ".");
        }
        return Result.good("Нация " + Fmt.h(name) + " основана, вы — " + n.government.leaderTitle.toLowerCase() + ". Столица — этот чанк ("
                + c.cx() + ", " + c.cz() + ").\n" + Fmt.GRAY
                + "Дальше: /nation invite <игрок>, /nation claim, /nation government <форма>, /statecraft help");
    }

    public Result nationInfo(Caller c, String name) {
        Model.Citizen me = g.me(c);
        boolean own = name == null || name.isBlank();
        Model.Nation n = own ? g.nationOf(me.id) : g.nationByName(name);
        if (n == null) {
            return Result.bad(own ? "Вы не состоите в нации. Список наций: /nation list" : "Нация «" + name + "» не найдена.");
        }
        List<Model.Citizen> mem = g.members(n);
        int onl = 0;
        for (Model.Citizen z : mem) {
            if (g.online.contains(z.id)) onl++;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.GOLD).append("═══ Нация ").append(n.name).append(" ═══\n");
        sb.append(kv("Форма правления", n.government.title));
        sb.append(kv(n.government.leaderTitle, g.nameOf(n.leader)));
        if (n.government == Model.Government.MONARCHY) {
            sb.append(kv("Наследник", n.heir == null ? "не назначен" : g.nameOf(n.heir)));
        }
        for (Map.Entry<UUID, Model.Portfolio> e : n.ministers.entrySet()) {
            sb.append(kv(e.getValue().title, g.nameOf(e.getKey())));
        }
        sb.append(kv("Граждан", mem.size() + " (онлайн: " + onl + ")"));
        sb.append(kv("Городов", String.valueOf(g.citiesOf(n).size())));
        sb.append(kv("Территория", g.land.count(Model.OwnerType.NATION, n.id) + "/" + g.land.limit(Model.OwnerType.NATION, n.id) + " чанков"));
        sb.append(kv("Казна", g.money(n.treasury) + ", налог " + n.taxPercent + "%"));
        sb.append(kv("Границы", n.open ? "открыты, вступить может любой" : "закрыты, вход по приглашению"));
        sb.append(kv("Основана", Fmt.duration(g.now() - n.createdAt) + " назад"));
        if (n.government.elective()) {
            long left = g.politics.termEnd(n) - g.now();
            sb.append(kv("Срок полномочий", left > 0 ? "ещё " + Fmt.duration(left) : "истёк"));
        }
        if (n.election != null) sb.append(Fmt.YELLOW).append("Идут выборы! ").append(Fmt.GRAY).append("/election status\n");
        if (n.coup != null) sb.append(Fmt.RED).append("В нации зреет заговор!\n");
        sb.append(kv("Законов", String.valueOf(n.laws.size())));
        sb.append(kv("Дипломатия", g.diplo.summary(n)));
        if (n.motd != null && !n.motd.isBlank()) sb.append(Fmt.AQUA).append("«").append(n.motd).append("»");
        return Result.good(sb.toString().stripTrailing());
    }

    public Result nationList(Caller c) {
        List<Model.Nation> all = new ArrayList<>(g.w.nations.values());
        if (all.isEmpty()) return Result.good("Пока нет ни одной нации. Основать свою: /nation create <название>");
        all.sort(Comparator.comparingInt((Model.Nation n) -> g.members(n).size()).reversed());
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Нации (" + all.size() + "):");
        int i = 1;
        for (Model.Nation n : all) {
            sb.append('\n').append(Fmt.GRAY).append(i++).append(". ").append(Fmt.GOLD).append(n.name)
                    .append(Fmt.GRAY).append(" — ").append(n.government.title).append(", граждан: ").append(g.members(n).size())
                    .append(", правитель: ").append(g.nameOf(n.leader));
        }
        return Result.good(sb.toString());
    }

    public Result nationCitizens(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Граждане нации " + n.name + ":");
        for (Model.Citizen z : g.members(n)) {
            sb.append('\n').append(g.online.contains(z.id) ? Fmt.GREEN + "● " : Fmt.DGRAY + "○ ")
                    .append(Fmt.WHITE).append(z.name).append(Fmt.GRAY).append(" — ").append(roleIn(n, z.id));
            Model.Party p = g.party(z.partyId);
            if (p != null) sb.append(", партия ").append(p.name);
            if (z.title != null && !z.title.isEmpty()) sb.append(Fmt.AQUA).append(" «").append(z.title).append("»");
        }
        return Result.good(sb.toString());
    }

    public Result nationOnline(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        List<String> names = new ArrayList<>();
        for (Model.Citizen z : g.members(n)) {
            if (g.online.contains(z.id)) names.add(z.name);
        }
        return Result.good("Сейчас онлайн из нации " + Fmt.h(n.name) + " (" + names.size() + "): " + String.join(", ", names));
    }

    /** Должность игрока в нации. */
    public String roleIn(Model.Nation n, UUID u) {
        if (u.equals(n.leader)) return n.government.leaderTitle;
        Model.Portfolio p = n.ministers.get(u);
        if (p != null) return p.title;
        if (u.equals(n.heir)) return "Наследник";
        return "Гражданин";
    }

    public Result nationInvite(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Приглашать может правитель или министр внутренних дел.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null) return Result.bad("Игрок «" + targetName + "» не найден (он должен хоть раз зайти на сервер).");
        if (t.nationId != null) return Result.bad(t.name + " уже состоит в нации.");
        if (n.exiled.contains(t.id)) return Result.bad(t.name + " изгнан из вашей нации. Снять изгнание: /nation pardon " + t.name);
        g.putPending(invKey('N', n.id, t.id), inviteTtl());
        g.toPlayer(t.id, Fmt.GOLD + "Вас приглашают в нацию " + Fmt.h(n.name) + ". Принять: " + Fmt.h("/nation join " + n.name)
                + " (действует " + g.cfg.inviteExpireMinutes + " мин).");
        return Result.good("Приглашение отправлено игроку " + Fmt.h(t.name) + ".");
    }

    public Result nationJoin(Caller c, String name) {
        Model.Citizen me = g.me(c);
        if (me.nationId != null) return Result.bad("Вы уже состоите в нации. Сначала выйдите: /nation leave");
        Model.Nation n = g.nationByName(name);
        if (n == null) return Result.bad("Нация «" + name + "» не найдена.");
        if (n.exiled.contains(me.id)) return Result.bad("Вы изгнаны из этой нации.");
        String key = invKey('N', n.id, me.id);
        if (!n.open && !g.hasPending(key)) return Result.bad("Границы нации закрыты. Нужно приглашение от её правителя.");
        g.removePending(key);
        joinNation(me, n);
        return Result.good("Вы стали гражданином нации " + Fmt.h(n.name) + "!");
    }

    void joinNation(Model.Citizen z, Model.Nation n) {
        z.nationId = n.id;
        z.joinedNationAt = g.now();
        g.removePending(invKey('N', n.id, z.id));
        g.toNation(n.id, Fmt.GREEN + z.name + " стал гражданином нации.");
    }

    public Result nationLeave(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        String name = n.name;
        removeFromNation(me, n);
        if (g.w.nations.containsKey(n.id)) g.toNation(n.id, Fmt.GRAY + me.name + " покинул нацию.");
        return Result.good("Вы покинули нацию " + Fmt.h(name) + ".");
    }

    public Result nationKick(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Исключать может правитель или министр внутренних дел.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || !g.isMember(n, t.id)) return Result.bad("Такого гражданина в вашей нации нет.");
        if (t.id.equals(me.id)) return Result.bad("Чтобы уйти самому, используйте /nation leave");
        if (g.isLeader(n, t.id)) return Result.bad("Правителя исключить нельзя. Для этого есть выборы и переворот.");
        if (n.ministers.containsKey(t.id) && !g.isLeader(n, me.id)) return Result.bad("Министра может исключить только правитель.");
        removeFromNation(t, n);
        g.toPlayer(t.id, Fmt.RED + "Вас исключили из нации " + Fmt.h(n.name) + ".");
        g.toNation(n.id, Fmt.GRAY + t.name + " исключён из нации (" + me.name + ").");
        return Result.silent();
    }

    public Result nationExile(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Изгонять может правитель или министр внутренних дел.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null) return Result.bad("Игрок «" + targetName + "» не найден.");
        if (t.id.equals(me.id) || g.isLeader(n, t.id)) return Result.bad("Правителя изгнать нельзя.");
        if (n.ministers.containsKey(t.id) && !g.isLeader(n, me.id)) return Result.bad("Министра может изгнать только правитель.");
        boolean wasMember = g.isMember(n, t.id);
        if (wasMember) removeFromNation(t, n);
        n.exiled.add(t.id);
        g.toPlayer(t.id, Fmt.RED + "Вы изгнаны из нации " + Fmt.h(n.name) + " и не можете вернуться.");
        return Result.good(t.name + " изгнан(а) из нации. Вернуть право вступления: /nation pardon " + t.name);
    }

    public Result nationPardon(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Прощать может правитель или министр внутренних дел.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || !n.exiled.remove(t.id)) return Result.bad("Этот игрок не в списке изгнанных.");
        return Result.good(t.name + " прощён(а) и снова может вступить в нацию.");
    }

    public Result nationOpen(Caller c, boolean open) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Менять границы может правитель или министр внутренних дел.");
        n.open = open;
        g.toNation(n.id, Fmt.YELLOW + "Границы нации теперь " + (open ? "открыты: вступить может любой." : "закрыты: вход по приглашению."));
        return Result.silent();
    }

    public Result nationRename(Caller c, String rawName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.isLeader(n, me.id)) return Result.bad("Переименовать нацию может только правитель.");
        String name = Fmt.clean(rawName);
        String err = g.checkName(name);
        if (err != null) return Result.bad(err);
        Model.Nation other = g.nationByName(name);
        if (other != null && other.id != n.id) return Result.bad("Нация с таким названием уже существует.");
        String old = n.name;
        n.name = name;
        g.toAll(Fmt.GOLD + "Нация " + Fmt.h(old) + " теперь называется " + Fmt.h(name) + ".");
        return Result.silent();
    }

    public Result nationMotd(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.isLeader(n, me.id)) return Result.bad("Менять объявление может только правитель.");
        String t = Fmt.clean(text);
        if (t.length() > 120) return Result.bad("Объявление слишком длинное (максимум 120 символов).");
        n.motd = t;
        return Result.good(t.isEmpty() ? "Объявление убрано." : "Объявление нации обновлено.");
    }

    public Result nationTitle(Caller c, String targetName, String title) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.isLeader(n, me.id)) return Result.bad("Раздавать титулы может только правитель.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || !g.isMember(n, t.id)) return Result.bad("Такого гражданина в вашей нации нет.");
        String s = Fmt.clean(title);
        if (s.length() > 24) return Result.bad("Титул слишком длинный (максимум 24 символа).");
        t.title = s;
        return Result.good(s.isEmpty() ? "Титул у " + t.name + " убран." : t.name + " получил(а) титул «" + s + "».");
    }

    public Result nationDisband(Caller c, boolean confirm) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.isLeader(n, me.id)) return Result.bad("Распустить нацию может только правитель.");
        if (!confirm) {
            return Result.bad("Нация " + n.name + " будет распущена навсегда: земли освободятся, договоры исчезнут, казна перейдёт вам. "
                    + "Подтвердите: /nation disband confirm");
        }
        disbandNation(n, "решение правителя " + me.name);
        return Result.silent();
    }

    // ------------------------------------------------------------------ внутренняя кухня наций

    /** Убирает игрока из нации и подчищает всё, что с ней связано. Если это был правитель — передаёт власть. */
    void removeFromNation(Model.Citizen z, Model.Nation n) {
        z.nationId = null;
        z.joinedNationAt = 0;
        n.ministers.remove(z.id);
        if (z.id.equals(n.heir)) n.heir = null;
        if (n.election != null) {
            n.election.candidates.remove(z.id);
            n.election.votes.remove(z.id);
            n.election.votes.values().removeIf(v -> v.equals(z.id));
        }
        if (n.coup != null) {
            n.coup.supporters.remove(z.id);
            if (z.id.equals(n.coup.initiator)) n.coup = null;
        }
        for (Model.Proposal p : g.w.proposals) {
            if (p.nationId == n.id && p.status == Model.ProposalStatus.OPEN) p.votes.remove(z.id);
        }
        Model.Party party = g.party(z.partyId);
        if (party != null) g.parties.removeMember(z, party);
        else z.partyId = null;
        if (z.id.equals(n.leader)) g.politics.succeed(n);
    }

    void disbandNation(Model.Nation n, String reason) {
        Model.Citizen leader = g.citizen(n.leader);
        if (leader != null && n.treasury > 0) leader.balance += n.treasury;
        g.toAll(Fmt.RED + "✖ Нация " + Fmt.h(n.name) + " распущена" + (reason == null ? "." : " (" + reason + ")."));

        Set<Long> partyIds = new HashSet<>();
        for (Model.Party p : g.w.parties.values()) {
            if (p.nationId == n.id) partyIds.add(p.id);
        }
        for (Model.Citizen z : g.members(n)) {
            z.nationId = null;
            z.joinedNationAt = 0;
        }
        for (Model.Citizen z : g.w.citizens.values()) {
            if (z.partyId != null && partyIds.contains(z.partyId)) z.partyId = null;
        }
        g.w.parties.keySet().removeAll(partyIds);
        for (Model.City ct : g.citiesOf(n)) ct.nationId = null;
        g.land.removeAll(Model.OwnerType.NATION, n.id);
        g.diplo.forget(n.id);
        g.w.proposals.removeIf(p -> p.nationId == n.id);
        g.w.nations.remove(n.id);
    }

    // ================================================================== ГОРОДА

    public Result createCity(Caller c, String rawName) {
        Model.Citizen me = g.me(c);
        String name = Fmt.clean(rawName);
        String err = g.checkName(name);
        if (err != null) return Result.bad(err);
        if (me.cityId != null) return Result.bad("Вы уже живёте в городе. Сначала выйдите: /city leave");
        if (g.cityByName(name) != null) return Result.bad("Город с таким названием уже существует.");
        if (!c.hasChunk()) return Result.bad("Основать город можно в Верхнем мире, Незере или Энде.");
        String key = Territory.key(c.dim(), c.cx(), c.cz());
        String owner = g.land.ownerOf(key);
        if (owner != null) return Result.bad("Эта земля уже занята: " + owner + ". Отойдите на свободную территорию.");
        long cost = g.cfg.cityCreateCost;
        if (me.balance < cost) {
            return Result.bad("Для основания города нужно " + g.money(cost) + ", у вас " + g.money(me.balance) + ".");
        }

        me.balance -= cost;
        long now = g.now();
        Model.City ct = new Model.City();
        ct.id = g.w.newId();
        ct.name = name;
        ct.mayor = me.id;
        ct.createdAt = now;
        ct.center = new Model.ChunkRef(c.dim(), c.cx(), c.cz());
        Model.Nation n = g.nationOf(me.id);
        boolean inNation = n != null && g.can(n, me.id, Model.Portfolio.INTERIOR);
        if (inNation) ct.nationId = n.id;
        g.w.cities.put(ct.id, ct);
        me.cityId = ct.id;
        me.joinedCityAt = now;
        g.land.setClaim(key, Model.OwnerType.CITY, ct.id);

        if (g.cfg.announceFoundings) {
            g.toAll(Fmt.GOLD + "★ Основан город " + Fmt.h(name) + (inNation ? " в составе нации " + Fmt.h(n.name) : "")
                    + "! Мэр — " + Fmt.h(me.name) + ".");
        }
        return Result.good("Город " + Fmt.h(name) + " основан, вы — мэр."
                + (inNation ? "" : " Вступить в нацию: /city apply <нация>") + "\n" + Fmt.GRAY
                + "Дальше: /city invite <игрок>, /city claim, /city tax <процент>");
    }

    public Result cityInfo(Caller c, String name) {
        Model.Citizen me = g.me(c);
        boolean own = name == null || name.isBlank();
        Model.City ct = own ? g.cityOf(me.id) : g.cityByName(name);
        if (ct == null) {
            return Result.bad(own ? "Вы не живёте в городе. Список городов: /city list" : "Город «" + name + "» не найден.");
        }
        List<Model.Citizen> res = g.residents(ct);
        int onl = 0;
        for (Model.Citizen z : res) {
            if (g.online.contains(z.id)) onl++;
        }
        Model.Nation n = g.nation(ct.nationId);
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.GOLD).append("═══ Город ").append(ct.name).append(" ═══\n");
        sb.append(kv("Мэр", g.nameOf(ct.mayor)));
        sb.append(kv("Нация", n == null ? "независимый" : n.name));
        sb.append(kv("Жителей", res.size() + " (онлайн: " + onl + ")"));
        sb.append(kv("Территория", g.land.count(Model.OwnerType.CITY, ct.id) + "/" + g.land.limit(Model.OwnerType.CITY, ct.id) + " чанков"));
        sb.append(kv("Казна", g.money(ct.treasury) + ", налог " + ct.taxPercent + "%"));
        sb.append(kv("Въезд", ct.open ? "свободный" : "по приглашению"));
        sb.append(kv("Основан", Fmt.duration(g.now() - ct.createdAt) + " назад"));
        return Result.good(sb.toString().stripTrailing());
    }

    public Result cityList(Caller c) {
        List<Model.City> all = new ArrayList<>(g.w.cities.values());
        if (all.isEmpty()) return Result.good("Пока нет ни одного города. Основать свой: /city create <название>");
        all.sort(Comparator.comparingInt((Model.City ct) -> g.residents(ct).size()).reversed());
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Города (" + all.size() + "):");
        int i = 1;
        for (Model.City ct : all) {
            Model.Nation n = g.nation(ct.nationId);
            sb.append('\n').append(Fmt.GRAY).append(i++).append(". ").append(Fmt.GOLD).append(ct.name)
                    .append(Fmt.GRAY).append(" — жителей: ").append(g.residents(ct).size())
                    .append(", мэр: ").append(g.nameOf(ct.mayor))
                    .append(n == null ? ", независимый" : ", нация " + n.name);
        }
        return Result.good(sb.toString());
    }

    public Result cityInvite(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Приглашать в город может только мэр.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null) return Result.bad("Игрок «" + targetName + "» не найден (он должен хоть раз зайти на сервер).");
        if (t.cityId != null) return Result.bad(t.name + " уже живёт в городе.");
        g.putPending(invKey('C', ct.id, t.id), inviteTtl());
        g.toPlayer(t.id, Fmt.GOLD + "Вас приглашают жить в город " + Fmt.h(ct.name) + ". Принять: " + Fmt.h("/city join " + ct.name)
                + " (действует " + g.cfg.inviteExpireMinutes + " мин).");
        return Result.good("Приглашение отправлено игроку " + Fmt.h(t.name) + ".");
    }

    public Result cityJoin(Caller c, String name) {
        Model.Citizen me = g.me(c);
        if (me.cityId != null) return Result.bad("Вы уже живёте в городе. Сначала выйдите: /city leave");
        Model.City ct = g.cityByName(name);
        if (ct == null) return Result.bad("Город «" + name + "» не найден.");
        String key = invKey('C', ct.id, me.id);
        if (!ct.open && !g.hasPending(key)) return Result.bad("Въезд в город закрыт. Нужно приглашение мэра.");
        g.removePending(key);
        me.cityId = ct.id;
        me.joinedCityAt = g.now();
        g.toCity(ct.id, Fmt.GREEN + me.name + " поселился в городе.");
        Model.Nation n = g.nation(ct.nationId);
        String extra = "";
        if (n != null && me.nationId == null && !n.exiled.contains(me.id)) {
            joinNation(me, n);
            extra = " Вы также стали гражданином нации " + Fmt.h(n.name) + ".";
        }
        return Result.good("Вы поселились в городе " + Fmt.h(ct.name) + "." + extra);
    }

    public Result cityLeave(Caller c) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        String name = ct.name;
        removeFromCity(me, ct);
        if (g.w.cities.containsKey(ct.id)) g.toCity(ct.id, Fmt.GRAY + me.name + " покинул город.");
        return Result.good("Вы покинули город " + Fmt.h(name) + ".");
    }

    public Result cityKick(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Выселять может только мэр.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || t.cityId == null || t.cityId != ct.id) return Result.bad("Такого жителя в вашем городе нет.");
        if (t.id.equals(me.id)) return Result.bad("Чтобы уйти самому, используйте /city leave");
        removeFromCity(t, ct);
        g.toPlayer(t.id, Fmt.RED + "Вас выселили из города " + Fmt.h(ct.name) + ".");
        g.toCity(ct.id, Fmt.GRAY + t.name + " выселен из города (" + me.name + ").");
        return Result.silent();
    }

    public Result cityOpen(Caller c, boolean open) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Это может сделать только мэр.");
        ct.open = open;
        g.toCity(ct.id, Fmt.YELLOW + "Въезд в город теперь " + (open ? "свободный." : "по приглашению."));
        return Result.silent();
    }

    public Result cityRename(Caller c, String rawName) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Переименовать город может только мэр.");
        String name = Fmt.clean(rawName);
        String err = g.checkName(name);
        if (err != null) return Result.bad(err);
        Model.City other = g.cityByName(name);
        if (other != null && other.id != ct.id) return Result.bad("Город с таким названием уже существует.");
        String old = ct.name;
        ct.name = name;
        g.toAll(Fmt.GOLD + "Город " + Fmt.h(old) + " теперь называется " + Fmt.h(name) + ".");
        return Result.silent();
    }

    public Result cityMayor(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Передать власть может только мэр.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || t.cityId == null || t.cityId != ct.id) return Result.bad("Такого жителя в вашем городе нет.");
        if (t.id.equals(me.id)) return Result.bad("Вы уже мэр.");
        ct.mayor = t.id;
        g.toCity(ct.id, Fmt.YELLOW + me.name + " передал(а) пост мэра игроку " + t.name + ".");
        return Result.silent();
    }

    public Result cityDisband(Caller c, boolean confirm) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Распустить город может только мэр.");
        if (!confirm) {
            return Result.bad("Город " + ct.name + " будет распущен навсегда: земли освободятся, казна перейдёт вам. "
                    + "Подтвердите: /city disband confirm");
        }
        disbandCity(ct, "решение мэра " + me.name);
        return Result.silent();
    }

    public Result cityApply(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Подавать заявку может только мэр.");
        if (ct.nationId != null) return Result.bad("Город уже в составе нации. Выйти: /city leavenation");
        Model.Nation n = g.nationByName(nationName);
        if (n == null) return Result.bad("Нация «" + nationName + "» не найдена.");
        g.putPending(appKey(ct.id, n.id), g.cfg.offerExpireMinutes * 60_000L);
        g.toOfficials(n.id, Fmt.GOLD + "Город " + Fmt.h(ct.name) + " просит принять его в состав нации. Принять: "
                + Fmt.h("/nation accept " + ct.name) + " (" + g.cfg.offerExpireMinutes + " мин).");
        return Result.good("Заявка отправлена в нацию " + Fmt.h(n.name) + ". Ждите решения её правителя.");
    }

    public Result nationAcceptCity(Caller c, String cityName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) return Result.bad("Принимать города может правитель или министр внутренних дел.");
        Model.City ct = g.cityByName(cityName);
        if (ct == null) return Result.bad("Город «" + cityName + "» не найден.");
        if (ct.nationId != null) return Result.bad("Этот город уже состоит в нации.");
        String key = appKey(ct.id, n.id);
        if (!g.hasPending(key)) return Result.bad("Заявки от этого города нет или она истекла.");
        g.removePending(key);
        ct.nationId = n.id;
        for (Model.Citizen z : g.residents(ct)) {
            if (z.nationId == null && !n.exiled.contains(z.id)) joinNation(z, n);
        }
        g.toAll(Fmt.GOLD + "Город " + Fmt.h(ct.name) + " вошёл в состав нации " + Fmt.h(n.name) + ".");
        return Result.silent();
    }

    public Result nationRemoveCity(Caller c, String cityName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        if (!g.isLeader(n, me.id)) return Result.bad("Исключать города может только правитель.");
        Model.City ct = g.cityByName(cityName);
        if (ct == null || ct.nationId == null || ct.nationId != n.id) return Result.bad("Такого города в вашей нации нет.");
        ct.nationId = null;
        g.toAll(Fmt.GOLD + "Город " + Fmt.h(ct.name) + " исключён из нации " + Fmt.h(n.name) + ".");
        return Result.silent();
    }

    public Result cityLeaveNation(Caller c) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Выводить город из нации может только мэр.");
        Model.Nation n = g.nation(ct.nationId);
        if (n == null) return Result.bad("Ваш город и так независим.");
        ct.nationId = null;
        g.toAll(Fmt.GOLD + "Город " + Fmt.h(ct.name) + " вышел из состава нации " + Fmt.h(n.name) + ".");
        return Result.silent();
    }

    // ------------------------------------------------------------------ внутренняя кухня городов

    void removeFromCity(Model.Citizen z, Model.City ct) {
        z.cityId = null;
        z.joinedCityAt = 0;
        if (z.id.equals(ct.mayor)) {
            Model.Citizen next = null;
            for (Model.Citizen r : g.residents(ct)) {
                if (next == null || r.joinedCityAt < next.joinedCityAt) next = r;
            }
            if (next == null) {
                disbandCity(ct, "в городе не осталось жителей");
            } else {
                ct.mayor = next.id;
                g.toCity(ct.id, Fmt.YELLOW + "Новый мэр города — " + next.name + ".");
            }
        }
    }

    void disbandCity(Model.City ct, String reason) {
        Model.Citizen mayor = g.citizen(ct.mayor);
        if (mayor != null && ct.treasury > 0) mayor.balance += ct.treasury;
        g.toAll(Fmt.RED + "✖ Город " + Fmt.h(ct.name) + " распущен" + (reason == null ? "." : " (" + reason + ")."));
        for (Model.Citizen z : g.residents(ct)) {
            z.cityId = null;
            z.joinedCityAt = 0;
        }
        g.land.removeAll(Model.OwnerType.CITY, ct.id);
        g.w.cities.remove(ct.id);
    }

    // ================================================================== ЧАТ И ПРОФИЛИ

    public Result nationChat(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad("Вы не состоите в нации.");
        String t = Fmt.clean(text);
        if (t.isEmpty()) return Result.bad("Напишите сообщение: /nc <текст>");
        g.toNation(n.id, Fmt.BLUE + "[Нация] " + Fmt.WHITE + me.name + Fmt.GRAY + ": " + Fmt.WHITE + t);
        return Result.silent();
    }

    public Result cityChat(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        String t = Fmt.clean(text);
        if (t.isEmpty()) return Result.bad("Напишите сообщение: /cc <текст>");
        g.toCity(ct.id, Fmt.GREEN + "[Город] " + Fmt.WHITE + me.name + Fmt.GRAY + ": " + Fmt.WHITE + t);
        return Result.silent();
    }

    public Result who(Caller c, String name) {
        Model.Citizen me = g.me(c);
        Model.Citizen z = (name == null || name.isBlank()) ? me : g.citizenByName(name);
        if (z == null) return Result.bad("Игрок «" + name + "» не найден (он должен хоть раз зайти на сервер).");
        Model.Nation n = g.nation(z.nationId);
        Model.City ct = g.city(z.cityId);
        Model.Party p = g.party(z.partyId);
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.GOLD).append("═══ ").append(z.name).append(" ═══\n");
        sb.append(kv("Статус", g.online.contains(z.id) ? "в сети" : "был(а) в сети " + Fmt.duration(g.now() - z.lastSeen) + " назад"));
        sb.append(kv("Нация", n == null ? "без гражданства" : n.name + " — " + roleIn(n, z.id)));
        sb.append(kv("Город", ct == null ? "не живёт в городе" : ct.name + (z.id.equals(ct.mayor) ? " — мэр" : " — житель")));
        sb.append(kv("Партия", p == null ? "беспартийный" : p.name + (z.id.equals(p.leader) ? " — лидер" : "")));
        if (z.title != null && !z.title.isEmpty()) sb.append(kv("Титул", z.title));
        sb.append(kv("Баланс", g.money(z.balance)));
        return Result.good(sb.toString().stripTrailing());
    }
}
