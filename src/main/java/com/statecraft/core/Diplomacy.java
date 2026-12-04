package com.statecraft.core;

import java.util.ArrayList;
import java.util.List;

/** Отношения между нациями: союзы, пакты, войны, мир, дипломатическая почта. */
public final class Diplomacy {
    private static final long MIN = 60_000L;
    private static final int MAX_MAIL = 30;
    private static final String NO_NATION = "Вы не состоите в нации.";
    private static final String NOT_DIPLOMAT = "Вести переговоры может правитель или министр иностранных дел.";

    private final Game g;

    Diplomacy(Game g) {
        this.g = g;
    }

    private static String relKey(long a, long b) {
        return Math.min(a, b) + "-" + Math.max(a, b);
    }

    /** Отношения двух наций; null — нейтралитет. */
    public Model.Relation relation(long a, long b) {
        if (a == b) return null;
        return g.w.relations.get(relKey(a, b));
    }

    private void setRelation(Model.Nation from, Model.Nation to, Model.RelationType type) {
        Model.Relation r = new Model.Relation();
        r.a = Math.min(from.id, to.id);
        r.b = Math.max(from.id, to.id);
        r.type = type;
        r.since = g.now();
        r.initiator = from.id;
        g.w.relations.put(relKey(from.id, to.id), r);
    }

    private String otherName(Model.Relation r, long me) {
        Model.Nation o = g.nation(r.a == me ? r.b : r.a);
        return o == null ? "?" : o.name;
    }

    /** Кратко: «союзов: 1, пактов: 0, войн: 2». */
    public String summary(Model.Nation n) {
        int allies = 0;
        int pacts = 0;
        int wars = 0;
        for (Model.Relation r : g.w.relations.values()) {
            if (r.a != n.id && r.b != n.id) continue;
            if (r.type == Model.RelationType.ALLY) allies++;
            else if (r.type == Model.RelationType.PACT) pacts++;
            else if (r.type == Model.RelationType.WAR) wars++;
        }
        if (allies + pacts + wars == 0) return "нейтралитет";
        return "союзов: " + allies + ", пактов: " + pacts + ", войн: " + wars;
    }

    /** Удаляет все отношения и предложения нации (когда она распущена). */
    void forget(long nationId) {
        g.w.relations.values().removeIf(r -> r.a == nationId || r.b == nationId);
        g.w.offers.removeIf(o -> o.from == nationId || o.to == nationId);
    }

    /** Убирает просроченные предложения. */
    void expire() {
        long now = g.now();
        g.w.offers.removeIf(o -> o.expiresAt < now);
    }

    private Model.Offer findOffer(long from, long to) {
        long now = g.now();
        for (Model.Offer o : g.w.offers) {
            if (o.from == from && o.to == to && o.expiresAt >= now) return o;
        }
        return null;
    }

    // ================================================================== ДОГОВОРЫ

    public Result offer(Caller c, Model.OfferKind kind, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        Model.Nation t = g.nationByName(nationName);
        if (t == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена. Список: /nation list");
        if (t.id == n.id) return Result.bad("Нельзя заключать договоры с самим собой.");

        Model.Relation r = relation(n.id, t.id);
        boolean war = r != null && r.type == Model.RelationType.WAR;
        if (kind == Model.OfferKind.PEACE) {
            if (!war) return Result.bad("Вы не воюете с нацией " + t.name + ".");
        } else {
            if (war) return Result.bad("Вы воюете с нацией " + t.name + ". Сначала нужно заключить мир: /diplomacy peace " + t.name);
            if (r != null && r.type == Model.RelationType.ALLY) return Result.bad("Вы уже союзники с нацией " + t.name + ".");
            if (r != null && kind == Model.OfferKind.PACT) return Result.bad("Пакт о ненападении с нацией " + t.name + " уже действует.");
        }

        // встречное предложение того же рода — договор заключается сразу
        Model.Offer counter = findOffer(t.id, n.id);
        if (counter != null && counter.kind == kind) {
            g.w.offers.remove(counter);
            conclude(t, n, kind);
            return Result.silent();
        }

        g.w.offers.removeIf(o -> o.from == n.id && o.to == t.id);
        Model.Offer o = new Model.Offer();
        o.id = g.w.newId();
        o.kind = kind;
        o.from = n.id;
        o.to = t.id;
        o.by = me.id;
        o.createdAt = g.now();
        o.expiresAt = o.createdAt + g.cfg.offerExpireMinutes * MIN;
        g.w.offers.add(o);
        g.toOfficials(t.id, Fmt.GOLD + "✉ Нация " + Fmt.h(n.name) + " предлагает: " + Fmt.h(kind.title) + ". Принять: "
                + Fmt.h("/diplomacy accept " + n.name) + ", отклонить: " + Fmt.h("/diplomacy decline " + n.name)
                + " (" + g.cfg.offerExpireMinutes + " мин).");
        return Result.good("Предложение отправлено нации " + Fmt.h(t.name) + ": " + kind.title + ".");
    }

    /** Заключает договор. from — инициатор. */
    private void conclude(Model.Nation from, Model.Nation to, Model.OfferKind kind) {
        switch (kind) {
            case PEACE -> {
                g.w.relations.remove(relKey(from.id, to.id));
                g.toAll(Fmt.GREEN + "☮ Заключён мир между нациями " + Fmt.h(from.name) + " и " + Fmt.h(to.name) + ". Война окончена.");
            }
            case ALLY -> {
                setRelation(from, to, Model.RelationType.ALLY);
                g.toAll(Fmt.AQUA + "✔ Нации " + Fmt.h(from.name) + " и " + Fmt.h(to.name) + " заключили союз.");
            }
            case PACT -> {
                setRelation(from, to, Model.RelationType.PACT);
                g.toAll(Fmt.AQUA + "✔ Нации " + Fmt.h(from.name) + " и " + Fmt.h(to.name) + " подписали пакт о ненападении.");
            }
        }
        g.w.offers.removeIf(o -> (o.from == from.id && o.to == to.id) || (o.from == to.id && o.to == from.id));
    }

    public Result accept(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        Model.Nation from = g.nationByName(nationName);
        if (from == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        Model.Offer o = findOffer(from.id, n.id);
        if (o == null) return Result.bad("Предложений от нации " + from.name + " нет или они истекли. Входящие: /diplomacy offers");
        Model.Relation r = relation(n.id, from.id);
        boolean war = r != null && r.type == Model.RelationType.WAR;
        if (o.kind == Model.OfferKind.PEACE && !war) {
            g.w.offers.remove(o);
            return Result.bad("Войны с этой нацией уже нет.");
        }
        if (o.kind != Model.OfferKind.PEACE && war) {
            g.w.offers.remove(o);
            return Result.bad("С тех пор началась война — договор невозможен.");
        }
        g.w.offers.remove(o);
        conclude(from, n, o.kind);
        return Result.silent();
    }

    public Result decline(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        Model.Nation from = g.nationByName(nationName);
        if (from == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        Model.Offer o = findOffer(from.id, n.id);
        if (o == null) return Result.bad("Предложений от нации " + from.name + " нет.");
        g.w.offers.remove(o);
        g.toOfficials(from.id, Fmt.RED + "Нация " + Fmt.h(n.name) + " отклонила ваше предложение: " + o.kind.title + ".");
        return Result.good("Предложение нации " + Fmt.h(from.name) + " отклонено.");
    }

    public Result offers(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        long now = g.now();
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Предложения договоров:");
        int cnt = 0;
        for (Model.Offer o : g.w.offers) {
            if (o.expiresAt < now) continue;
            if (o.to == n.id) {
                Model.Nation f = g.nation(o.from);
                sb.append('\n').append(Fmt.GREEN).append("← ").append(Fmt.WHITE).append(f == null ? "?" : f.name).append(Fmt.GRAY)
                        .append(" предлагает ").append(o.kind.title).append(" (ещё ").append(Fmt.duration(o.expiresAt - now)).append(")");
                cnt++;
            } else if (o.from == n.id) {
                Model.Nation t = g.nation(o.to);
                sb.append('\n').append(Fmt.YELLOW).append("→ ").append(Fmt.WHITE).append(t == null ? "?" : t.name).append(Fmt.GRAY)
                        .append(": ваше предложение — ").append(o.kind.title).append(" (ещё ").append(Fmt.duration(o.expiresAt - now)).append(")");
                cnt++;
            }
        }
        if (cnt == 0) sb.append('\n').append(Fmt.GRAY).append("нет. Предложить: /diplomacy ally|pact|peace <нация>");
        return Result.good(sb.toString());
    }

    public Result relations(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        long now = g.now();
        List<String> lines = new ArrayList<>();
        for (Model.Relation r : g.w.relations.values()) {
            if (r.a != n.id && r.b != n.id) continue;
            String color = r.type == Model.RelationType.WAR ? Fmt.RED : r.type == Model.RelationType.ALLY ? Fmt.AQUA : Fmt.YELLOW;
            lines.add(color + r.type.title + Fmt.GRAY + ": " + Fmt.WHITE + otherName(r, n.id) + Fmt.GRAY
                    + " (" + Fmt.duration(now - r.since) + ")");
        }
        if (lines.isEmpty()) {
            return Result.good("У нации " + Fmt.h(n.name) + " нет союзов, пактов и войн. Предложить договор: /diplomacy ally <нация>");
        }
        return Result.good(Fmt.GOLD + "Дипломатия нации " + n.name + ":\n" + String.join("\n", lines));
    }

    public Result breakTreaty(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        Model.Nation t = g.nationByName(nationName);
        if (t == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        Model.Relation r = relation(n.id, t.id);
        if (r == null || r.type == Model.RelationType.WAR) {
            return Result.bad("С нацией " + t.name + " нет союза или пакта. Если вы воюете: /diplomacy peace " + t.name);
        }
        g.w.relations.remove(relKey(n.id, t.id));
        g.toAll(Fmt.YELLOW + "✖ Нация " + Fmt.h(n.name) + " расторгла " + (r.type == Model.RelationType.ALLY ? "союз" : "пакт о ненападении")
                + " с нацией " + Fmt.h(t.name) + ".");
        return Result.silent();
    }

    // ================================================================== ВОЙНА

    /** Можно ли a объявить войну b. Возвращает текст ошибки или null. */
    String warCheck(Model.Nation a, Model.Nation b) {
        if (a.id == b.id) return "Нельзя воевать с самим собой.";
        Model.Relation r = relation(a.id, b.id);
        if (r == null) return null;
        return switch (r.type) {
            case WAR -> "Вы уже воюете с нацией " + b.name + ".";
            case ALLY -> "Нация " + b.name + " — ваш союзник. Сначала расторгните союз: /diplomacy break " + b.name;
            case PACT -> "Между вами пакт о ненападении. Сначала расторгните его: /diplomacy break " + b.name;
        };
    }

    /** Начинает войну. Возвращает текст ошибки или null, если война объявлена. */
    String startWar(Model.Nation a, Model.Nation b, String how) {
        String err = warCheck(a, b);
        if (err != null) return err;
        setRelation(a, b, Model.RelationType.WAR);
        g.w.offers.removeIf(o -> (o.from == a.id && o.to == b.id) || (o.from == b.id && o.to == a.id));
        String grief = g.cfg.warGriefing
                ? " Через " + g.cfg.warPrepMinutes + " мин на землях противника разрешены разрушение и строительство."
                : "";
        g.toAll(Fmt.RED + "⚔ Нация " + Fmt.h(a.name) + " объявила войну нации " + Fmt.h(b.name) + " (" + how + ")!" + grief);
        return null;
    }

    public Result war(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» войну объявляет голосование: /law propose war <нация>");
        }
        if (!g.can(n, me.id, Model.Portfolio.DEFENSE)) return Result.bad("Объявить войну может правитель или министр обороны.");
        Model.Nation t = g.nationByName(nationName);
        if (t == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена. Список: /nation list");
        String err = startWar(n, t, "приказ " + me.name);
        return err == null ? Result.silent() : Result.bad(err);
    }

    public Result surrender(Caller c, String nationName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isLeader(n, me.id)) return Result.bad("Капитулировать может только правитель.");
        Model.Nation t = g.nationByName(nationName);
        if (t == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        Model.Relation r = relation(n.id, t.id);
        if (r == null || r.type != Model.RelationType.WAR) return Result.bad("Вы не воюете с нацией " + t.name + ".");
        g.w.relations.remove(relKey(n.id, t.id));
        g.toAll(Fmt.GOLD + "⚑ Нация " + Fmt.h(n.name) + " капитулировала перед нацией " + Fmt.h(t.name) + ". Война окончена.");
        return Result.silent();
    }

    // ================================================================== ПОЧТА

    public Result mail(Caller c, String nationName, String text) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        Model.Nation t = g.nationByName(nationName);
        if (t == null) return Result.bad("Нация «" + Fmt.clean(nationName) + "» не найдена.");
        if (t.id == n.id) return Result.bad("Писать самим себе незачем.");
        String body = Fmt.clean(text);
        if (body.isEmpty() || body.length() > 200) return Result.bad("Письмо — от 1 до 200 символов.");
        Model.Mail m = new Model.Mail();
        m.at = g.now();
        m.fromNation = n.id;
        m.fromName = n.name;
        m.text = body;
        t.inbox.add(m);
        while (t.inbox.size() > MAX_MAIL) t.inbox.remove(0);
        g.toOfficials(t.id, Fmt.GOLD + "✉ Письмо от нации " + Fmt.h(n.name) + ": " + Fmt.WHITE + body
                + Fmt.GRAY + " (все письма: /diplomacy inbox)");
        return Result.good("Письмо отправлено правительству нации " + Fmt.h(t.name) + ".");
    }

    public Result inbox(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isOfficial(n, me.id)) return Result.bad("Читать дипломатическую почту может только правительство.");
        if (n.inbox.isEmpty()) return Result.good("Дипломатическая почта пуста.");
        long now = g.now();
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Дипломатическая почта (" + n.inbox.size() + "):");
        for (Model.Mail m : n.inbox) {
            sb.append('\n').append(Fmt.GRAY).append(Fmt.duration(now - m.at)).append(" назад, ").append(Fmt.WHITE).append(m.fromName)
                    .append(Fmt.GRAY).append(": ").append(Fmt.WHITE).append(m.text);
        }
        return Result.good(sb.toString());
    }

    public Result clearInbox(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.FOREIGN)) return Result.bad(NOT_DIPLOMAT);
        n.inbox.clear();
        return Result.good("Почта очищена.");
    }
}
