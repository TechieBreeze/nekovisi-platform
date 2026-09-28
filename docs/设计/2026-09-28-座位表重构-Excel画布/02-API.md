# 座位表重构 API 详细规范

## 新增端点

### 1. POST `/api/rooms/{roomId}/seats/grid` — 矩形批量建座位

**用途**：用户在画布上框选一块矩形区域 → 后端为该矩形内每个 (x,y) 创建座位。

**请求体**：
```json
{"x1": 1, "y1": 1, "x2": 5, "y2": 3}
```

**行为**：
- 计算所有整数坐标点 (x, y)，x∈[x1,x2], y∈[y1,y2]
- 跳过已存在的坐标（不报错，幂等）
- 返回新建的座位列表 + 跳过的坐标

**响应 200**：
```json
{
  "created": [{"id": 1, "room_id": 2, "x": 1, "y": 1, "seat_no": null}, ...],
  "skipped": [{"x": 2, "y": 2}, ...]
}
```

**错误**：
- 400: x1>x2 或 y1>y2 或 x>9999 或 y>9999
- 404: roomId 不存在

---

### 2. POST `/api/rooms/{roomId}/seats/single` — 单点创建

**请求体**：`{"x": 3, "y": 5}`

**响应 200**：`{"seat": {"id": 8, "room_id": 2, "x": 3, "y": 5, "seat_no": null}}`

**错误**：409 坐标已存在；400/404 同上。

---

### 3. PATCH `/api/seats/{seatId}` — 单座位更新

**请求体**（未提供字段不变）：
```json
{"x": 4, "y": 4, "seat_no": 7}
{"seat_no": null}
```

**错误**：409 新坐标/编号被同房间其他座位占用。

---

### 4. DELETE `/api/seats/{seatId}` — 删除单座位

**错误**：409 有活跃比赛引用（响应含 `contest_ids` 和 `count`）。

---

### 5. POST `/api/rooms/{roomId}/seats/clear` — 清空房间座位

**错误**：409 有活跃分配引用（响应含 `active_count`）。

---

### 6. POST `/api/seats/assign-number-range` — 拖拽编号

**请求体**：
```json
{
  "room_id": 2,
  "x1": 1, "y1": 1,
  "x2": 5, "y2": 3,
  "direction": "row-major",
  "start_no": 1,
  "asc": true
}
```

**行为**：
- 计算矩形覆盖的坐标
- `row-major`：先行后列，y=1 全部坐标排完再 y=2
- `col-major`：先列后行，x=1 全部坐标排完再 x=2
- 从 start_no 起按 asc 顺序编号
- **只对未编号座位设值**，跳过已编号

**响应 200**：
```json
{
  "assigned": [{"id": 1, "x": 1, "y": 1, "seat_no": 1}, ...],
  "skipped": [{"id": 3, "x": 3, "y": 1, "reason": "already_numbered"}]
}
```

**错误**：
- 400 矩形反向/越界
- 409 编号冲突（响应含冲突详情）

---

### 7. POST `/api/seats/clear-number` — 批量清编号

**请求体**：`{"seat_ids": [1, 2, 3]}`

**响应 200**：`{"cleared": 3}`

---

## 修改端点

### `GET /api/rooms/{roomId}` 响应

```json
{
  "id": 2, "name": "机房1", "seat_count": 18,
  "seats": [
    {"id": 1, "x": 1, "y": 1, "seat_no": 5},
    {"id": 2, "x": 2, "y": 1, "seat_no": null}
  ]
}
```

`label` 字段保留 DB 列但从响应移除。`sortOrder` 字段同样从响应移除。如需展示 A1/B2 这种 label，前端按 `col_letter(x) + y` 渲染。

### `POST /api/contests/{id}/assign-seats` 行为

保留原行为。算法 stub：
- 现：seats.findByRoomIdOrderBySortOrder
- 改：seats.findByRoomIdOrderByYAscXAsc
- 参数 `?algorithm=sequential`（默认）/ 预留 `interleaved|chessboard`（本期仅透传不实现）