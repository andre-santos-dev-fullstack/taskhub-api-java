# Notification Service: imagem em dois estágios. Contexto de build: raiz do repositório
# (docker build -f notification-service/Dockerfile .), porque o módulo herda do pom pai.
#
# 1. build: compila com o Maven Wrapper e extrai o jar em camadas.
# 2. runtime: só a JRE, usuário sem privilégios, camadas da que menos muda para a que mais muda.
#
# Os testes não rodam aqui: os de integração precisam de Docker (Testcontainers). Eles rodam antes,
# com scripts/mvn.sh verify.

FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace

# Dependências primeiro: esta camada só é refeita quando algum pom.xml muda. O Maven lê todos os
# módulos do reactor, então todos os poms entram; os módulos do próprio projeto ficam fora do
# go-offline, porque ainda não foram compilados.
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY contracts/pom.xml contracts/
COPY observability/pom.xml observability/
COPY catalog-service/pom.xml catalog-service/
COPY order-service/pom.xml order-service/
COPY notification-service/pom.xml notification-service/
COPY api-gateway/pom.xml api-gateway/
RUN chmod +x mvnw \
    && ./mvnw -B -q -pl notification-service -am dependency:go-offline -DexcludeGroupIds=com.microcommerce

COPY contracts/src contracts/src
COPY observability/src observability/src
COPY notification-service/src notification-service/src
RUN ./mvnw -B -q -pl notification-service -am package -DskipTests \
    && java -Djarmode=tools -jar notification-service/target/notification-service-*.jar \
        extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S microcommerce && adduser -S microcommerce -G microcommerce

COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER microcommerce
ENV SERVER_PORT=8080
EXPOSE 8080

# Readiness, e não só liveness: "healthy" só quando as dependências essenciais respondem.
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
    CMD wget -qO- http://localhost:8080/actuator/health/readiness || exit 1

# MaxRAMPercentage: a JVM dimensiona o heap pelo limite de memória do container, não pelo do host.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
