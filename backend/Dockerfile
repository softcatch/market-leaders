FROM eclipse-temurin:21.0.13.1_2-jdk-alpine-3.24@sha256:c07bb82e004a166b5d3d63b84ad70e2e822f228505e2e0c0b8dfdc2890d22f13 AS build
WORKDIR /build
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src/main src/main
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21.0.13.1_2-jre-alpine-3.24@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
# 기본 이미지가 다시 만들어지기 전에 나온 OS 보안 수정을 받는다.
RUN apk upgrade --no-cache
COPY --from=build /build/build/libs/market-leaders.jar /app/market-leaders.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/market-leaders.jar"]
