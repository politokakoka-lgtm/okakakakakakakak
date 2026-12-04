package com.statecraft.core;

import java.util.UUID;

/** Приват территорий по чанкам: занять, освободить, карта, проверка доступа. */
public final class Territory {
    private final Game g;

    Territory(Game g) {
        this.g = g;
    }

    public static String key(String dim, int x, int z) {
        return dim + ":" + x + ":" + z;
    }

    private static String dimName(String dim) {
        if (dim == null) return "?";
        return switch (dim) {
            case "o" -> "Верхний мир";
            case "n" -> "Незер";
            case "e" -> "Энд";
            default -> "?";
        };
    }

    // ------------------------------------------------------------------ владельцы

    private String ownerText(Model.Claim cl) {
        if (cl.type == Model.OwnerType.NATION) {
            Model.Nation n = g.nation(cl.ownerId);
            return n == null ? "нация ?" : "нация " + n.name;
        }
        Model.City c = g.city(cl.ownerId);
        if (c == null) return "город ?";
        Model.Nation n = g.nation(c.nationId);
        return "город " + c.name + (n == null ? "" : " (" + n.name + ")");
    }

    /** Текст «кому принадлежит чанк»; null — чанк свободный. */
    public String ownerOf(String key) {
        Model.Claim cl = g.w.claims.get(key);
        return cl == null ? null : ownerText(cl);
    }

    /** Подпись территории для сообщений при пересечении границы; null — дикие земли. */
    public String label(String dim, int cx, int cz) {
        if (dim == null) return null;
        return ownerOf(key(dim, cx, cz));
    }

    /** Занят ли чанк кем-нибудь (нацией или городом). */
    public boolean isClaimed(String dim, int cx, int cz) {
        return dim != null && g.w.claims.containsKey(key(dim, cx, cz));
    }

    void setClaim(String key, Model.OwnerType type, long ownerId) {
        Model.Claim cl = new Model.Claim();
        cl.type = type;
        cl.ownerId = ownerId;
        cl.at = g.now();
        g.w.claims.put(key, cl);
    }

    void removeAll(Model.OwnerType type, long ownerId) {
        g.w.claims.values().removeIf(cl -> cl.type == type && cl.ownerId == ownerId);
    }

    public int count(Model.OwnerType type, long ownerId) {
        int n = 0;
        for (Model.Claim cl : g.w.claims.values()) {
            if (cl.type == type && cl.ownerId == ownerId) n++;
        }
        return n;
    }

    public int limit(Model.OwnerType type, long ownerId) {
        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nation(ownerId);
            int members = n == null ? 0 : g.members(n).size();
            return g.cfg.nationBaseClaims + g.cfg.nationClaimsPerMember * members;
        }
        Model.City c = g.city(ownerId);
        int members = c == null ? 0 : g.residents(c).size();
        return g.cfg.cityBaseClaims + g.cfg.cityClaimsPerMember * members;
    }

    private boolean adjacent(Model.OwnerType type, long ownerId, String dim, int cx, int cz) {
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] o : d) {
            Model.Claim cl = g.w.claims.get(key(dim, cx + o[0], cz + o[1]));
            if (cl != null && cl.type == type && cl.ownerId == ownerId) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ команды

    public Result claim(Caller c, Model.OwnerType type) {
        Model.Citizen me = g.me(c);
        if (!c.hasChunk()) return Result.bad("В этом измерении территории не поддерживаются.");
        String key = key(c.dim(), c.cx(), c.cz());

        Model.Nation nat = null;
        Model.City city = null;
        long ownerId;
        long cost;
        long funds;
        if (type == Model.OwnerType.NATION) {
            nat = g.nationOf(me.id);
            if (nat == null) return Result.bad("Вы не состоите в нации.");
            if (!g.can(nat, me.id, Model.Portfolio.INTERIOR)) {
                return Result.bad("Занимать земли нации может правитель или министр внутренних дел.");
            }
            ownerId = nat.id;
            cost = g.cfg.nationClaimCost;
            funds = nat.treasury;
        } else {
            city = g.cityOf(me.id);
            if (city == null) return Result.bad("Вы не живёте ни в одном городе.");
            if (!me.id.equals(city.mayor)) return Result.bad("Занимать земли города может только мэр.");
            ownerId = city.id;
            cost = g.cfg.cityClaimCost;
            funds = city.treasury;
        }

        String owner = ownerOf(key);
        if (owner != null) return Result.bad("Этот чанк уже занят: " + owner + ".");
        int cnt = count(type, ownerId);
        int lim = limit(type, ownerId);
        if (cnt >= lim) {
            return Result.bad("Достигнут лимит территорий (" + cnt + "/" + lim + "). Чем больше жителей, тем больше земли.");
        }
        if (g.cfg.requireAdjacentClaims && cnt > 0 && !adjacent(type, ownerId, c.dim(), c.cx(), c.cz())) {
            return Result.bad("Новый чанк должен граничить с вашей территорией. Смотрите карту: /nation map");
        }
        if (funds < cost) {
            return Result.bad("В казне не хватает средств: нужно " + g.money(cost) + ", есть " + g.money(funds) + ".");
        }
        if (type == Model.OwnerType.NATION) nat.treasury -= cost;
        else city.treasury -= cost;
        setClaim(key, type, ownerId);

        String who = type == Model.OwnerType.NATION ? "нации " + Fmt.h(nat.name) : "города " + Fmt.h(city.name);
        String msg = "Чанк " + Fmt.h(c.cx() + ", " + c.cz()) + " (" + dimName(c.dim()) + ") теперь принадлежит " + who
                + ". Занято: " + (cnt + 1) + "/" + lim + ", списано из казны: " + g.money(cost) + ".";
        if (type == Model.OwnerType.NATION) g.toNation(nat.id, Fmt.GRAY + c.name() + " занял территорию. " + msg);
        else g.toCity(city.id, Fmt.GRAY + c.name() + " занял территорию. " + msg);
        return Result.silent();
    }

    public Result unclaim(Caller c, Model.OwnerType type) {
        Model.Citizen me = g.me(c);
        if (!c.hasChunk()) return Result.bad("В этом измерении территории не поддерживаются.");
        String key = key(c.dim(), c.cx(), c.cz());
        Model.Claim cl = g.w.claims.get(key);
        if (cl == null) return Result.bad("Этот чанк никому не принадлежит.");

        if (type == Model.OwnerType.NATION) {
            Model.Nation n = g.nationOf(me.id);
            if (n == null) return Result.bad("Вы не состоите в нации.");
            if (!g.can(n, me.id, Model.Portfolio.INTERIOR)) {
                return Result.bad("Освобождать земли нации может правитель или министр внутренних дел.");
            }
            if (cl.type != Model.OwnerType.NATION || cl.ownerId != n.id) return Result.bad("Этот чанк не принадлежит вашей нации.");
            if (n.capital != null && n.capital.key().equals(key)) {
                return Result.bad("Столичный чанк освободить нельзя. Чтобы распустить нацию: /nation disband");
            }
            g.w.claims.remove(key);
            return Result.good("Чанк " + Fmt.h(c.cx() + ", " + c.cz()) + " освобождён. Занято: " + count(type, n.id) + "/" + limit(type, n.id) + ".");
        }
        Model.City city = g.cityOf(me.id);
        if (city == null) return Result.bad("Вы не живёте ни в одном городе.");
        if (!me.id.equals(city.mayor)) return Result.bad("Освобождать земли города может только мэр.");
        if (cl.type != Model.OwnerType.CITY || cl.ownerId != city.id) return Result.bad("Этот чанк не принадлежит вашему городу.");
        if (city.center != null && city.center.key().equals(key)) {
            return Result.bad("Центральный чанк освободить нельзя. Чтобы распустить город: /city disband");
        }
        g.w.claims.remove(key);
        return Result.good("Чанк " + Fmt.h(c.cx() + ", " + c.cz()) + " освобождён. Занято: " + count(type, city.id) + "/" + limit(type, city.id) + ".");
    }

    public Result here(Caller c) {
        if (!c.hasChunk()) return Result.bad("В этом измерении территории не поддерживаются.");
        String owner = ownerOf(key(c.dim(), c.cx(), c.cz()));
        String pos = "чанк " + c.cx() + ", " + c.cz() + " (" + dimName(c.dim()) + ")";
        if (owner == null) return Result.good("Вы в диких землях — " + pos + " никому не принадлежит.");
        return Result.good("Вы на территории: " + Fmt.h(owner) + " — " + pos + ".");
    }

    private String colorFor(Model.Claim cl, Model.Nation myNation, Model.City myCity) {
        if (cl == null) return Fmt.DGRAY;
        Long ownerNationId;
        if (cl.type == Model.OwnerType.CITY) {
            if (myCity != null && myCity.id == cl.ownerId) return Fmt.DGREEN;
            Model.City ct = g.city(cl.ownerId);
            ownerNationId = ct == null ? null : ct.nationId;
        } else {
            ownerNationId = cl.ownerId;
        }
        if (ownerNationId != null && myNation != null) {
            if (ownerNationId == myNation.id) return Fmt.GREEN;
            Model.Relation r = g.diplo.relation(myNation.id, ownerNationId);
            if (r != null) {
                if (r.type == Model.RelationType.WAR) return Fmt.RED;
                if (r.type == Model.RelationType.ALLY) return Fmt.AQUA;
            }
        }
        return Fmt.YELLOW;
    }

    public Result map(Caller c) {
        if (!c.hasChunk()) return Result.bad("В этом измерении территории не поддерживаются.");
        Model.Citizen me = g.me(c);
        Model.Nation myNation = g.nationOf(me.id);
        Model.City myCity = g.cityOf(me.id);
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.GOLD).append("Карта территорий ").append(Fmt.GRAY).append("(север сверху, ■ — чанк 16×16)\n");
        for (int dz = -4; dz <= 4; dz++) {
            for (int dx = -7; dx <= 7; dx++) {
                Model.Claim cl = g.w.claims.get(key(c.dim(), c.cx() + dx, c.cz() + dz));
                String color = colorFor(cl, myNation, myCity);
                if (dx == 0 && dz == 0) sb.append(color).append("@");
                else sb.append(color).append(cl == null ? "·" : "■");
            }
            sb.append('\n');
        }
        sb.append(Fmt.DGREEN).append("■").append(Fmt.GRAY).append(" ваш город  ")
                .append(Fmt.GREEN).append("■").append(Fmt.GRAY).append(" ваша нация  ")
                .append(Fmt.AQUA).append("■").append(Fmt.GRAY).append(" союзник  ")
                .append(Fmt.RED).append("■").append(Fmt.GRAY).append(" враг  ")
                .append(Fmt.YELLOW).append("■").append(Fmt.GRAY).append(" чужие  ")
                .append(Fmt.WHITE).append("@").append(Fmt.GRAY).append(" вы");
        return Result.good(sb.toString());
    }

    // ------------------------------------------------------------------ защита

    private boolean warOpen(Model.Citizen p, Model.Nation owner) {
        if (!g.cfg.warGriefing || p.nationId == null) return false;
        Model.Relation r = g.diplo.relation(p.nationId, owner.id);
        return r != null && r.type == Model.RelationType.WAR && g.now() >= r.since + g.cfg.warPrepMinutes * 60_000L;
    }

    /**
     * Можно ли игроку ломать/строить/пользоваться блоками в чанке.
     * Возвращает null, если можно, иначе текст причины отказа.
     */
    public String denyReason(UUID player, String dim, int cx, int cz) {
        if (dim == null) return null;
        Model.Claim cl = g.w.claims.get(key(dim, cx, cz));
        if (cl == null) return null;
        if (g.w.bypass.contains(player)) return null;
        Model.Citizen p = g.citizen(player);

        if (cl.type == Model.OwnerType.CITY) {
            Model.City ct = g.city(cl.ownerId);
            if (ct == null) return null;
            if (p != null && p.cityId != null && p.cityId == ct.id) return null;
            Model.Nation owner = g.nation(ct.nationId);
            if (owner != null && p != null) {
                if (p.nationId != null && p.nationId == owner.id && g.isOfficial(owner, p.id)) return null;
                if (warOpen(p, owner)) return null;
            }
            return "Это земля города " + ct.name + (owner == null ? "" : " (нация " + owner.name + ")") + ".";
        }
        Model.Nation n = g.nation(cl.ownerId);
        if (n == null) return null;
        if (p != null && p.nationId != null && p.nationId == n.id) return null;
        if (p != null && warOpen(p, n)) return null;
        return "Это земля нации " + n.name + ".";
    }
}
