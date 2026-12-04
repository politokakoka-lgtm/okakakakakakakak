package com.statecraft;

import com.statecraft.core.Model;
import com.statecraft.core.Photos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * Всё, что касается карт Minecraft, собрано здесь: создать карту с готовой картинкой
 * и выдать игроку предметы. Если после обновления игры что-то не соберётся —
 * скорее всего, дело именно в этом файле.
 */
final class PhotoMaps {
    /**
     * Центр карты — далеко за краем мира (граница мира не даёт игроку там оказаться).
     * Обычная карта сама перерисовывается местностью, когда игрок рядом с её центром,
     * а так она остаётся нашей картинкой.
     */
    private static final int FAR = 30_000_200;
    private static final int SIZE = 128;

    private PhotoMaps() {}

    /** Создаёт новую карту и записывает в неё 128×128 цветов палитры. Возвращает номер карты. */
    static int create(ServerLevel level, byte[] colors) {
        ItemStack stack = MapItem.create(level, FAR, FAR, (byte) 0, false, false);
        MapItemSavedData data = MapItem.getSavedData(stack, level);
        MapId id = stack.get(DataComponents.MAP_ID);
        if (data == null || id == null) throw new IllegalStateException("Minecraft не создал данные карты");
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                data.setColor(x, y, colors[y * SIZE + x]);
            }
        }
        return id.id();
    }

    /** Предмет-карта с уже созданными данными. */
    static ItemStack stack(Model.Photo photo, int index) {
        ItemStack stack = new ItemStack(Items.FILLED_MAP);
        stack.set(DataComponents.MAP_ID, new MapId(photo.mapIds.get(index)));
        stack.set(DataComponents.ITEM_NAME, Component.literal(Photos.tileName(photo, index)));
        return stack;
    }

    /** Кладёт все карты фото в инвентарь игрока по порядку; что не влезло — роняет под ноги. */
    static void give(ServerPlayer player, Model.Photo photo) {
        for (int i = 0; i < photo.mapIds.size(); i++) {
            ItemStack stack = stack(photo, i);
            if (!player.getInventory().add(stack)) player.drop(stack, false);
        }
    }
}
