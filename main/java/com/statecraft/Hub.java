package com.statecraft;

import com.statecraft.core.Caller;
import com.statecraft.core.Config;
import com.statecraft.core.Fmt;
import com.statecraft.core.Game;
import com.statecraft.core.Model;
import com.statecraft.core.Notice;
import com.statecraft.core.Ticker;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.statecraft.core.Photos;
import com.statecraft.core.Result;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Связка ядра с Minecraft: запуск, сохранение, секундный тик, доставка сообщений, защита земель. */
public final class Hub {
    public static final Logger LOG = LoggerFactory.getLogger("statecraft");

    private static final long DENY_COOLDOWN_MS = 1500L;
    /** На сколько блоков от границы занятой земли запрещён TNT. */
    private static final int TNT_MARGIN = 5;

    private static Config config;
    private static Game game;
    private static StatecraftData data;
    private static MinecraftServer server;

    /** Фоновые потоки для скачивания и обработки картинок (сервер при этом не тормозит). */
    private static final ThreadPoolExecutor PHOTO_POOL = createPhotoPool();

    private static int ticks;
    private static Set<UUID> previousOnline = new HashSet<>();
    private static final Map<UUID, String> lastLabel = new HashMap<>();
    private static final Map<UUID, Long> lastDeny = new HashMap<>();

    private Hub() {}

    // ------------------------------------------------------------------ жизненный цикл

    public static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("statecraft.json");
    }

    public static void init() {
        config = Config.load(configPath());
        if (config.loadError != null) LOG.error("Не удалось прочитать {}: {}. Используются настройки по умолчанию.", configPath(), config.loadError);
    }

    public static void start(MinecraftServer s) {
        server = s;
        data = s.getDataStorage().computeIfAbsent(StatecraftData.TYPE);
        game = new Game(data.state, config, System::currentTimeMillis);
        Path photoDir = FabricLoader.getInstance().getConfigDir().resolve("statecraft").resolve("photos");
        game.photos.dir = photoDir;
        try {
            Files.createDirectories(photoDir);
        } catch (IOException e) {
            LOG.warn("Не удалось создать папку для картинок {}: {}", photoDir, e.toString());
        }
        ticks = 0;
        previousOnline = new HashSet<>();
        lastLabel.clear();
        lastDeny.clear();
        LOG.info("Statecraft загружен: наций — {}, городов — {}, игроков в базе — {}.",
                data.state.nations.size(), data.state.cities.size(), data.state.citizens.size());
    }

    public static void stop() {
        game = null;
        data = null;
        server = null;
    }

    public static Game game() {
        return game;
    }

    public static Config config() {
        return config;
    }

    /** Помечает состояние изменённым — иначе Minecraft не сохранит его при выходе. */
    public static void markDirty() {
        if (data != null) data.setDirty();
    }

    // ------------------------------------------------------------------ игроки

    public static String dimOf(Level level) {
        if (level.dimension() == Level.OVERWORLD) return "o";
        if (level.dimension() == Level.NETHER) return "n";
        if (level.dimension() == Level.END) return "e";
        return null;
    }

    public static Caller callerOf(Player p) {
        BlockPos pos = p.blockPosition();
        return new Caller(p.getUUID(), p.getName().getString(), dimOf(p.level()), pos.getX() >> 4, pos.getZ() >> 4, true);
    }

    // ------------------------------------------------------------------ секундный тик

    public static void tick(MinecraftServer s) {
        if (game == null) return;
        ticks++;
        if (ticks % 20 != 0) return;

        List<ServerPlayer> players = s.getPlayerList().getPlayers();
        List<Ticker.Online> online = new ArrayList<>(players.size());
        for (ServerPlayer p : players) {
            online.add(new Ticker.Online(p.getUUID(), p.getName().getString()));
        }
        game.ticker.tick(online);

        Set<UUID> nowOnline = new HashSet<>();
        for (ServerPlayer p : players) {
            UUID id = p.getUUID();
            nowOnline.add(id);
            Caller c = callerOf(p);
            String label = game.land.label(c.dim(), c.cx(), c.cz());
            String cur = label == null ? "" : label;
            if (!previousOnline.contains(id)) {
                lastLabel.put(id, cur);
                if (config.welcomeMessage) greet(p);
            } else if (config.borderMessages) {
                String prev = lastLabel.getOrDefault(id, "");
                if (!prev.equals(cur)) {
                    lastLabel.put(id, cur);
                    if (cur.isEmpty()) {
                        send(p, Fmt.GRAY + "◀ Вы покинули территорию «" + prev + "» и вышли в дикие земли.");
                    } else {
                        send(p, Fmt.GRAY + "▶ Вы вошли на территорию: " + Fmt.GOLD + cur);
                    }
                }
            } else {
                lastLabel.put(id, cur);
            }
        }
        previousOnline = nowOnline;
        lastLabel.keySet().retainAll(nowOnline);
        lastDeny.keySet().retainAll(nowOnline);

        flush();
        markDirty();
    }

    private static void greet(ServerPlayer p) {
        Model.Nation n = game.nationOf(p.getUUID());
        Model.City ct = game.cityOf(p.getUUID());
        String where;
        if (n != null) where = "Вы — гражданин нации " + Fmt.h(n.name) + Fmt.GRAY + " (" + game.realms.roleIn(n, p.getUUID()).toLowerCase() + ").";
        else if (ct != null) where = "Вы живёте в городе " + Fmt.h(ct.name) + Fmt.GRAY + ".";
        else where = "Вы пока без гражданства: " + Fmt.YELLOW + "/statecraft help start";
        send(p, Fmt.GOLD + "[Statecraft] " + Fmt.GRAY + where);
        Model.Nation own = n;
        if (own != null && own.motd != null && !own.motd.isBlank()) {
            send(p, Fmt.AQUA + "«" + own.motd + "»");
        }
        if (own != null && own.election != null) {
            send(p, Fmt.YELLOW + "В вашей нации идут выборы! " + Fmt.GRAY + "/election status");
        }
    }

    private static void send(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text));
    }

    /** Рассылает накопленные ядром сообщения тем, кому они адресованы. */
    public static void flush() {
        if (game == null || server == null) return;
        for (Notice n : game.drain()) {
            Component msg = Component.literal(n.text());
            for (UUID u : game.recipients(n)) {
                ServerPlayer p = server.getPlayerList().getPlayer(u);
                if (p != null) p.sendSystemMessage(msg);
            }
            if (n.kind() == Notice.Kind.ALL) LOG.info("[Statecraft] {}", Fmt.strip(n.text()));
        }
    }

    // ------------------------------------------------------------------ защита земель

    private static void deny(ServerPlayer p, String why) {
        long t = System.currentTimeMillis();
        Long last = lastDeny.get(p.getUUID());
        if (last != null && t - last < DENY_COOLDOWN_MS) return;
        lastDeny.put(p.getUUID(), t);
        send(p, Fmt.RED + why);
    }

    private static boolean blocked(ServerPlayer p, Level level, BlockPos pos) {
        String why = game.land.denyReason(p.getUUID(), dimOf(level), pos.getX() >> 4, pos.getZ() >> 4);
        if (why == null) return false;
        deny(p, why);
        return true;
    }

    /** Можно ли игроку ломать блок. */
    public static boolean canBreak(Player player, Level level, BlockPos pos) {
        if (game == null || !(player instanceof ServerPlayer sp)) return true;
        return !blocked(sp, level, pos);
    }

    /** Есть ли занятая земля в самом чанке точки или в пределах margin блоков от неё. */
    private static boolean claimedNear(Level level, double x, double z, int margin) {
        String dim = dimOf(level);
        if (dim == null) return false;
        for (int ox = -margin; ox <= margin; ox += Math.max(1, margin)) {
            for (int oz = -margin; oz <= margin; oz += Math.max(1, margin)) {
                int cx = (int) Math.floor(x + ox) >> 4;
                int cz = (int) Math.floor(z + oz) >> 4;
                if (game.land.isClaimed(dim, cx, cz)) return true;
            }
        }
        return false;
    }

    private static boolean hasBypass(ServerPlayer p) {
        return game.w.bypass.contains(p.getUUID());
    }

    /** Клик по блоку: открыть, использовать, поставить блок рядом; здесь же запрет TNT. */
    public static InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (game == null || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
        BlockPos clicked = hit.getBlockPos();
        BlockPos placed = clicked.relative(hit.getDirection());
        if (blocked(sp, level, clicked)) return InteractionResult.FAIL;
        if (blocked(sp, level, placed)) return InteractionResult.FAIL;

        if (config.banTntInClaims && !hasBypass(sp)) {
            ItemStack held = sp.getItemInHand(hand);
            boolean placesTnt = held.is(Items.TNT);
            boolean ignitesTnt = (held.is(Items.FLINT_AND_STEEL) || held.is(Items.FIRE_CHARGE))
                    && level.getBlockState(clicked).is(Blocks.TNT);
            if ((placesTnt || ignitesTnt) && claimedNear(level, placed.getX(), placed.getZ(), TNT_MARGIN)) {
                deny(sp, "TNT нельзя ставить и поджигать на землях нации и города и рядом с ними.");
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.PASS;
    }

    /**
     * Использование предмета в воздухе — так работают вёдра (набрать или вылить жидкость).
     * Куда целится игрок, неизвестно, поэтому проверяем несколько точек вдоль взгляда на длину руки.
     */
    public static InteractionResult onUseItem(Player player, Level level, InteractionHand hand) {
        if (game == null || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
        ItemStack held = sp.getItemInHand(hand);
        if (!(held.getItem() instanceof BucketItem)) return InteractionResult.PASS;
        String dim = dimOf(level);
        if (dim == null) return InteractionResult.PASS;

        boolean lava = config.banLavaInClaims && held.is(Items.LAVA_BUCKET) && !hasBypass(sp);
        double yaw = Math.toRadians(sp.getYRot());
        double pitch = Math.toRadians(sp.getXRot());
        double dx = -Math.sin(yaw) * Math.cos(pitch);
        double dz = Math.cos(yaw) * Math.cos(pitch);
        for (double t = 1.0; t <= 6.0; t += 0.5) {
            int cx = (int) Math.floor(sp.getX() + dx * t) >> 4;
            int cz = (int) Math.floor(sp.getZ() + dz * t) >> 4;
            String why = null;
            if (lava && game.land.isClaimed(dim, cx, cz)) why = "Лаву нельзя выливать на землях нации и города и рядом с ними.";
            if (why == null) why = game.land.denyReason(sp.getUUID(), dim, cx, cz);
            if (why != null) {
                deny(sp, why);
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.PASS;
    }

    /** Активированный TNT возле занятой земли исчезает: ни взрыва, ни разрушений. */
    public static void onEntityLoad(Entity entity, Level level) {
        if (game == null || server == null || !config.banTntInClaims) return;
        if (!(entity instanceof PrimedTnt)) return;
        if (!claimedNear(level, entity.getX(), entity.getZ(), TNT_MARGIN)) return;
        entity.discard();
        Component msg = Component.literal(Fmt.RED + "TNT рядом с землями нации или города обезврежен: взрывать здесь нельзя.");
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.level() == level && p.distanceToSqr(entity) < 20 * 20) p.sendSystemMessage(msg);
        }
    }

    /** Клик по рамке или картине: на чужой земле посторонним нельзя вставлять, вертеть и вынимать. */
    public static InteractionResult onUseEntity(Player player, Level level, InteractionHand hand, Entity entity, EntityHitResult hit) {
        return guardHanging(player, level, entity);
    }

    /** Удар по рамке или картине. */
    public static InteractionResult onAttackEntity(Player player, Level level, InteractionHand hand, Entity entity, EntityHitResult hit) {
        return guardHanging(player, level, entity);
    }

    private static InteractionResult guardHanging(Player player, Level level, Entity entity) {
        if (game == null || !(player instanceof ServerPlayer sp) || !(entity instanceof HangingEntity)) return InteractionResult.PASS;
        return blocked(sp, level, entity.blockPosition()) ? InteractionResult.FAIL : InteractionResult.PASS;
    }

    // ------------------------------------------------------------------ фотографии

    private static ThreadPoolExecutor createPhotoPool() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), r -> {
            Thread t = new Thread(r, "statecraft-photo");
            t.setDaemon(true);
            return t;
        });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /**
     * /photo load и /photo grid: проверки идут сразу, а скачивание и обработка — в фоновом потоке.
     * Готовые карты создаются и выдаются уже в главном потоке сервера.
     */
    public static Result photoLoad(Caller c, int cols, int rows, String source) {
        Game g = game;
        MinecraftServer s = server;
        if (g == null || s == null) return Result.bad("Statecraft ещё не загрузился — подождите несколько секунд.");
        Photos.Prepared prepared = g.photos.prepare(c, cols, rows, source);
        if (prepared.error() != null) return prepared.error();
        Photos.Job job = prepared.job();
        try {
            PHOTO_POOL.execute(() -> {
                Photos.Converted conv;
                try {
                    conv = Photos.convert(job);
                } catch (Throwable t) {
                    LOG.error("Ошибка при обработке картинки", t);
                    conv = new Photos.Converted(false, "Внутренняя ошибка при обработке картинки.", 0, 0, List.of());
                }
                final Photos.Converted done = conv;
                s.execute(() -> photoDone(g, job, done));
            });
        } catch (RejectedExecutionException e) {
            g.photos.abort(job);
            return Result.bad("Сервер сейчас обрабатывает много картинок — попробуйте через минуту.");
        }
        return Result.good(Fmt.GRAY + "Загружаю картинку… это займёт несколько секунд.");
    }

    /** Главный поток: оплата, создание карт, выдача игроку. */
    private static void photoDone(Game g, Photos.Job job, Photos.Converted conv) {
        MinecraftServer s = server;
        if (game != g || s == null) return; // сервер уже остановили или перезапустили мир
        Photos.Finished fin;
        try {
            fin = g.photos.finish(job, conv, tile -> PhotoMaps.create(s.overworld(), tile));
        } catch (RuntimeException e) {
            LOG.error("Ошибка при создании карт для фото", e);
            fin = new Photos.Finished(Result.bad("Внутренняя ошибка мода: " + e + ". Подробности в логе сервера."), null);
        }
        ServerPlayer p = s.getPlayerList().getPlayer(job.player());
        if (p != null) {
            String text = fin.result().msg();
            if (!text.isEmpty()) send(p, fin.result().ok() ? text : Fmt.RED + text);
            if (fin.photo() != null) PhotoMaps.give(p, fin.photo());
        } else if (fin.photo() != null) {
            LOG.info("Фото #{} игрока {} готово, но игрок вышел: карты можно получить командой /photo get.", fin.photo().id, job.playerName());
        }
        markDirty();
    }

    /** /photo get: выдать карты фото ещё раз. */
    public static Result photoGet(Caller c, long id) {
        Game g = game;
        MinecraftServer s = server;
        if (g == null || s == null) return Result.bad("Statecraft ещё не загрузился — подождите несколько секунд.");
        Photos.Finished found = g.photos.find(c, id);
        if (found.photo() == null) return found.result();
        ServerPlayer p = s.getPlayerList().getPlayer(c.id());
        if (p == null) return Result.bad("Игрок не найден на сервере.");
        PhotoMaps.give(p, found.photo());
        return found.result();
    }
}
