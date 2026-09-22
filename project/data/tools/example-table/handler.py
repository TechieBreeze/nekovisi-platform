def run(params: dict) -> dict:
    rows = int(params.get("rows", 5))
    table_rows = [[f"item-{i+1}", str((i + 1) * 10), "active"] for i in range(rows)]
    return {
        "success": True,
        "outputs": [
            {"type": "text", "content": f"已生成 {rows} 行示例数据"},
            {
                "type": "table",
                "columns": ["名称", "数量", "状态"],
                "rows": table_rows,
            },
        ],
    }
