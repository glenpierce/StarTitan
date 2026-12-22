FROM gradle:9.9.4-jdk25 AS build
WORKDIR /workspace
COPY . .
RUN gradle --no-daemon clean bootJar

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /workspace/build/libs/*.jar /app/startitan.jar
COPY --from=build /workspace/public /app/public
EXPOSE 3000 9092
ENTRYPOINT ["java", "-jar", "/app/startitan.jar"]

