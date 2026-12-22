# StarTitan
Spring Boot strategy game server

StarTitan is now a Gradle-based Spring Boot application and the local runtime is Docker-first.

## Stack
- Spring Boot 4 on Java 25 (Web, Thymeleaf, JPA)
- Socket.IO server (`netty-socketio`) for realtime game events
- MySQL (via Docker Compose)

## Local Run (Docker)
```bash
docker compose up --build
```

Services:
- App: `http://localhost:3000`
- Socket.IO: `http://localhost:9092`
- MySQL: `localhost:3306`

## Local Stop
```bash
docker compose down
```

## Main Endpoints
- `GET /` - game page
- `GET /session/user` - creates/returns session username
- `GET /getGames` - active in-memory game IDs
- `POST /login` - JSON login endpoint
- `POST /createUser` - JSON create-user endpoint
- `GET /welcome` / `POST /welcome` - lobby page and create-game

## Gradle Commands
If you want to run builds outside Docker:
```bash
./gradlew test
./gradlew bootRun
./gradlew bootJar
```
