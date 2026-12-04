# Build context is the repository root: docker build -f services/notification-service/Dockerfile .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY libs/events/pom.xml libs/events/pom.xml
COPY libs/events/src libs/events/src
COPY libs/outbox/pom.xml libs/outbox/pom.xml
COPY libs/outbox/src libs/outbox/src
COPY libs/contracts/pom.xml libs/contracts/pom.xml
# Maven reads every module the root pom lists, so the other services' poms must be present (their sources need not be).
COPY services/core-service/pom.xml services/core-service/pom.xml
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/moderation-service/pom.xml services/moderation-service/pom.xml
COPY services/notification-service/pom.xml services/notification-service/pom.xml
COPY services/media-service/pom.xml services/media-service/pom.xml
COPY services/identity-service/pom.xml services/identity-service/pom.xml
COPY services/notification-service/src services/notification-service/src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -pl services/notification-service -am -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home notification
USER notification

COPY --from=build /build/services/notification-service/target/instaklon-notification-service-*.jar app.jar

EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]
