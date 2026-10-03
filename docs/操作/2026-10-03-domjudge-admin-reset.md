# DJ admin 凭据重置（Round 9，2026-10-03）

## 背景

DOMjudge 容器 `dj-domserver` 从 persistent volume 启动后，**admin user 没自动创建**：
- `initial_admin_password.secret` 存在（密码 `Wz1bMs4jdN1E8iKC`）
- 但 `user` 表为空（admin 创建步骤被跳过）

直接用 `admin:Wz1bMs4jdN1E8iKC` 调 `/api/v4/` 任何端点都返回 **401 Unauthorized**。

## 排查路径

```bash
# 1. 看 DJ 容器 password 文件
sudo docker exec dj-domserver cat /opt/domjudge/domserver/etc/initial_admin_password.secret
# → Wz1bMs4jdN1E8iKC

# 2. 测试连接
curl -u "admin:Wz1bMs4jdN1E8iKC" "http://localhost:12345/api/v4/contests"
# → 401

# 3. 看 DJ 启动日志
sudo docker logs dj-domserver 2>&1 | grep -iE "admin|password"
# → "Initial admin password is Wz1bMs4jdN1E8iKC" (但 user 没创建)

# 4. 直接查 user 表
sudo docker exec dj-mariadb mariadb -uroot -pf6d6cbe607ffb56fb5e1461375a62f67 domjudge \
  -e "SELECT COUNT(*) FROM user;"
# → 0  (空表！)
```

## 修复步骤

### 1. 创建 admin user + 哈希密码

```bash
# 生成 Symfony 兼容的密码哈希（PHP 内置 hasher）
sudo docker exec dj-domserver bash -c \
  "cd /opt/domjudge/domserver && php bin/dj_console security:hash-password 'TestAdmin2026' 2>&1 | grep 'hash' | awk '{print \$3}'"
# → $2y$07$./AjS5VEol5ohwP8rFhzm.Ej.ka2wgS/tRsEoXFJOzHK2EhUpvDvi
```

### 2. SQL INSERT admin

```bash
sudo docker exec dj-mariadb mariadb -uroot -pf6d6cbe607ffb56fb5e1461375a62f67 domjudge \
  -e "INSERT INTO user (username, name, email, password, enabled) \
      VALUES ('admin', 'Admin', 'admin@example.com', \
              '\$2y\$07\$./AjS5VEol5ohwP8rFhzm.Ej.ka2wgS/tRsEoXFJOzHK2EhUpvDvi', 1);"
```

⚠️ **MariaDB 不用 `ON CONFLICT DO NOTHING`**，用 `INSERT IGNORE`。

### 3. 给 admin ROLE_ADMIN（鉴权通过）

如果不加角色，鉴权会从 401 变 **403 Access Denied by IsGranted("ROLE_ADMIN")**：

```bash
sudo docker exec dj-mariadb mariadb -uroot -pf6d6cbe607ffb56fb5e1461375a62f67 domjudge \
  -e "INSERT IGNORE INTO userrole (userid, roleid) VALUES (1, 1);"
```

roleid 对应：
- 1 = admin
- 2 = jury
- 3 = team
- 4 = balloon
- 5 = judgehost
- 6 = api_reader
- 7 = api_writer
- 8 = api_source_reader

### 4. 验证

```bash
# API 鉴权 + 角色 OK
curl -u "admin:TestAdmin2026" "http://localhost:12345/api/v4/contests"
# → [] (200 OK)

# Web UI 登录
open http://43.142.59.245:12345/login
# → 用 admin / TestAdmin2026 登录
```

## 当前凭据

| 项 | 值 |
|---|---|
| URL | `http://43.142.59.245:12345` 或 `http://localhost:12345` |
| username | `admin` |
| password | `TestAdmin2026` |
| role | ROLE_ADMIN |

## nekovisi-platform OJ config

后端 OJ config id=4 同步用了这套凭据：
- `name`: 本地DOMjudge
- `base_url`: http://172.18.0.1:12345（容器内 gateway）
- `username`: admin
- `password`: TestAdmin2026

测试连接返回 `{ok:true, version:"2023-06"}`。

## 长期修复建议

容器从 persistent volume 启动时，admin 创建步骤被跳过（可能是 DJ 8→9 升级时 migration 没跑或 schema 状态不一致）。下次重建容器时：

```bash
# 1. 删 volume 重启（清干净）
sudo docker compose down -v  # 如果用 compose
sudo docker volume rm domjudge-db domjudge-secrets  # 如果是 named volume

# 2. 重新启动 — 这次 initial admin 会自动创建
sudo docker compose up -d
```

或者用 DJ 自带 CLI 创建用户：

```bash
# 用 Symfony CLI 在容器内创建（需 user 表已存在 schema）
sudo docker exec dj-domserver bash -c \
  "cd /opt/domjudge/domserver && APP_ENV=prod php bin/console app:create-user admin admin@example.com 'TestAdmin2026'"
```

但需要 webapp 提供这个命令，目前 DJ 9.0 没暴露。
