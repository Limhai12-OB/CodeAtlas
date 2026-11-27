# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY codeatlas-analysis-engine codeatlas-analysis-engine
COPY codeatlas-app codeatlas-app
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package \
 && cp codeatlas-app/target/codeatlas-app-*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN groupadd --system codeatlas && useradd --system --gid codeatlas --home-dir /app codeatlas \
 && mkdir -p /var/lib/codeatlas && chown codeatlas:codeatlas /var/lib/codeatlas
WORKDIR /app
COPY --from=build /app.jar app.jar
USER codeatlas
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
