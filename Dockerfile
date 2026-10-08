FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

# Dependencies first so editing source doesn't re-download them.
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline

COPY src src
RUN ./mvnw -B -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --no-create-home instaklon
USER instaklon

COPY --from=build /build/target/instagram-clone-*.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
