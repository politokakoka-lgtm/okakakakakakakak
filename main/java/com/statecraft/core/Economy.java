package com.statecraft.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Деньги игроков, казна нации и города, налоги. */
public final class Economy {
    private final Game g;

    Economy(Game g) {
        this.g = g;
    }

    public Result balance(Caller c) {
        Model.Citizen me = g.me(c);
        StringBuilder sb = new StringBuilder();
        sb.append("Ваш баланс: ").append(Fmt.h(g.money(me.balance))).append('\n');
        long per = g.cfg.incomePerHour * g.cfg.incomeIntervalMinutes / 60;
        sb.append(Fmt.GRAY).append("Доход: ").append(g.money(per)).append(" каждые ")
                .append(g.cfg.incomeIntervalMinutes).append(" мин онлайна");
        Model.Nation n = g.nationOf(me.id);
        Model.City ct = g.cityOf(me.id);
        if (n != null && n.taxPercent > 0) sb.append("; налог нации ").append(n.taxPercent).append("%");
        if (ct != null && ct.taxPercent > 0) sb.append("; налог города ").append(ct.taxPercent).append("%");
        return Result.good(sb.toString());
    }

    public Result pay(Caller c, String targetName, long amount) {
        Model.Citizen me = g.me(c);
        if (amount <= 0) return Result.bad("Сумма должна быть больше нуля.");
        Model.Citizen to = g.citizenByName(targetName);
        if (to == null) return Result.bad("Игрок «" + targetName + "» не найден (он должен хоть раз зайти на сервер).");
        if (to.id.equals(me.id)) return Result.bad("Нельзя переводить деньги самому себе.");
        if (me.balance < amount) return Result.bad("Недостаточно средств: у вас " + g.money(me.balance) + ".");
        me.balance -= amount;
        to.balance += amount;
        g.toPlayer(to.id, Fmt.GREEN + me.name + " перевёл вам " + g.money(amount) + ".");
        return Result.good("Вы перевели " + Fmt.h(g.money(amount)) + " игроку " + Fmt.h(to.name) + ".");
    }

    public Result baltop(Caller c) {
        List<Model.Citizen> all = new ArrayList<>(g.w.citizens.values());
        all.sort(Comparator.comparingLong((Model.Citizen z) -> z.balance).reversed());
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Самые богатые игроки:");
        int i = 1;
        for (Model.Citizen z : all) {
            if (i > 10) break;
            sb.append('\n').append(Fmt.GRAY).append(i).append(". ").append(Fmt.WHITE).append(z.name)
                    .append(Fmt.GRAY).append(" — ").append(Fmt.YELLOW).append(g.money(z.balance));
            i++;
        }
        return Result.good(sb.toString());
    }

    // ------------------------------------------------------------------ казна

    public Result deposit(Caller c, Model.OwnerType type, long amount) {
        Model.Citizen me = g.me(c);
        if (amount <= 0) return Result.bad("Сумма должна быть больше нуля.");
        if (me.balance < amount) return Result.bad("Недостаточно средств: у вас " + g.money(me.balance) + ".");
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationOf(me.id);
            if (n == null) return Result.bad("Вы не состоите в нации.");
            me.balance -= amount;
            n.treasury += amount;
            g.toNation(n.id, Fmt.GRAY + me.name + " пополнил казну нации на " + g.money(amount) + ". В казне: " + g.money(n.treasury) + ".");
            return Result.silent();
        }
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        me.balance -= amount;
        ct.treasury += amount;
        g.toCity(ct.id, Fmt.GRAY + me.name + " пополнил казну города на " + g.money(amount) + ". В казне: " + g.money(ct.treasury) + ".");
        return Result.silent();
    }

    public Result withdraw(Caller c, Model.OwnerType type, long amount) {
        Model.Citizen me = g.me(c);
        if (amount <= 0) return Result.bad("Сумма должна быть больше нуля.");
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationOf(me.id);
            if (n == null) return Result.bad("Вы не состоите в нации.");
            if (!g.can(n, me.id, Model.Portfolio.FINANCE)) return Result.bad("Снимать деньги из казны может правитель или министр финансов.");
            if (n.treasury < amount) return Result.bad("В казне только " + g.money(n.treasury) + ".");
            n.treasury -= amount;
            me.balance += amount;
            g.toOfficials(n.id, Fmt.GRAY + me.name + " снял из казны нации " + g.money(amount) + ". Осталось: " + g.money(n.treasury) + ".");
            return Result.good("Вы сняли " + Fmt.h(g.money(amount)) + " из казны нации.");
        }
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Снимать деньги из казны города может только мэр.");
        if (ct.treasury < amount) return Result.bad("В казне только " + g.money(ct.treasury) + ".");
        ct.treasury -= amount;
        me.balance += amount;
        return Result.good("Вы сняли " + Fmt.h(g.money(amount)) + " из казны города.");
    }

    public Result treasury(Caller c, Model.OwnerType type) {
        Model.Citizen me = g.me(c);
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationOf(me.id);
            if (n == null) return Result.bad("Вы не состоите в нации.");
            return Result.good("Казна нации " + Fmt.h(n.name) + ": " + Fmt.h(g.money(n.treasury)) + ". Налог на доходы: " + Fmt.h(n.taxPercent + "%") + ".");
        }
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        return Result.good("Казна города " + Fmt.h(ct.name) + ": " + Fmt.h(g.money(ct.treasury)) + ". Налог на доходы: " + Fmt.h(ct.taxPercent + "%") + ".");
    }

    public Result setTax(Caller c, Model.OwnerType type, int percent) {
        Model.Citizen me = g.me(c);
        if (percent < 0 || percent > g.cfg.maxTaxPercent) {
            return Result.bad("Налог должен быть от 0 до " + g.cfg.maxTaxPercent + "%.");
        }
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationOf(me.id);
            if (n == null) return Result.bad("Вы не состоите в нации.");
            if (n.government.elective()) {
                return Result.bad("При форме правления «" + n.government.title + "» налог меняется голосованием: /law propose tax <процент>");
            }
            if (!g.can(n, me.id, Model.Portfolio.FINANCE)) return Result.bad("Менять налог может правитель или министр финансов.");
            n.taxPercent = percent;
            g.toNation(n.id, Fmt.YELLOW + "Указом " + me.name + " налог нации на доходы теперь " + percent + "%.");
            return Result.silent();
        }
        Model.City ct = g.cityOf(me.id);
        if (ct == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(ct.mayor)) return Result.bad("Менять налог города может только мэр.");
        ct.taxPercent = percent;
        g.toCity(ct.id, Fmt.YELLOW + "Мэр " + me.name + " установил налог города на доходы: " + percent + "%.");
        return Result.silent();
    }

    // ------------------------------------------------------------------ доход (вызывает Ticker)

    /** Выплачивает игроку доход за очередной интервал и удерживает налоги. Возвращает чистую сумму. */
    long payIncome(Model.Citizen z) {
        long per = g.cfg.incomePerHour * g.cfg.incomeIntervalMinutes / 60;
        if (per <= 0) return 0;
        Model.Nation n = g.nation(z.nationId);
        Model.City ct = g.city(z.cityId);
        long nTax = 0;
        long cTax = 0;
        if (n != null && n.taxPercent > 0) nTax = Math.min(per, per * n.taxPercent / 100);
        if (ct != null && ct.taxPercent > 0) cTax = Math.min(per - nTax, per * ct.taxPercent / 100);
        if (n != null) n.treasury += nTax;
        if (ct != null) ct.treasury += cTax;
        long net = per - nTax - cTax;
        z.balance += net;
        if (g.cfg.incomeMessages) {
            String tax = nTax + cTax > 0 ? " (налоги: " + g.money(nTax + cTax) + ")" : "";
            g.toPlayer(z.id, Fmt.GRAY + "Доход за время игры: " + Fmt.GREEN + "+" + g.money(net) + Fmt.GRAY + tax);
        }
        return net;
    }
}
