# Build context is the repository root: docker build -f services/core-service/Dockerfile .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY libs/events/pom.xml libs/events/pom.xml
COPY libs/events/src libs/events/src
COPY libs/outbox/pom.xml libs/outbox/pom.xml
COPY libs/outbox/src libs/outbox/src
# The gRPC stubs are generated from the .proto files while building (ADR-0014): the sources must be in the image.
COPY libs/contracts/pom.xml libs/contracts/pom.xml
COPY libs/contracts/src libs/contracts/src
# Maven reads every module the root pom lists, so the other service's pom must be present (its sources need not be).
COPY services/moderation-service/pom.xml services/moderation-service/pom.xml
COPY services/notification-service/pom.xml services/notification-service/pom.xml
COPY services/media-service/pom.xml services/media-service/pom.xml
COPY services/identity-service/pom.xml services/identity-service/pom.xml
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/core-service/pom.xml services/core-service/pom.xml
COPY services/core-service/src services/core-service/src
# maven.test.skip leaves the tests uncompiled, so none of the test dependencies (hundreds of MB, among them a 70 MB
# RocksDB) are downloaded for an image that does not contain them. The cache mount keeps ~/.m2 between builds, so
# changing source does not download the dependencies again either.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -pl services/core-service -am -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home instaklon
USER instaklon

COPY --from=build /build/services/core-service/target/core-service-*.jar app.jar

EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
