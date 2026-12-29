FROM eclipse-temurin:21-jre-alpine
RUN adduser -D -H -u 10001 mrparking \
    && mkdir -p /var/log/mr-parking /var/lib/mr-parking/images \
    && chown -R mrparking /var/log/mr-parking /var/lib/mr-parking
USER mrparking
WORKDIR /app
COPY parking-server/yudao-server/target/yudao-server.jar /app/server.jar
EXPOSE 48080
ENTRYPOINT ["java", "-jar", "/app/server.jar"]
