package com.statecraft.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Политические партии внутри наций. */
public final class Parties {
    private static final String NO_NATION = "Партии существуют внутри нации. Сначала вступите в нацию.";
    private static final String NO_PARTY = "Вы не состоите в партии.";

    private final Game g;

    Parties(Game g) {
        this.g = g;
    }

    public Result create(Caller c, String rawName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (me.partyId != null && g.party(me.partyId) != null) return Result.bad("Вы уже состоите в партии. Сначала выйдите: /party leave");
        String name = Fmt.clean(rawName);
        String err = g.checkName(name);
        if (err != null) return Result.bad(err);
        if (g.partyByName(n.id, name) != null) return Result.bad("В вашей нации уже есть партия с таким названием.");
        long cost = g.cfg.partyCreateCost;
        if (me.balance < cost) return Result.bad("Для создания партии нужно " + g.money(cost) + ", у вас " + g.money(me.balance) + ".");
        me.balance -= cost;
        Model.Party p = new Model.Party();
        p.id = g.w.newId();
        p.nationId = n.id;
        p.name = name;
        p.leader = me.id;
        p.createdAt = g.now();
        g.w.parties.put(p.id, p);
        me.partyId = p.id;
        g.toNation(n.id, Fmt.AQUA + "Создана партия " + Fmt.h(name) + "! Лидер — " + me.name + ". Вступить: /party join " + name);
        return Result.silent();
    }

    public Result join(Caller c, String name) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (me.partyId != null && g.party(me.partyId) != null) return Result.bad("Вы уже состоите в партии. Сначала выйдите: /party leave");
        Model.Party p = g.partyByName(n.id, name);
        if (p == null) return Result.bad("Партии «" + Fmt.clean(name) + "» в вашей нации нет. Список: /party list");
        me.partyId = p.id;
        g.toParty(p.id, Fmt.AQUA + me.name + " вступил(а) в партию.");
        return Result.good("Вы вступили в партию " + Fmt.h(p.name) + ".");
    }

    public Result leave(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) {
            me.partyId = null;
            return Result.bad(NO_PARTY);
        }
        removeMember(me, p);
        return Result.good("Вы вышли из партии " + Fmt.h(p.name) + ".");
    }

    public Result info(Caller c, String name) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        boolean own = name == null || name.isBlank();
        Model.Party p = own ? g.party(me.partyId) : g.partyByName(n.id, name);
        if (p == null) return Result.bad(own ? NO_PARTY + " Список партий: /party list" : "Партии «" + Fmt.clean(name) + "» в вашей нации нет.");
        List<Model.Citizen> mem = g.partyMembers(p);
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.AQUA).append("═══ Партия ").append(p.name).append(" ═══\n");
        sb.append(Fmt.GRAY).append("Лидер: ").append(Fmt.WHITE).append(g.nameOf(p.leader)).append('\n');
        sb.append(Fmt.GRAY).append("Членов: ").append(Fmt.WHITE).append(mem.size()).append('\n');
        if (p.slogan != null && !p.slogan.isEmpty()) sb.append(Fmt.GRAY).append("Лозунг: ").append(Fmt.AQUA).append("«").append(p.slogan).append("»\n");
        sb.append(Fmt.GRAY).append("Основана: ").append(Fmt.WHITE).append(Fmt.duration(g.now() - p.createdAt)).append(" назад\n");
        List<String> names = new ArrayList<>();
        for (Model.Citizen z : mem) names.add(z.name);
        sb.append(Fmt.GRAY).append("Состав: ").append(Fmt.WHITE).append(String.join(", ", names));
        return Result.good(sb.toString());
    }

    public Result list(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        List<Model.Party> all = new ArrayList<>();
        for (Model.Party p : g.w.parties.values()) {
            if (p.nationId == n.id) all.add(p);
        }
        if (all.isEmpty()) return Result.good("В нации " + Fmt.h(n.name) + " пока нет партий. Создать: /party create <название>");
        all.sort(Comparator.comparingInt((Model.Party p) -> g.partyMembers(p).size()).reversed());
        StringBuilder sb = new StringBuilder(Fmt.AQUA + "Партии нации " + n.name + ":");
        for (Model.Party p : all) {
            sb.append('\n').append(Fmt.WHITE).append(p.name).append(Fmt.GRAY).append(" — членов: ").append(g.partyMembers(p).size())
                    .append(", лидер: ").append(g.nameOf(p.leader));
        }
        return Result.good(sb.toString());
    }

    public Result slogan(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) return Result.bad(NO_PARTY);
        if (!me.id.equals(p.leader)) return Result.bad("Менять лозунг может только лидер партии.");
        String t = Fmt.clean(text);
        if (t.length() > 80) return Result.bad("Лозунг слишком длинный (максимум 80 символов).");
        p.slogan = t;
        return Result.good(t.isEmpty() ? "Лозунг убран." : "Лозунг партии обновлён.");
    }

    public Result kick(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) return Result.bad(NO_PARTY);
        if (!me.id.equals(p.leader)) return Result.bad("Исключать из партии может только её лидер.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || t.partyId == null || t.partyId != p.id) return Result.bad("Такого члена в вашей партии нет.");
        if (t.id.equals(me.id)) return Result.bad("Чтобы уйти самому, используйте /party leave");
        removeMember(t, p);
        g.toPlayer(t.id, Fmt.RED + "Вас исключили из партии " + Fmt.h(p.name) + ".");
        return Result.good(t.name + " исключён(а) из партии.");
    }

    public Result leader(Caller c, String targetName) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) return Result.bad(NO_PARTY);
        if (!me.id.equals(p.leader)) return Result.bad("Передать лидерство может только лидер партии.");
        Model.Citizen t = g.citizenByName(targetName);
        if (t == null || t.partyId == null || t.partyId != p.id) return Result.bad("Такого члена в вашей партии нет.");
        if (t.id.equals(me.id)) return Result.bad("Вы уже лидер.");
        p.leader = t.id;
        g.toParty(p.id, Fmt.AQUA + "Новый лидер партии — " + t.name + ".");
        return Result.silent();
    }

    public Result disband(Caller c, boolean confirm) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) return Result.bad(NO_PARTY);
        if (!me.id.equals(p.leader)) return Result.bad("Распустить партию может только её лидер.");
        if (!confirm) return Result.bad("Партия " + p.name + " будет распущена. Подтвердите: /party disband confirm");
        disband(p, "решение лидера");
        return Result.silent();
    }

    public Result chat(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.Party p = g.party(me.partyId);
        if (p == null) return Result.bad(NO_PARTY);
        String t = Fmt.clean(text);
        if (t.isEmpty()) return Result.bad("Напишите сообщение: /pc <текст>");
        g.toParty(p.id, Fmt.AQUA + "[Партия] " + Fmt.WHITE + me.name + Fmt.GRAY + ": " + Fmt.WHITE + t);
        return Result.silent();
    }

    // ------------------------------------------------------------------ внутренняя кухня

    /** Игрок покидает партию. Если он был лидером — власть переходит другому члену, а если членов нет — партия закрывается. */
    void removeMember(Model.Citizen z, Model.Party p) {
        z.partyId = null;
        if (!z.id.equals(p.leader)) {
            g.toParty(p.id, Fmt.GRAY + z.name + " покинул(а) партию.");
            return;
        }
        Model.Citizen next = null;
        for (Model.Citizen m : g.partyMembers(p)) {
            if (next == null || m.joinedNationAt < next.joinedNationAt) next = m;
        }
        if (next == null) {
            g.w.parties.remove(p.id);
            Model.Nation n = g.nation(p.nationId);
            if (n != null) g.toNation(n.id, Fmt.GRAY + "Партия " + p.name + " прекратила существование.");
        } else {
            p.leader = next.id;
            g.toParty(p.id, Fmt.AQUA + z.name + " ушёл(ла) из партии. Новый лидер — " + next.name + ".");
        }
    }

    void disband(Model.Party p, String reason) {
        for (Model.Citizen z : g.partyMembers(p)) z.partyId = null;
        g.w.parties.remove(p.id);
        Model.Nation n = g.nation(p.nationId);
        if (n != null) g.toNation(n.id, Fmt.GRAY + "Партия " + Fmt.h(p.name) + " распущена (" + reason + ").");
    }
}
