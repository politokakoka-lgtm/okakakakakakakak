import com.statecraft.core.Caller;
import com.statecraft.core.Config;
import com.statecraft.core.Fmt;
import com.statecraft.core.Game;
import com.statecraft.core.Help;
import com.statecraft.core.ImageFetcher;
import com.statecraft.core.MapPalette;
import com.statecraft.core.Model;
import com.statecraft.core.PhotoCodec;
import com.statecraft.core.PhotoException;
import com.statecraft.core.PhotoLimits;
import com.statecraft.core.Photos;
import com.statecraft.core.Result;
import com.statecraft.core.WorldState;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Проверка фотографий без Minecraft: палитра, преобразование, защита загрузки, правила и оплата.
 *   javac --release 21 -d out -cp gson.jar $(find src/main/java/com/statecraft/core -name '*.java') dev/tests/PhotoTest.java
 *   java -cp out:gson.jar PhotoTest
 */
public class PhotoTest {
    static int checks;
    static int fails;
    static long now = 1_700_000_000_000L;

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

    static boolean fetchFails(String url, PhotoLimits lim, java.util.function.Predicate<InetAddress> policy, String expectSub, String msg) {
        checks++;
        try {
            ImageFetcher.download(url, lim, policy);
            fails++;
            System.out.println("ПРОВАЛ: " + msg + " — ошибки не было");
            return false;
        } catch (PhotoException e) {
            if (expectSub != null && !e.getMessage().contains(expectSub)) {
                fails++;
                System.out.println("ПРОВАЛ: " + msg + " — другая ошибка: " + e.getMessage());
                return false;
            }
            return true;
        }
    }

    static byte[] png(int w, int h, int argbLeft, int argbRight) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) img.setRGB(x, y, x < w / 2 ? argbLeft : argbRight);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    static Caller at(String name) {
        return new Caller(id(name), name, "o", 0, 0, true);
    }

    static int r(int idx) {
        return MapPalette.red(idx);
    }

    public static void main(String[] args) throws Exception {
        // ---------------------------------------------------------------- палитра
        ok(MapPalette.LAST == 247 && MapPalette.FIRST == 4, "границы палитры");
        ok(MapPalette.nearest(255, 255, 255) == 8 * 4 + 2, "белый — снег, светлый оттенок");
        ok(MapPalette.rgb(8 * 4 + 2) == 0xFFFFFF, "цвет снега");
        ok(MapPalette.nearest(109, 153, 48) == 1 * 4 + 1, "трава, обычный оттенок найдена точно");
        int black = MapPalette.nearest(0, 0, 0);
        ok(MapPalette.red(black) < 30 && MapPalette.green(black) < 30 && MapPalette.blue(black) < 30, "чёрный остаётся тёмным");
        int red = MapPalette.nearest(255, 0, 0);
        ok(MapPalette.red(red) > 200 && MapPalette.green(red) < 40 && MapPalette.blue(red) < 40, "красный остаётся красным");
        boolean allIn = true;
        for (int rr = 0; rr < 256; rr += 51) for (int gg = 0; gg < 256; gg += 51) for (int bb = 0; bb < 256; bb += 51) {
            int n = MapPalette.nearest(rr, gg, bb);
            if (n < 4 || n > 247) allIn = false;
        }
        ok(allIn, "подбор цвета всегда в пределах палитры (без «прозрачных» 0..3)");

        // ---------------------------------------------------------------- сетка
        PhotoLimits lim = PhotoLimits.of(new Config());
        ok(PhotoCodec.autoGrid(1600, 1200, lim).equals(new PhotoCodec.Grid(3, 2)), "4:3 -> 3×2");
        ok(PhotoCodec.autoGrid(1000, 1000, lim).equals(new PhotoCodec.Grid(2, 2)), "квадрат -> 2×2");
        ok(PhotoCodec.autoGrid(1920, 1080, lim).equals(new PhotoCodec.Grid(2, 1)), "16:9 -> 2×1");
        ok(PhotoCodec.autoGrid(1200, 1600, lim).equals(new PhotoCodec.Grid(2, 3)), "3:4 вертикально -> 2×3");
        PhotoCodec.Grid wide = PhotoCodec.autoGrid(10000, 100, lim);
        ok(wide.cols() <= 6 && wide.rows() == 1, "очень широкая картинка укладывается в лимиты: " + wide);
        Config small = new Config();
        small.photoAutoMaxTiles = 1;
        ok(PhotoCodec.autoGrid(1600, 1200, PhotoLimits.of(small)).equals(new PhotoCodec.Grid(1, 1)), "автоподбор уважает лимит карт");

        // ---------------------------------------------------------------- преобразование
        BufferedImage two = ImageIO.read(new java.io.ByteArrayInputStream(png(256, 128, 0xFFFF0000, 0xFF0000FF)));
        for (boolean dither : new boolean[] {false, true}) {
            List<byte[]> tiles = PhotoCodec.render(two, 2, 1, dither);
            ok(tiles.size() == 2 && tiles.get(0).length == 16384 && tiles.get(1).length == 16384, "две плитки по 16384 (дизеринг " + dither + ")");
            int a = tiles.get(0)[64 * 128 + 64] & 0xFF;
            int b = tiles.get(1)[64 * 128 + 64] & 0xFF;
            ok(MapPalette.red(a) > 150 && MapPalette.blue(a) < 100, "левая плитка красная (дизеринг " + dither + ")");
            ok(MapPalette.blue(b) > 150 && MapPalette.red(b) < 100, "правая плитка синяя (дизеринг " + dither + ")");
            boolean valid = true;
            for (byte[] t : tiles) for (byte v : t) if ((v & 0xFF) < 4 || (v & 0xFF) > 247) valid = false;
            ok(valid, "все пиксели из палитры (дизеринг " + dither + ")");
        }
        // картинка шире полотна: сверху и снизу белые поля
        BufferedImage flat = ImageIO.read(new java.io.ByteArrayInputStream(png(128, 32, 0xFF00AA00, 0xFF00AA00)));
        byte[] square = PhotoCodec.render(flat, 1, 1, false).get(0);
        int top = square[2 * 128 + 64] & 0xFF;
        int mid = square[64 * 128 + 64] & 0xFF;
        ok(MapPalette.rgb(top) == 0xFFFFFF, "поля вокруг картинки белые");
        ok(MapPalette.green(mid) > 120 && MapPalette.red(mid) < 60, "картинка по центру зелёная");
        // прозрачность смешивается с белым
        BufferedImage clear = ImageIO.read(new java.io.ByteArrayInputStream(png(64, 64, 0x00FF0000, 0x00FF0000)));
        byte[] t0 = PhotoCodec.render(clear, 1, 1, false).get(0);
        ok(MapPalette.rgb(t0[10 * 128 + 10] & 0xFF) == 0xFFFFFF, "прозрачные пиксели становятся белыми");
        // увеличение маленькой картинки не ломается
        BufferedImage tiny = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        tiny.setRGB(0, 0, 0x336699);
        ok(PhotoCodec.render(tiny, 1, 1, true).get(0).length == 16384, "картинка 1×1 растягивается");

        // ---------------------------------------------------------------- чтение
        BufferedImage dec = PhotoCodec.decode(png(300, 200, 0xFF123456, 0xFF654321), 10_000_000L);
        ok(dec.getWidth() == 300 && dec.getHeight() == 200, "PNG читается");
        boolean threw = false;
        try {
            PhotoCodec.decode("hello world".getBytes(StandardCharsets.UTF_8), 10_000_000L);
        } catch (PhotoException e) {
            threw = true;
        }
        ok(threw, "мусор вместо картинки отклоняется");
        threw = false;
        try {
            PhotoCodec.decode(png(300, 200, 0xFF123456, 0xFF654321), 1000L);
        } catch (PhotoException e) {
            threw = e.getMessage().contains("слишком большая");
        }
        ok(threw, "слишком много пикселей отклоняется");
        BufferedImage big = PhotoCodec.decode(png(3000, 2000, 0xFF336699, 0xFF996633), 64_000_000L);
        ok((long) big.getWidth() * big.getHeight() <= 4_000_000L * 1.3, "большая картинка читается с пропуском точек: " + big.getWidth() + "×" + big.getHeight());

        // ---------------------------------------------------------------- адреса и ссылки
        String[] bad = {"127.0.0.1", "10.1.2.3", "192.168.1.5", "172.16.0.9", "172.31.255.255", "169.254.169.254", "100.64.0.1",
                "0.0.0.0", "224.0.0.1", "255.255.255.255", "198.18.0.1", "::1", "::", "fc00::1", "fd12:3456::1", "fe80::1",
                "::ffff:127.0.0.1", "::ffff:10.0.0.1"};
        for (String a : bad) ok(!ImageFetcher.isPublic(InetAddress.getByName(a)), "внутренний адрес запрещён: " + a);
        String[] good = {"8.8.8.8", "1.1.1.1", "93.184.216.34", "172.32.0.1", "100.128.0.1", "2606:4700:4700::1111"};
        for (String a : good) ok(ImageFetcher.isPublic(InetAddress.getByName(a)), "публичный адрес разрешён: " + a);

        ok(ImageFetcher.hostAllowed("anything.com", List.of()), "пустой список — любые сайты");
        List<String> only = List.of("imgur.com", " Discordapp.com ");
        ok(ImageFetcher.hostAllowed("i.imgur.com", only) && ImageFetcher.hostAllowed("imgur.com", only), "сайт и поддомен разрешены");
        ok(ImageFetcher.hostAllowed("cdn.discordapp.com", only), "список без учёта регистра и пробелов");
        ok(!ImageFetcher.hostAllowed("evilimgur.com", only) && !ImageFetcher.hostAllowed("imgur.com.evil.net", only), "похожие сайты не проходят");
        String[] badUrls = {"ftp://example.com/a.png", "file:///etc/passwd", "javascript:alert(1)", "http://user:pw@example.com/a.png",
                "http:///a.png", "not a url", "//example.com/a.png", ""};
        for (String u : badUrls) {
            boolean t = false;
            try {
                ImageFetcher.parse(u, List.of());
            } catch (PhotoException e) {
                t = true;
            }
            ok(t, "ссылка отклонена: «" + u + "»");
        }
        ok(ImageFetcher.parse("HTTPS://Example.com/a%20b.png?x=1", List.of()).getHost().equalsIgnoreCase("example.com"), "обычная ссылка принята");

        // ---------------------------------------------------------------- скачивание (местный сервер)
        byte[] image = png(256, 128, 0xFFFF0000, 0xFF0000FF);
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        int port = srv.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;
        srv.createContext("/img.png", ex -> {
            ex.getResponseHeaders().add("Content-Type", "image/png");
            ex.sendResponseHeaders(200, image.length);
            try (OutputStream o = ex.getResponseBody()) { o.write(image); }
        });
        srv.createContext("/redir", ex -> {
            ex.getResponseHeaders().add("Location", "/img.png");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        srv.createContext("/loop", ex -> {
            ex.getResponseHeaders().add("Location", "/loop");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        srv.createContext("/missing", ex -> {
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        srv.createContext("/huge", ex -> {
            ex.sendResponseHeaders(200, 50_000_000L);
            try (OutputStream o = ex.getResponseBody()) { o.write(new byte[1024]); } catch (Exception ignored) { }
            ex.close();
        });
        srv.createContext("/chunked", ex -> {
            ex.sendResponseHeaders(200, 0); // без длины: поток
            try (OutputStream o = ex.getResponseBody()) {
                byte[] block = new byte[64 * 1024];
                for (int i = 0; i < 40; i++) o.write(block);
            } catch (Exception ignored) { }
        });
        srv.createContext("/empty", ex -> {
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        srv.start();
        try {
            PhotoLimits dl = new PhotoLimits(1024 * 1024L, 64_000_000L, 5, List.of(), true, 6, 6, 16, 6);
            java.util.function.Predicate<InetAddress> anything = a -> true;
            fetchFails(base + "/img.png", dl, ImageFetcher::isPublic, "внутренней сети", "localhost закрыт по умолчанию");
            fetchFails("http://localhost:" + port + "/img.png", dl, ImageFetcher::isPublic, "внутренней сети", "localhost по имени закрыт");
            byte[] got = ImageFetcher.download(base + "/img.png", dl, anything);
            ok(java.util.Arrays.equals(got, image), "картинка скачана целиком");
            ok(java.util.Arrays.equals(ImageFetcher.download(base + "/redir", dl, anything), image), "перенаправление пройдено");
            fetchFails(base + "/loop", dl, anything, "перенаправлений", "петля перенаправлений");
            fetchFails(base + "/missing", dl, anything, "404", "ошибка сайта");
            fetchFails(base + "/huge", dl, anything, "слишком большой", "размер из заголовка");
            fetchFails(base + "/chunked", dl, anything, "слишком большой", "поток без длины ограничен");
            fetchFails(base + "/empty", dl, anything, "пустой", "пустой ответ");
            AtomicInteger calls = new AtomicInteger();
            fetchFails(base + "/redir", dl, a -> calls.incrementAndGet() == 1, "внутренней сети", "перенаправление на запрещённый адрес");
            PhotoLimits only127 = new PhotoLimits(1024 * 1024L, 64_000_000L, 5, List.of("example.com"), true, 6, 6, 16, 6);
            fetchFails(base + "/img.png", only127, anything, "нельзя", "сайт вне списка разрешённых");
        } finally {
            srv.stop(0);
        }

        // ---------------------------------------------------------------- правила и оплата
        Config cfg = new Config();
        cfg.photoCooldownSeconds = 20;
        cfg.photoCostPerTile = 10;
        cfg.photoMaxPerPlayer = 3;
        Game g = new Game(new WorldState(), cfg, () -> now);
        Caller console = Caller.console();
        Caller alice = at("Alice");
        Path dir = Files.createTempDirectory("photos");
        g.photos.dir = dir;
        Files.write(dir.resolve("Sunset.PNG"), png(256, 128, 0xFFFF8800, 0xFF0044FF));
        Files.write(dir.resolve("notes.txt"), "text".getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("broken.png"), "not an image".getBytes(StandardCharsets.UTF_8));
        g.me(alice); // профиль и стартовые 1000

        Photos.Prepared p;
        cfg.photosEnabled = false;
        ok(g.photos.prepare(alice, 0, 0, "Sunset").error() != null, "выключено в настройках");
        cfg.photosEnabled = true;
        ok(g.photos.prepare(console, 0, 0, "Sunset").error() != null, "консоль не загружает");
        ok(g.photos.prepare(alice, 0, 0, "   ").error() != null, "пустой источник");
        for (String badName : new String[] {"../secret", "a/b.png", "a\\b.png", ".hidden", "ftp://x/y.png", "nonexistent"}) {
            ok(g.photos.prepare(alice, 0, 0, badName).error() != null, "плохое имя файла: " + badName);
        }
        ok(g.photos.prepare(alice, 7, 1, "Sunset").error() != null, "сетка шире лимита");
        ok(g.photos.prepare(alice, 5, 5, "Sunset").error() != null, "сетка больше лимита по числу карт");
        cfg.photoUrlEnabled = false;
        ok(g.photos.prepare(alice, 0, 0, "https://example.com/a.png").error() != null, "ссылки выключены");
        cfg.photoUrlEnabled = true;
        ok(g.photos.prepare(alice, 0, 0, "http://user:pw@example.com/a.png").error() != null, "ссылка с паролем");
        ok(g.photos.prepare(alice, 0, 0, "ftp://example.com/a.png").error() != null, "не http");
        g.me(alice).balance = 5;
        ok(g.photos.prepare(alice, 2, 2, "Sunset").error() != null, "не хватает денег заранее");
        g.me(alice).balance = 1000;

        p = g.photos.prepare(alice, 0, 0, "sunset"); // регистр и расширение подбираются
        ok(p.error() == null && p.job() != null && p.job().file(), "файл найден без учёта регистра и расширения");
        ok(g.photos.prepare(alice, 0, 0, "sunset").error() != null, "вторая загрузка при незавершённой первой");
        Photos.Converted conv = Photos.convert(p.job());
        ok(conv.ok() && conv.cols() == 2 && conv.rows() == 1 && conv.tiles().size() == 2, "файл превращён в 2×1: " + conv.cols() + "×" + conv.rows());
        List<Integer> nextId = new ArrayList<>();
        Photos.Finished fin = g.photos.finish(p.job(), conv, tile -> {
            ok(tile.length == 16384, "в создание карты уходит 16384 байта");
            nextId.add(100 + nextId.size());
            return nextId.get(nextId.size() - 1);
        });
        ok(fin.result().ok() && fin.photo() != null, "фото записано");
        ok(g.me(alice).balance == 1000 - 20, "списано 2 карты по 10");
        Model.Photo photo = fin.photo();
        ok(photo.name.equals("Sunset") && photo.cols == 2 && photo.rows == 1 && photo.mapIds.equals(List.of(100, 101)), "данные фото: " + photo.name + " " + photo.mapIds);
        ok(Photos.tileName(photo, 0).contains("1 из 2") && Photos.tileName(photo, 1).contains("колонка 2"), "названия карт: " + Photos.tileName(photo, 1));
        ok(g.photos.countOf(alice.id()) == 1, "в списке одно фото");

        ok(g.photos.prepare(alice, 0, 0, "sunset").error() != null, "пауза между загрузками");
        now += 25_000;
        p = g.photos.prepare(alice, 2, 2, "sunset");
        ok(p.error() == null && p.job().cols() == 2 && p.job().rows() == 2, "явная сетка 2×2");
        Photos.Converted conv2 = Photos.convert(p.job());
        ok(conv2.ok() && conv2.tiles().size() == 4, "сетка 2×2 — четыре плитки");
        g.me(alice).balance = 15;
        fin = g.photos.finish(p.job(), conv2, tile -> { throw new AssertionError("карты не должны создаваться без денег"); });
        ok(!fin.result().ok() && g.me(alice).balance == 15, "без денег карты не создаются и ничего не списывается");
        ok(g.w.photos.size() == 1, "неудачная покупка не оставила записи");

        now += 25_000;
        g.me(alice).balance = 1000;
        p = g.photos.prepare(alice, 0, 0, "broken");
        ok(p.error() == null, "битый файл проходит проверки имени");
        Photos.Converted bad1 = Photos.convert(p.job());
        ok(!bad1.ok() && !bad1.error().isEmpty(), "битая картинка даёт понятную ошибку: " + bad1.error());
        fin = g.photos.finish(p.job(), bad1, tile -> 1);
        ok(!fin.result().ok() && g.me(alice).balance == 1000, "ошибка преобразования ничего не списывает");

        now += 25_000;
        p = g.photos.prepare(alice, 1, 1, "sunset");
        fin = g.photos.finish(p.job(), Photos.convert(p.job()), tile -> { throw new IllegalStateException("сбой карты"); });
        ok(!fin.result().ok() && g.me(alice).balance == 1000 && g.w.photos.size() == 1, "сбой при создании карты: деньги целы");
        ok(Fmt.strip(fin.result().msg()).contains("сбой карты"), "причина сбоя показана");

        now += 25_000;
        p = g.photos.prepare(alice, 0, 0, "https://example.com/a.png");
        ok(p.error() == null && !p.job().file(), "ссылка принята к загрузке");
        g.photos.abort(p.job());
        now += 25_000;
        p = g.photos.prepare(alice, 1, 1, "Sunset");
        ok(p.error() == null, "после abort можно загружать снова");
        g.photos.abort(p.job());

        // лимит фото на игрока
        for (int i = 0; i < 2; i++) {
            now += 25_000;
            p = g.photos.prepare(alice, 1, 1, "Sunset");
            fin = g.photos.finish(p.job(), Photos.convert(p.job()), tile -> 7);
            ok(fin.result().ok(), "фото №" + (i + 2));
        }
        now += 25_000;
        ok(g.photos.countOf(alice.id()) == 3, "три фото");
        ok(g.photos.prepare(alice, 1, 1, "Sunset").error() != null, "лимит фото на игрока");

        // список, выдача, удаление
        Result list = g.photos.list(alice);
        ok(list.ok() && Fmt.strip(list.msg()).contains("Sunset") && Fmt.strip(list.msg()).contains("2×1"), "список фото");
        ok(g.photos.find(alice, photo.id).photo() != null, "своё фото находится");
        ok(g.photos.find(at("Bob"), photo.id).photo() == null, "чужое фото получить нельзя");
        ok(g.photos.find(alice, 99999).photo() == null, "несуществующий номер");
        res(g.photos.delete(at("Bob"), photo.id, false), false, "чужое фото удалить нельзя");
        res(g.photos.delete(console, photo.id, true), true, "админ удаляет любое");
        ok(g.photos.countOf(alice.id()) == 2, "после удаления осталось два");
        res(g.photos.delete(alice, photo.id, false), false, "повторное удаление");

        // папка с файлами
        String files = Fmt.strip(g.photos.files().msg());
        ok(files.contains("Sunset.PNG") && files.contains("broken.png") && !files.contains("notes.txt"), "в списке файлов только картинки: " + files);
        g.photos.dir = dir.resolve("no-such-folder");
        ok(g.photos.files().ok(), "нет папки — понятный ответ");
        g.photos.dir = dir;

        // имена
        ok(Photos.class != null, "класс на месте");
        for (String t : new String[] {"photo", "фото"}) ok(Help.text(g, t).contains("/photo") || Fmt.strip(Help.text(g, t)).contains("load"), "справка по фото: " + t);

        // сохранение и загрузка состояния
        String json = g.w.toJson();
        WorldState back = WorldState.fromJson(json);
        ok(back.photos.size() == g.w.photos.size(), "фото сохраняются в состоянии");
        Model.Photo first = back.photos.values().iterator().next();
        ok(first.mapIds != null && !first.mapIds.isEmpty() && first.owner.equals(alice.id()), "данные фото после чтения");
        WorldState old = WorldState.fromJson("{\"version\":1,\"nextId\":5}");
        ok(old.photos != null && old.photos.isEmpty(), "старое сохранение без фото читается");

        // чистка
        try (var s = Files.list(dir)) {
            for (Path f : (Iterable<Path>) s::iterator) Files.deleteIfExists(f);
        }
        Files.deleteIfExists(dir);

        System.out.println();
        System.out.println("Проверок (фото): " + checks + ", провалено: " + fails);
        System.exit(fails == 0 ? 0 : 1);
    }
}
