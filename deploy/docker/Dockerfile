# One image per module (ADR-0010). Build from the repository root after `mvn package`:
#   docker build -f deploy/docker/Dockerfile --build-arg MODULE=campaign-service -t marketing/campaign-service:local .
# scripts/build-images.sh builds all of them.
FROM eclipse-temurin:17-jre

ARG MODULE
RUN test -n "$MODULE" || (echo "--build-arg MODULE=<module> is required" && false)

RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --home-dir /tmp app
WORKDIR /app
COPY ${MODULE}/target/${MODULE}-*.jar /app/app.jar

USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC -Duser.home=/tmp"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
