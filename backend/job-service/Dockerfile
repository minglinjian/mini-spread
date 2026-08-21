# ============================================================
# 定时任务服务 — 多阶段构建
# 阶段1: Maven 编译打包
# 阶段2: JRE 运行
# ============================================================

FROM maven:3.9-eclipse-temurin-8 AS build
WORKDIR /app
COPY settings.xml /root/.m2/settings.xml
COPY pom.xml .
# 公共 jar（scripts/sync-common.sh 生成 lib/）：构建容器仓库全新，
# 看不到宿主机 ~/.m2，先把 lib 内 jar+pom 装入构建容器本地仓库
COPY lib ./lib
RUN mvn -q install:install-file -Dfile=lib/minispread-common-1.0.0.jar \
    -DpomFile=lib/minispread-common-1.0.0.pom
RUN mvn dependency:go-offline -B -q
COPY src ./src
RUN mvn package -DskipTests -B -q

FROM eclipse-temurin:8-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
