package com.statecraft.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Скачивание картинки по ссылке. Защита:
 * только http/https; лимит размера и времени; перенаправления проверяются шаг за шагом;
 * адреса внутренней сети (localhost, 192.168.*, 10.*, link-local и т.п.) запрещены,
 * чтобы игрок не мог заставить сервер обращаться к внутренним службам.
 * Остаточный риск: проверка адреса идёт до запроса, а не в момент соединения
 * (подмена DNS между проверкой и соединением теоретически возможна).
 */
public final class ImageFetcher {
    private ImageFetcher() {}

    private static final int MAX_REDIRECTS = 4;
    private static final String AGENT = "Mozilla/5.0 (compatible; StatecraftPhotoLoader/1.0)";

    /** Проверка ссылки без обращения к сети: схема, хост и список разрешённых сайтов. */
    public static URI parse(String url, List<String> allowedHosts) throws PhotoException {
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new PhotoException("Некорректная ссылка.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new PhotoException("Ссылка должна начинаться с http:// или https://");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new PhotoException("В ссылке нет адреса сайта.");
        if (uri.getUserInfo() != null) throw new PhotoException("Ссылки с логином и паролем не поддерживаются.");
        if (!hostAllowed(host, allowedHosts)) {
            throw new PhotoException("Загружать картинки с сайта «" + host + "» нельзя. Разрешены: " + String.join(", ", allowedHosts) + ".");
        }
        return uri;
    }

    /** Пустой список разрешает любой хост; иначе нужен сам хост из списка или его поддомен. */
    public static boolean hostAllowed(String host, List<String> allowed) {
        if (allowed == null || allowed.isEmpty()) return true;
        String h = host.toLowerCase(Locale.ROOT);
        for (String a : allowed) {
            if (a == null || a.isBlank()) continue;
            String x = a.trim().toLowerCase(Locale.ROOT);
            if (h.equals(x) || h.endsWith("." + x)) return true;
        }
        return false;
    }

    /** Публичный ли это адрес: не внутренний, не служебный. */
    public static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int o0 = b[0] & 0xFF;
            int o1 = b[1] & 0xFF;
            if (o0 == 0) return false;                         // 0.0.0.0/8
            if (o0 == 100 && o1 >= 64 && o1 <= 127) return false; // 100.64.0.0/10 (CGNAT)
            if (o0 == 192 && o1 == 0 && (b[2] & 0xFF) == 0) return false; // 192.0.0.0/24
            if (o0 == 198 && (o1 == 18 || o1 == 19)) return false;         // 198.18.0.0/15
            if (o0 >= 240) return false;                       // зарезервировано и broadcast
        } else if (b.length == 16) {
            if ((b[0] & 0xFE) == 0xFC) return false;          // fc00::/7, уникальные локальные
            boolean mapped = true;                             // ::ffff:a.b.c.d — проверяем как IPv4
            for (int i = 0; i < 10; i++) if (b[i] != 0) mapped = false;
            if (mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                try {
                    return isPublic(InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Скачивание с обычной защитой: внутренние адреса запрещены. */
    public static byte[] download(String url, PhotoLimits lim) throws PhotoException {
        return download(url, lim, ImageFetcher::isPublic);
    }

    /** То же, но правило допустимых адресов задаёт вызывающий (нужно для проверок на localhost). */
    public static byte[] download(String url, PhotoLimits lim, Predicate<InetAddress> addressOk) throws PhotoException {
        URI cur = parse(url, lim.allowedHosts());
        int timeoutMs = lim.timeoutSeconds() * 1000;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkAddresses(cur, addressOk);
            HttpURLConnection conn = null;
            try {
                URL u = cur.toURL();
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", AGENT);
                conn.setRequestProperty("Accept", "image/*,*/*;q=0.5");
                conn.setRequestProperty("Accept-Encoding", "identity");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isBlank()) throw new PhotoException("Сайт вернул перенаправление без адреса.");
                    cur = parse(cur.resolve(loc.trim()).toString(), lim.allowedHosts());
                    continue;
                }
                if (code != 200) throw new PhotoException("Сайт ответил ошибкой " + code + ". Проверьте, что ссылка ведёт прямо на картинку.");
                long declared = conn.getContentLengthLong();
                if (declared > lim.maxBytes()) throw tooBig(lim);
                try (InputStream in = conn.getInputStream()) {
                    return readLimited(in, lim.maxBytes());
                }
            } catch (PhotoException e) {
                throw e;
            } catch (java.net.SocketTimeoutException e) {
                throw new PhotoException("Сайт слишком долго отвечает.");
            } catch (IOException | RuntimeException e) {
                throw new PhotoException("Не удалось скачать: " + shortMessage(e), e);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new PhotoException("Слишком много перенаправлений.");
    }

    private static void checkAddresses(URI uri, Predicate<InetAddress> addressOk) throws PhotoException {
        String host = uri.getHost();
        InetAddress[] all;
        try {
            all = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new PhotoException("Сайт «" + host + "» не найден.");
        }
        if (all.length == 0) throw new PhotoException("Сайт «" + host + "» не найден.");
        for (InetAddress a : all) {
            if (!addressOk.test(a)) {
                throw new PhotoException("Этот адрес недоступен: загрузка из внутренней сети запрещена.");
            }
        }
    }

    /** Читает поток, но не больше max байт. */
    static byte[] readLimited(InputStream in, long max) throws IOException, PhotoException {
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(max, 1 << 16));
        byte[] buf = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new PhotoException("Файл слишком большой: лимит " + (max / 1024) + " КБ.");
            out.write(buf, 0, n);
        }
        if (total == 0) throw new PhotoException("Сайт вернул пустой ответ.");
        return out.toByteArray();
    }

    private static PhotoException tooBig(PhotoLimits lim) {
        return new PhotoException("Файл слишком большой: лимит " + (lim.maxBytes() / 1024) + " КБ.");
    }

    private static String shortMessage(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) m = e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) + "…" : m;
    }
}
