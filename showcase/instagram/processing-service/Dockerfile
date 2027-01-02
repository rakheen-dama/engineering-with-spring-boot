# processing-service's image: the boot jar on a JRE, with ffmpeg. Not built with Paketo (bootBuildImage): no Paketo run
# image has ffmpeg, and photos and videos are made with it, as a process.
#   ./gradlew -p showcase :instagram:processing-service:bootJar && docker compose build processing-service
# Everything but the jar (ffmpeg's checks need no service): docker build --target media -t halfstop-media .
#
# Debian, not Ubuntu: Debian's ordinary security archive has ffmpeg's fixes; on Ubuntu they need Ubuntu Pro.
FROM eclipse-temurin:25-jre-noble AS jre

FROM debian:trixie-slim AS media
ENV JAVA_HOME=/opt/java/openjdk PATH=/opt/java/openjdk/bin:/usr/local/bin:/usr/bin:/bin LANG=C.UTF-8
COPY --from=jre /opt/java/openjdk /opt/java/openjdk
# The slim image has no useradd. The last line prints the versions into the build log, and fails the build if a tool the service runs is missing.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg \
 && rm -rf /var/lib/apt/lists/* \
 && echo 'processing:x:1001:' >> /etc/group \
 && echo 'processing:x:1001:1001::/work:/usr/sbin/nologin' >> /etc/passwd \
 && mkdir -p /work && chown processing:processing /work \
 && ffmpeg -version && ffprobe -version | head -1 && prlimit --version && choom --version && java -version
USER processing
WORKDIR /app

FROM media
COPY build/libs/processing-service.jar app.jar
EXPOSE 31104 31154
# gRPC's Netty loads a library of its own.
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/app.jar"]
