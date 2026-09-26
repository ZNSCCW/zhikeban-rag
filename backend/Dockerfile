# 后端骨架镜像（ENG-007 任务①）
# ★ 多阶段构建：builder 阶段做真正的 `mvn package`（这就是"能编译"的落点），
#   runtime 阶段只带 JRE + 产物 jar。
#   ★ 依赖联网拉 Maven 依赖（首次构建需要网络）。
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml ./
# 先只解析依赖，让这一层能被缓存（改源码不必重拉依赖）
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
# compose 的 healthcheck 用 curl 打 /api/health
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/*
COPY --from=builder /build/target/*.jar /app/app.jar
EXPOSE 8080
ENV TZ=Asia/Shanghai JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
