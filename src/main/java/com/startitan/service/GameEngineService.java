package com.startitan.service;

import com.corundumstudio.socketio.SocketIOClient;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Holds all in-memory games. Socket.IO messages, HTTP requests and the game loop arrive on different
 * threads, so every public method that touches game state is synchronized.
 */
@Service
public class GameEngineService {

    private final List<GameSession> games = new CopyOnWriteArrayList<>();
    private final Random random = new Random();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private volatile Integer newestGameId;

    public synchronized GameSession createNewGame() {
        GameSession game = new GameSession();
        game.id = generateRandomId();
        newestGameId = game.id;
        setupGame(game.map);
        game.shipSpeed = 20;
        game.gameSpeed = 1000;
        game.state = "STARTED";
        games.add(game);
        return game;
    }

    public List<Integer> getGameIds() {
        return games.stream().map(game -> game.id).toList();
    }

    /** Serialized here, under the lock, so callers never read a game while it is changing. */
    public synchronized String gamesAsJson() {
        try {
            return objectMapper.writeValueAsString(games);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize games", e);
        }
    }

    public synchronized void addNewPlayer(SocketIOClient socket, Integer gameId, String userName) {
        GameSession game = getGameById(gameId);
        if (game == null) {
            return;
        }

        int existingNameIndex = game.playerNames.indexOf(userName);
        if (existingNameIndex > -1) {
            game.players.set(existingNameIndex, socket.getSessionId().toString());
            game.sockets.set(existingNameIndex, socket);
            game.map.playerData.get(existingNameIndex).id = socket.getSessionId().toString();
        } else {
            int index = game.players.size();
            game.players.add(socket.getSessionId().toString());
            game.sockets.add(socket);
            game.playerNames.add(userName);
            game.map.playerData.get(index).id = socket.getSessionId().toString();
        }

        // Resumes a game that was paused because everyone had left.
        game.state = "STARTED";

        socket.sendEvent("playerAdded", game.id);
    }

    public synchronized void removePlayer(String socketId) {
        for (GameSession game : games) {
            for (int i = 0; i < game.players.size(); i++) {
                if (socketId.equals(game.players.get(i))) {
                    game.players.set(i, null);
                    game.sockets.set(i, null);
                    if (game.players.stream().noneMatch(Objects::nonNull)) {
                        game.state = "PAUSED";
                    }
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
        } catch (JsonProcessingException ignored) {
            // Ignore malformed client packets.
        }
    }

    public synchronized String asJsonMap(GameSession game) {
        try {
            return objectMapper.writeValueAsString(game.map);
        } catch (JsonProcessingException e) {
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

    @Scheduled(fixedDelay = 10_000)
    public synchronized void gameLoop() {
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

            String mapJson = asJsonMap(game);
            for (SocketIOClient socket : game.sockets) {
                if (socket != null) {
                    socket.sendEvent("state", mapJson);
                }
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
                map.mapObjects.add(new MapObject(
                    popRandomStarName(starNames), "star", 0, null,
                    randomBetween(xMin, xMax), randomBetween(yMin, yMax),
                    10, 0, 0, 0, 4
                ));
            }

            map.mapObjects.add(new MapObject(
                popRandomStarName(starNames), "star", 0, null,
                randomBetween(xMin, xMax), randomBetween(yMin, yMax),
                10, 1, 1, 1, i
            ));
        }

        map.mapObjects.add(new MapObject("Orion", "star", 5, null, 300, 300, 10, 0, 0, 0, 4));

        for (int i = 0; i < 5; i++) {
            PlayerData player = new PlayerData();
            player.id = Integer.toString(i);
            map.playerData.add(player);
        }
    }

    private String popRandomStarName(List<String> starNames) {
        int index = random.nextInt(starNames.size());
        return starNames.remove(index);
    }

    private int randomBetween(int min, int max) {
        return random.nextInt(max - min + 1) + min;
    }

    private void dispatchOrder(String socketId, GameSession game, JsonNode order) {
        JsonNode rootOrder = order.path("order").path(0);
        String type = rootOrder.path("type").asText();

        switch (type) {
            case "increment" -> {
                if ("1".equals(rootOrder.path("industry").asText())) {
                    incrementIndustry(game, rootOrder.path("id").asText());
                } else if ("1".equals(rootOrder.path("science").asText())) {
                    incrementScience(game, rootOrder.path("id").asText());
                } else if ("1".equals(rootOrder.path("economy").asText())) {
                    incrementEconomy(game, rootOrder.path("id").asText());
                }
            }
            case "shipOrder" -> {
                transmitShipOrders(game, rootOrder);
                sendStateTo(socketId, game);
            }
            case "researchTarget" -> {
                PlayerData player = game.getPlayerById(socketId);
                if (player != null) {
                    player.researchTarget = rootOrder.path("tech").asText("manufacturing");
                }
            }
            default -> {
                // Ignore unknown order types from stale clients.
            }
        }
    }

    private void sendStateTo(String socketId, GameSession game) {
        int index = game.players.indexOf(socketId);
        if (index > -1) {
            game.sockets.get(index).sendEvent("state", asJsonMap(game));
        }
    }

    private void transmitShipOrders(GameSession game, JsonNode rootOrder) {
        String origin = rootOrder.path("origin").asText();
        int numberOfShips = rootOrder.path("numberOfShips").asInt();

        for (MapObject mapObject : game.map.mapObjects) {
            if ("star".equals(mapObject.type) && origin.equals(mapObject.id)) {
                mapObject.ships -= numberOfShips;
                break;
            }
        }

        String destination = rootOrder.path("destination").isArray()
            ? rootOrder.path("destination").path(0).asText()
            : rootOrder.path("destination").asText();

        game.map.mapObjects.add(new MapObject(
            "ship", "ship", numberOfShips, destination,
            rootOrder.path("x").asDouble(), rootOrder.path("y").asDouble(),
            0, 0, 0, 0, rootOrder.path("owner").asInt()
        ));
    }

    private void incrementIndustry(GameSession game, String starId) {
        for (MapObject mapObject : game.map.mapObjects) {
            if (starId.equals(mapObject.id)) {
                int owner = mapObject.owner;
                if (owner < game.map.playerData.size() && game.map.playerData.get(owner).credits >= mapObject.industry) {
                    game.map.playerData.get(owner).credits -= mapObject.industry;
                    mapObject.industry += 1;
                }
                break;
            }
        }
    }

    private void incrementScience(GameSession game, String starId) {
        for (MapObject mapObject : game.map.mapObjects) {
            if (starId.equals(mapObject.id)) {
                int owner = mapObject.owner;
                if (owner < game.map.playerData.size() && game.map.playerData.get(owner).credits >= mapObject.science) {
                    game.map.playerData.get(owner).credits -= mapObject.science;
                    mapObject.science += 1;
                }
                break;
            }
        }
    }

    private void incrementEconomy(GameSession game, String starId) {
        for (MapObject mapObject : game.map.mapObjects) {
            if (starId.equals(mapObject.id)) {
                int owner = mapObject.owner;
                if (owner < game.map.playerData.size() && game.map.playerData.get(owner).credits >= mapObject.economy) {
                    game.map.playerData.get(owner).credits -= mapObject.economy;
                    mapObject.economy += 1;
                }
                break;
            }
        }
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

    public static class GameSession {
        public int id;
        public String state = "PAUSED";
        public int shipSpeed;
        public int gameSpeed;
        public final List<String> players = new ArrayList<>();
        public final List<String> playerNames = new ArrayList<>();
        @JsonIgnore
        public final List<SocketIOClient> sockets = new ArrayList<>();
        public final GameMap map = new GameMap();

        public PlayerData getPlayerById(String socketId) {
            for (PlayerData player : map.playerData) {
                if (socketId.equals(player.id)) {
                    return player;
                }
                if (socketId.length() > 2 && socketId.substring(2).equals(player.id)) {
                    return player;
                }
            }
            return null;
        }
    }

    public static class GameMap {
        private final List<MapObject> mapObjects = new ArrayList<>();
        private final List<PlayerData> playerData = new ArrayList<>();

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

