# ---------- Stage 1: 构建前端（Vue 版 frontend-vue） ----------
FROM node:22-alpine AS frontend-build
WORKDIR /build

COPY frontend-vue/package.json frontend-vue/package-lock.json ./
RUN npm ci --registry=https://registry.npmmirror.com --no-audit --no-fund

COPY frontend-vue ./
RUN npm run build

# ---------- Stage 2: 构建 Java 后端 ----------
FROM maven:3.9-eclipse-temurin-21 AS backend-build
WORKDIR /build

COPY backend/pom.xml ./
RUN mvn -q dependency:go-offline || true

COPY backend/src ./src
RUN mvn -q package -DskipTests

# ---------- Stage 3: 运行时 ----------
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

ENV CONTESTHELPER_DATA_DIR=/app/data \
    CONTESTHELPER_IS_DEV=0 \
    DB_HOST=db \
    DB_PORT=5432 \
    DB_NAME=contesthelper \
    DB_USER=contesthelper \
    DB_PASSWORD=contesthelper

# 拷贝后端 jar
COPY --from=backend-build /build/target/contesthelper-backend-0.1.0.jar /app/backend.jar

# 前端 dist（multi-stage build 注入）
COPY --from=frontend-build /build/dist /app/frontend/dist

EXPOSE 8800

CMD ["java", "-jar", "/app/backend.jar"]
