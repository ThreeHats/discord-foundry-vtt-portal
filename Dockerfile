FROM eclipse-temurin:21-jre-alpine

# The bot writes only temporary files, thus it does not run as root.
RUN addgroup -S -g 1001 portal && adduser -S -u 1001 -G portal portal

WORKDIR /app

COPY --chown=1001:1001 target/quarkus-app/lib/ /app/lib/
COPY --chown=1001:1001 target/quarkus-app/*.jar /app/
COPY --chown=1001:1001 target/quarkus-app/app/ /app/app/
COPY --chown=1001:1001 target/quarkus-app/quarkus/ /app/quarkus/

USER 1001

EXPOSE 8090

# The heap is half of the container memory. The default quarter is too small for a large
# scene image or a large scene list from the relay.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=50 -Dquarkus.http.host=0.0.0.0 -Djava.util.logging.manager=org.jboss.logmanager.LogManager"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/quarkus-run.jar"]
