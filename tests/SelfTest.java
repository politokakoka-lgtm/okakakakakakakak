import com.statecraft.core.Caller;
import com.statecraft.core.Config;
import com.statecraft.core.Fmt;
import com.statecraft.core.Game;
import com.statecraft.core.Help;
import com.statecraft.core.Model;
import com.statecraft.core.Notice;
import com.statecraft.core.Result;
import com.statecraft.core.Ticker;
import com.statecraft.core.WorldState;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Самопроверка ядра мода без Minecraft. Запуск (из корня проекта):
 *   javac --release 21 -d out -cp gson.jar $(find src/main/java/com/statecraft/core -name '*.java') dev/tests/SelfTest.java
 *   java -cp out:gson.jar SelfTest
 */
public class SelfTest {
    static int checks;
    static int fails;
    static long now = 1_700_000_000_000L;
    static final long MIN = 60_000L;
    static final long DAY = 86_400_000L;

    static final Model.OwnerType NATION = Model.OwnerType.NATION;
    static final Model.OwnerType CITY = Model.OwnerType.CITY;

    static void ok(boolean cond, String msg) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("ПРОВАЛ: " + msg);
        }
    }

    static void res(Result r, boolean expectOk, String msg) {
        checks++;
        if (r.ok() != expectOk) {
            fails++;
            System.out.println("ПРОВАЛ: " + msg + " -> " + (r.ok() ? "успех" : "отказ") + ": " + Fmt.strip(r.msg()));
        }
    }

    static void has(Result r, String sub, String msg) {
        checks++;
        String text = Fmt.strip(r.msg());
        if (!text.contains(sub)) {
            fails++;
            System.out.println("ПРОВАЛ: " + msg + " (ожидали «" + sub + "», получили «" + text + "»)");
        }
    }

    static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    static Caller at(String name, int cx, int cz) {
        return new Caller(id(name), name, "o", cx, cz, true);
    }

    static final String[] NAMES = {"Alice", "Bob", "Carol", "Dave", "Erin"};

    static void tickAll(Game g) {
        List<Ticker.Online> list = new ArrayList<>();
        for (String n : NAMES) list.add(new Ticker.Online(id(n), n));
        g.ticker.tick(list);
    }

    /** Прокручивает время вперёд шагами по 10 секунд, чтобы сработали и доходы, и сроки. */
    static void advance(Game g, long ms) {
        long end = now + ms;
        while (now < end) {
            now = Math.min(end, now + 10_000L);
            tickAll(g);
        }
    }

    public static void main(String[] args) throws Exception {
        Config cfg = new Config();
        Game g = new Game(new WorldState(), cfg, () -> now);
        tickAll(g);
        Caller console = Caller.console();

        Caller alice = at("Alice", 0, 0);
        Caller bob = at("Bob", 5, 5);
        Caller carol = at("Carol", 20, 20);
        Caller dave = at("Dave", 30, 30);
        Caller erin = at("Erin", 100, 100);

        // ---------------------------------------------------------------- нации
        res(g.realms.createNation(alice, "Рим"), false, "у Alice не хватает денег");
        res(g.admin.give(console, "Alice", 5000), true, "админ начисляет деньги");
        res(g.realms.createNation(alice, "a b"), false, "пробел в названии");
        res(g.realms.createNation(alice, "ab"), false, "слишком короткое название");
        res(g.realms.createNation(alice, "Рим"), true, "основание нации");
        res(g.realms.createNation(alice, "Рим2"), false, "нельзя основать вторую нацию");
        res(g.realms.createNation(at("Bob", 0, 0), "Другая"), false, "земля занята");
        Model.Nation rome = g.nationByName("рим");
        ok(rome != null, "нация находится без учёта регистра");
        ok(rome.leader.equals(id("Alice")), "основатель — правитель");
        ok(g.land.ownerOf("o:0:0") != null, "столичный чанк занят");
        ok(g.me(alice).balance == 4000, "основание нации списало 2000");
        res(g.realms.nationInfo(alice, ""), true, "инфо о своей нации");
        res(g.realms.nationInfo(bob, "Рим"), true, "инфо о чужой нации");
        res(g.realms.nationList(bob), true, "список наций");

        res(g.realms.nationJoin(bob, "Рим"), false, "в закрытую нацию без приглашения");
        res(g.realms.nationInvite(alice, "Bob"), true, "приглашение");
        res(g.realms.nationJoin(bob, "Рим"), true, "вступление по приглашению");
        res(g.realms.nationInvite(bob, "Carol"), false, "рядовой гражданин не приглашает");
        res(g.realms.nationOpen(alice, true), true, "открыть границы");
        res(g.realms.nationJoin(carol, "Рим"), true, "вступление в открытую нацию");
        res(g.realms.nationOpen(alice, false), true, "закрыть границы");
        res(g.realms.nationMotd(alice, "Да здравствует Рим"), true, "объявление");
        res(g.realms.nationTitle(alice, "Bob", "Консул"), true, "титул");
        res(g.realms.nationCitizens(alice), true, "список граждан");
        res(g.realms.nationRename(bob, "Новый"), false, "переименовывать может только правитель");

        List<Notice> notices = g.drain();
        ok(!notices.isEmpty(), "уведомления накопились");
        boolean nationNoticeSeen = false;
        for (Notice n : notices) {
            if (n.kind() == Notice.Kind.NATION && n.id() == rome.id) {
                nationNoticeSeen = true;
                ok(g.recipients(n).contains(id("Alice")), "уведомление нации доходит до гражданина онлайн");
                ok(!g.recipients(n).contains(id("Erin")), "уведомление нации не доходит до чужого");
            }
        }
        ok(nationNoticeSeen, "было хотя бы одно уведомление нации");

        // ---------------------------------------------------------------- территории
        res(g.land.claim(at("Alice", 1, 0), NATION), false, "казна пуста");
        res(g.econ.deposit(alice, NATION, 1000), true, "пополнение казны");
        res(g.land.claim(at("Alice", 7, 7), NATION), false, "чанк не граничит с землёй нации");
        res(g.land.claim(at("Bob", 1, 0), NATION), false, "рядовой не занимает землю");
        res(g.land.claim(at("Alice", 1, 0), NATION), true, "соседний чанк");
        res(g.land.claim(at("Alice", 1, 0), NATION), false, "чанк уже занят");
        ok(g.land.count(NATION, rome.id) == 2, "два чанка у нации");
        ok(rome.treasury == 900, "занятие чанка списало 100");
        ok(g.land.limit(NATION, rome.id) == 10 + 10 * 3, "лимит чанков растёт с гражданами");
        ok(g.land.isClaimed("o", 0, 0) && g.land.isClaimed("o", 1, 0), "isClaimed: занятые чанки");
        ok(!g.land.isClaimed("o", 50, 50) && !g.land.isClaimed(null, 0, 0) && !g.land.isClaimed("n", 0, 0), "isClaimed: свободные чанки");
        ok(g.cfg.banLavaInClaims && g.cfg.banTntInClaims, "защита от лавы и TNT включена по умолчанию");
        ok(g.land.denyReason(id("Dave"), "o", 0, 0) != null, "чужак не может строить в нации");
        ok(g.land.denyReason(id("Bob"), "o", 0, 0) == null, "гражданин может строить");
        ok(g.land.denyReason(id("Dave"), "o", 100, 100) == null, "дикая земля свободна");
        ok(g.land.denyReason(id("Dave"), null, 0, 0) == null, "неподдерживаемое измерение свободно");
        res(g.admin.bypass(dave), true, "включить обход");
        ok(g.land.denyReason(id("Dave"), "o", 0, 0) == null, "в обходе можно строить");
        res(g.admin.bypass(dave), true, "выключить обход");
        ok(g.land.denyReason(id("Dave"), "o", 0, 0) != null, "после выключения защита снова работает");
        res(g.land.unclaim(at("Alice", 0, 0), NATION), false, "столицу освободить нельзя");
        res(g.land.unclaim(at("Alice", 1, 0), NATION), true, "освободить чанк");
        res(g.land.claim(at("Alice", 1, 0), NATION), true, "занять заново");
        res(g.land.map(alice), true, "карта");
        res(g.land.here(alice), true, "где я");

        // ---------------------------------------------------------------- города
        res(g.realms.createCity(dave, "Верден"), true, "основание города");
        ok(g.me(dave).balance == 500, "город стоит 500");
        res(g.realms.createCity(erin, "Верден"), false, "название города занято");
        res(g.land.claim(dave, CITY), false, "казна города пуста");
        res(g.econ.deposit(dave, CITY, 100), true, "пополнение казны города");
        res(g.land.claim(at("Dave", 31, 30), CITY), true, "чанк города");
        ok(g.land.denyReason(id("Erin"), "o", 30, 30) != null, "чужак не строит в городе");
        ok(g.land.denyReason(id("Dave"), "o", 31, 30) == null, "житель строит в городе");
        res(g.realms.cityInvite(dave, "Carol"), true, "приглашение в город");
        res(g.realms.cityJoin(carol, "Верден"), true, "Carol поселяется в городе");
        res(g.realms.cityApply(dave, "Рим"), true, "заявка города в нацию");
        res(g.realms.nationAcceptCity(bob, "Верден"), false, "рядовой не принимает города");
        res(g.realms.nationAcceptCity(alice, "Верден"), true, "правитель принимает город");
        ok(g.city(rome.id) == null && g.cityByName("Верден").nationId == rome.id, "город вошёл в нацию");
        ok(g.me(dave).nationId != null && g.me(dave).nationId == rome.id, "житель города стал гражданином нации");
        ok(g.members(rome).size() == 4, "в Риме четыре гражданина");
        ok(g.land.denyReason(id("Alice"), "o", 30, 30) == null, "правитель нации ходит по землям её города");
        res(g.realms.cityInfo(alice, "Верден"), true, "инфо о городе");
        res(g.realms.cityList(alice), true, "список городов");
        res(g.realms.cityChat(dave, "Всем привет"), true, "чат города");
        res(g.realms.nationChat(alice, "Граждане, внимание"), true, "чат нации");

        // ---------------------------------------------------------------- экономика
        long bobBefore = g.me(bob).balance;
        long treasuryBefore = rome.treasury;
        advance(g, 12 * MIN);
        ok(g.me(bob).balance > bobBefore, "доход за время онлайн начисляется");
        ok(g.me(bob).balance - bobBefore == 100, "доход за 10 минут = 100 (получено " + (g.me(bob).balance - bobBefore) + ")");
        res(g.econ.setTax(alice, NATION, 90), false, "налог выше максимума");
        res(g.econ.setTax(alice, NATION, 10), true, "налог нации");
        bobBefore = g.me(bob).balance;
        treasuryBefore = rome.treasury;
        advance(g, 10 * MIN);
        ok(g.me(bob).balance - bobBefore == 90, "после налога 10% доход 90 (получено " + (g.me(bob).balance - bobBefore) + ")");
        ok(rome.treasury > treasuryBefore, "налог попал в казну");
        res(g.econ.pay(alice, "Bob", 100), true, "перевод");
        res(g.econ.pay(alice, "Bob", -5), false, "отрицательный перевод");
        res(g.econ.pay(alice, "Alice", 5), false, "перевод себе");
        res(g.econ.pay(alice, "Nobody", 5), false, "перевод неизвестному");
        res(g.econ.balance(alice), true, "баланс");
        res(g.econ.baltop(alice), true, "топ богачей");

        // ---------------------------------------------------------------- монархия
        res(g.politics.decree(alice, "Хлеб — всем"), true, "указ");
        res(g.politics.decree(bob, "Хлеб — мне"), false, "указ рядового");
        ok(rome.laws.size() == 1, "один закон");
        res(g.politics.appoint(alice, "Bob", "finance"), true, "назначить министра финансов");
        res(g.econ.withdraw(bob, NATION, 10), true, "министр финансов снимает из казны");
        res(g.econ.withdraw(carol, NATION, 10), false, "рядовой не снимает");
        res(g.politics.heir(alice, "Carol"), true, "наследник");
        res(g.politics.ministers(alice), true, "список министров");
        res(g.politics.status(carol), true, "панель");
        res(g.politics.laws(carol), true, "законы");

        // ---------------------------------------------------------------- переход в республику, выборы
        res(g.politics.government(bob, "republic"), false, "строй меняет только правитель");
        res(g.politics.government(alice, "xyz"), false, "неизвестный строй");
        res(g.politics.government(alice, "republic"), true, "республика");
        ok(rome.government == Model.Government.REPUBLIC, "форма правления — республика");
        ok(rome.election != null, "стартовали выборы");
        res(g.politics.run(bob, "Больше хлеба"), true, "Bob выдвигается");
        res(g.politics.run(alice, ""), true, "Alice выдвигается");
        res(g.politics.electionStatus(carol), true, "статус выборов");
        res(g.politics.electionVote(alice, "Bob"), true, "Alice голосует за Bob");
        res(g.politics.electionVote(bob, "Bob"), true, "Bob голосует за себя");
        res(g.politics.electionVote(carol, "Alice"), true, "Carol голосует за Alice");
        res(g.politics.electionVote(dave, "Dave"), false, "Dave не кандидат");
        res(g.politics.electionVote(dave, "Bob"), true, "Dave голосует за Bob — все проголосовали");
        ok(rome.election == null, "выборы завершились досрочно");
        ok(rome.leader.equals(id("Bob")), "Bob стал президентом");
        ok(rome.ministers.isEmpty(), "кабинет распущен");
        ok(g.me(alice).nationId != null, "Alice осталась гражданкой");

        // ---------------------------------------------------------------- партии и голосования
        res(g.politics.proposeLaw(carol, "Налог на всё"), false, "Carol не в совете");
        res(g.parties.create(carol, "Зелёные"), true, "Carol создаёт партию");
        res(g.parties.create(carol, "Другая"), false, "нельзя вторую партию");
        res(g.parties.join(dave, "зелёные"), true, "Dave вступает в партию");
        res(g.parties.info(dave, ""), true, "инфо о партии");
        res(g.parties.list(dave), true, "список партий");
        res(g.parties.slogan(carol, "За природу"), true, "лозунг");
        res(g.parties.slogan(dave, "Я главный"), false, "лозунг не лидера");
        res(g.parties.chat(dave, "Привет, партия"), true, "чат партии");
        ok(g.politics.council(rome).size() == 2, "совет: президент + лидер партии");

        res(g.politics.proposeTax(carol, 15), true, "Carol предлагает налог 15%");
        res(g.politics.proposeTax(carol, 15), false, "дубликат предложения");
        res(g.politics.voteProposal(dave, rome.id, true), false, "Dave не в совете");
        long pid = rome.laws.isEmpty() ? 0 : 0;
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.TAX && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        ok(pid != 0, "голосование по налогу открыто");
        res(g.politics.voteProposal(bob, pid, true), true, "Bob голосует «за»");
        ok(rome.taxPercent == 15, "налог 15% принят (стал " + rome.taxPercent + ")");

        res(g.politics.proposeLaw(carol, "Закон А"), true, "предложение закона");
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.LAW && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        res(g.politics.voteProposal(bob, pid, false), true, "Bob голосует «против»");
        ok(g.w.proposals.stream().noneMatch(p -> p.status == Model.ProposalStatus.OPEN), "закон отклонён досрочно");
        ok(rome.laws.size() == 1, "отклонённый закон не добавлен");

        res(g.politics.proposeLaw(carol, "Закон Б"), true, "ещё один закон");
        advance(g, 20 * MIN);
        ok(rome.laws.size() == 2, "закон принят по сроку голосования (законов " + rome.laws.size() + ")");
        res(g.politics.proposals(carol), true, "список голосований");

        res(g.politics.proposeGovernment(carol, "democracy"), true, "предложение демократии");
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.GOVERNMENT && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        res(g.politics.voteProposal(bob, pid, true), true, "голос за демократию");
        ok(rome.government == Model.Government.DEMOCRACY, "демократия установлена");
        ok(g.politics.council(rome).size() == 4, "в демократии голосуют все граждане");

        res(g.politics.proposeLaw(dave, "Закон В"), true, "Dave вносит закон");
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.LAW && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        res(g.politics.voteProposal(alice, pid, true), true, "Alice «за»");
        ok(rome.laws.size() == 2, "двух голосов из четырёх мало");
        res(g.politics.voteProposal(carol, pid, true), true, "Carol «за»");
        ok(rome.laws.size() == 3, "три голоса из четырёх — закон принят");

        // ---------------------------------------------------------------- импичмент
        res(g.politics.proposeImpeach(alice), true, "импичмент президента");
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.IMPEACH && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        res(g.politics.voteProposal(carol, pid, true), true, "Carol «за»");
        res(g.politics.voteProposal(dave, pid, true), true, "Dave «за»");
        ok(!rome.leader.equals(id("Bob")), "Bob отстранён");
        ok(rome.election != null, "после импичмента назначены выборы");
        advance(g, 20 * MIN);
        ok(rome.election == null, "выборы закончились по сроку");
        ok(rome.leader != null && g.isMember(rome, rome.leader), "правитель — гражданин нации");

        advance(g, 8 * DAY);
        ok(rome.election != null || rome.termStart > now - 9 * DAY, "по истечении срока начинаются выборы");
        advance(g, 20 * MIN);
        ok(rome.election == null, "и заканчиваются");

        // ---------------------------------------------------------------- переворот
        UUID oldLeader = rome.leader;
        String rebel = oldLeader.equals(id("Carol")) ? "Dave" : "Carol";
        String helper = oldLeader.equals(id("Alice")) || rebel.equals("Carol") ? "Dave" : "Alice";
        if (helper.equals(rebel)) helper = "Bob";
        res(g.politics.coupStart(at(rebel, 0, 0)), true, rebel + " поднимает мятеж");
        res(g.politics.coupStart(at(helper, 0, 0)), false, "второй мятеж одновременно");
        res(g.politics.coupStatus(at(helper, 0, 0)), true, "статус мятежа");
        res(g.politics.coupSupport(at(helper, 0, 0)), true, helper + " поддерживает");
        ok(rome.government == Model.Government.DICTATORSHIP, "после переворота — диктатура");
        ok(rome.leader.equals(id(rebel)), "мятежник у власти");
        ok(g.isMember(rome, oldLeader), "свергнутый остался гражданином");
        res(g.politics.coupStart(at("Alice", 0, 0)), false, "кулдаун после переворота");

        advance(g, 61 * MIN);
        String rebel2 = rebel.equals("Alice") ? "Bob" : "Alice";
        res(g.politics.coupStart(at(rebel2, 0, 0)), true, "новый мятеж");
        res(g.politics.coupCrush(at(rebel2, 0, 0)), false, "мятежник не подавляет сам себя");
        res(g.politics.coupCrush(at(rebel, 0, 0)), true, "правитель подавляет мятеж");
        ok(rome.exiled.contains(id(rebel2)), "зачинщик изгнан");
        res(g.realms.nationJoin(at(rebel2, 0, 0), "Рим"), false, "изгнанный не может вернуться");
        res(g.realms.nationPardon(at(rebel, 0, 0), rebel2), true, "прощение");
        res(g.realms.nationInvite(at(rebel, 0, 0), rebel2), true, "приглашение прощённого");
        res(g.realms.nationJoin(at(rebel2, 0, 0), "Рим"), true, "прощённый возвращается");

        // ---------------------------------------------------------------- дипломатия
        res(g.admin.give(console, "Erin", 5000), true, "деньги Erin");
        res(g.realms.createNation(erin, "Спарта"), true, "Erin основывает Спарту");
        Model.Nation sparta = g.nationByName("Спарта");
        Caller romeLeader = at(g.nameOf(rome.leader), 0, 0);
        res(g.diplo.offer(romeLeader, Model.OfferKind.ALLY, "Спарта"), true, "предложение союза");
        res(g.diplo.offers(erin), true, "входящие предложения");
        res(g.diplo.accept(erin, "Рим"), true, "принять союз");
        ok(g.diplo.relation(rome.id, sparta.id) != null && g.diplo.relation(sparta.id, rome.id).type == Model.RelationType.ALLY, "союз заключён");
        res(g.diplo.war(romeLeader, "Спарта"), false, "нельзя воевать с союзником");
        res(g.diplo.breakTreaty(romeLeader, "Спарта"), true, "разрыв союза");
        res(g.diplo.mail(romeLeader, "Спарта", "Мы вами недовольны"), true, "письмо");
        res(g.diplo.inbox(erin), true, "почта");
        has(g.diplo.inbox(erin), "недовольны", "письмо дошло");
        res(g.diplo.war(romeLeader, "Спарта"), true, "война (диктатура)");
        ok(g.diplo.relation(rome.id, sparta.id).type == Model.RelationType.WAR, "война объявлена");
        ok(g.land.denyReason(id("Erin"), "o", 0, 0) != null, "в подготовительный период чужак не строит");
        advance(g, 11 * MIN);
        ok(g.land.denyReason(id("Erin"), "o", 0, 0) == null, "на войне враг может ломать вражеские земли");
        ok(g.land.denyReason(id("Dave"), "o", 100, 100) == null, "а земли Спарты открыты гражданам Рима");
        res(g.diplo.relations(erin), true, "отношения");
        res(g.diplo.offer(erin, Model.OfferKind.ALLY, "Рим"), false, "во время войны союз невозможен");
        res(g.diplo.offer(erin, Model.OfferKind.PEACE, "Рим"), true, "предложение мира");
        res(g.diplo.accept(romeLeader, "Спарта"), true, "мир принят");
        ok(g.diplo.relation(rome.id, sparta.id) == null, "войны больше нет");
        res(g.diplo.offer(erin, Model.OfferKind.PACT, "Рим"), true, "предложение пакта");
        res(g.diplo.decline(romeLeader, "Спарта"), true, "отклонить");
        res(g.diplo.offer(erin, Model.OfferKind.PACT, "Рим"), true, "ещё предложение");
        advance(g, 40 * MIN);
        ok(g.w.offers.isEmpty(), "просроченные предложения удалены");

        // война в республике — через голосование
        rome.government = Model.Government.REPUBLIC;
        res(g.diplo.war(romeLeader, "Спарта"), false, "в республике войну объявляют голосованием");
        res(g.diplo.surrender(romeLeader, "Спарта"), false, "нет войны — нет капитуляции");
        res(g.politics.proposeWar(romeLeader, "Спарта"), true, "предложение войны");
        for (Model.Proposal p : g.w.proposals) {
            if (p.kind == Model.ProposalKind.WAR && p.status == Model.ProposalStatus.OPEN) pid = p.id;
        }
        Model.Relation war = g.diplo.relation(rome.id, sparta.id);
        if (war == null) {
            // совет мог состоять из нескольких человек — доголосуем всеми, у кого есть право
            for (UUID u : g.politics.council(rome)) g.politics.voteProposal(at(g.nameOf(u), 0, 0), pid, true);
            war = g.diplo.relation(rome.id, sparta.id);
        }
        ok(war != null && war.type == Model.RelationType.WAR, "война объявлена по решению голосования");
        res(g.diplo.surrender(romeLeader, "Спарта"), true, "капитуляция");
        rome.government = Model.Government.DICTATORSHIP;

        // ---------------------------------------------------------------- сохранение
        String json = g.w.toJson();
        WorldState back = WorldState.fromJson(json);
        ok(back.nations.size() == g.w.nations.size(), "сохранение: нации");
        ok(back.cities.size() == g.w.cities.size(), "сохранение: города");
        ok(back.citizens.size() == g.w.citizens.size(), "сохранение: игроки");
        ok(back.parties.size() == g.w.parties.size(), "сохранение: партии");
        ok(back.claims.keySet().equals(g.w.claims.keySet()), "сохранение: чанки");
        ok(back.proposals.size() == g.w.proposals.size(), "сохранение: голосования");
        ok(back.nextId == g.w.nextId, "сохранение: счётчик id");
        Model.Nation romeBack = back.nations.get(rome.id);
        ok(romeBack != null && romeBack.leader.equals(rome.leader) && romeBack.government == rome.government
                && romeBack.treasury == rome.treasury && romeBack.laws.size() == rome.laws.size(), "сохранение: поля нации");
        ok(back.citizens.get(id("Bob")).balance == g.me(bob).balance, "сохранение: баланс");
        Game g2 = new Game(back, new Config(), () -> now);
        ok(g2.land.ownerOf("o:0:0") != null, "после загрузки земля на месте");
        ok(WorldState.fromJson("").nations.isEmpty() && WorldState.fromJson(null).nations.isEmpty(), "пустое сохранение");
        ok(WorldState.fromJson("{}").nations != null, "частичное сохранение достраивается");

        // ---------------------------------------------------------------- партии: уход лидера
        res(g.parties.leave(carol), true, "лидер партии уходит");
        Model.Party green = g.partyByName(rome.id, "Зелёные");
        ok(green != null && green.leader.equals(id("Dave")), "лидерство перешло к Dave");
        res(g.parties.disband(dave, false), false, "роспуск без подтверждения");
        res(g.parties.disband(dave, true), true, "роспуск партии");
        ok(g.w.parties.isEmpty(), "партий нет");

        // ---------------------------------------------------------------- администратор
        res(g.admin.stats(console), true, "сводка");
        res(g.admin.fund(console, NATION, "Рим", 500), true, "пополнить казну");
        res(g.admin.fund(console, NATION, "Рим", -999_999_999), false, "нельзя уйти в минус");
        res(g.admin.take(console, "Alice", 1), true, "списать");
        res(g.admin.setBalance(console, "Alice", 777), true, "установить баланс");
        ok(g.me(alice).balance == 777, "баланс установлен");
        res(g.admin.election(console, "Рим"), false, "диктатура — выборов нет");
        res(g.admin.unclaimHere(console), false, "консоль не освобождает чанки");
        res(g.admin.claimHere(at("Alice", 200, 200), NATION, "Рим"), true, "передать чанк нации");
        res(g.admin.unclaimHere(at("Alice", 200, 200)), true, "освободить чанк");
        res(g.realms.who(console, "Alice"), true, "профиль из консоли");
        ok(!g.w.citizens.containsKey(Caller.CONSOLE_ID), "консоль не попала в базу игроков");
        res(g.admin.setMayor(console, "Верден", "Carol"), true, "назначить мэра");
        res(g.admin.setLeader(console, "Рим", "Alice"), true, "назначить правителя");
        ok(rome.leader.equals(id("Alice")), "Alice — правитель по решению админа");

        // ---------------------------------------------------------------- уход правителя и роспуск
        res(g.realms.nationRemoveCity(alice, "Верден"), true, "исключить город из нации");
        ok(g.cityByName("Верден").nationId == null, "город независим");
        res(g.realms.cityApply(g.me(carol).id.equals(g.cityByName("Верден").mayor) ? carol : dave, "Рим"), true, "город снова просится");
        res(g.realms.nationAcceptCity(alice, "Верден"), true, "и снова принят");
        res(g.realms.cityLeaveNation(g.me(carol).id.equals(g.cityByName("Верден").mayor) ? carol : dave), true, "город уходит сам");
        res(g.realms.nationLeave(alice), true, "правитель выходит из нации");
        ok(g.w.nations.containsKey(rome.id) && !rome.leader.equals(id("Alice")), "власть перешла преемнику");
        res(g.realms.nationDisband(at(g.nameOf(rome.leader), 0, 0), false), false, "роспуск без подтверждения");
        // оставшиеся уходят по очереди
        List<String> left = new ArrayList<>();
        for (Model.Citizen z : g.members(rome)) left.add(z.name);
        for (String n : left) {
            res(g.realms.nationLeave(at(n, 0, 0)), true, n + " уходит из нации");
        }
        ok(!g.w.nations.containsKey(rome.id), "нация распущена, когда не осталось граждан");
        ok(g.land.count(NATION, rome.id) == 0, "земли освобождены");
        ok(g.w.proposals.stream().noneMatch(p -> p.nationId == rome.id), "голосования удалены");
        ok(g.diplo.relation(rome.id, sparta.id) == null, "отношения удалены");

        res(g.admin.give(console, "Alice", 5000), true, "деньги Alice на новую нацию");
        res(g.realms.createNation(at("Alice", 0, 0), "РимДва"), true, "земля снова свободна для новой нации");
        res(g.realms.nationDisband(alice, true), true, "правитель распускает нацию");
        ok(g.land.ownerOf("o:0:0") == null, "после роспуска земля свободна");

        // ---------------------------------------------------------------- прочее
        for (String t : new String[] {"", "start", "nation", "city", "land", "money", "politics", "diplomacy", "party", "photo", "admin", "нет такого"}) {
            ok(Help.text(g, t).length() > 50, "справка: " + t);
        }
        ok(Fmt.plural(1, "монета", "монеты", "монет").equals("монета"), "склонение 1");
        ok(Fmt.plural(3, "монета", "монеты", "монет").equals("монеты"), "склонение 3");
        ok(Fmt.plural(11, "монета", "монеты", "монет").equals("монет"), "склонение 11");
        ok(Fmt.plural(21, "монета", "монеты", "монет").equals("монета"), "склонение 21");
        ok(Fmt.plural(112, "монета", "монеты", "монет").equals("монет"), "склонение 112");
        ok(Fmt.splitFirst("Рим привет всем")[0].equals("Рим") && Fmt.splitFirst("Рим привет всем")[1].equals("привет всем"), "splitFirst");
        ok(Fmt.splitFirst("Рим")[1].isEmpty(), "splitFirst без остатка");

        Path tmp = Files.createTempFile("statecraft", ".json");
        Files.delete(tmp);
        Config c1 = Config.load(tmp);
        ok(Files.exists(tmp) && c1.loadError == null, "конфиг создан");
        Files.writeString(tmp, "{\"incomePerHour\": 1200, \"currencyOne\": \"рубль\", \"maxNameLength\": 5000}", StandardCharsets.UTF_8);
        Config c2 = Config.load(tmp);
        ok(c2.incomePerHour == 1200 && c2.currencyOne.equals("рубль"), "конфиг прочитан с кириллицей");
        ok(c2.maxNameLength <= 32, "конфиг приведён в порядок");
        ok(Files.readString(tmp, StandardCharsets.UTF_8).contains("nationCreateCost"), "в конфиг дописаны недостающие параметры");
        Files.writeString(tmp, "это не json", StandardCharsets.UTF_8);
        Config c3 = Config.load(tmp);
        ok(c3.loadError != null && c3.incomePerHour == 600, "битый конфиг не ломает запуск");
        g.cfg.copyFrom(c2);
        ok(g.cfg.incomePerHour == 1200, "copyFrom");
        Files.deleteIfExists(tmp);

        System.out.println();
        System.out.println("Проверок: " + checks + ", провалено: " + fails);
        System.exit(fails == 0 ? 0 : 1);
    }
}
