def run(params: dict) -> dict:
    name = params.get("name", "World")
    count = int(params.get("count", 3))
    lines = [f"你好, {name}! (第 {i+1} 次)" for i in range(count)]
    return {
        "success": True,
        "outputs": [
            {"type": "text", "content": "\n".join(lines)}
        ]
    }
