FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY target/durableflow-chaos-0.1.0-SNAPSHOT.jar chaos.jar
ENTRYPOINT ["java", "-cp", "/app/chaos.jar", "io.durableflow.chaos.worker.ChaosWorkerApp"]
