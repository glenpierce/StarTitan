package com.startitan.service;

import com.corundumstudio.socketio.SocketIOClient;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Holds all in-memory games. Socket.IO messages, HTTP requests and the game loop arrive on different
 * threads, so every public method that touches game state is synchronized.
 */
@Service
public class GameEngineService {

    /** Seats 0-3 are for players; PlayerData index 4 is the neutral side. */
    private static final int MAX_PLAYERS = 4;
    private static final int TURN_MILLIS = 10_000;
    private static final double MIN_STAR_DISTANCE = 55;
    private static final Set<String> RESEARCHABLE = Set.of("weapons", "defense", "manufacturing");

    private final List<GameSession> games = new CopyOnWriteArrayList<>();
    private final Random random = new Random();
    private final ObjectMapper objectMapper = JsonMapper.shared();
    private volatile Integer newestGameId;
    private long nextTurnAtNanos = System.nanoTime();
    private long shipsLaunched;

    public synchronized GameSession createNewGame(String name) {
        GameSession game = new GameSession();
        game.map.gameName = name;
        game.id = generateRandomId();
        newestGameId = game.id;
        setupGame(game.map);
        game.shipSpeed = 20;
        game.gameSpeed = 1000;
        game.state = "STARTED";
        games.add(game);
        return game;
    }

    /** Lists every game, marking the ones where the given player (null if unknown) already has a seat. */
    public synchronized List<GameSummary> listGames(String playerKey) {
        return games.stream().map(game -> new GameSummary(
            game.id,
            game.map.gameName,
            List.copyOf(game.playerNames),
            MAX_PLAYERS,
            (int) game.players.stream().filter(Objects::nonNull).count(),
            game.playerKeys.contains(playerKey)
        )).toList();
    }

    /** Serialized here, under the lock, so callers never read a game while it is changing. */
    public synchronized String gamesAsJson() {
        try {
            return objectMapper.writeValueAsString(games);
        } catch (JacksonException e) {
            throw new IllegalStateException("Could not serialize games", e);
        }
    }

    public synchronized void addNewPlayer(SocketIOClient socket, Integer gameId, Player player) {
        GameSession game = getGameById(gameId);
        if (game == null) {
            socket.sendEvent("joinRejected", "That game no longer exists.");
            return;
        }

        String socketId = socket.getSessionId().toString();
        int seat = game.playerKeys.indexOf(player.key());
        if (seat > -1) {
            game.players.set(seat, socketId);
            game.sockets.set(seat, socket);
        } else if (game.players.size() < MAX_PLAYERS) {
            seat = game.players.size();
            game.players.add(socketId);
            game.sockets.add(socket);
            game.playerKeys.add(player.key());
            game.playerNames.add(player.name());
        } else {
            socket.sendEvent("joinRejected", "That game is full.");
            return;
        }

        PlayerData playerData = game.map.playerData.get(seat);
        playerData.name = player.name();
        playerData.connected = true;

        // Resumes a game that was paused because everyone had left.
        game.state = "STARTED";

        socket.sendEvent("playerAdded", game.id, seat);
        broadcastState(game);
    }

    public synchronized void removePlayer(String socketId) {
        for (GameSession game : games) {
            for (int i = 0; i < game.players.size(); i++) {
                if (socketId.equals(game.players.get(i))) {
                    game.players.set(i, null);
                    game.sockets.set(i, null);
                    game.map.playerData.get(i).connected = false;
                    if (game.players.stream().noneMatch(Objects::nonNull)) {
                        game.state = "PAUSED";
                    }
                    broadcastState(game);
                }
            }
        }
    }

    public synchronized void playerAction(String socketId, Integer gameId, String orderJson) {
        GameSession game = getGameById(gameId);
        if (game == null) {
            return;
        }

        try {
            JsonNode order = objectMapper.readTree(orderJson);
            dispatchOrder(socketId, game, order);
        } catch (JacksonException ignored) {
            // Ignore malformed client packets.
        }
    }

    public synchronized String asJsonMap(GameSession game) {
        game.map.shipSpeed = game.shipSpeed;
        game.map.turnMillis = TURN_MILLIS;
        game.map.nextTurnInMillis = Math.max(0, (nextTurnAtNanos - System.nanoTime()) / 1_000_000);
        try {
            return objectMapper.writeValueAsString(game.map);
        } catch (JacksonException e) {
            return "{}";
        }
    }

    private Integer generateRandomId() {
        return random.nextInt(1_000_000);
    }

    private GameSession getGameById(Integer gameId) {
        Integer effectiveGameId = gameId == null ? newestGameId : gameId;
        if (effectiveGameId == null) {
            return null;
        }

        for (GameSession game : games) {
            if (game.id == effectiveGameId) {
                return game;
            }
        }
        return null;
    }

    @Scheduled(fixedRate = TURN_MILLIS)
    public synchronized void gameLoop() {
        nextTurnAtNanos = System.nanoTime() + TURN_MILLIS * 1_000_000L;
        for (GameSession game : games) {
            if ("PAUSED".equals(game.state)) {
                continue;
            }

            GameMap map = game.map;
            for (PlayerData player : map.playerData) {
                player.creditsPerTurn = 0;
            }

            for (int i = 0; i < map.mapObjects.size(); i++) {
                MapObject mapObject = map.mapObjects.get(i);

                if ("star".equals(mapObject.type) && mapObject.owner >= 0 && mapObject.owner < map.playerData.size()) {
                    int owner = mapObject.owner;
                    int manufacturingTech = getManufacturingTech(game, owner);
                    mapObject.ships += mapObject.industry * manufacturingTech;
                    map.playerData.get(owner).credits += mapObject.economy;
                    map.playerData.get(owner).creditsPerTurn += mapObject.economy;
                    map.playerData.get(owner).researchPoints += mapObject.science;
                }

                if ("ship".equals(mapObject.type) && mapObject.destination != null) {
                    MapObject destination = findMapObjectById(map, mapObject.destination);
                    if (destination == null) {
                        continue;
                    }

                    if (getDistanceBetween(mapObject.x, mapObject.y, destination.x, destination.y) <= game.shipSpeed) {
                        if (destination.owner == mapObject.owner) {
                            destination.ships += mapObject.ships;
                        } else {
                            shipCombat(game, destination, mapObject);
                        }
                        map.mapObjects.remove(i);
                        i--;
                        continue;
                    }

                    moveShipTowardDestination(mapObject, destination, game.shipSpeed);
                }
            }

            for (PlayerData player : map.playerData) {
                if (player.researchTarget == null) {
                    player.researchTarget = "manufacturing";
                }

                int currentProgress = player.getProgressForTarget();
                currentProgress += player.researchPoints;
                player.researchPoints = 0;

                while (currentProgress >= player.getTechLevelForTarget() * 10) {
                    currentProgress -= player.getTechLevelForTarget() * 10;
                    player.incrementTechForTarget();
                }

                player.setProgressForTarget(currentProgress);
            }

            broadcastState(game);
        }
    }

    private void broadcastState(GameSession game) {
        String mapJson = asJsonMap(game);
        for (SocketIOClient socket : game.sockets) {
            if (socket != null) {
                socket.sendEvent("state", mapJson);
            }
        }
    }

    private void moveShipTowardDestination(MapObject ship, MapObject destination, double shipSpeed) {
        double dx = destination.x - ship.x;
        double dy = destination.y - ship.y;
        double distance = Math.hypot(dx, dy);
        if (distance == 0) {
            return;
        }

        ship.x += (dx / distance) * shipSpeed;
        ship.y += (dy / distance) * shipSpeed;
    }

    private double getDistanceBetween(double x0, double y0, double x1, double y1) {
        return Math.hypot(x0 - x1, y0 - y1);
    }

    private int getManufacturingTech(GameSession game, int player) {
        return game.map.playerData.get(player).manufacturing;
    }

    private int getWeaponsTech(GameSession game, int player) {
        return game.map.playerData.get(player).weapons;
    }

    private int getDefenseTech(GameSession game, int player) {
        return game.map.playerData.get(player).defense;
    }

    private void setupGame(GameMap map) {
        List<String> starNames = new ArrayList<>(List.of(
            "Ain", "Acamar", "Acrux", "Albireo", "Alcor", "Altais", "Betria", "Caph", "Chara", "Dabih",
            "Decrux", "Diphda", "Duhr", "Enif", "Errai", "Furud", "Gatria", "Giedi", "Hadar", "Heka",
            "Kajam", "Kastra", "Keid", "Kraz", "Kuma", "Maasym", "Maia", "Markab", "Gemini", "Cetus",
            "Corvus", "Naos", "Pherkad", "Polaris", "Pollux", "Rana", "Regor", "Rigel", "Sabik", "Zain"
        ));

        map.mapObjects.add(new MapObject("Orion", "star", 5, null, 300, 300, 10, 0, 0, 0, 4));

        for (int i = 0; i < 4; i++) {
            int xMin;
            int xMax;
            int yMin;
            int yMax;

            switch (i) {
                case 0 -> {
                    xMin = 10;
                    xMax = 500;
                    yMin = 300;
                    yMax = 600;
                }
                case 1 -> {
                    xMin = 500;
                    xMax = 1000;
                    yMin = 300;
                    yMax = 600;
                }
                case 2 -> {
                    xMin = 10;
                    xMax = 500;
                    yMin = 10;
                    yMax = 300;
                }
                default -> {
                    xMin = 500;
                    xMax = 1000;
                    yMin = 10;
                    yMax = 300;
                }
            }

            for (int j = 0; j < 9; j++) {
                map.mapObjects.add(starInOpenSpace(map, popRandomStarName(starNames), xMin, xMax, yMin, yMax, 0, 4));
            }

            map.mapObjects.add(starInOpenSpace(map, popRandomStarName(starNames), xMin, xMax, yMin, yMax, 1, i));
        }

        for (int i = 0; i < 5; i++) {
            PlayerData player = new PlayerData();
            player.id = Integer.toString(i);
            map.playerData.add(player);
        }
    }

    /** Keeps stars far enough apart to read and click; after many misses, settles for the roomiest spot tried. */
    private MapObject starInOpenSpace(GameMap map, String name, int xMin, int xMax, int yMin, int yMax,
                                      int development, int owner) {
        int bestX = 0;
        int bestY = 0;
        double bestDistance = -1;
        for (int attempt = 0; attempt < 500 && bestDistance < MIN_STAR_DISTANCE; attempt++) {
            int x = randomBetween(xMin, xMax);
            int y = randomBetween(yMin, yMax);
            double nearest = map.mapObjects.stream()
                .mapToDouble(other -> getDistanceBetween(x, y, other.x, other.y))
                .min().orElse(Double.MAX_VALUE);
            if (nearest > bestDistance) {
                bestX = x;
                bestY = y;
                bestDistance = nearest;
            }
        }
        return new MapObject(name, "star", 0, null, bestX, bestY, 10, development, development, development, owner);
    }

    private String popRandomStarName(List<String> starNames) {
        int index = random.nextInt(starNames.size());
        return starNames.remove(index);
    }

    private int randomBetween(int min, int max) {
        return random.nextInt(max - min + 1) + min;
    }

    private void dispatchOrder(String socketId, GameSession game, JsonNode order) {
        int seat = game.players.indexOf(socketId);
        if (seat < 0) {
            return;
        }

        JsonNode rootOrder = order.path("order").path(0);
        String type = rootOrder.path("type").asString("");

        switch (type) {
            case "increment" -> incrementStar(game, seat, rootOrder);
            case "shipOrder" -> transmitShipOrders(game, seat, rootOrder);
            case "researchTarget" -> {
                String tech = rootOrder.path("tech").asString("");
                if (RESEARCHABLE.contains(tech)) {
                    game.map.playerData.get(seat).researchTarget = tech;
                }
            }
            default -> {
                // Ignore unknown order types from stale clients.
            }
        }

        // Accepted or not, show the player where things stand instead of making them wait for the next turn.
        game.sockets.get(seat).sendEvent("state", asJsonMap(game));
    }

    private void transmitShipOrders(GameSession game, int seat, JsonNode rootOrder) {
        MapObject origin = findOwnedStar(game, seat, rootOrder.path("origin").asString(""));
        String destinationId = rootOrder.path("destination").isArray()
            ? rootOrder.path("destination").path(0).asString("")
            : rootOrder.path("destination").asString("");
        MapObject destination = findStar(game, destinationId);
        int numberOfShips = rootOrder.path("numberOfShips").asInt(0);

        if (origin == null || destination == null || numberOfShips < 1 || numberOfShips > origin.ships) {
            return;
        }

        origin.ships -= numberOfShips;
        // Position and owner come from the star, never from the client.
        game.map.mapObjects.add(new MapObject(
            "ship-" + ++shipsLaunched, "ship", numberOfShips, destination.id, origin.x, origin.y, 0, 0, 0, 0, seat
        ));
    }

    private void incrementStar(GameSession game, int seat, JsonNode rootOrder) {
        MapObject star = findOwnedStar(game, seat, rootOrder.path("id").asString(""));
        if (star == null) {
            return;
        }

        PlayerData player = game.map.playerData.get(seat);
        if ("1".equals(rootOrder.path("industry").asString(""))) {
            if (player.spend(star.industry)) {
                star.industry += 1;
            }
        } else if ("1".equals(rootOrder.path("science").asString(""))) {
            if (player.spend(star.science)) {
                star.science += 1;
            }
        } else if ("1".equals(rootOrder.path("economy").asString(""))) {
            if (player.spend(star.economy)) {
                star.economy += 1;
            }
        }
    }

    private MapObject findOwnedStar(GameSession game, int seat, String starId) {
        MapObject star = findStar(game, starId);
        return star != null && star.owner == seat ? star : null;
    }

    private MapObject findStar(GameSession game, String starId) {
        MapObject found = findMapObjectById(game.map, starId);
        return found != null && "star".equals(found.type) ? found : null;
    }

    private void shipCombat(GameSession game, MapObject defender, MapObject attacker) {
        double defenderShips = defender.ships;
        int defenderWeaponsTech = getWeaponsTech(game, defender.owner);
        int defenderDefenseTech = getDefenseTech(game, defender.owner);
        double attackerShips = attacker.ships;
        int attackerWeaponsTech = getWeaponsTech(game, attacker.owner);
        int attackerDefenseTech = getDefenseTech(game, attacker.owner);

        while (defenderShips > 0 && attackerShips > 0) {
            double defendingDamage = defenderShips * defenderWeaponsTech / attackerDefenseTech;
            attackerShips -= defendingDamage;
            if (attackerShips > 0) {
                double attackingDamage = attackerShips * attackerWeaponsTech / defenderDefenseTech;
                defenderShips -= attackingDamage;
            }
        }

        if (defenderShips > 0) {
            defender.ships = (int) Math.floor(defenderShips);
        } else {
            defender.ships = (int) Math.max(0, Math.floor(attackerShips));
            defender.owner = attacker.owner;
        }
    }

    private MapObject findMapObjectById(GameMap map, String id) {
        for (MapObject mapObject : map.mapObjects) {
            if (id.equals(mapObject.id)) {
                return mapObject;
            }
        }
        return null;
    }

    public record GameSummary(int id, String name, List<String> players, int seats, int online, boolean yours) {
    }

    public static class GameSession {
        public int id;
        public String state = "PAUSED";
        public int shipSpeed;
        public int gameSpeed;
        // Never serialized: a socket id is enough to send messages as that player.
        @JsonIgnore
        public final List<String> players = new ArrayList<>();
        @JsonIgnore
        public final List<String> playerKeys = new ArrayList<>();
        public final List<String> playerNames = new ArrayList<>();
        @JsonIgnore
        public final List<SocketIOClient> sockets = new ArrayList<>();
        public final GameMap map = new GameMap();
    }

    public static class GameMap {
        private final List<MapObject> mapObjects = new ArrayList<>();
        private final List<PlayerData> playerData = new ArrayList<>();

        public String gameName;

        // Refreshed each time the map is sent to a client.
        public int shipSpeed;
        public int turnMillis;
        public long nextTurnInMillis;

        @JsonProperty("MAP")
        public List<MapObject> getMAP() {
            return mapObjects;
        }

        @JsonProperty("PlayerData")
        public List<PlayerData> getPlayerData() {
            return playerData;
        }
    }

    public static class MapObject {
        public String id;
        public String type;
        public int ships;
        public String destination;
        public double x;
        public double y;
        public int resourceBase;
        public int science;
        public int industry;
        public int economy;
        public int owner;

        public MapObject(String id, String type, int ships, String destination, double x, double y,
                         int resourceBase, int science, int industry, int economy, int owner) {
            this.id = id;
            this.type = type;
            this.ships = ships;
            this.destination = destination;
            this.x = x;
            this.y = y;
            this.resourceBase = resourceBase;
            this.science = science;
            this.industry = industry;
            this.economy = economy;
            this.owner = owner;
        }
    }

    public static class PlayerData {
        public String id;
        public String name;
        public boolean connected;
        public int credits = 0;
        public int creditsPerTurn = 0;
        public int range = 1;
        public int weapons = 1;
        public int defense = 1;
        public int terraforming = 1;
        public int manufacturing = 1;
        public int scanning = 1;
        public int researchPoints = 0;
        public String researchTarget = "manufacturing";
        public int weaponsProgress = 0;
        public int defenseProgress = 0;
        public int manufacturingProgress = 0;

        private boolean spend(int cost) {
            if (credits < cost) {
                return false;
            }
            credits -= cost;
            return true;
        }

        private int getProgressForTarget() {
            return switch (researchTarget) {
                case "weapons" -> weaponsProgress;
                case "defense" -> defenseProgress;
                default -> manufacturingProgress;
            };
        }

        private void setProgressForTarget(int value) {
            switch (researchTarget) {
                case "weapons" -> weaponsProgress = value;
                case "defense" -> defenseProgress = value;
                default -> manufacturingProgress = value;
            }
        }

        private int getTechLevelForTarget() {
            return switch (researchTarget) {
                case "weapons" -> weapons;
                case "defense" -> defense;
                default -> manufacturing;
            };
        }

        private void incrementTechForTarget() {
            switch (researchTarget) {
                case "weapons" -> weapons += 1;
                case "defense" -> defense += 1;
                default -> manufacturing += 1;
            }
        }
    }
}

