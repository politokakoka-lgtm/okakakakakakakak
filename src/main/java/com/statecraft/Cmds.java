package com.statecraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.statecraft.core.Admin;
import com.statecraft.core.Caller;
import com.statecraft.core.Fmt;
import com.statecraft.core.Game;
import com.statecraft.core.Help;
import com.statecraft.core.Model;
import com.statecraft.core.Result;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Все команды мода. Каждая описана строкой-шаблоном:
 *   "nation create <name:greedy>"    — слова — это литералы, <имя:тип> — аргумент, [имя:тип] — необязательный хвост;
 *   "!statecraft admin ..."          — восклицательный знак: только операторы (и консоль);
 *   "diplomacy|dip ..."              — несколько названий корневой команды.
 */
public final class Cmds {
    private static final Model.OwnerType NATION = Model.OwnerType.NATION;
    private static final Model.OwnerType CITY = Model.OwnerType.CITY;

    private Cmds() {}

    @FunctionalInterface
    interface Handler {
        Result run(Game g, Caller c, Args a);
    }

    /** Доступ к аргументам команды по имени. */
    static final class Args {
        private final CommandContext<CommandSourceStack> ctx;

        Args(CommandContext<CommandSourceStack> ctx) {
            this.ctx = ctx;
        }

        /** Строка; если аргумент не указан (необязательный хвост) — пустая. */
        String s(String name) {
            try {
                return StringArgumentType.getString(ctx, name);
            } catch (IllegalArgumentException e) {
                return "";
            }
        }

        int i(String name) {
            return IntegerArgumentType.getInteger(ctx, name);
        }

        long l(String name) {
            return LongArgumentType.getLong(ctx, name);
        }
    }

    // ================================================================== разбор шаблонов

    private static boolean isAdmin(CommandSourceStack src) {
        return src.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static SuggestionProvider<CommandSourceStack> suggestFrom(Supplier<? extends Collection<String>> source) {
        return (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            int shown = 0;
            for (String s : source.get()) {
                if (shown >= 100) break;
                if (s.toLowerCase(Locale.ROOT).startsWith(typed)) {
                    builder.suggest(s);
                    shown++;
                }
            }
            return builder.buildFuture();
        };
    }

    private static List<String> playerNames() {
        List<String> out = new ArrayList<>();
        Game g = Hub.game();
        if (g != null) {
            for (Model.Citizen z : g.w.citizens.values()) out.add(z.name);
        }
        return out;
    }

    private static List<String> nationNames() {
        List<String> out = new ArrayList<>();
        Game g = Hub.game();
        if (g != null) {
            for (Model.Nation n : g.w.nations.values()) out.add(n.name);
        }
        return out;
    }

    private static List<String> cityNames() {
        List<String> out = new ArrayList<>();
        Game g = Hub.game();
        if (g != null) {
            for (Model.City c : g.w.cities.values()) out.add(c.name);
        }
        return out;
    }

    private static List<String> partyNames() {
        List<String> out = new ArrayList<>();
        Game g = Hub.game();
        if (g != null) {
            for (Model.Party p : g.w.parties.values()) out.add(p.name);
        }
        return out;
    }

    private static SuggestionProvider<CommandSourceStack> providerFor(String type) {
        return switch (type) {
            case "player" -> suggestFrom(Cmds::playerNames);
            case "nation" -> suggestFrom(Cmds::nationNames);
            case "city" -> suggestFrom(Cmds::cityNames);
            case "party" -> suggestFrom(Cmds::partyNames);
            case "gov" -> suggestFrom(() -> List.of("monarchy", "dictatorship", "republic", "democracy"));
            case "portfolio" -> suggestFrom(() -> List.of("finance", "defense", "foreign", "interior"));
            case "topic" -> suggestFrom(() -> Help.TOPICS);
            default -> null;
        };
    }

    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> arg(String name, ArgumentType<T> type, String suggestType) {
        RequiredArgumentBuilder<CommandSourceStack, T> b = RequiredArgumentBuilder.argument(name, type);
        SuggestionProvider<CommandSourceStack> sp = providerFor(suggestType);
        if (sp != null) b.suggests(sp);
        return b;
    }

    /** Строит узел Brigadier по одному слову шаблона. */
    private static ArgumentBuilder<CommandSourceStack, ?> node(String token) {
        if (!token.startsWith("<") && !token.startsWith("[")) {
            return LiteralArgumentBuilder.<CommandSourceStack>literal(token);
        }
        String inner = token.substring(1, token.length() - 1);
        int colon = inner.indexOf(':');
        String name = inner.substring(0, colon);
        String type = inner.substring(colon + 1);
        return switch (type) {
            case "word", "player", "gov", "portfolio", "topic" -> arg(name, StringArgumentType.word(), type);
            case "greedy", "nation", "city", "party" -> arg(name, StringArgumentType.greedyString(), type);
            case "percent" -> arg(name, IntegerArgumentType.integer(0, 100), type);
            case "size" -> arg(name, IntegerArgumentType.integer(1, 16), type);
            case "money" -> arg(name, LongArgumentType.longArg(1, Admin.MAX_MONEY), type);
            case "money0" -> arg(name, LongArgumentType.longArg(0, Admin.MAX_MONEY), type);
            case "id" -> arg(name, LongArgumentType.longArg(1), type);
            default -> throw new IllegalArgumentException("Неизвестный тип аргумента: " + type + " в шаблоне " + token);
        };
    }

    private static int execute(CommandContext<CommandSourceStack> ctx, Handler handler, boolean admin) {
        CommandSourceStack src = ctx.getSource();
        Game g = Hub.game();
        if (g == null) {
            src.sendFailure(Component.literal("Statecraft ещё не загрузился — подождите несколько секунд."));
            return 0;
        }
        Caller caller = src.getEntity() instanceof ServerPlayer p ? Hub.callerOf(p) : Caller.console();
        if (!caller.player() && !admin) {
            src.sendFailure(Component.literal("Эту команду может выполнить только игрок."));
            return 0;
        }
        Result r;
        try {
            r = handler.run(g, caller, new Args(ctx));
        } catch (RuntimeException e) {
            Hub.LOG.error("Ошибка при выполнении команды Statecraft", e);
            r = Result.bad("Внутренняя ошибка мода: " + e + ". Подробности в логе сервера.");
        }
        if (!r.msg().isEmpty()) {
            final String text = r.msg();
            if (r.ok()) src.sendSuccess(() -> Component.literal(text), false);
            else src.sendFailure(Component.literal(text));
        }
        Hub.markDirty();
        Hub.flush();
        return r.ok() ? 1 : 0;
    }

    @SuppressWarnings("unchecked")
    private static void register(CommandDispatcher<CommandSourceStack> d, String spec, Handler handler) {
        boolean admin = spec.startsWith("!");
        String[] tokens = spec.substring(admin ? 1 : 0).trim().split("\\s+");
        int firstOptional = tokens.length;
        for (int i = 1; i < tokens.length; i++) {
            if (tokens[i].startsWith("[")) {
                firstOptional = i;
                break;
            }
        }
        for (String root : tokens[0].split("\\|")) {
            ArgumentBuilder<CommandSourceStack, ?> chain = null;
            for (int i = tokens.length - 1; i >= 0; i--) {
                ArgumentBuilder<CommandSourceStack, ?> n = node(i == 0 ? root : tokens[i]);
                // корневое слово остаётся доступным всем (там же живёт /statecraft help)
                if (admin && i >= 1) n.requires(Cmds::isAdmin);
                if (i == tokens.length - 1 || i == firstOptional - 1) n.executes(ctx -> execute(ctx, handler, admin));
                if (chain != null) n.then(chain);
                chain = n;
            }
            d.register((LiteralArgumentBuilder<CommandSourceStack>) chain);
        }
    }

    // ================================================================== помощники для составных аргументов

    /** «Рим Alice» -> (Рим, Alice): последнее слово — отдельный аргумент, всё до него — название. */
    private static Result nameAndLast(String rest, String usage, BiFunction<String, String, Result> f) {
        String s = Fmt.clean(rest);
        int i = s.lastIndexOf(' ');
        if (i < 0) return Result.bad("Формат: " + usage);
        return f.apply(s.substring(0, i).trim(), s.substring(i + 1).trim());
    }

    /** «Рим Спарта» -> (Рим, Спарта). */
    private static Result firstAndRest(String rest, String usage, BiFunction<String, String, Result> f) {
        String[] p = Fmt.splitFirst(rest);
        if (p[0].isEmpty() || p[1].isEmpty()) return Result.bad("Формат: " + usage);
        return f.apply(p[0], p[1]);
    }

    private static Result fund(Game g, Caller c, Model.OwnerType type, String rest) {
        String usage = "/statecraft admin fund " + (type == NATION ? "nation" : "city") + " <название> <сумма>";
        return nameAndLast(rest, usage, (name, amount) -> {
            try {
                return g.admin.fund(c, type, name, Long.parseLong(amount));
            } catch (NumberFormatException e) {
                return Result.bad("Сумма должна быть целым числом. Формат: " + usage);
            }
        });
    }

    // ================================================================== список команд

    public static void registerAll(CommandDispatcher<CommandSourceStack> d) {
        // ---- нации
        register(d, "nation create <name:greedy>", (g, c, a) -> g.realms.createNation(c, a.s("name")));
        register(d, "nation info [name:nation]", (g, c, a) -> g.realms.nationInfo(c, a.s("name")));
        register(d, "nation list", (g, c, a) -> g.realms.nationList(c));
        register(d, "nation citizens", (g, c, a) -> g.realms.nationCitizens(c));
        register(d, "nation online", (g, c, a) -> g.realms.nationOnline(c));
        register(d, "nation invite <player:player>", (g, c, a) -> g.realms.nationInvite(c, a.s("player")));
        register(d, "nation join <name:nation>", (g, c, a) -> g.realms.nationJoin(c, a.s("name")));
        register(d, "nation leave", (g, c, a) -> g.realms.nationLeave(c));
        register(d, "nation kick <player:player>", (g, c, a) -> g.realms.nationKick(c, a.s("player")));
        register(d, "nation exile <player:player>", (g, c, a) -> g.realms.nationExile(c, a.s("player")));
        register(d, "nation pardon <player:player>", (g, c, a) -> g.realms.nationPardon(c, a.s("player")));
        register(d, "nation open", (g, c, a) -> g.realms.nationOpen(c, true));
        register(d, "nation close", (g, c, a) -> g.realms.nationOpen(c, false));
        register(d, "nation rename <name:greedy>", (g, c, a) -> g.realms.nationRename(c, a.s("name")));
        register(d, "nation motd [text:greedy]", (g, c, a) -> g.realms.nationMotd(c, a.s("text")));
        register(d, "nation title <player:player> [title:greedy]", (g, c, a) -> g.realms.nationTitle(c, a.s("player"), a.s("title")));
        register(d, "nation disband", (g, c, a) -> g.realms.nationDisband(c, false));
        register(d, "nation disband confirm", (g, c, a) -> g.realms.nationDisband(c, true));
        register(d, "nation accept <city:city>", (g, c, a) -> g.realms.nationAcceptCity(c, a.s("city")));
        register(d, "nation removecity <city:city>", (g, c, a) -> g.realms.nationRemoveCity(c, a.s("city")));
        register(d, "nation chat <text:greedy>", (g, c, a) -> g.realms.nationChat(c, a.s("text")));
        register(d, "nation claim", (g, c, a) -> g.land.claim(c, NATION));
        register(d, "nation unclaim", (g, c, a) -> g.land.unclaim(c, NATION));
        register(d, "nation map", (g, c, a) -> g.land.map(c));
        register(d, "nation here", (g, c, a) -> g.land.here(c));
        register(d, "nation treasury", (g, c, a) -> g.econ.treasury(c, NATION));
        register(d, "nation deposit <amount:money>", (g, c, a) -> g.econ.deposit(c, NATION, a.l("amount")));
        register(d, "nation withdraw <amount:money>", (g, c, a) -> g.econ.withdraw(c, NATION, a.l("amount")));
        register(d, "nation tax <percent:percent>", (g, c, a) -> g.econ.setTax(c, NATION, a.i("percent")));
        register(d, "nation government <form:gov>", (g, c, a) -> g.politics.government(c, a.s("form")));
        register(d, "nation heir <player:player>", (g, c, a) -> g.politics.heir(c, a.s("player")));
        register(d, "nation resign", (g, c, a) -> g.politics.resign(c));
        register(d, "nation minister <player:player> <role:portfolio>", (g, c, a) -> g.politics.appoint(c, a.s("player"), a.s("role")));
        register(d, "nation dismiss <who:word>", (g, c, a) -> g.politics.dismiss(c, a.s("who")));
        register(d, "nation ministers", (g, c, a) -> g.politics.ministers(c));

        // ---- города
        register(d, "city create <name:greedy>", (g, c, a) -> g.realms.createCity(c, a.s("name")));
        register(d, "city info [name:city]", (g, c, a) -> g.realms.cityInfo(c, a.s("name")));
        register(d, "city list", (g, c, a) -> g.realms.cityList(c));
        register(d, "city invite <player:player>", (g, c, a) -> g.realms.cityInvite(c, a.s("player")));
        register(d, "city join <name:city>", (g, c, a) -> g.realms.cityJoin(c, a.s("name")));
        register(d, "city leave", (g, c, a) -> g.realms.cityLeave(c));
        register(d, "city kick <player:player>", (g, c, a) -> g.realms.cityKick(c, a.s("player")));
        register(d, "city open", (g, c, a) -> g.realms.cityOpen(c, true));
        register(d, "city close", (g, c, a) -> g.realms.cityOpen(c, false));
        register(d, "city rename <name:greedy>", (g, c, a) -> g.realms.cityRename(c, a.s("name")));
        register(d, "city mayor <player:player>", (g, c, a) -> g.realms.cityMayor(c, a.s("player")));
        register(d, "city disband", (g, c, a) -> g.realms.cityDisband(c, false));
        register(d, "city disband confirm", (g, c, a) -> g.realms.cityDisband(c, true));
        register(d, "city apply <nation:nation>", (g, c, a) -> g.realms.cityApply(c, a.s("nation")));
        register(d, "city leavenation", (g, c, a) -> g.realms.cityLeaveNation(c));
        register(d, "city chat <text:greedy>", (g, c, a) -> g.realms.cityChat(c, a.s("text")));
        register(d, "city claim", (g, c, a) -> g.land.claim(c, CITY));
        register(d, "city unclaim", (g, c, a) -> g.land.unclaim(c, CITY));
        register(d, "city map", (g, c, a) -> g.land.map(c));
        register(d, "city here", (g, c, a) -> g.land.here(c));
        register(d, "city treasury", (g, c, a) -> g.econ.treasury(c, CITY));
        register(d, "city deposit <amount:money>", (g, c, a) -> g.econ.deposit(c, CITY, a.l("amount")));
        register(d, "city withdraw <amount:money>", (g, c, a) -> g.econ.withdraw(c, CITY, a.l("amount")));
        register(d, "city tax <percent:percent>", (g, c, a) -> g.econ.setTax(c, CITY, a.i("percent")));

        // ---- партии
        register(d, "party create <name:greedy>", (g, c, a) -> g.parties.create(c, a.s("name")));
        register(d, "party join <name:party>", (g, c, a) -> g.parties.join(c, a.s("name")));
        register(d, "party leave", (g, c, a) -> g.parties.leave(c));
        register(d, "party info [name:party]", (g, c, a) -> g.parties.info(c, a.s("name")));
        register(d, "party list", (g, c, a) -> g.parties.list(c));
        register(d, "party slogan [text:greedy]", (g, c, a) -> g.parties.slogan(c, a.s("text")));
        register(d, "party kick <player:player>", (g, c, a) -> g.parties.kick(c, a.s("player")));
        register(d, "party leader <player:player>", (g, c, a) -> g.parties.leader(c, a.s("player")));
        register(d, "party disband", (g, c, a) -> g.parties.disband(c, false));
        register(d, "party disband confirm", (g, c, a) -> g.parties.disband(c, true));
        register(d, "party chat <text:greedy>", (g, c, a) -> g.parties.chat(c, a.s("text")));

        // ---- власть, законы, выборы, мятежи
        register(d, "politics", (g, c, a) -> g.politics.status(c));
        register(d, "law list", (g, c, a) -> g.politics.laws(c));
        register(d, "law proposals", (g, c, a) -> g.politics.proposals(c));
        register(d, "law propose <text:greedy>", (g, c, a) -> g.politics.proposeLaw(c, a.s("text")));
        register(d, "law propose tax <percent:percent>", (g, c, a) -> g.politics.proposeTax(c, a.i("percent")));
        register(d, "law propose government <form:gov>", (g, c, a) -> g.politics.proposeGovernment(c, a.s("form")));
        register(d, "law propose war <nation:nation>", (g, c, a) -> g.politics.proposeWar(c, a.s("nation")));
        register(d, "law propose impeach", (g, c, a) -> g.politics.proposeImpeach(c));
        register(d, "law propose repeal <id:id>", (g, c, a) -> g.politics.proposeRepeal(c, a.l("id")));
        register(d, "law vote <id:id> yes", (g, c, a) -> g.politics.voteProposal(c, a.l("id"), true));
        register(d, "law vote <id:id> no", (g, c, a) -> g.politics.voteProposal(c, a.l("id"), false));
        register(d, "law decree <text:greedy>", (g, c, a) -> g.politics.decree(c, a.s("text")));
        register(d, "law repeal <id:id>", (g, c, a) -> g.politics.repeal(c, a.l("id")));

        register(d, "election status", (g, c, a) -> g.politics.electionStatus(c));
        register(d, "election run [platform:greedy]", (g, c, a) -> g.politics.run(c, a.s("platform")));
        register(d, "election withdraw", (g, c, a) -> g.politics.withdraw(c));
        register(d, "election vote <player:player>", (g, c, a) -> g.politics.electionVote(c, a.s("player")));
        register(d, "election call", (g, c, a) -> g.politics.electionCall(c));

        register(d, "coup start", (g, c, a) -> g.politics.coupStart(c));
        register(d, "coup support", (g, c, a) -> g.politics.coupSupport(c));
        register(d, "coup crush", (g, c, a) -> g.politics.coupCrush(c));
        register(d, "coup status", (g, c, a) -> g.politics.coupStatus(c));

        // ---- дипломатия
        register(d, "diplomacy|dip offers", (g, c, a) -> g.diplo.offers(c));
        register(d, "diplomacy|dip relations", (g, c, a) -> g.diplo.relations(c));
        register(d, "diplomacy|dip ally <nation:nation>", (g, c, a) -> g.diplo.offer(c, Model.OfferKind.ALLY, a.s("nation")));
        register(d, "diplomacy|dip pact <nation:nation>", (g, c, a) -> g.diplo.offer(c, Model.OfferKind.PACT, a.s("nation")));
        register(d, "diplomacy|dip peace <nation:nation>", (g, c, a) -> g.diplo.offer(c, Model.OfferKind.PEACE, a.s("nation")));
        register(d, "diplomacy|dip accept <nation:nation>", (g, c, a) -> g.diplo.accept(c, a.s("nation")));
        register(d, "diplomacy|dip decline <nation:nation>", (g, c, a) -> g.diplo.decline(c, a.s("nation")));
        register(d, "diplomacy|dip break <nation:nation>", (g, c, a) -> g.diplo.breakTreaty(c, a.s("nation")));
        register(d, "diplomacy|dip war <nation:nation>", (g, c, a) -> g.diplo.war(c, a.s("nation")));
        register(d, "diplomacy|dip surrender <nation:nation>", (g, c, a) -> g.diplo.surrender(c, a.s("nation")));
        register(d, "diplomacy|dip mail <text:nation>", (g, c, a) ->
                firstAndRest(a.s("text"), "/diplomacy mail <нация> <текст>", (nation, text) -> g.diplo.mail(c, nation, text)));
        register(d, "diplomacy|dip inbox", (g, c, a) -> g.diplo.inbox(c));
        register(d, "diplomacy|dip clearmail", (g, c, a) -> g.diplo.clearInbox(c));

        // ---- деньги и чаты
        register(d, "balance|bal|money", (g, c, a) -> g.econ.balance(c));
        register(d, "pay <player:player> <amount:money>", (g, c, a) -> g.econ.pay(c, a.s("player"), a.l("amount")));
        register(d, "baltop", (g, c, a) -> g.econ.baltop(c));
        register(d, "nc <text:greedy>", (g, c, a) -> g.realms.nationChat(c, a.s("text")));
        register(d, "cc <text:greedy>", (g, c, a) -> g.realms.cityChat(c, a.s("text")));
        register(d, "pc <text:greedy>", (g, c, a) -> g.parties.chat(c, a.s("text")));
        register(d, "who [player:player]", (g, c, a) -> g.realms.who(c, a.s("player")));

        // ---- фотографии (карты в рамках)
        register(d, "photo|photos", (g, c, a) -> Result.good(Help.text(g, "photo")));
        register(d, "photo|photos load <src:greedy>", (g, c, a) -> Hub.photoLoad(c, 0, 0, a.s("src")));
        register(d, "photo|photos grid <cols:size> <rows:size> <src:greedy>", (g, c, a) -> Hub.photoLoad(c, a.i("cols"), a.i("rows"), a.s("src")));
        register(d, "photo|photos list", (g, c, a) -> g.photos.list(c));
        register(d, "photo|photos files", (g, c, a) -> g.photos.files());
        register(d, "photo|photos get <id:id>", (g, c, a) -> Hub.photoGet(c, a.l("id")));
        register(d, "photo|photos delete <id:id>", (g, c, a) -> g.photos.delete(c, a.l("id"), false));
        register(d, "!photo|photos purge <id:id>", (g, c, a) -> g.photos.delete(c, a.l("id"), true));

        // ---- справка и администрирование
        register(d, "statecraft",(g, c, a) -> Result.good(Help.text(g, "")));
        register(d, "statecraft help [topic:topic]", (g, c, a) -> Result.good(Help.text(g, a.s("topic"))));
        register(d, "!statecraft admin give <player:player> <amount:money>", (g, c, a) -> g.admin.give(c, a.s("player"), a.l("amount")));
        register(d, "!statecraft admin take <player:player> <amount:money>", (g, c, a) -> g.admin.take(c, a.s("player"), a.l("amount")));
        register(d, "!statecraft admin set <player:player> <amount:money0>", (g, c, a) -> g.admin.setBalance(c, a.s("player"), a.l("amount")));
        register(d, "!statecraft admin fund nation <rest:greedy>", (g, c, a) -> fund(g, c, NATION, a.s("rest")));
        register(d, "!statecraft admin fund city <rest:greedy>", (g, c, a) -> fund(g, c, CITY, a.s("rest")));
        register(d, "!statecraft admin disband nation <name:nation>", (g, c, a) -> g.admin.disbandNation(c, a.s("name")));
        register(d, "!statecraft admin disband city <name:city>", (g, c, a) -> g.admin.disbandCity(c, a.s("name")));
        register(d, "!statecraft admin leader <rest:greedy>", (g, c, a) ->
                nameAndLast(a.s("rest"), "/statecraft admin leader <нация> <игрок>", (nation, player) -> g.admin.setLeader(c, nation, player)));
        register(d, "!statecraft admin mayor <rest:greedy>", (g, c, a) ->
                nameAndLast(a.s("rest"), "/statecraft admin mayor <город> <игрок>", (city, player) -> g.admin.setMayor(c, city, player)));
        register(d, "!statecraft admin expel <player:player>", (g, c, a) -> g.admin.expel(c, a.s("player")));
        register(d, "!statecraft admin claim nation <name:nation>", (g, c, a) -> g.admin.claimHere(c, NATION, a.s("name")));
        register(d, "!statecraft admin claim city <name:city>", (g, c, a) -> g.admin.claimHere(c, CITY, a.s("name")));
        register(d, "!statecraft admin unclaim", (g, c, a) -> g.admin.unclaimHere(c));
        register(d, "!statecraft admin bypass", (g, c, a) -> g.admin.bypass(c));
        register(d, "!statecraft admin peace <rest:greedy>", (g, c, a) ->
                firstAndRest(a.s("rest"), "/statecraft admin peace <нация> <нация>", (x, y) -> g.admin.peace(c, x, y)));
        register(d, "!statecraft admin election <name:nation>", (g, c, a) -> g.admin.election(c, a.s("name")));
        register(d, "!statecraft admin stats", (g, c, a) -> g.admin.stats(c));
        register(d, "!statecraft admin reload", (g, c, a) -> g.admin.reload(c, com.statecraft.core.Config.load(Hub.configPath())));
    }
}
