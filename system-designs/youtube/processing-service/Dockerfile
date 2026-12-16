# processing-service's image: the boot jar on a JRE, with ffmpeg. Not built with Paketo (bootBuildImage): no Paketo
# run image has ffmpeg, and transcoding runs it as a process.
#   ./gradlew -p system-designs/youtube :processing-service:bootJar && docker compose build processing-service
# Both sources are trusted: the Docker Official eclipse-temurin image, and ffmpeg from Ubuntu's signed archive.
FROM eclipse-temurin:25-jre-noble

RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 1001 --create-home processing \
 && mkdir -p /tmp/processing && chown processing /tmp/processing

USER processing
WORKDIR /app
COPY build/libs/processing-service.jar app.jar
EXPOSE 8802
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
