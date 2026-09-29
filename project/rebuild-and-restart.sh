#!/usr/bin/env bash
# rebuild-and-restart.sh — 统一重新构建后端+前端并重启容器
#
# 用法：./rebuild-and-restart.sh
#
# 流程：
# 1. 前端 build (dist)
# 2. 后端 build (jar)
# 3. 把 jar + dist 拷贝到容器
# 4. 重启容器
#
# 比完整 `docker build` 快很多（multistage build 要重装前端依赖，
# 这个流程只重 build 一次）

set -e

PROJECT_DIR=~/projects/nekovisi-platform/project
echo "=== 1. 前端 build ==="
cd "$PROJECT_DIR/frontend-vue"
npm run build 2>&1 | tail -3

echo "=== 2. 后端 build ==="
cd "$PROJECT_DIR/backend"
mvn -q clean package -DskipTests 2>&1 | tail -3
JAR="$PROJECT_DIR/backend/target/contesthelper-backend-0.1.0.jar"
[ ! -f "$JAR" ] && { echo "❌ jar 不存在"; exit 1; }

echo "=== 3. 复制 jar 到镜像层 ==="
cd "$PROJECT_DIR"
cp "$JAR" "$PROJECT_DIR/backend.jar"
sudo docker cp "$PROJECT_DIR/backend.jar" nekovisi-backend:/app/backend.jar

echo "=== 4. 复制 dist 到镜像层 ==="
# 注意：完整 docker build 会重 build，这里只覆盖 docker cp 用的目录
sudo docker cp "$PROJECT_DIR/frontend-vue/dist/." nekovisi-backend:/app/frontend/dist/ 2>&1 | tail -3

echo "=== 5. 重启容器 ==="
cd "$PROJECT_DIR"
sudo docker compose restart backend

echo "=== 6. 等待启动完成 ==="
sleep 25
HTTP=$(curl -s -o /dev/null -w "%{http_code}" http://127.0.0.1:8800/api/me)
echo "后端状态: $HTTP"

if [ "$HTTP" = "401" ]; then
    echo "✅ 部署成功"
    echo "前端 dist 时间戳："
    sudo docker exec nekovisi-backend stat -c '%Y' /app/frontend/dist/index.html | xargs -I{} date -d @{}
else
    echo "❌ 启动失败"
    sudo docker logs nekovisi-backend --tail 20
    exit 1
fi