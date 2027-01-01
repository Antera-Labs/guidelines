# ---- dependencias de Gradle ya descargadas: vacía por defecto
# El CI la sustituye por su caché (--build-context cache-gradle=<carpeta>) para no depender de Maven Central.
FROM scratch AS cache-gradle
WORKDIR /modules-2

# ---- compilación (Gradle + JDK 21)
FROM gradle:8.14.3-jdk21@sha256:21bd311ed01360c189b8870c6b6e988199ff10f72d445d02fb39d3cff9da91d7 AS compilacion
WORKDIR /app
# shared-core-security.jar (build compuesta ../shared/core-security): llega como contexto con nombre.
#   docker build --build-context shared-core-security=../shared/core-security core-api
# Compose (additional_contexts) y el CI (core-api/.build-contexts) lo pasan solos.
COPY --from=shared-core-security . /shared/core-security
COPY . .
RUN --mount=type=bind,from=cache-gradle,target=/cache-gradle \
    GRADLE_RO_DEP_CACHE=/cache-gradle ./gradlew bootJar --no-daemon -q

# ---- exporta las dependencias (solo el CI: --target dependencias --output <carpeta>)
FROM scratch AS dependencias
COPY --from=compilacion /home/gradle/.gradle/caches/modules-2 /modules-2

# ---- ejecución (JRE 21, usuario sin privilegios)
FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
# Parches de seguridad de Ubuntu publicados después de la imagen base (el release la escanea con Trivy).
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
# pebble (gestor de servicios de la imagen base de Ubuntu) no se usa y no es un paquete: apt no puede corregir sus CVE.
RUN rm -f /usr/bin/pebble && ! command -v pebble
RUN useradd --system --uid 10001 pjl && mkdir -p /var/pjl/expediente /var/pjl/registros && chown pjl /var/pjl/expediente /var/pjl/registros
WORKDIR /app
COPY --from=compilacion /app/build/libs/core-api.jar app.jar
ENV TZ=America/Guayaquil \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=America/Guayaquil" \
    PJL_EXPEDIENTE_DIR=/var/pjl/expediente
USER 10001
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=40s CMD wget -qO- http://localhost:8080/actuator/health/liveness >/dev/null 2>&1 || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
