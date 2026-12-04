# Build context is the repository root: docker build -f services/media-service/Dockerfile .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY libs/events/pom.xml libs/events/pom.xml
COPY libs/events/src libs/events/src
COPY libs/outbox/pom.xml libs/outbox/pom.xml
COPY libs/outbox/src libs/outbox/src
# The .proto is compiled here, into the classes media-service and its callers share.
COPY libs/contracts/pom.xml libs/contracts/pom.xml
COPY libs/contracts/src libs/contracts/src
# Maven reads every module the root pom lists, so the other services' poms must be present (their sources need not be).
COPY services/core-service/pom.xml services/core-service/pom.xml
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/moderation-service/pom.xml services/moderation-service/pom.xml
COPY services/notification-service/pom.xml services/notification-service/pom.xml
COPY services/media-service/pom.xml services/media-service/pom.xml
COPY services/identity-service/pom.xml services/identity-service/pom.xml
COPY services/media-service/src services/media-service/src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -pl services/media-service -am -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home media
USER media

COPY --from=build /build/services/media-service/target/instaklon-media-service-*.jar app.jar

EXPOSE 8085 9085
ENTRYPOINT ["java", "-jar", "app.jar"]
