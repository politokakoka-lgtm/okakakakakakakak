package com.statecraft;

import com.mojang.serialization.Codec;
import com.statecraft.core.WorldState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * Сохранение мода в папке мира (data/statecraft/state.dat).
 * Всё состояние — один JSON, разрезанный на куски, потому что строка в NBT не может быть длиннее 65 535 байт.
 */
public class StatecraftData extends SavedData {
    private static final int CHUNK = 8000;

    private static final Codec<StatecraftData> CODEC =
            Codec.STRING.listOf().xmap(StatecraftData::fromChunks, StatecraftData::toChunks);

    public static final SavedDataType<StatecraftData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("statecraft", "state"),
            StatecraftData::new,
            CODEC,
            null);

    public final WorldState state;

    public StatecraftData() {
        this(new WorldState());
    }

    private StatecraftData(WorldState state) {
        this.state = state;
    }

    private static StatecraftData fromChunks(List<String> parts) {
        return new StatecraftData(WorldState.fromJson(String.join("", parts)));
    }

    private static List<String> toChunks(StatecraftData data) {
        String json = data.state.toJson();
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < json.length(); i += CHUNK) {
            parts.add(json.substring(i, Math.min(json.length(), i + CHUNK)));
        }
        return parts;
    }
}
