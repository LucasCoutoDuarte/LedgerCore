# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# "sh mvnw" dispensa o bit de execução, que se perde em checkouts feitos no Windows.
RUN sh mvnw -B -q dependency:go-offline
COPY src/main/ src/main/
# Os testes precisam de um Docker daemon (Testcontainers) e rodam no CI, antes desta etapa.
RUN sh mvnw -B -q package -Dmaven.test.skip=true \
    && java -Djarmode=tools -jar target/ledgercore.jar extract --layers --destination target/extracted

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S ledger && adduser -S ledger -G ledger
COPY --from=build /workspace/target/extracted/dependencies/ ./
COPY --from=build /workspace/target/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/target/extracted/application/ ./
USER ledger
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "ledgercore.jar"]
