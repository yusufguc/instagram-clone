FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# maven.test.skip leaves the tests uncompiled, so none of the test dependencies (hundreds of MB, among them a 70 MB
# RocksDB) are downloaded for an image that does not contain them. The cache mount keeps ~/.m2 between builds, so
# changing source does not download the dependencies again either.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home instaklon
USER instaklon

COPY --from=build /build/target/instagram-clone-*.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
