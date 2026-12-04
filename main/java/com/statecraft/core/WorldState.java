package com.statecraft.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Всё состояние мира: нации, города, игроки, территории, отношения. Сохраняется одним JSON. */
public final class WorldState {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public int version = 1;
    public long nextId = 1;
    public Map<UUID, Model.Citizen> citizens = new LinkedHashMap<>();
    public Map<Long, Model.Nation> nations = new LinkedHashMap<>();
    public Map<Long, Model.City> cities = new LinkedHashMap<>();
    public Map<Long, Model.Party> parties = new LinkedHashMap<>();
    /** ключ "dim:x:z" -> владелец чанка */
    public Map<String, Model.Claim> claims = new HashMap<>();
    /** ключ "a-b" (a &lt; b) -> отношения */
    public Map<String, Model.Relation> relations = new LinkedHashMap<>();
    public List<Model.Offer> offers = new ArrayList<>();
    public List<Model.Proposal> proposals = new ArrayList<>();
    /** Админы с включённым обходом защиты территорий. */
    public Set<UUID> bypass = new LinkedHashSet<>();
    /** Фотографии игроков: id -> набор карт. */
    public Map<Long, Model.Photo> photos = new LinkedHashMap<>();

    public long newId() {
        return nextId++;
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public static WorldState fromJson(String json) {
        if (json == null || json.isBlank()) return new WorldState();
        WorldState s = GSON.fromJson(json, WorldState.class);
        if (s == null) return new WorldState();
        s.fixNulls();
        return s;
    }

    /** На случай старых сохранений, где каких-то полей ещё не было. */
    private void fixNulls() {
        if (citizens == null) citizens = new LinkedHashMap<>();
        if (nations == null) nations = new LinkedHashMap<>();
        if (cities == null) cities = new LinkedHashMap<>();
        if (parties == null) parties = new LinkedHashMap<>();
        if (claims == null) claims = new HashMap<>();
        if (relations == null) relations = new LinkedHashMap<>();
        if (offers == null) offers = new ArrayList<>();
        if (proposals == null) proposals = new ArrayList<>();
        if (bypass == null) bypass = new LinkedHashSet<>();
        if (photos == null) photos = new LinkedHashMap<>();
        for (Model.Photo p : photos.values()) {
            if (p.mapIds == null) p.mapIds = new ArrayList<>();
            if (p.name == null) p.name = "";
        }
        for (Model.Nation n : nations.values()) {
            if (n.ministers == null) n.ministers = new LinkedHashMap<>();
            if (n.laws == null) n.laws = new ArrayList<>();
            if (n.inbox == null) n.inbox = new ArrayList<>();
            if (n.exiled == null) n.exiled = new LinkedHashSet<>();
            if (n.government == null) n.government = Model.Government.MONARCHY;
            if (n.election != null) {
                if (n.election.candidates == null) n.election.candidates = new LinkedHashMap<>();
                if (n.election.votes == null) n.election.votes = new LinkedHashMap<>();
            }
            if (n.coup != null && n.coup.supporters == null) n.coup.supporters = new LinkedHashSet<>();
        }
        for (Model.Proposal p : proposals) {
            if (p.votes == null) p.votes = new LinkedHashMap<>();
        }
    }
}
