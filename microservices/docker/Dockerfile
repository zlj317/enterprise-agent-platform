# 通用 Java 微服务镜像：按服务参数只构建目标模块及其依赖。
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build
ARG SERVICE
# 镜像构建先安装共享契约，再构建目标微服务及 reactor 内依赖，不依赖宿主机 Maven 仓库。
COPY platform-common ./platform-common
COPY microservices ./microservices
RUN test -n "$SERVICE" \
    && mvn -B -f platform-common/pom.xml -DskipTests install \
    && mvn -B -f microservices/pom.xml -pl "$SERVICE" -am -DskipTests package

FROM eclipse-temurin:17-jre
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
WORKDIR /app
RUN useradd --create-home --uid 10001 appuser \
    && mkdir -p /app/data/uploads \
    && chown -R appuser:appuser /app
ARG SERVICE
COPY --from=build /build/microservices/${SERVICE}/target/${SERVICE}-1.0.0.jar app.jar
USER appuser
ENTRYPOINT ["java", "-jar", "app.jar"]
