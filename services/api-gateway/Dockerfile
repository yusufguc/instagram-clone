# Build context is the repository root: docker build -f services/api-gateway/Dockerfile .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

# The gateway has its own parent pom (Boot 4.0.9, ADR-0009) and no sibling modules, so it builds on its own.
COPY .mvn .mvn
COPY mvnw ./
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/api-gateway/src services/api-gateway/src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -f services/api-gateway/pom.xml -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home gateway
USER gateway

COPY --from=build /build/services/api-gateway/target/instaklon-api-gateway-*.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
