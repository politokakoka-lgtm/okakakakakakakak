package com.statecraft.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Все сохраняемые сущности. Только публичные поля и пустые конструкторы — так их читает Gson. */
public final class Model {
    private Model() {}

    // ------------------------------------------------------------------ перечисления

    public enum Government {
        MONARCHY("Монархия", "Монарх"),
        DICTATORSHIP("Диктатура", "Диктатор"),
        REPUBLIC("Республика", "Президент"),
        DEMOCRACY("Демократия", "Президент");

        public final String title;
        /** Как называется глава государства при такой форме правления. */
        public final String leaderTitle;

        Government(String title, String leaderTitle) {
            this.title = title;
            this.leaderTitle = leaderTitle;
        }

        /** Республика и демократия: правитель избирается, крупные решения — голосованием. */
        public boolean elective() {
            return this == REPUBLIC || this == DEMOCRACY;
        }

        public static Government parse(String s) {
            return switch (Fmt.norm(s)) {
                case "monarchy", "монархия" -> MONARCHY;
                case "dictatorship", "диктатура" -> DICTATORSHIP;
                case "republic", "республика" -> REPUBLIC;
                case "democracy", "демократия" -> DEMOCRACY;
                default -> null;
            };
        }
    }

    public enum Portfolio {
        FINANCE("Министр финансов"),
        DEFENSE("Министр обороны"),
        FOREIGN("Министр иностранных дел"),
        INTERIOR("Министр внутренних дел");

        public final String title;

        Portfolio(String title) {
            this.title = title;
        }

        public static Portfolio parse(String s) {
            return switch (Fmt.norm(s)) {
                case "finance", "финансы", "финансов" -> FINANCE;
                case "defense", "defence", "оборона", "обороны" -> DEFENSE;
                case "foreign", "мид", "иностранных" -> FOREIGN;
                case "interior", "мвд", "внутренних" -> INTERIOR;
                default -> null;
            };
        }
    }

    public enum OwnerType {
        NATION,
        CITY
    }

    public enum RelationType {
        ALLY("Союз"),
        PACT("Пакт о ненападении"),
        WAR("Война");

        public final String title;

        RelationType(String title) {
            this.title = title;
        }
    }

    public enum OfferKind {
        ALLY("союз"),
        PACT("пакт о ненападении"),
        PEACE("мир");

        public final String title;

        OfferKind(String title) {
            this.title = title;
        }
    }

    public enum ProposalKind {
        LAW("Закон"),
        TAX("Налог"),
        GOVERNMENT("Смена строя"),
        WAR("Объявление войны"),
        IMPEACH("Импичмент"),
        REPEAL("Отмена закона");

        public final String title;

        ProposalKind(String title) {
            this.title = title;
        }
    }

    public enum ProposalStatus {
        OPEN,
        PASSED,
        REJECTED
    }

    // ------------------------------------------------------------------ сущности

    /** Позиция чанка. dim: o / n / e. */
    public static class ChunkRef {
        public String dim;
        public int x;
        public int z;

        public ChunkRef() {}

        public ChunkRef(String dim, int x, int z) {
            this.dim = dim;
            this.x = x;
            this.z = z;
        }

        public String key() {
            return dim + ":" + x + ":" + z;
        }
    }

    /** Профиль игрока. */
    public static class Citizen {
        public UUID id;
        public String name;
        public long balance;
        public Long nationId;
        public Long cityId;
        public Long partyId;
        public String title = "";
        public long firstSeen;
        public long lastSeen;
        public long joinedNationAt;
        public long joinedCityAt;
        public long onlineMs;
    }

    public static class Nation {
        public long id;
        public String name;
        public Government government = Government.MONARCHY;
        public UUID leader;
        public UUID heir;
        public Map<UUID, Portfolio> ministers = new LinkedHashMap<>();
        public long treasury;
        public int taxPercent;
        public boolean open;
        public String motd = "";
        public long createdAt;
        public long termStart;
        public long lastCoupAt;
        public ChunkRef capital;
        public Election election;
        public Coup coup;
        public List<Law> laws = new ArrayList<>();
        public List<Mail> inbox = new ArrayList<>();
        public Set<UUID> exiled = new LinkedHashSet<>();
    }

    public static class City {
        public long id;
        public String name;
        public UUID mayor;
        public Long nationId;
        public long treasury;
        public int taxPercent;
        public boolean open;
        public long createdAt;
        public ChunkRef center;
    }

    public static class Party {
        public long id;
        public long nationId;
        public String name;
        public UUID leader;
        public String slogan = "";
        public long createdAt;
    }

    public static class Claim {
        public OwnerType type;
        public long ownerId;
        public long at;
    }

    /** Отношения между двумя нациями (a &lt; b). Отсутствие записи = нейтралитет. */
    public static class Relation {
        public long a;
        public long b;
        public RelationType type;
        public long since;
        public long initiator;
    }

    /** Предложение договора (союз, пакт, мир). */
    public static class Offer {
        public long id;
        public OfferKind kind;
        public long from;
        public long to;
        public UUID by;
        public long createdAt;
        public long expiresAt;
    }

    public static class Proposal {
        public long id;
        public long nationId;
        public ProposalKind kind;
        public String text = "";
        public String arg = "";
        public UUID author;
        public long createdAt;
        public long endsAt;
        public Map<UUID, Boolean> votes = new LinkedHashMap<>();
        public ProposalStatus status = ProposalStatus.OPEN;
    }

    public static class Law {
        public long id;
        public String text;
        public UUID author;
        public long enactedAt;
        public String how = "";
    }

    public static class Candidate {
        public UUID id;
        public Long partyId;
        public String platform = "";
        public long registeredAt;
    }

    public static class Election {
        public long startedAt;
        public long endsAt;
        public String reason = "";
        public Map<UUID, Candidate> candidates = new LinkedHashMap<>();
        /** избиратель -&gt; кандидат */
        public Map<UUID, UUID> votes = new LinkedHashMap<>();
    }

    public static class Coup {
        public UUID initiator;
        public long startedAt;
        public long endsAt;
        public Set<UUID> supporters = new LinkedHashSet<>();
    }

    public static class Mail {
        public long at;
        public long fromNation;
        public String fromName;
        public String text;
    }

    /** Фотография игрока: набор карт (плиток) cols × rows, выданных ему для рамок. */
    public static class Photo {
        public long id;
        public UUID owner;
        public String name = "";
        public int cols = 1;
        public int rows = 1;
        /** Номера карт по строкам: слева направо, сверху вниз. */
        public List<Integer> mapIds = new ArrayList<>();
        public long createdAt;
    }
}
