package com.statecraft.core;

import java.util.List;

/** Встроенная справка: /statecraft help [раздел]. */
public final class Help {
    private Help() {}

    public static final List<String> TOPICS =
            List.of("start", "nation", "city", "land", "money", "politics", "diplomacy", "party", "photo", "admin");

    private static String title(String t) {
        return Fmt.GOLD + "═══ " + t + " ═══";
    }

    private static String line(String cmd, String text) {
        return "\n" + Fmt.YELLOW + cmd + Fmt.GRAY + " — " + text;
    }

    private static String hint(String text) {
        return "\n" + Fmt.GRAY + text;
    }

    public static String text(Game g, String topic) {
        String t = Fmt.norm(topic);
        return switch (t) {
            case "start", "начало" -> start(g);
            case "nation", "нация", "нации" -> nation();
            case "city", "город", "города" -> city();
            case "land", "земля", "территории" -> land(g);
            case "money", "деньги", "экономика" -> money(g);
            case "politics", "политика" -> politics(g);
            case "diplomacy", "дипломатия" -> diplomacy(g);
            case "party", "партии", "партия" -> party();
            case "photo", "photos", "фото", "фотографии" -> photo(g);
            case "admin", "админ" -> admin();
            default -> overview();
        };
    }

    private static String overview() {
        return title("Statecraft — нации, города и политика")
                + hint("Основайте свою нацию или город, занимайте землю, выбирайте власть, воюйте и заключайте союзы.")
                + hint("Разделы справки: " + Fmt.WHITE + String.join(", ", TOPICS))
                + line("/statecraft help <раздел>", "подробности по разделу")
                + line("/statecraft help start", "с чего начать")
                + line("/politics", "кто у власти и что вам доступно")
                + line("/who [игрок]", "профиль игрока")
                + line("/photo load <ссылка>", "свои фото в рамки (подробно: /statecraft help photo)");
    }

    private static String start(Game g) {
        return title("С чего начать")
                + hint("1. Найдите свободное место (карта: /nation map) и встаньте там, где хотите основать столицу.")
                + hint("2. " + Fmt.YELLOW + "/nation create <название>" + Fmt.GRAY + " — нация, стоит " + g.money(g.cfg.nationCreateCost)
                        + ". Или " + Fmt.YELLOW + "/city create <название>" + Fmt.GRAY + " — город, стоит " + g.money(g.cfg.cityCreateCost) + ".")
                + hint("3. Позовите друзей: " + Fmt.YELLOW + "/nation invite <игрок>" + Fmt.GRAY + ", они принимают командой /nation join <нация>.")
                + hint("4. Пополните казну: " + Fmt.YELLOW + "/nation deposit <сумма>" + Fmt.GRAY + ", затем занимайте земли: " + Fmt.YELLOW + "/nation claim")
                + hint("5. Выберите строй: " + Fmt.YELLOW + "/nation government <monarchy|dictatorship|republic|democracy>")
                + hint("Названия — одно слово из букв и цифр (можно русские), от " + g.cfg.minNameLength + " до " + g.cfg.maxNameLength + " символов.")
                + hint("Деньги идут за время на сервере: " + g.money(g.cfg.incomePerHour) + " в час.");
    }

    private static String nation() {
        return title("Нации — /nation")
                + line("create <название>", "основать нацию на свободной земле")
                + line("info [нация], list, citizens, online", "сведения о нациях и гражданах")
                + line("invite <игрок>", "пригласить (правитель, МВД)")
                + line("join <нация>", "вступить по приглашению или в открытую нацию")
                + line("leave", "покинуть нацию")
                + line("kick <игрок>, exile <игрок>, pardon <игрок>", "исключить, изгнать навсегда, простить")
                + line("open / close", "открыть или закрыть границы для вступления")
                + line("rename <название>, motd <текст>, title <игрок> <титул>", "название, объявление, титулы")
                + line("accept <город>, removecity <город>", "принять заявку города, исключить город")
                + line("disband [confirm]", "распустить нацию")
                + line("chat <текст>  или  /nc <текст>", "чат нации")
                + hint("Власть и политика: /statecraft help politics. Земли: /statecraft help land.");
    }

    private static String city() {
        return title("Города — /city")
                + line("create <название>", "основать город (можно независимый)")
                + line("info [город], list", "сведения")
                + line("invite <игрок>, join <город>, leave, kick <игрок>", "жители")
                + line("open / close", "свободный въезд или по приглашению")
                + line("rename <название>, mayor <игрок>", "переименовать, передать пост мэра")
                + line("apply <нация>", "подать заявку на вступление в нацию")
                + line("leavenation", "выйти из нации")
                + line("disband [confirm]", "распустить город")
                + line("chat <текст>  или  /cc <текст>", "чат города")
                + hint("Игрок может состоять в одной нации и одном городе. Город в нации — часть её территории.");
    }

    private static String land(Game g) {
        return title("Земли")
                + line("/nation claim, /city claim", "занять чанк (16×16), где вы стоите; стоит " + g.money(g.cfg.nationClaimCost)
                        + " (нация) и " + g.money(g.cfg.cityClaimCost) + " (город) из казны")
                + line("/nation unclaim, /city unclaim", "освободить чанк")
                + line("/nation map", "карта окрестностей (@ — вы)")
                + line("/nation here", "чья земля под ногами")
                + hint("Лимит: нация " + g.cfg.nationBaseClaims + " + " + g.cfg.nationClaimsPerMember + " на гражданина; город "
                        + g.cfg.cityBaseClaims + " + " + g.cfg.cityClaimsPerMember + " на жителя.")
                + hint(g.cfg.requireAdjacentClaims ? "Новые чанки должны граничить с уже занятыми." : "Чанки можно занимать где угодно.")
                + hint("Чужаки не могут ломать, строить, пользоваться блоками и вёдрами на занятой земле"
                        + (g.cfg.warGriefing ? ", кроме войны: через " + g.cfg.warPrepMinutes + " мин после её объявления это разрешено." : "."))
                + hint((g.cfg.banLavaInClaims ? "Лаву нельзя выливать на занятых землях и рядом с ними (даже своим). " : "")
                        + (g.cfg.banTntInClaims ? "TNT нельзя ставить и поджигать на занятых землях и рядом с ними — активированный TNT исчезает." : ""));
    }

    private static String money(Game g) {
        return title("Экономика")
                + line("/balance  (/bal, /money)", "ваш баланс")
                + line("/pay <игрок> <сумма>", "перевод")
                + line("/baltop", "самые богатые")
                + line("/nation treasury | deposit <сумма> | withdraw <сумма>", "казна нации")
                + line("/city treasury | deposit <сумма> | withdraw <сумма>", "казна города")
                + line("/nation tax <процент>, /city tax <процент>", "налог на доходы (до " + g.cfg.maxTaxPercent + "%)")
                + hint("Доход: " + g.money(g.cfg.incomePerHour) + " в час онлайна, выплата каждые " + g.cfg.incomeIntervalMinutes + " мин. Налоги идут в казну.");
    }

    private static String politics(Game g) {
        return title("Политика")
                + line("/politics", "обстановка в вашей нации и ваши возможности")
                + line("/nation government <форма>", "указом сменить строй (монархия/диктатура)")
                + line("/nation heir <игрок>", "назначить наследника (монархия)")
                + line("/nation minister <игрок> <finance|defense|foreign|interior>", "назначить министра")
                + line("/nation dismiss <игрок|портфель>, /nation ministers", "снять министра, список")
                + line("/nation resign", "уйти в отставку")
                + line("/law decree <текст>, /law repeal <№>", "указы (монархия, диктатура)")
                + line("/law propose <текст>", "вынести закон на голосование (республика, демократия)")
                + line("/law propose tax <%> | government <форма> | war <нация> | impeach | repeal <№>", "другие предложения")
                + line("/law vote <№> yes|no, /law proposals, /law list", "голосовать, открытые голосования, законы")
                + line("/election status | run [программа] | withdraw | vote <игрок> | call", "выборы правителя")
                + line("/coup start | support | crush | status", "мятеж")
                + hint("Республика: законы принимают правительство и лидеры партий. Демократия: все граждане. Выборы раз в "
                        + g.cfg.termLengthDays + " дн., а ещё при отставке и импичменте.")
                + hint("Мятеж: нужно " + (int) Math.round(g.cfg.coupSupportFraction * 100) + "% граждан за " + g.cfg.coupWindowMinutes
                        + " мин; победивший становится диктатором.");
    }

    private static String diplomacy(Game g) {
        return title("Дипломатия — /diplomacy (/dip)")
                + line("ally <нация> | pact <нация> | peace <нация>", "предложить союз, пакт о ненападении или мир")
                + line("accept <нация> | decline <нация>", "ответить на предложение")
                + line("offers, relations", "предложения и ваши отношения")
                + line("break <нация>", "расторгнуть союз или пакт")
                + line("war <нация>", "объявить войну (монархия, диктатура; в республике и демократии — через /law propose war)")
                + line("surrender <нация>", "капитулировать")
                + line("mail <нация> <текст>, inbox, clearmail", "дипломатическая почта")
                + hint("Вести переговоры может правитель и министр иностранных дел, войну объявляет правитель или министр обороны.");
    }

    private static String party() {
        return title("Партии — /party")
                + line("create <название>", "создать партию в своей нации")
                + line("join <партия>, leave", "вступить, выйти")
                + line("info [партия], list", "сведения")
                + line("slogan <текст>, kick <игрок>, leader <игрок>, disband [confirm]", "управление (лидер)")
                + line("chat <текст>  или  /pc <текст>", "чат партии")
                + hint("Лидеры партий входят в совет республики и могут вносить законы. Партия указывается у кандидатов на выборах.");
    }

    private static String photo(Game g) {
        String cost = g.cfg.photoCostPerTile > 0 ? "Цена: " + g.money(g.cfg.photoCostPerTile) + " за карту. " : "Бесплатно. ";
        return title("Фотографии — /photo")
                + hint("Свою картинку можно повесить в обычную рамку: мод превращает её в карты. Загрузите её на любой сайт-хостинг "
                        + "(например imgur.com) и скопируйте прямую ссылку на файл — она заканчивается на .png или .jpg.")
                + line("load <ссылка>", "загрузить картинку; размер подберётся сам (до " + g.cfg.photoAutoMaxTiles + " карт)")
                + line("grid <ширина> <высота> <ссылка>", "загрузить в сетку из своих карт: до " + g.cfg.photoMaxCols + "×" + g.cfg.photoMaxRows
                        + ", не больше " + g.cfg.photoMaxTiles + " карт")
                + line("load <имя файла>", "картинка из папки сервера " + Photos.FOLDER_HINT)
                + line("files", "какие картинки лежат в папке сервера")
                + line("list", "ваши фотографии")
                + line("get <номер>", "получить карты снова, если потеряли")
                + line("delete <номер>", "убрать из списка (выданные карты остаются)")
                + hint(cost + "Лимит: " + g.cfg.photoMaxPerPlayer + " фото на игрока. Форматы: PNG, JPG, GIF, BMP.")
                + hint("Как повесить: поставьте рамку и ударьте по ней картой. Фото из нескольких карт вешайте рядом ряд за рядом, "
                        + "слева направо и сверху вниз — в том же порядке, в каком карты лежат в инвентаре.")
                + hint("В картах всего 244 цвета, поэтому оттенки получаются приблизительными.");
    }

    private static String admin() {
        return title("Администратор — /statecraft admin")
                + line("give|take|set <игрок> <сумма>", "деньги игрока")
                + line("fund nation|city <название> <сумма>", "казна (отрицательная сумма — забрать)")
                + line("disband nation|city <название>", "распустить")
                + line("leader <нация> <игрок>, mayor <город> <игрок>", "назначить правителя / мэра")
                + line("expel <игрок>", "убрать из нации, города и партии")
                + line("claim nation|city <название>, unclaim", "передать/освободить чанк, где вы стоите")
                + line("bypass", "строить и ломать на любой земле")
                + line("peace <нация> <нация>", "разорвать отношения (война, союз, пакт)")
                + line("election <нация>", "назначить выборы")
                + line("/photo purge <номер>", "убрать чужое фото из списка")
                + line("stats, reload", "сводка, перечитать конфиг")
                + hint("Нужны права оператора.");
    }
}
