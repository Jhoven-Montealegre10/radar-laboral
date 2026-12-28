FROM node:24-alpine AS build
WORKDIR /build
COPY . ./
RUN apk add --no-cache openjdk21-jdk maven \
    && npm --prefix frontend ci \
    && npm --prefix frontend test \
    && npm --prefix frontend run build \
    && mvn -B -ntp package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -g 10001 radar && adduser -D -u 10001 -G radar radar
WORKDIR /app
COPY --from=build --chown=10001:10001 --chmod=0444 /build/target/radar-laboral-1.0.0.jar ./radar-laboral.jar
USER 10001:10001
EXPOSE 3000
ENTRYPOINT ["java", "-jar", "/app/radar-laboral.jar"]
