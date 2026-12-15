FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY target/durableflow-server-0.1.0-SNAPSHOT-exec.jar app.jar
EXPOSE 8080 9090
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
