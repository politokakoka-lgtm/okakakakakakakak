package com.statecraft.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Власть: форма правления, министры, выборы, законы, голосования, перевороты. */
public final class Politics {
    private static final long MIN = 60_000L;
    private static final long DAY = 86_400_000L;
    private static final String NO_NATION = "Вы не состоите в нации.";
    private static final int MAX_TEXT = 200;
    private static final int KEEP_CLOSED_PROPOSALS = 40;

    private final Game g;

    Politics(Game g) {
        this.g = g;
    }

    /** Когда истекает срок полномочий правителя (для выборных форм правления). */
    public long termEnd(Model.Nation n) {
        return n.termStart + g.cfg.termLengthDays * DAY;
    }

    // ================================================================== ФОРМА ПРАВЛЕНИЯ

    /** Указ о смене строя (монархия и диктатура). */
    public Result government(Caller c, String form) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isLeader(n, me.id)) return Result.bad("Менять форму правления может только правитель.");
        Model.Government gov = Model.Government.parse(form);
        if (gov == null) {
            return Result.bad("Неизвестная форма правления. Доступно: monarchy (монархия), dictatorship (диктатура), "
                    + "republic (республика), democracy (демократия).");
        }
        if (n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» строй меняется голосованием: /law propose government <форма>");
        }
        if (gov == n.government) return Result.bad("В нации уже установлена эта форма правления.");
        applyGovernment(n, gov, "указ " + me.name);
        return Result.silent();
    }

    private void applyGovernment(Model.Nation n, Model.Government gov, String by) {
        Model.Government old = n.government;
        n.government = gov;
        if (!gov.elective()) {
            n.election = null;
            closeAllProposals(n);
        }
        if (gov != Model.Government.MONARCHY) n.heir = null;
        g.toNation(n.id, Fmt.GOLD + "⚖ Форма правления изменена: " + Fmt.h(old.title) + " → " + Fmt.h(gov.title) + " (" + by + ").");
        if (gov.elective() && !old.elective()) {
            n.termStart = g.now();
            if (n.election == null && g.members(n).size() >= 2) startElection(n, "переход к выборной форме правления");
        }
    }

    public Result heir(Caller c, String playerName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.government != Model.Government.MONARCHY) return Result.bad("Наследника назначают только при монархии.");
        if (!g.isLeader(n, me.id)) return Result.bad("Назначить наследника может только монарх.");
        Model.Citizen t = g.citizenByName(playerName);
        if (t == null || !g.isMember(n, t.id)) return Result.bad("Такого гражданина в вашей нации нет.");
        if (t.id.equals(me.id)) return Result.bad("Монарх не может быть собственным наследником.");
        n.heir = t.id;
        g.toPlayer(t.id, Fmt.GOLD + "Вы объявлены наследником престола нации " + Fmt.h(n.name) + "!");
        return Result.good("Наследник престола: " + Fmt.h(t.name) + ".");
    }

    public Result resign(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isLeader(n, me.id)) return Result.bad("В отставку может уйти только правитель.");
        if (g.members(n).size() < 2) return Result.bad("Вы единственный гражданин. Чтобы закрыть нацию: /nation disband");
        depose(n, me.name + " ушёл(ла) в отставку");
        return Result.silent();
    }

    // ================================================================== МИНИСТРЫ

    public Result appoint(Caller c, String playerName, String portfolioName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isLeader(n, me.id)) return Result.bad("Назначать министров может только правитель.");
        Model.Portfolio p = Model.Portfolio.parse(portfolioName);
        if (p == null) {
            return Result.bad("Неизвестный портфель. Доступно: finance (финансы), defense (оборона), foreign (мид), interior (мвд).");
        }
        Model.Citizen t = g.citizenByName(playerName);
        if (t == null || !g.isMember(n, t.id)) return Result.bad("Такого гражданина в вашей нации нет.");
        if (t.id.equals(n.leader)) return Result.bad("Правитель и так обладает всеми полномочиями.");
        UUID prev = null;
        for (Map.Entry<UUID, Model.Portfolio> e : n.ministers.entrySet()) {
            if (e.getValue() == p) prev = e.getKey();
        }
        if (prev != null) {
            n.ministers.remove(prev);
            if (!prev.equals(t.id)) g.toPlayer(prev, Fmt.RED + "Вы сняты с поста: " + p.title.toLowerCase() + ".");
        }
        n.ministers.put(t.id, p);
        g.toNation(n.id, Fmt.GOLD + t.name + " назначен(а): " + Fmt.h(p.title.toLowerCase()) + ".");
        return Result.silent();
    }

    public Result dismiss(Caller c, String what) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.isLeader(n, me.id)) return Result.bad("Снимать министров может только правитель.");
        Model.Portfolio p = Model.Portfolio.parse(what);
        UUID target = null;
        if (p != null) {
            for (Map.Entry<UUID, Model.Portfolio> e : n.ministers.entrySet()) {
                if (e.getValue() == p) target = e.getKey();
            }
        } else {
            Model.Citizen t = g.citizenByName(what);
            if (t != null && n.ministers.containsKey(t.id)) target = t.id;
        }
        if (target == null) return Result.bad("Такого министра нет. Список: /nation ministers");
        Model.Portfolio had = n.ministers.remove(target);
        g.toPlayer(target, Fmt.RED + "Вы сняты с поста: " + had.title.toLowerCase() + ".");
        g.toNation(n.id, Fmt.GOLD + g.nameOf(target) + " снят(а) с поста: " + Fmt.h(had.title.toLowerCase()) + ".");
        return Result.silent();
    }

    public Result ministers(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Правительство нации " + n.name + ":\n");
        sb.append(Fmt.GRAY).append(n.government.leaderTitle).append(": ").append(Fmt.WHITE).append(g.nameOf(n.leader));
        for (Model.Portfolio p : Model.Portfolio.values()) {
            sb.append('\n').append(Fmt.GRAY).append(p.title).append(": ").append(Fmt.WHITE);
            UUID holder = null;
            for (Map.Entry<UUID, Model.Portfolio> e : n.ministers.entrySet()) {
                if (e.getValue() == p) holder = e.getKey();
            }
            sb.append(holder == null ? "не назначен" : g.nameOf(holder));
        }
        if (g.isLeader(n, me.id)) {
            sb.append('\n').append(Fmt.GRAY).append("Назначить: /nation minister <игрок> <finance|defense|foreign|interior>");
        }
        return Result.good(sb.toString());
    }

    // ================================================================== ВЫБОРЫ

    void startElection(Model.Nation n, String reason) {
        Model.Election e = new Model.Election();
        e.startedAt = g.now();
        e.endsAt = e.startedAt + g.cfg.electionDurationMinutes * MIN;
        e.reason = reason;
        n.election = e;
        g.toNation(n.id, Fmt.YELLOW + "★ Выборы правителя (" + reason + ")! Выдвинуться: " + Fmt.h("/election run [программа]")
                + Fmt.YELLOW + ", голосовать: " + Fmt.h("/election vote <игрок>") + Fmt.YELLOW
                + ". Итоги через " + g.cfg.electionDurationMinutes + " мин.");
    }

    public Result electionCall(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» выборов нет. Перейти к выборной власти: /nation government republic");
        }
        if (!g.isLeader(n, me.id)) return Result.bad("Назначить досрочные выборы может только действующий президент.");
        if (n.election != null) return Result.bad("Выборы уже идут: /election status");
        if (g.members(n).size() < 2) return Result.bad("Для выборов нужно хотя бы два гражданина.");
        startElection(n, "досрочные выборы по решению " + me.name);
        return Result.silent();
    }

    public Result run(Caller c, String platform) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Election e = n.election;
        if (e == null) return Result.bad("Сейчас выборов нет. Узнать, когда они будут: /election status");
        String pl = Fmt.clean(platform);
        if (pl.length() > 100) return Result.bad("Программа слишком длинная (максимум 100 символов).");
        Model.Candidate cd = e.candidates.get(me.id);
        if (cd != null) {
            cd.platform = pl;
            cd.partyId = me.partyId;
            return Result.good("Ваша предвыборная программа обновлена.");
        }
        cd = new Model.Candidate();
        cd.id = me.id;
        cd.partyId = me.partyId;
        cd.platform = pl;
        cd.registeredAt = g.now();
        e.candidates.put(me.id, cd);
        Model.Party party = g.party(me.partyId);
        g.toNation(n.id, Fmt.AQUA + me.name + " выдвигается на пост правителя"
                + (party == null ? "" : " от партии " + party.name) + (pl.isEmpty() ? "" : ": «" + pl + "»")
                + ". Голосовать: /election vote " + me.name);
        return Result.silent();
    }

    public Result withdraw(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Election e = n.election;
        if (e == null || !e.candidates.containsKey(me.id)) return Result.bad("Вы не участвуете в выборах.");
        e.candidates.remove(me.id);
        e.votes.values().removeIf(v -> v.equals(me.id));
        g.toNation(n.id, Fmt.GRAY + me.name + " снял(а) свою кандидатуру.");
        return Result.silent();
    }

    public Result electionVote(Caller c, String candidateName) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Election e = n.election;
        if (e == null) return Result.bad("Сейчас выборов нет.");
        Model.Citizen cand = g.citizenByName(candidateName);
        if (cand == null || !e.candidates.containsKey(cand.id)) return Result.bad("Такого кандидата нет. Список: /election status");
        boolean changed = e.votes.containsKey(me.id);
        e.votes.put(me.id, cand.id);
        if (e.votes.size() >= g.members(n).size()) {
            finishElection(n);
            return Result.silent();
        }
        return Result.good("Ваш голос " + (changed ? "переучтён" : "принят") + ": " + Fmt.h(cand.name) + ".");
    }

    public Result electionStatus(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!n.government.elective()) {
            return Result.good("При форме правления «" + n.government.title + "» выборов нет. "
                    + n.government.leaderTitle + ": " + Fmt.h(g.nameOf(n.leader)) + ".");
        }
        Model.Election e = n.election;
        if (e == null) {
            long left = termEnd(n) - g.now();
            return Result.good("Выборов сейчас нет. " + n.government.leaderTitle + ": " + Fmt.h(g.nameOf(n.leader))
                    + ". Следующие выборы через " + Fmt.h(left > 0 ? Fmt.duration(left) : "несколько секунд") + ".");
        }
        Map<UUID, Integer> tally = tally(e);
        List<Model.Candidate> list = new ArrayList<>(e.candidates.values());
        list.sort(Comparator.comparingInt((Model.Candidate cd) -> tally.getOrDefault(cd.id, 0)).reversed());
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "═══ Выборы в нации " + n.name + " ═══\n");
        sb.append(Fmt.GRAY).append("Причина: ").append(Fmt.WHITE).append(e.reason).append('\n');
        sb.append(Fmt.GRAY).append("До итогов: ").append(Fmt.WHITE).append(Fmt.duration(e.endsAt - g.now())).append('\n');
        sb.append(Fmt.GRAY).append("Проголосовало: ").append(Fmt.WHITE).append(e.votes.size()).append(" из ").append(g.members(n).size());
        if (list.isEmpty()) {
            sb.append('\n').append(Fmt.YELLOW).append("Кандидатов пока нет. Выдвинуться: /election run");
        }
        int i = 1;
        for (Model.Candidate cd : list) {
            Model.Party party = g.party(cd.partyId);
            sb.append('\n').append(Fmt.GRAY).append(i++).append(". ").append(Fmt.WHITE).append(g.nameOf(cd.id))
                    .append(Fmt.GRAY).append(" — ").append(Fmt.YELLOW).append(tally.getOrDefault(cd.id, 0)).append(" ")
                    .append(Fmt.plural(tally.getOrDefault(cd.id, 0), "голос", "голоса", "голосов"));
            if (party != null) sb.append(Fmt.GRAY).append(", партия ").append(party.name);
            if (cd.platform != null && !cd.platform.isEmpty()) sb.append(Fmt.AQUA).append(" «").append(cd.platform).append("»");
        }
        UUID mine = e.votes.get(me.id);
        sb.append('\n').append(Fmt.GRAY).append("Ваш голос: ").append(Fmt.WHITE).append(mine == null ? "не отдан" : g.nameOf(mine));
        return Result.good(sb.toString());
    }

    private Map<UUID, Integer> tally(Model.Election e) {
        Map<UUID, Integer> t = new LinkedHashMap<>();
        for (UUID id : e.candidates.keySet()) t.put(id, 0);
        for (UUID cand : e.votes.values()) t.computeIfPresent(cand, (k, v) -> v + 1);
        return t;
    }

    void finishElection(Model.Nation n) {
        Model.Election e = n.election;
        if (e == null) return;
        n.election = null;
        Map<UUID, Integer> tally = tally(e);
        UUID winner = null;
        int best = 0;
        for (Map.Entry<UUID, Integer> en : tally.entrySet()) {
            int v = en.getValue();
            if (v <= 0) continue;
            if (v > best) {
                best = v;
                winner = en.getKey();
            } else if (v == best && winner != null) {
                UUID a = winner;
                UUID b = en.getKey();
                if (b.equals(n.leader)) winner = b;
                else if (!a.equals(n.leader) && e.candidates.get(b).registeredAt < e.candidates.get(a).registeredAt) winner = b;
            }
        }

        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(tally.entrySet());
        sorted.sort(Map.Entry.<UUID, Integer>comparingByValue().reversed());
        StringBuilder res = new StringBuilder();
        for (Map.Entry<UUID, Integer> en : sorted) {
            if (res.length() > 0) res.append(", ");
            res.append(g.nameOf(en.getKey())).append(" — ").append(en.getValue());
        }

        long now = g.now();
        if (winner == null) {
            n.termStart = now;
            g.toNation(n.id, Fmt.YELLOW + "★ Выборы завершены: голосов не отдано" + (e.candidates.isEmpty() ? ", кандидатов не было" : "")
                    + ". " + n.government.leaderTitle + " " + Fmt.h(g.nameOf(n.leader)) + " сохраняет пост на новый срок.");
            return;
        }
        String wn = g.nameOf(winner);
        if (winner.equals(n.leader)) {
            n.termStart = now;
            g.toNation(n.id, Fmt.YELLOW + "★ Выборы завершены. " + Fmt.h(wn) + " переизбран(а)! (" + res + ")");
            return;
        }
        setLeader(n, winner, false);
        g.toAll(Fmt.GOLD + "★ В нации " + Fmt.h(n.name) + " выбран новый правитель — " + Fmt.h(wn) + "!");
        g.toNation(n.id, Fmt.GRAY + "Итоги выборов: " + res);
    }

    // ================================================================== СМЕНА ПРАВИТЕЛЯ

    /** Передаёт власть. Если keepCabinet = false, министры отправляются в отставку. */
    private void setLeader(Model.Nation n, UUID newLeader, boolean keepCabinet) {
        n.leader = newLeader;
        n.ministers.remove(newLeader);
        if (!keepCabinet) n.ministers.clear();
        if (newLeader.equals(n.heir) || n.government != Model.Government.MONARCHY) n.heir = null;
        n.termStart = g.now();
    }

    /** Кто займёт пост, когда правитель уходит: наследник, потом министры, потом старейший гражданин. */
    private UUID pickSuccessor(Model.Nation n, UUID exclude) {
        if (n.government == Model.Government.MONARCHY && n.heir != null && !n.heir.equals(exclude) && g.isMember(n, n.heir)) {
            return n.heir;
        }
        Model.Citizen best = null;
        for (Model.Citizen z : g.members(n)) {
            if (z.id.equals(exclude)) continue;
            boolean minister = n.ministers.containsKey(z.id);
            boolean bestMinister = best != null && n.ministers.containsKey(best.id);
            if (best == null || (minister && !bestMinister) || (minister == bestMinister && z.joinedNationAt < best.joinedNationAt)) {
                best = z;
            }
        }
        return best == null ? null : best.id;
    }

    /** Правитель покинул нацию (вышел или исключён): назначаем преемника или распускаем нацию. */
    void succeed(Model.Nation n) {
        UUID next = pickSuccessor(n, n.leader);
        if (next == null) {
            g.realms.disbandNation(n, "в нации не осталось граждан");
            return;
        }
        boolean heirCame = n.government == Model.Government.MONARCHY && next.equals(n.heir);
        setLeader(n, next, heirCame);
        announceNewLeader(n, next, "прежний правитель покинул нацию");
    }

    /** Назначение правителя администратором: без выборов, кабинет министров распускается. */
    void forceLeader(Model.Nation n, UUID next) {
        UUID old = n.leader;
        setLeader(n, next, false);
        g.toNation(n.id, Fmt.GOLD + "⚖ Администратор назначил нового правителя: " + Fmt.h(g.nameOf(next))
                + (old == null ? "" : " (вместо " + g.nameOf(old) + ")") + ".");
    }

    /** Правитель остаётся гражданином, но теряет пост (отставка, импичмент). */
    void depose(Model.Nation n, String reason) {
        UUID next = pickSuccessor(n, n.leader);
        if (next == null) return;
        boolean heirCame = n.government == Model.Government.MONARCHY && next.equals(n.heir);
        setLeader(n, next, heirCame);
        announceNewLeader(n, next, reason);
    }

    private void announceNewLeader(Model.Nation n, UUID next, String reason) {
        g.toNation(n.id, Fmt.GOLD + "⚖ " + n.government.leaderTitle + " теперь " + Fmt.h(g.nameOf(next)) + " (" + reason + ").");
        if (n.government.elective() && n.election == null && g.members(n).size() >= 2) {
            startElection(n, reason);
        }
    }

    // ================================================================== ГОЛОСОВАНИЯ И ЗАКОНЫ

    /** Кто имеет право голоса по законам: все граждане (демократия) или правительство и лидеры партий (республика). */
    public Set<UUID> council(Model.Nation n) {
        Set<UUID> out = new LinkedHashSet<>();
        if (n.government == Model.Government.DEMOCRACY) {
            for (Model.Citizen z : g.members(n)) out.add(z.id);
            return out;
        }
        if (n.leader != null) out.add(n.leader);
        out.addAll(n.ministers.keySet());
        for (Model.Party p : g.w.parties.values()) {
            if (p.nationId == n.id && p.leader != null && g.isMember(n, p.leader)) out.add(p.leader);
        }
        return out;
    }

    private List<Model.Proposal> openProposals(Model.Nation n) {
        List<Model.Proposal> out = new ArrayList<>();
        for (Model.Proposal p : g.w.proposals) {
            if (p.nationId == n.id && p.status == Model.ProposalStatus.OPEN) out.add(p);
        }
        return out;
    }

    private Result propose(Caller c, Model.ProposalKind kind, String text, String arg) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» голосований нет: законы издаёт правитель (/law decree <текст>).");
        }
        Set<UUID> council = council(n);
        if (!council.contains(me.id)) {
            return Result.bad("При республике вносить предложения может правительство и лидеры партий. Создайте партию: /party create <название>");
        }
        String t = Fmt.clean(text);
        if (t.isEmpty() || t.length() > MAX_TEXT) return Result.bad("Текст предложения — от 1 до " + MAX_TEXT + " символов.");
        List<Model.Proposal> open = openProposals(n);
        if (open.size() >= g.cfg.maxOpenProposals) {
            return Result.bad("Одновременно можно голосовать не более чем по " + g.cfg.maxOpenProposals + " предложениям. Дождитесь итогов: /law list");
        }
        if (kind != Model.ProposalKind.LAW) {
            for (Model.Proposal p : open) {
                if (p.kind == kind && p.arg.equals(arg)) return Result.bad("Такое предложение уже вынесено на голосование (№" + p.id + ").");
            }
        }
        Model.Proposal p = new Model.Proposal();
        p.id = g.w.newId();
        p.nationId = n.id;
        p.kind = kind;
        p.text = t;
        p.arg = arg == null ? "" : arg;
        p.author = me.id;
        p.createdAt = g.now();
        p.endsAt = p.createdAt + g.cfg.proposalDurationMinutes * MIN;
        p.votes.put(me.id, Boolean.TRUE);
        g.w.proposals.add(p);
        g.toNation(n.id, Fmt.YELLOW + "★ Голосование №" + p.id + " (" + kind.title + "): " + Fmt.h(t) + Fmt.YELLOW
                + " — внёс(ла) " + me.name + ". Голосовать: " + Fmt.h("/law vote " + p.id + " yes|no")
                + Fmt.YELLOW + ", " + g.cfg.proposalDurationMinutes + " мин.");
        checkProposal(p, false);
        return Result.silent();
    }

    public Result proposeLaw(Caller c, String text) {
        return propose(c, Model.ProposalKind.LAW, text, "");
    }

    public Result proposeTax(Caller c, int percent) {
        if (percent < 0 || percent > g.cfg.maxTaxPercent) return Result.bad("Налог должен быть от 0 до " + g.cfg.maxTaxPercent + "%.");
        return propose(c, Model.ProposalKind.TAX, "Установить налог на доходы " + percent + "%", String.valueOf(percent));
    }

    public Result proposeGovernment(Caller c, String form) {
        Model.Government gov = Model.Government.parse(form);
        if (gov == null) {
            return Result.bad("Неизвестная форма правления. Доступно: monarchy, dictatorship, republic, democracy.");
        }
        Model.Nation n = g.nationOf(c.id());
        if (n != null && n.government == gov) return Result.bad("В нации уже установлена эта форма правления.");
        return propose(c, Model.ProposalKind.GOVERNMENT, "Сменить форму правления на «" + gov.title + "»", gov.name());
    }

    public Result proposeWar(Caller c, String nationName) {
        Model.Nation me = g.nationOf(c.id());
        Model.Nation target = g.nationByName(nationName);
        if (target == null) return Result.bad("Нация «" + nationName + "» не найдена.");
        if (me != null) {
            String err = g.diplo.warCheck(me, target);
            if (err != null) return Result.bad(err);
        }
        return propose(c, Model.ProposalKind.WAR, "Объявить войну нации " + target.name, String.valueOf(target.id));
    }

    public Result proposeImpeach(Caller c) {
        Model.Nation n = g.nationOf(c.id());
        if (n == null) return Result.bad(NO_NATION);
        if (c.id().equals(n.leader)) return Result.bad("Вы и есть правитель. Хотите уйти — /nation resign");
        return propose(c, Model.ProposalKind.IMPEACH, "Отстранить от власти: " + g.nameOf(n.leader), n.leader.toString());
    }

    public Result proposeRepeal(Caller c, long lawId) {
        Model.Nation n = g.nationOf(c.id());
        if (n == null) return Result.bad(NO_NATION);
        Model.Law law = findLaw(n, lawId);
        if (law == null) return Result.bad("Закона №" + lawId + " нет. Список: /law list");
        return propose(c, Model.ProposalKind.REPEAL, "Отменить закон №" + lawId + ": " + law.text, String.valueOf(lawId));
    }

    private Model.Law findLaw(Model.Nation n, long id) {
        for (Model.Law l : n.laws) {
            if (l.id == id) return l;
        }
        return null;
    }

    public Result voteProposal(Caller c, long id, boolean yes) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Proposal p = null;
        for (Model.Proposal x : g.w.proposals) {
            if (x.id == id && x.nationId == n.id) p = x;
        }
        if (p == null) return Result.bad("Голосования №" + id + " в вашей нации нет. Список: /law list");
        if (p.status != Model.ProposalStatus.OPEN) return Result.bad("Голосование №" + id + " уже завершено.");
        if (!council(n).contains(me.id)) return Result.bad("В этом голосовании вы права голоса не имеете.");
        boolean changed = p.votes.containsKey(me.id);
        p.votes.put(me.id, yes);
        if (checkProposal(p, false)) return Result.silent();
        return Result.good("Ваш голос " + (changed ? "переучтён" : "принят") + ": " + (yes ? Fmt.GREEN + "ЗА" : Fmt.RED + "ПРОТИВ") + Fmt.WHITE + ".");
    }

    private int count(Model.Proposal p, boolean yes) {
        int k = 0;
        for (Boolean v : p.votes.values()) {
            if (v != null && v == yes) k++;
        }
        return k;
    }

    /** Закрывает голосование досрочно, если исход уже ясен (или по сроку, если final). Возвращает true, если закрыто. */
    private boolean checkProposal(Model.Proposal p, boolean finalCheck) {
        Model.Nation n = g.nation(p.nationId);
        if (n == null) {
            p.status = Model.ProposalStatus.REJECTED;
            return true;
        }
        int size = Math.max(1, council(n).size());
        int yes = count(p, true);
        int no = count(p, false);
        if (finalCheck) {
            int quorum = (size + 2) / 3;
            if (yes + no < quorum) {
                closeProposal(p, false, "не набрался кворум (" + (yes + no) + " из " + quorum + ")");
            } else if (yes > no) {
                closeProposal(p, true, "за " + yes + ", против " + no);
            } else {
                closeProposal(p, false, "за " + yes + ", против " + no);
            }
            return true;
        }
        if (yes * 2 > size) {
            closeProposal(p, true, "за " + yes + ", против " + no);
            return true;
        }
        if (no * 2 >= size) {
            closeProposal(p, false, "за " + yes + ", против " + no);
            return true;
        }
        return false;
    }

    private void closeProposal(Model.Proposal p, boolean passed, String why) {
        Model.Nation n = g.nation(p.nationId);
        p.status = passed ? Model.ProposalStatus.PASSED : Model.ProposalStatus.REJECTED;
        if (n == null) return;
        String outcome = null;
        if (passed) {
            outcome = apply(n, p);
            if (outcome != null) p.status = Model.ProposalStatus.REJECTED;
        }
        boolean ok = p.status == Model.ProposalStatus.PASSED;
        g.toNation(n.id, (ok ? Fmt.GREEN + "✔ Принято" : Fmt.RED + "✖ Отклонено") + Fmt.GRAY + " (№" + p.id + ", " + why + "): "
                + Fmt.WHITE + p.text + (outcome == null ? "" : Fmt.RED + " — не исполнено: " + outcome));
        pruneClosed();
    }

    private void closeAllProposals(Model.Nation n) {
        for (Model.Proposal p : openProposals(n)) {
            p.status = Model.ProposalStatus.REJECTED;
        }
    }

    private void pruneClosed() {
        int closed = 0;
        for (Model.Proposal p : g.w.proposals) {
            if (p.status != Model.ProposalStatus.OPEN) closed++;
        }
        if (closed <= KEEP_CLOSED_PROPOSALS) return;
        int remove = closed - KEEP_CLOSED_PROPOSALS;
        List<Model.Proposal> drop = new ArrayList<>();
        for (Model.Proposal p : g.w.proposals) {
            if (p.status != Model.ProposalStatus.OPEN && drop.size() < remove) drop.add(p);
        }
        g.w.proposals.removeAll(drop);
    }

    /** Исполняет принятое решение. Возвращает текст ошибки, если исполнить не удалось. */
    private String apply(Model.Nation n, Model.Proposal p) {
        switch (p.kind) {
            case LAW -> {
                addLaw(n, p.text, p.author, "голосование");
                return null;
            }
            case TAX -> {
                int pct;
                try {
                    pct = Integer.parseInt(p.arg);
                } catch (NumberFormatException e) {
                    return "некорректный налог";
                }
                if (pct < 0 || pct > g.cfg.maxTaxPercent) return "налог вне допустимых пределов";
                n.taxPercent = pct;
                return null;
            }
            case GOVERNMENT -> {
                Model.Government gov = Model.Government.parse(p.arg);
                if (gov == null) return "неизвестная форма правления";
                if (gov == n.government) return "эта форма правления уже действует";
                applyGovernment(n, gov, "решение голосования");
                return null;
            }
            case WAR -> {
                long tid;
                try {
                    tid = Long.parseLong(p.arg);
                } catch (NumberFormatException e) {
                    return "некорректная цель";
                }
                Model.Nation target = g.nation(tid);
                if (target == null) return "нации-цели больше нет";
                return g.diplo.startWar(n, target, "по решению голосования");
            }
            case IMPEACH -> {
                if (n.leader == null || !n.leader.toString().equals(p.arg)) return "правитель уже сменился";
                if (g.members(n).size() < 2) return "некому передать власть";
                depose(n, "импичмент");
                return null;
            }
            case REPEAL -> {
                long lid;
                try {
                    lid = Long.parseLong(p.arg);
                } catch (NumberFormatException e) {
                    return "некорректный номер закона";
                }
                if (!n.laws.removeIf(l -> l.id == lid)) return "закон уже отменён";
                return null;
            }
        }
        return null;
    }

    private Model.Law addLaw(Model.Nation n, String text, UUID author, String how) {
        Model.Law l = new Model.Law();
        l.id = g.w.newId();
        l.text = text;
        l.author = author;
        l.enactedAt = g.now();
        l.how = how;
        n.laws.add(l);
        return l;
    }

    public Result proposals(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!n.government.elective()) {
            return Result.good("При форме «" + n.government.title + "» голосований нет, законы издаёт правитель. Список законов: /law list");
        }
        List<Model.Proposal> open = openProposals(n);
        int size = council(n).size();
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Голосования в нации " + n.name + Fmt.GRAY + " (право голоса: " + size + "):");
        if (open.isEmpty()) sb.append('\n').append(Fmt.GRAY).append("Открытых голосований нет. Внести предложение: /law propose <текст>");
        for (Model.Proposal p : open) {
            Boolean mine = p.votes.get(me.id);
            sb.append('\n').append(Fmt.YELLOW).append("№").append(p.id).append(Fmt.GRAY).append(" [").append(p.kind.title).append("] ")
                    .append(Fmt.WHITE).append(p.text).append(Fmt.GRAY).append(" — за ").append(Fmt.GREEN).append(count(p, true))
                    .append(Fmt.GRAY).append(", против ").append(Fmt.RED).append(count(p, false)).append(Fmt.GRAY)
                    .append(", осталось ").append(Fmt.duration(p.endsAt - g.now()))
                    .append(mine == null ? "" : mine ? ", вы: ЗА" : ", вы: ПРОТИВ");
        }
        int shown = 0;
        for (int i = g.w.proposals.size() - 1; i >= 0 && shown < 3; i--) {
            Model.Proposal p = g.w.proposals.get(i);
            if (p.nationId != n.id || p.status == Model.ProposalStatus.OPEN) continue;
            if (shown == 0) sb.append('\n').append(Fmt.GRAY).append("Недавние решения:");
            sb.append('\n').append(p.status == Model.ProposalStatus.PASSED ? Fmt.GREEN + "✔ " : Fmt.RED + "✖ ")
                    .append(Fmt.GRAY).append(p.text);
            shown++;
        }
        return Result.good(sb.toString());
    }

    public Result laws(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.laws.isEmpty()) {
            return Result.good("В нации " + Fmt.h(n.name) + " пока нет законов."
                    + (n.government.elective() ? " Предложить: /law propose <текст>" : " Правитель может издать указ: /law decree <текст>"));
        }
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Законы нации " + n.name + ":");
        for (Model.Law l : n.laws) {
            sb.append('\n').append(Fmt.YELLOW).append("№").append(l.id).append(Fmt.WHITE).append(" ").append(l.text)
                    .append(Fmt.GRAY).append(" (").append(l.how).append(")");
        }
        return Result.good(sb.toString());
    }

    /** Указ правителя (монархия, диктатура). */
    public Result decree(Caller c, String text) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» законы принимает голосование: /law propose <текст>");
        }
        if (!g.isLeader(n, me.id)) return Result.bad("Издавать указы может только правитель.");
        String t = Fmt.clean(text);
        if (t.isEmpty() || t.length() > MAX_TEXT) return Result.bad("Текст указа — от 1 до " + MAX_TEXT + " символов.");
        Model.Law l = addLaw(n, t, me.id, "указ");
        g.toNation(n.id, Fmt.YELLOW + "📜 Указ №" + l.id + ": " + Fmt.WHITE + t);
        return Result.silent();
    }

    /** Отмена закона указом (монархия, диктатура). */
    public Result repeal(Caller c, long lawId) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.government.elective()) {
            return Result.bad("При форме «" + n.government.title + "» закон отменяется голосованием: /law propose repeal <номер>");
        }
        if (!g.isLeader(n, me.id)) return Result.bad("Отменять законы может только правитель.");
        if (!n.laws.removeIf(l -> l.id == lawId)) return Result.bad("Закона №" + lawId + " нет. Список: /law list");
        g.toNation(n.id, Fmt.YELLOW + "Закон №" + lawId + " отменён указом правителя.");
        return Result.silent();
    }

    // ================================================================== ПЕРЕВОРОТЫ

    private int coupRequired(Model.Nation n) {
        int members = g.members(n).size();
        return Math.max(2, (int) Math.ceil(members * g.cfg.coupSupportFraction));
    }

    public Result coupStart(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (n.coup != null) return Result.bad("Заговор уже зреет: /coup support");
        if (g.isLeader(n, me.id)) return Result.bad("Вы и так правитель.");
        int members = g.members(n).size();
        if (members < g.cfg.minMembersForCoup) {
            return Result.bad("Для переворота в нации должно быть не менее " + g.cfg.minMembersForCoup + " граждан.");
        }
        long wait = n.lastCoupAt + g.cfg.coupCooldownMinutes * MIN - g.now();
        if (n.lastCoupAt > 0 && wait > 0) return Result.bad("Недавно здесь уже был переворот. Подождите ещё " + Fmt.duration(wait) + ".");
        Model.Coup cp = new Model.Coup();
        cp.initiator = me.id;
        cp.startedAt = g.now();
        cp.endsAt = cp.startedAt + g.cfg.coupWindowMinutes * MIN;
        cp.supporters.add(me.id);
        n.coup = cp;
        g.toNation(n.id, Fmt.RED + "⚠ " + me.name + " поднимает мятеж против власти! Нужно сторонников: " + coupRequired(n)
                + ". Присоединиться: " + Fmt.h("/coup support") + Fmt.RED + " (" + g.cfg.coupWindowMinutes + " мин). "
                + "Правитель и министр обороны могут подавить мятеж: " + Fmt.h("/coup crush"));
        return Result.silent();
    }

    public Result coupSupport(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Coup cp = n.coup;
        if (cp == null) return Result.bad("Сейчас никакого мятежа нет.");
        if (g.isLeader(n, me.id)) return Result.bad("Вы правитель — мятеж направлен против вас.");
        if (!cp.supporters.add(me.id)) return Result.bad("Вы уже поддержали мятеж.");
        int need = coupRequired(n);
        g.toNation(n.id, Fmt.RED + me.name + " примкнул(а) к мятежу (" + cp.supporters.size() + "/" + need + ").");
        if (cp.supporters.size() >= need) coupSucceeds(n);
        return Result.silent();
    }

    public Result coupCrush(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        if (!g.can(n, me.id, Model.Portfolio.DEFENSE)) return Result.bad("Подавить мятеж может правитель или министр обороны.");
        Model.Coup cp = n.coup;
        if (cp == null) return Result.bad("Сейчас никакого мятежа нет.");
        UUID boss = cp.initiator;
        n.coup = null;
        n.lastCoupAt = g.now();
        Model.Citizen bc = g.citizen(boss);
        g.toNation(n.id, Fmt.GREEN + "Мятеж подавлен! Зачинщик " + g.nameOf(boss) + " лишён гражданства и изгнан.");
        if (bc != null && g.isMember(n, boss)) {
            g.realms.removeFromNation(bc, n);
            if (g.w.nations.containsKey(n.id)) n.exiled.add(boss);
            g.toPlayer(boss, Fmt.RED + "Ваш мятеж подавлен. Вы изгнаны из нации " + Fmt.h(n.name) + ".");
        }
        return Result.silent();
    }

    public Result coupStatus(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) return Result.bad(NO_NATION);
        Model.Coup cp = n.coup;
        if (cp == null) return Result.good("Мятежа нет. Поднять мятеж: /coup start (нужно " + coupRequired(n) + " сторонников из "
                + g.members(n).size() + " граждан).");
        return Result.good(Fmt.RED + "Мятеж зреет! " + Fmt.WHITE + "Зачинщик: " + g.nameOf(cp.initiator) + ", сторонников: "
                + cp.supporters.size() + "/" + coupRequired(n) + ", осталось " + Fmt.duration(cp.endsAt - g.now()) + ".");
    }

    private void coupSucceeds(Model.Nation n) {
        Model.Coup cp = n.coup;
        if (cp == null) return;
        long now = g.now();
        UUID old = n.leader;
        n.coup = null;
        n.election = null;
        closeAllProposals(n);
        n.government = Model.Government.DICTATORSHIP;
        n.leader = cp.initiator;
        n.ministers.clear();
        n.heir = null;
        n.termStart = now;
        n.lastCoupAt = now;
        g.toAll(Fmt.RED + "⚔ ПЕРЕВОРОТ в нации " + Fmt.h(n.name) + "! " + Fmt.h(g.nameOf(cp.initiator)) + " свергает "
                + Fmt.h(g.nameOf(old)) + " и становится диктатором.");
    }

    // ================================================================== СЕКУНДНЫЙ ТИК

    void tick() {
        long now = g.now();
        for (Model.Nation n : new ArrayList<>(g.w.nations.values())) {
            if (!g.w.nations.containsKey(n.id)) continue;
            if (n.coup != null && now >= n.coup.endsAt) {
                n.coup = null;
                n.lastCoupAt = now;
                g.toNation(n.id, Fmt.GREEN + "Мятеж захлебнулся: сторонников не хватило.");
            }
            if (n.election != null && now >= n.election.endsAt) finishElection(n);
            if (n.government.elective() && n.election == null && now >= termEnd(n)) {
                if (g.members(n).size() >= 2) startElection(n, "истёк срок полномочий");
                else n.termStart = now;
            }
        }
        for (Model.Proposal p : new ArrayList<>(g.w.proposals)) {
            if (p.status == Model.ProposalStatus.OPEN && now >= p.endsAt) checkProposal(p, true);
        }
    }

    // ================================================================== ПАНЕЛЬ

    public Result status(Caller c) {
        Model.Citizen me = g.me(c);
        Model.Nation n = g.nationOf(me.id);
        if (n == null) {
            return Result.good("Вы не состоите в нации. Основать свою: /nation create <название>, вступить: /nation join <название>. Помощь: /statecraft help");
        }
        StringBuilder sb = new StringBuilder();
        sb.append(Fmt.GOLD).append("═══ Власть в нации ").append(n.name).append(" ═══\n");
        sb.append(Fmt.GRAY).append("Строй: ").append(Fmt.WHITE).append(n.government.title).append(Fmt.GRAY).append(", ")
                .append(n.government.leaderTitle.toLowerCase()).append(": ").append(Fmt.WHITE).append(g.nameOf(n.leader)).append('\n');
        sb.append(Fmt.GRAY).append("Ваша должность: ").append(Fmt.WHITE).append(g.realms.roleIn(n, me.id)).append('\n');
        if (n.government.elective()) {
            long left = termEnd(n) - g.now();
            sb.append(Fmt.GRAY).append("Выборы: ").append(Fmt.WHITE)
                    .append(n.election != null ? "идут прямо сейчас" : "через " + Fmt.duration(left)).append('\n');
            sb.append(Fmt.GRAY).append("Открытых голосований: ").append(Fmt.WHITE).append(openProposals(n).size())
                    .append(council(n).contains(me.id) ? " (вы можете голосовать)" : " (вы наблюдаете)").append('\n');
        }
        sb.append(Fmt.GRAY).append("Законов: ").append(Fmt.WHITE).append(n.laws.size());
        if (n.coup != null) sb.append('\n').append(Fmt.RED).append("Мятеж! /coup status");
        sb.append('\n').append(Fmt.AQUA).append("Что вы можете:");
        boolean leader = g.isLeader(n, me.id);
        if (leader && !n.government.elective()) {
            sb.append('\n').append(Fmt.GRAY).append("• указы: /law decree <текст>, смена строя: /nation government <форма>, налог: /nation tax <%>");
        }
        if (leader) {
            sb.append('\n').append(Fmt.GRAY).append("• министры: /nation minister <игрок> <портфель>, отставка: /nation resign");
        }
        if (n.government.elective()) {
            sb.append('\n').append(Fmt.GRAY).append("• голосовать за кандидата: /election vote <игрок>, выдвинуться: /election run");
            sb.append('\n').append(Fmt.GRAY).append("• предложения: /law propose <текст>, голосовать: /law vote <№> yes|no");
        }
        sb.append('\n').append(Fmt.GRAY).append("• мятеж: /coup start (если власть вас не устраивает)");
        return Result.good(sb.toString());
    }
}
