FROM eclipse-temurin:25-jdk-jammy AS build
WORKDIR /src
ADD https://repo.maven.apache.org/maven2/org/scala-sbt/sbt-launch/1.10.7/sbt-launch-1.10.7.jar /tmp/sbt.jar
COPY project project
COPY build.sbt .
COPY app app
COPY conf conf
RUN --mount=type=cache,target=/root/.cache/coursier --mount=type=cache,target=/root/.sbt java -Dsbt.override.build.repos=true -Dsbt.repository.config=project/repositories -jar /tmp/sbt.jar stage

FROM eclipse-temurin:25-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /srv
COPY --from=build /src/target/universal/stage/ ./
RUN chmod 0555 /srv/bin/scala-backend-platform
COPY --chmod=755 scripts/start.sh /srv/start.sh
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError"
EXPOSE 9000
HEALTHCHECK --interval=15s --timeout=4s --start-period=45s CMD curl -fsS http://localhost:9000/health || exit 1
ENTRYPOINT ["/srv/start.sh"]
