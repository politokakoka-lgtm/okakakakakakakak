package com.statecraft.core;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Фотографии игроков. Игрок даёт ссылку (или имя файла из папки сервера), мод превращает картинку
 * в плитки карт 128×128, а слой Minecraft создаёт карты и выдаёт их — их вешают в обычные рамки.
 *
 * Работа разделена так, чтобы не тормозить сервер:
 *   prepare()  — главный поток: проверки, лимиты, пауза;
 *   convert()  — другой поток: скачивание и преобразование (к игре не обращается);
 *   finish()   — главный поток: оплата, создание карт, запись в список фотографий.
 */
public final class Photos {
    /** Папка с картинками для /photo load <имя файла> — так её видят игроки. */
    public static final String FOLDER_HINT = "config/statecraft/photos";

    private static final List<String> EXTENSIONS = List.of(".png", ".jpg", ".jpeg", ".gif", ".bmp");
    private static final int MAX_FILES_SHOWN = 40;

    /** Задание для фонового потока: только неизменяемые данные. */
    public record Job(UUID player, String playerName, String source, boolean file, Path path,
                      int cols, int rows, PhotoLimits limits) {}

    /** Результат подготовки: либо отказ (error), либо задание. */
    public record Prepared(Result error, Job job) {}

    /** Результат преобразования в фоновом потоке. */
    public record Converted(boolean ok, String error, int cols, int rows, List<byte[]> tiles) {
        static Converted fail(String why) {
            return new Converted(false, why, 0, 0, List.of());
        }
    }

    /** Итог оплаты и записи: сообщение игроку и новая фотография (null при отказе). */
    public record Finished(Result result, Model.Photo photo) {}

    private final Game g;
    /** Папка с файлами; задаёт слой Minecraft. */
    public volatile Path dir;
    private final Set<UUID> busy = new HashSet<>();
    private final Map<UUID, Long> lastStart = new HashMap<>();

    Photos(Game g) {
        this.g = g;
    }

    // ------------------------------------------------------------------ подготовка (главный поток)

    public Prepared prepare(Caller c, int cols, int rows, String source) {
        if (!g.cfg.photosEnabled) return refuse("Фотографии отключены на этом сервере.");
        if (!c.player()) return refuse("Эту команду может выполнить только игрок.");
        Model.Citizen me = g.me(c);
        String src = Fmt.clean(source);
        if (src.isEmpty()) return refuse("Укажите ссылку на картинку или имя файла: /photo load <ссылка>");

        PhotoLimits lim = PhotoLimits.of(g.cfg);
        if (cols > 0) {
            if (cols > g.cfg.photoMaxCols || rows > g.cfg.photoMaxRows || cols * rows > g.cfg.photoMaxTiles) {
                return refuse("Слишком большой набор: не больше " + g.cfg.photoMaxCols + " карт в ширину, "
                        + g.cfg.photoMaxRows + " в высоту и " + g.cfg.photoMaxTiles + " всего.");
            }
        }
        if (busy.contains(me.id)) return refuse("Предыдущая ваша загрузка ещё идёт — подождите.");
        long now = g.now();
        Long last = lastStart.get(me.id);
        long cooldownMs = g.cfg.photoCooldownSeconds * 1000L;
        if (last != null && now - last < cooldownMs) {
            return refuse("Подождите ещё " + Fmt.duration(cooldownMs - (now - last)) + " перед новой загрузкой.");
        }
        if (countOf(me.id) >= g.cfg.photoMaxPerPlayer) {
            return refuse("У вас уже " + countOf(me.id) + " фото — это предел. Удалите ненужное: /photo delete <номер> (список: /photo list).");
        }
        int minTiles = cols > 0 ? cols * rows : 1;
        long minCost = minTiles * g.cfg.photoCostPerTile;
        if (me.balance < minCost) {
            return refuse("Недостаточно средств: нужно " + g.money(minCost) + ", у вас " + g.money(me.balance) + ".");
        }

        boolean url = isUrl(src);
        Path path = null;
        if (url) {
            if (!g.cfg.photoUrlEnabled) {
                return refuse("Загрузка по ссылкам отключена. Попросите администратора положить картинку в папку "
                        + FOLDER_HINT + " и укажите её имя (список: /photo files).");
            }
            try {
                ImageFetcher.parse(src, lim.allowedHosts());
            } catch (PhotoException e) {
                return refuse(e.getMessage());
            }
        } else {
            try {
                path = resolveFile(src);
            } catch (PhotoException e) {
                return refuse(e.getMessage());
            }
        }
        busy.add(me.id);
        lastStart.put(me.id, now);
        return new Prepared(null, new Job(me.id, me.name, src, !url, path, cols, rows, lim));
    }

    private static Prepared refuse(String msg) {
        return new Prepared(Result.bad(msg), null);
    }

    /** Снимает «занято», если задание не удалось отправить в работу. */
    public void abort(Job job) {
        busy.remove(job.player());
    }

    static boolean isUrl(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        return t.startsWith("http://") || t.startsWith("https://");
    }

    private Path resolveFile(String name) throws PhotoException {
        Path folder = dir;
        if (folder == null) throw new PhotoException("Папка с картинками не настроена.");
        if (name.length() > 100 || name.contains("/") || name.contains("\\") || name.contains("..") || name.startsWith(".")) {
            throw new PhotoException("Укажите ссылку (http:// или https://) либо имя файла из папки " + FOLDER_HINT + " (список: /photo files).");
        }
        if (!Files.isDirectory(folder)) {
            throw new PhotoException("В папке " + FOLDER_HINT + " пока нет картинок.");
        }
        Path base = folder.toAbsolutePath().normalize();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String f = p.getFileName().toString();
                boolean match = f.equalsIgnoreCase(name);
                for (String ext : EXTENSIONS) {
                    if (f.equalsIgnoreCase(name + ext)) match = true;
                }
                if (match && Files.isRegularFile(p) && p.toAbsolutePath().normalize().startsWith(base)) return p;
            }
        } catch (IOException e) {
            throw new PhotoException("Не удалось прочитать папку с картинками.");
        }
        throw new PhotoException("Файл «" + name + "» не найден в папке " + FOLDER_HINT + " (список: /photo files).");
    }

    // ------------------------------------------------------------------ фоновая работа (без доступа к игре)

    /** Скачивает или читает файл, превращает в плитки. Ошибок не бросает. */
    public static Converted convert(Job job) {
        try {
            byte[] bytes;
            if (job.file()) {
                long size = Files.size(job.path());
                if (size > job.limits().maxBytes()) {
                    return Converted.fail("Файл слишком большой: лимит " + (job.limits().maxBytes() / 1024) + " КБ.");
                }
                bytes = Files.readAllBytes(job.path());
            } else {
                bytes = ImageFetcher.download(job.source(), job.limits());
            }
            BufferedImage img = PhotoCodec.decode(bytes, job.limits().maxSourcePixels());
            int cols = job.cols();
            int rows = job.rows();
            if (cols <= 0) {
                PhotoCodec.Grid grid = PhotoCodec.autoGrid(img.getWidth(), img.getHeight(), job.limits());
                cols = grid.cols();
                rows = grid.rows();
            }
            List<byte[]> tiles = PhotoCodec.render(img, cols, rows, job.limits().dither());
            return new Converted(true, "", cols, rows, tiles);
        } catch (PhotoException e) {
            return Converted.fail(e.getMessage());
        } catch (IOException e) {
            return Converted.fail("Не удалось прочитать файл.");
        } catch (OutOfMemoryError e) {
            return Converted.fail("Не хватило памяти на эту картинку. Попробуйте поменьше.");
        } catch (RuntimeException e) {
            return Converted.fail("Ошибка обработки картинки: " + e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ завершение (главный поток)

    /**
     * Оплата и запись. mapMaker создаёт карту из 16384 байт цветов и возвращает её номер.
     * Деньги списываются только после того, как все карты созданы.
     */
    public Finished finish(Job job, Converted conv, Function<byte[], Integer> mapMaker) {
        busy.remove(job.player());
        if (!conv.ok()) return new Finished(Result.bad(conv.error()), null);
        Model.Citizen me = g.citizen(job.player());
        if (me == null) return new Finished(Result.bad("Игрок не найден."), null);
        if (countOf(me.id) >= g.cfg.photoMaxPerPlayer) {
            return new Finished(Result.bad("У вас уже максимум фото (" + g.cfg.photoMaxPerPlayer + "). Удалите ненужное: /photo delete <номер>."), null);
        }
        int tiles = conv.tiles().size();
        long cost = tiles * g.cfg.photoCostPerTile;
        if (me.balance < cost) {
            return new Finished(Result.bad("Недостаточно средств: нужно " + g.money(cost) + " за " + tiles + " "
                    + Fmt.plural(tiles, "карту", "карты", "карт") + ", у вас " + g.money(me.balance) + "."), null);
        }
        List<Integer> ids = new ArrayList<>(tiles);
        try {
            for (byte[] t : conv.tiles()) ids.add(mapMaker.apply(t));
        } catch (RuntimeException e) {
            return new Finished(Result.bad("Не удалось создать карты: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " — " + e.getMessage()) + ". Подробности в логе сервера."), null);
        }
        me.balance -= cost;
        Model.Photo p = new Model.Photo();
        p.id = g.w.newId();
        p.owner = me.id;
        p.name = job.file() && job.path() != null
                ? nameFor(job.path().getFileName().toString(), true)
                : nameFor(job.source(), job.file());
        p.cols = conv.cols();
        p.rows = conv.rows();
        p.mapIds = ids;
        p.createdAt = g.now();
        g.w.photos.put(p.id, p);
        String price = cost > 0 ? " Списано " + Fmt.h(g.money(cost)) + "." : "";
        String hang = tiles == 1
                ? "Повесьте карту в рамку."
                : "Развесьте карты в рамках ряд за рядом, слева направо и сверху вниз — в этом порядке они лежат в инвентаре.";
        return new Finished(Result.good("Фото «" + Fmt.h(p.name) + "» готово: " + tiles + " "
                + Fmt.plural(tiles, "карта", "карты", "карт") + " (" + p.cols + "×" + p.rows + ", номер " + p.id + ")." + price
                + "\n" + Fmt.GRAY + hang), p);
    }

    // ------------------------------------------------------------------ список, выдача, удаление

    public int countOf(UUID owner) {
        int n = 0;
        for (Model.Photo p : g.w.photos.values()) {
            if (p.owner != null && p.owner.equals(owner)) n++;
        }
        return n;
    }

    public Result list(Caller c) {
        Model.Citizen me = g.me(c);
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Ваши фотографии (" + countOf(me.id) + " из " + g.cfg.photoMaxPerPlayer + "):");
        boolean any = false;
        for (Model.Photo p : g.w.photos.values()) {
            if (!me.id.equals(p.owner)) continue;
            any = true;
            sb.append('\n').append(Fmt.YELLOW).append('#').append(p.id).append(Fmt.WHITE).append(' ').append(p.name)
                    .append(Fmt.GRAY).append(" — ").append(p.cols).append('×').append(p.rows)
                    .append(" (").append(p.mapIds.size()).append(' ')
                    .append(Fmt.plural(p.mapIds.size(), "карта", "карты", "карт")).append(')');
        }
        if (!any) sb.append('\n').append(Fmt.GRAY).append("Пока пусто. Загрузите: /photo load <ссылка на картинку>");
        else sb.append('\n').append(Fmt.GRAY).append("Получить карты снова: /photo get <номер>. Удалить из списка: /photo delete <номер>.");
        return Result.good(sb.toString());
    }

    /** Фото игрока для повторной выдачи. Второе значение null, если есть ошибка. */
    public Finished find(Caller c, long id) {
        Model.Citizen me = g.me(c);
        Model.Photo p = g.w.photos.get(id);
        if (p == null || !me.id.equals(p.owner)) return new Finished(Result.bad("У вас нет фото с номером " + id + ". Список: /photo list"), null);
        return new Finished(Result.good("Выдаю карты фото «" + Fmt.h(p.name) + "»…"), p);
    }

    /** Удаляет фото из списка (сами карты в мире и уже выданные предметы остаются). Админ может удалять любые. */
    public Result delete(Caller c, long id, boolean asAdmin) {
        Model.Photo p = g.w.photos.get(id);
        Model.Citizen me = g.me(c);
        if (p == null || (!asAdmin && !me.id.equals(p.owner))) {
            return Result.bad("Нет такого фото" + (asAdmin ? "." : " в вашем списке. Список: /photo list"));
        }
        g.w.photos.remove(id);
        return Result.good("Фото «" + Fmt.h(p.name) + "» убрано из списка. Уже выданные карты остаются у игроков и в рамках.");
    }

    /** Картинки в папке сервера, которые можно загрузить по имени. */
    public Result files() {
        Path folder = dir;
        if (folder == null || !Files.isDirectory(folder)) {
            return Result.good(Fmt.GRAY + "В папке " + FOLDER_HINT + " пока нет картинок. Администратор может положить туда файлы PNG, JPG, GIF или BMP.");
        }
        List<String> names = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            files.filter(Files::isRegularFile).forEach(p -> {
                String f = p.getFileName().toString();
                String low = f.toLowerCase(Locale.ROOT);
                for (String ext : EXTENSIONS) {
                    if (low.endsWith(ext)) {
                        names.add(f);
                        break;
                    }
                }
            });
        } catch (IOException e) {
            return Result.bad("Не удалось прочитать папку с картинками.");
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        if (names.isEmpty()) {
            return Result.good(Fmt.GRAY + "В папке " + FOLDER_HINT + " пока нет картинок. Администратор может положить туда файлы PNG, JPG, GIF или BMP.");
        }
        StringBuilder sb = new StringBuilder(Fmt.GOLD + "Картинки на сервере (" + names.size() + "):");
        int shown = 0;
        for (String f : names) {
            if (shown++ >= MAX_FILES_SHOWN) {
                sb.append('\n').append(Fmt.GRAY).append("… и ещё ").append(names.size() - MAX_FILES_SHOWN);
                break;
            }
            sb.append('\n').append(Fmt.WHITE).append(f);
        }
        sb.append('\n').append(Fmt.GRAY).append("Загрузить: /photo load <имя файла>");
        return Result.good(sb.toString());
    }

    // ------------------------------------------------------------------ названия

    /** Имя фото по ссылке или файлу: «sunset.jpg» -> «sunset». */
    static String nameFor(String source, boolean file) {
        String s = source;
        if (!file) {
            try {
                String path = new URI(source).getPath();
                if (path != null) s = path;
            } catch (Exception ignored) {
                // оставим как есть
            }
        }
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        int dot = s.lastIndexOf('.');
        if (dot > 0) s = s.substring(0, dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 24; i++) {
            char ch = s.charAt(i);
            b.append(Character.isLetterOrDigit(ch) || ch == '-' || ch == '_' ? ch : ' ');
        }
        String out = b.toString().trim().replaceAll("\\s+", " ");
        return out.isEmpty() ? "фото" : out;
    }

    /** Название предмета-карты: у набора из нескольких карт указан порядок. */
    public static String tileName(Model.Photo p, int index) {
        if (p.mapIds.size() <= 1) return p.name;
        int col = index % p.cols + 1;
        int row = index / p.cols + 1;
        return p.name + " (" + (index + 1) + " из " + p.mapIds.size() + ": ряд " + row + ", колонка " + col + ")";
    }
}
