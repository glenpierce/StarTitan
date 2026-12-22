const PLAYER_COLORS = ["#FE8EE9", "#8EB9FE", "#B4FE8E", "#FEE28E", "#FFFFFF"]; // pink, blue, green, yellow, neutral
const NEUTRAL = 4;
const TECHS = ["weapons", "defense", "manufacturing"];

const byId = (id) => document.getElementById(id);
const canvas = byId("domCanvas");
const context = canvas.getContext("2d");

const socket = io("http://" + window.location.hostname + ":9092");

let map;
let gameId;
let playerIndex;
let playerToken = null;

let selectedId = null;    // id of the selected star or fleet
let shipsToSend = null;   // null means every ship at the selected star
let targeting = false;    // waiting for the player to click a destination
let hoveredStar = null;
let nextTurnAt = 0;

// ---------------------------------------------------------------- images

function loadImage(source) {
    const image = new Image();
    image.onload = scheduleDraw;
    image.src = source;
    return image;
}

const backgroundImage = loadImage("/images/starfield.jpg");
const neutralStarImage = loadImage("/images/averstarwhite.png");

// ---------------------------------------------------------------- lobby

let shownGames = null; // the list as last drawn, to leave it alone while nothing changes

window.onload = async function() {
    try {
        const session = await fetchJson("/session/user");
        playerToken = session.token;
        byId("userName").textContent = session.user;
        byId("guestLinks").hidden = session.loggedIn;
        byId("logoutLink").hidden = !session.loggedIn;
    } catch {
        byId("lobbyMessage").textContent = "Can't reach the server. Please reload the page.";
    }
    showLobby();
};

async function fetchJson(url) {
    const response = await fetch(url);
    if (!response.ok) {
        throw new Error(url + " returned " + response.status);
    }
    return response.json();
}

function showLobby(message) {
    if (message) {
        byId("lobbyMessage").textContent = message;
    }
    byId("lobby").hidden = false;
    refreshGameList();
}

function hideLobby() {
    byId("lobby").hidden = true;
    byId("lobbyMessage").textContent = "";
}

async function refreshGameList() {
    let games;
    try {
        games = await fetchJson("/getGames");
    } catch {
        return; // Keep the last list; the next refresh may succeed.
    }
    if (JSON.stringify(games) === shownGames) {
        return;
    }
    shownGames = JSON.stringify(games);
    games.reverse().sort((a, b) => b.yours - a.yours); // your games first, then newest first
    byId("gameList").replaceChildren(...games.map(gameRow));
    if (games.length === 0) {
        byId("gameList").textContent = "No games yet. Create the first one.";
    }
}

function gameRow(game) {
    const row = document.createElement("div");
    row.className = "row gameRow";
    const text = document.createElement("div");
    const name = document.createElement("b");
    name.textContent = game.name;
    const details = document.createElement("div");
    details.className = "dim";
    details.textContent = game.players.length + "/" + game.seats + " players · " + game.players.join(", ")
        + (game.online === 0 ? " · paused, nobody online" : "");
    text.append(name, details);

    const button = document.createElement("button");
    const full = game.players.length >= game.seats && !game.yours;
    button.type = "button";
    button.textContent = game.yours ? "Rejoin" : full ? "Full" : "Join";
    button.disabled = full;
    button.setAttribute("aria-label", button.textContent + " " + game.name);
    button.addEventListener("click", () => {
        hideLobby();
        joinGame(game.id);
    });
    row.append(text, button);
    return row;
}

setInterval(() => {
    if (!byId("lobby").hidden && !document.hidden) {
        refreshGameList();
    }
}, 3000);

byId("createGame").addEventListener("submit", (event) => {
    event.preventDefault();
    hideLobby();
    socket.emit("createNewGame", {token: playerToken, name: event.target.elements.name.value});
});

byId("logout").addEventListener("click", async () => {
    await fetch("/logout", {method: "POST"});
    window.location = "/";
});

// ---------------------------------------------------------------- joining a game

function joinGame(id) {
    socket.emit("playerJoin", {selectedGameId: id, token: playerToken});
}

// A reconnect gets a new socket id, so rejoin or the server no longer knows this player.
socket.on("connect", function() {
    if (gameId != null) {
        joinGame(gameId);
    }
});

socket.on("playerAdded", function(joinedGameId, seat) {
    gameId = joinedGameId;
    playerIndex = seat;
    document.body.style.setProperty("--player", PLAYER_COLORS[seat]);
});

socket.on("joinRejected", function(reason) {
    gameId = null;
    map = null;
    clearSelection();
    byId("sidePanel").hidden = true;
    byId("mapControls").hidden = true;
    showLobby(reason);
});

socket.on("state", function(data) {
    map = JSON.parse(data);
    nextTurnAt = performance.now() + map.nextTurnInMillis;
    byId("gameName").textContent = map.gameName;
    byId("sidePanel").hidden = false;
    byId("mapControls").hidden = false;
    refresh();
});

// ---------------------------------------------------------------- game state helpers

const me = () => map.PlayerData[playerIndex];
const stars = () => map.MAP.filter((object) => object.type === "star");
const findObject = (id) => map.MAP.find((object) => object.id === id);
const myTotal = (field) => stars()
    .filter((star) => star.owner === playerIndex)
    .reduce((sum, star) => sum + star[field], 0);

function turnsBetween(from, to) {
    return Math.max(1, Math.ceil(Math.hypot(from.x - to.x, from.y - to.y) / map.shipSpeed));
}

function plural(count, noun) {
    return count + " " + noun + (count === 1 ? "" : "s");
}

function ownerName(owner) {
    if (owner === NEUTRAL) {
        return "Neutral";
    }
    if (owner === playerIndex) {
        return "Yours";
    }
    return map.PlayerData[owner].name ?? "Unclaimed player";
}

function shipsSelected(star) {
    return Math.min(shipsToSend ?? star.ships, star.ships);
}

function sendOrder(order) {
    socket.emit("playerAction", gameId, JSON.stringify({order: [order]}));
}

// ---------------------------------------------------------------- selection and orders

function select(object) {
    selectedId = object.id;
    shipsToSend = null;
    targeting = false;
    refresh();
}

function clearSelection() {
    selectedId = null;
    shipsToSend = null;
    targeting = false;
    refresh();
}

function onMapClick(point) {
    if (!map) {
        return;
    }
    const target = objectAt(point, targeting);
    if (!targeting) {
        target ? select(target) : clearSelection();
        return;
    }
    if (!target) {
        return; // A miss keeps waiting for a destination.
    }
    const origin = findObject(selectedId);
    if (target.id !== origin.id) {
        sendOrder({
            type: "shipOrder",
            origin: origin.id,
            destination: target.id,
            numberOfShips: shipsSelected(origin)
        });
        shipsToSend = null;
    }
    targeting = false;
    refresh();
}

document.querySelectorAll(".tech").forEach((button) => button.addEventListener("click", () =>
    sendOrder({type: "researchTarget", tech: button.dataset.tech})
));

document.querySelectorAll(".upgrade").forEach((button) => button.addEventListener("click", () =>
    sendOrder({type: "increment", id: selectedId, [button.dataset.field]: "1"})
));

byId("shipSlider").addEventListener("input", (event) => {
    const count = Number(event.target.value);
    shipsToSend = count === Number(event.target.max) ? null : count;
    refresh();
});

byId("sendShips").addEventListener("click", () => {
    targeting = !targeting;
    refresh();
});

// ---------------------------------------------------------------- side panel

function refresh() {
    if (map) {
        const selected = findObject(selectedId);
        if (!selected) {
            selectedId = null; // The fleet arrived.
        }
        if (!selected || selected.owner !== playerIndex || selected.type !== "star" || selected.ships < 1) {
            targeting = false;
        }
        drawEmpire();
        drawSelection(selected);
        drawPlayers();
    }
    canvas.classList.toggle("targeting", targeting);
    drawHint();
    scheduleDraw();
}

function drawEmpire() {
    byId("creditsValue").textContent = me().credits;
    byId("creditsPerTurn").textContent = "+" + myTotal("economy") + "/turn";
    byId("sciencePerTurn").textContent = "+" + myTotal("science") + "/turn";
    TECHS.forEach((tech) => {
        const button = document.querySelector(`.tech[data-tech=${tech}]`);
        const active = me().researchTarget === tech;
        button.classList.toggle("active", active);
        button.setAttribute("aria-pressed", active);
        button.querySelector(".level").textContent = (active ? "active · " : "") + me()[tech];
        const progress = button.querySelector("progress");
        progress.max = me()[tech] * 10;
        progress.value = me()[tech + "Progress"];
    });
}

function drawSelection(selected) {
    const star = selected?.type === "star" ? selected : null;
    const mine = star?.owner === playerIndex;
    byId("starLevels").hidden = !star;
    byId("fleetControls").hidden = !mine || star.ships < 1;

    if (!selected) {
        byId("selectionName").textContent = "Nothing selected";
        byId("selectionInfo").textContent = "Click a star or fleet on the map.";
        return;
    }
    if (!star) {
        const destination = findObject(selected.destination);
        byId("selectionName").textContent = "Fleet to " + destination.id;
        byId("selectionInfo").textContent = ownerName(selected.owner) + " · " + plural(selected.ships, "ship")
            + " · arrives in " + plural(turnsBetween(selected, destination), "turn");
        return;
    }

    byId("selectionName").textContent = star.id;
    byId("selectionInfo").textContent = ownerName(star.owner) + " · " + plural(star.ships, "ship")
        + (mine ? " (+" + star.industry * me().manufacturing + "/turn)" : "");
    document.querySelectorAll(".upgrade").forEach((button) => {
        const field = button.dataset.field;
        const level = star[field];
        const label = field[0].toUpperCase() + field.slice(1) + " " + level;
        // An upgrade costs as many credits as the current level.
        button.textContent = mine ? label + " → " + (level + 1) + " · " + (level ? plural(level, "credit") : "free") : label;
        button.disabled = !mine || me().credits < level;
    });
    if (mine && star.ships > 0) {
        const slider = byId("shipSlider");
        slider.max = star.ships;
        slider.value = shipsSelected(star);
        byId("sendShips").textContent = targeting ? "Cancel" : "Send " + plural(shipsSelected(star), "ship") + "…";
    }
}

function drawPlayers() {
    byId("players").replaceChildren(...map.PlayerData.slice(0, NEUTRAL).map((player, seat) => {
        const line = document.createElement("div");
        line.className = "row player" + (player.connected ? "" : " away");
        line.style.color = PLAYER_COLORS[seat];
        const name = document.createElement("span");
        name.textContent = player.name == null ? "Open seat"
            : player.name + (seat === playerIndex ? " (you)" : player.connected ? "" : " (away)");
        const count = document.createElement("span");
        count.textContent = plural(stars().filter((star) => star.owner === seat).length, "star");
        line.append(name, count);
        return line;
    }));
}

function drawHint() {
    const hint = byId("mapHint");
    hint.hidden = !targeting;
    if (targeting) {
        const origin = findObject(selectedId);
        hint.textContent = "Sending " + plural(shipsSelected(origin), "ship") + " from " + origin.id + ". "
            + (hoveredStar && hoveredStar.id !== origin.id
                ? hoveredStar.id + ": " + plural(turnsBetween(origin, hoveredStar), "turn")
                : "Click a destination, or press Esc to cancel.");
    }
}

setInterval(() => {
    if (!map) {
        return;
    }
    const left = Math.max(0, nextTurnAt - performance.now());
    byId("turnCountdown").textContent = socket.connected ? Math.ceil(left / 1000) + "s" : "reconnecting…";
    byId("turnProgress").value = 1 - left / map.turnMillis;
}, 200);

// ---------------------------------------------------------------- camera

// Map coordinates come from the server and never change; the camera decides where they land on screen.
const WORLD = {width: 1010, height: 610};
const EDGE = 60;      // screen pixels kept free around the map
const MAX_ZOOM = 6;   // relative to the whole map fitting the window
const NAMES_FROM_SCALE = 0.6; // zoomed out further than this, star names would overlap
const camera = {x: WORLD.width / 2, y: WORLD.height / 2, zoom: 1};
let view = {width: 0, height: 0};

function scale() {
    const fit = Math.min((view.width - 2 * EDGE) / WORLD.width, (view.height - 2 * EDGE) / WORLD.height);
    return Math.max(fit, 0.1) * camera.zoom;
}

function toScreen(point) {
    return {
        x: (point.x - camera.x) * scale() + view.width / 2,
        y: (point.y - camera.y) * scale() + view.height / 2
    };
}

function toWorld(point) {
    return {
        x: (point.x - view.width / 2) / scale() + camera.x,
        y: (point.y - view.height / 2) / scale() + camera.y
    };
}

function clampAxis(center, viewSize, worldSize) {
    const reach = (viewSize / 2 - EDGE) / scale();
    return reach * 2 >= worldSize ? worldSize / 2 : Math.min(Math.max(center, reach), worldSize - reach);
}

function moveCamera(x, y) {
    camera.x = clampAxis(x, view.width, WORLD.width);
    camera.y = clampAxis(y, view.height, WORLD.height);
    scheduleDraw();
}

function pan(dx, dy) {
    moveCamera(camera.x - dx / scale(), camera.y - dy / scale());
}

/** Zooms so that whatever is under the given screen point stays there. */
function zoomBy(factor, point = {x: view.width / 2, y: view.height / 2}) {
    const anchor = toWorld(point);
    camera.zoom = Math.min(Math.max(camera.zoom * factor, 1), MAX_ZOOM);
    moveCamera(
        anchor.x - (point.x - view.width / 2) / scale(),
        anchor.y - (point.y - view.height / 2) / scale()
    );
}

function showWholeMap() {
    camera.zoom = 1;
    moveCamera(WORLD.width / 2, WORLD.height / 2);
}

new ResizeObserver(() => {
    view = {width: canvas.clientWidth, height: canvas.clientHeight};
    canvas.width = Math.round(view.width * devicePixelRatio);
    canvas.height = Math.round(view.height * devicePixelRatio);
    moveCamera(camera.x, camera.y);
    draw(); // Resizing blanks the canvas, so do not wait for the next frame.
}).observe(canvas);

// ---------------------------------------------------------------- map input

const DRAG_THRESHOLD = 5;
const CLICK_RADIUS = 22;
const pointers = new Map(); // pointers currently pressed on the map
let pressedAt = null;
let dragged = false;

const eventPoint = (event) => ({x: event.offsetX, y: event.offsetY});
const distance = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);

function objectAt(point, starsOnly) {
    let closest = null;
    let closestDistance = CLICK_RADIUS;
    for (const object of map.MAP) {
        const away = distance(toScreen(object), point);
        // Stars win ties, so a fleet that just launched does not hide its star.
        if ((object.type === "star" ? away <= closestDistance : !starsOnly && away < closestDistance)) {
            closest = object;
            closestDistance = away;
        }
    }
    return closest;
}

canvas.addEventListener("pointerdown", (event) => {
    if (event.button !== 0) {
        return;
    }
    canvas.setPointerCapture(event.pointerId);
    pointers.set(event.pointerId, eventPoint(event));
    if (pointers.size === 1) {
        pressedAt = eventPoint(event);
        dragged = false;
    } else {
        dragged = true; // A pinch is never a click.
    }
});

canvas.addEventListener("pointermove", (event) => {
    if (!map) {
        return;
    }
    const point = eventPoint(event);
    const previous = pointers.get(event.pointerId);
    if (!previous) {
        hover(point);
        return;
    }

    if (pointers.size === 2) {
        const other = [...pointers].find(([id]) => id !== event.pointerId)[1];
        zoomBy(distance(point, other) / Math.max(distance(previous, other), 1), other);
    } else if (dragged || distance(point, pressedAt) > DRAG_THRESHOLD) {
        // The first step covers the distance held back by the threshold.
        const from = dragged ? previous : pressedAt;
        dragged = true;
        canvas.classList.add("dragging");
        pan(point.x - from.x, point.y - from.y);
    }
    pointers.set(event.pointerId, point);
});

function releasePointer(event) {
    if (!pointers.delete(event.pointerId) || pointers.size > 0) {
        return;
    }
    canvas.classList.remove("dragging");
    if (event.type === "pointerup" && !dragged) {
        onMapClick(eventPoint(event));
    }
}
canvas.addEventListener("pointerup", releasePointer);
canvas.addEventListener("pointercancel", releasePointer);

function hover(point) {
    const target = objectAt(point, targeting);
    canvas.classList.toggle("overStar", target != null);
    const star = target?.type === "star" ? target : null;
    if (star?.id !== hoveredStar?.id) {
        hoveredStar = star;
        drawHint();
        scheduleDraw();
    }
}

canvas.addEventListener("wheel", (event) => {
    event.preventDefault();
    if (!map) {
        return;
    }
    const pixels = event.deltaMode === WheelEvent.DOM_DELTA_LINE ? event.deltaY * 16 : event.deltaY;
    // Browsers report a trackpad pinch as ctrl + wheel, with much smaller steps.
    zoomBy(Math.exp(-pixels * (event.ctrlKey ? 0.01 : 0.002)), eventPoint(event));
}, {passive: false});

window.addEventListener("keydown", (event) => {
    if (!map || event.ctrlKey || event.metaKey || event.altKey) {
        return;
    }
    if (event.key === "Escape") {
        targeting ? targeting = false : clearSelection();
        refresh();
        return;
    }
    if (event.target instanceof HTMLInputElement) {
        return; // The ship slider uses the arrow keys itself.
    }
    const step = 80;
    const actions = {
        "+": () => zoomBy(1.4), "=": () => zoomBy(1.4), "-": () => zoomBy(1 / 1.4), "0": showWholeMap,
        ArrowLeft: () => pan(step, 0), ArrowRight: () => pan(-step, 0),
        ArrowUp: () => pan(0, step), ArrowDown: () => pan(0, -step)
    };
    if (actions[event.key]) {
        event.preventDefault();
        actions[event.key]();
    }
});

byId("zoomIn").addEventListener("click", () => zoomBy(1.4));
byId("zoomOut").addEventListener("click", () => zoomBy(1 / 1.4));
byId("zoomFit").addEventListener("click", showWholeMap);

// ---------------------------------------------------------------- drawing the map

let drawScheduled = false;

function scheduleDraw() {
    if (!drawScheduled) {
        drawScheduled = true;
        requestAnimationFrame(() => {
            drawScheduled = false;
            draw();
        });
    }
}

function draw() {
    context.setTransform(devicePixelRatio, 0, 0, devicePixelRatio, 0, 0);
    context.clearRect(0, 0, view.width, view.height);
    if (!map) {
        return;
    }
    drawBackground();
    context.textAlign = "center";
    context.font = "12px monospace";

    const fleets = map.MAP.filter((object) => object.type === "ship");
    fleets.forEach((fleet) => drawRoute(fleet, findObject(fleet.destination), fleet.owner, fleet.id === selectedId));
    if (targeting && hoveredStar && hoveredStar.id !== selectedId) {
        drawRoute(findObject(selectedId), hoveredStar, playerIndex, true);
    }
    stars().forEach(drawStar);
    fleets.forEach(drawFleet);
}

/** The starfield always covers the window, and moves less than the stars to give some depth. */
function drawBackground() {
    if (!backgroundImage.complete || !backgroundImage.naturalWidth) {
        return;
    }
    const cover = Math.max(view.width / backgroundImage.width, view.height / backgroundImage.height)
        * (1 + (camera.zoom - 1) * 0.1);
    const width = backgroundImage.width * cover;
    const height = backgroundImage.height * cover;
    context.drawImage(
        backgroundImage,
        (view.width - width) * camera.x / WORLD.width,
        (view.height - height) * camera.y / WORLD.height,
        width, height
    );
}

/** Symbols grow more slowly than the map, so zooming in spreads crowded stars apart. */
function symbolScale() {
    return Math.sqrt(camera.zoom);
}

function drawStar(star) {
    const {x, y} = toScreen(star);
    const radius = 8 * symbolScale();

    if (star.owner === NEUTRAL) {
        context.drawImage(neutralStarImage, x - radius * 2.25, y - radius * 1.5, radius * 4.5, radius * 3);
    } else {
        const gradient = context.createRadialGradient(x, y, radius / 4, x, y, radius);
        gradient.addColorStop(0, PLAYER_COLORS[star.owner]);
        gradient.addColorStop(1, "black");
        context.fillStyle = gradient;
        context.beginPath();
        context.arc(x, y, radius, 0, 2 * Math.PI);
        context.fill();
    }

    const highlighted = star.id === selectedId || star.id === hoveredStar?.id;
    if (highlighted) {
        context.strokeStyle = star.id === selectedId ? PLAYER_COLORS[playerIndex] : "#888888";
        context.lineWidth = 1;
        context.setLineDash([]);
        context.beginPath();
        context.arc(x, y, radius + 5, 0, 2 * Math.PI);
        context.stroke();
    }

    context.fillStyle = "#FFFFFF";
    if (scale() >= NAMES_FROM_SCALE || star.owner === playerIndex || highlighted) {
        context.fillText(star.id, x, y + radius + 13);
    }
    if (star.ships > 0) {
        context.fillText(star.ships, x, y + radius + 26);
    }
    if (star.owner !== NEUTRAL) {
        context.fillText(star.economy + " " + star.industry + " " + star.science, x, y - radius - 8);
    }
}

function drawRoute(from, to, owner, highlighted) {
    const start = toScreen(from);
    const end = toScreen(to);
    context.strokeStyle = PLAYER_COLORS[owner];
    context.lineWidth = highlighted ? 2 : 1;
    context.setLineDash(highlighted ? [] : [2, 4]);
    context.beginPath();
    context.moveTo(start.x, start.y);
    context.lineTo(end.x, end.y);
    context.stroke();
}

function drawFleet(fleet) {
    const {x, y} = toScreen(fleet);
    const destination = findObject(fleet.destination);
    const size = 6 * symbolScale();
    context.save();
    context.translate(x, y);
    context.rotate(Math.atan2(destination.y - fleet.y, destination.x - fleet.x));
    context.fillStyle = PLAYER_COLORS[fleet.owner];
    context.strokeStyle = fleet.id === selectedId ? "#FFFFFF" : "#000000";
    context.lineWidth = 1;
    context.setLineDash([]);
    context.beginPath();
    context.moveTo(size, 0);
    context.lineTo(-size, -size * 0.7);
    context.lineTo(-size, size * 0.7);
    context.closePath();
    context.fill();
    context.stroke();
    context.restore();
    context.fillStyle = "#FFFFFF";
    context.fillText(fleet.ships, x + size + 8, y - size);
}
