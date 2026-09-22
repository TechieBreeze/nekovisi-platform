"""账号管理路由 — OJ 配置 CRUD + 账号生成/推送/导出"""

import csv
import io
from datetime import datetime

import httpx
from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import StreamingResponse
from sqlalchemy.orm import Session

from app.database import get_db
from app.models.account import Account, AccountBatch, OjConfig
from app.schemas.account import (
    AccountBatchResponse,
    AccountResponse,
    GenerateRequest,
    OjConfigCreate,
    OjConfigResponse,
    OjConfigUpdate,
    PushRequest,
)
from app.services.account_generator import (
    generate_accounts_for_batch,
    get_unassigned_registrations,
)
from app.services.domjudge import push_single_account

router = APIRouter(tags=["accounts"])


# ==================== OJ 配置 CRUD ====================


@router.post("/oj-configs/", response_model=OjConfigResponse)
def create_oj_config(data: OjConfigCreate, db: Session = Depends(get_db)):
    """创建 OJ 配置"""
    config = OjConfig(
        name=data.name,
        base_url=data.base_url,
        username=data.username,
        password=data.password,
        oj_type=data.oj_type,
    )
    db.add(config)
    db.commit()
    db.refresh(config)
    return config


@router.get("/oj-configs/", response_model=list[OjConfigResponse])
def list_oj_configs(db: Session = Depends(get_db)):
    """列出所有 OJ 配置"""
    return db.query(OjConfig).order_by(OjConfig.created_at.desc()).all()


@router.get("/oj-configs/active")
def get_active_oj_config(db: Session = Depends(get_db)):
    """获取当前激活的 OJ 配置"""
    config = db.query(OjConfig).filter(OjConfig.is_active == True).first()  # noqa: E712
    if not config:
        return None
    return {
        "id": config.id,
        "name": config.name,
        "base_url": config.base_url,
        "username": config.username,
        "oj_type": config.oj_type,
        "is_active": config.is_active,
    }


@router.get("/oj-configs/{config_id}", response_model=OjConfigResponse)
def get_oj_config(config_id: int, db: Session = Depends(get_db)):
    """获取单个 OJ 配置"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    return config


@router.put("/oj-configs/{config_id}", response_model=OjConfigResponse)
def update_oj_config(
    config_id: int, data: OjConfigUpdate, db: Session = Depends(get_db)
):
    """更新 OJ 配置"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    update_data = data.model_dump(exclude_unset=True)
    for key, value in update_data.items():
        setattr(config, key, value)

    config.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(config)
    return config


@router.delete("/oj-configs/{config_id}")
def delete_oj_config(config_id: int, db: Session = Depends(get_db)):
    """删除 OJ 配置"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    db.delete(config)
    db.commit()
    return {"ok": True}


@router.post("/oj-configs/{config_id}/activate")
def activate_oj_config(config_id: int, db: Session = Depends(get_db)):
    """激活 OJ 配置（同时取消其他配置的激活状态）"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    # Deactivate all
    db.query(OjConfig).update({OjConfig.is_active: False})
    # Activate this one
    config.is_active = True
    db.commit()
    db.refresh(config)
    return {"ok": True, "id": config.id}


@router.post("/oj-configs/{config_id}/test")
def test_oj_connection(config_id: int, db: Session = Depends(get_db)):
    """测试 OJ 连接"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    try:
        with httpx.Client(timeout=10) as client:
            resp = client.get(
                f"{config.base_url}/api/info",
                auth=(config.username, config.password),
            )
            resp.raise_for_status()
            return {"ok": True, "data": resp.json()}
    except httpx.HTTPStatusError as e:
        return {"ok": False, "error": f"HTTP {e.response.status_code}: {e.response.text[:200]}"}
    except httpx.RequestError as e:
        return {"ok": False, "error": str(e)}


# ==================== 账号管理 ====================


@router.get("/accounts/batches", response_model=list[AccountBatchResponse])
def list_batches(form_id: int, db: Session = Depends(get_db)):
    """列出某报名表的所有批次"""
    batches = (
        db.query(AccountBatch)
        .filter(AccountBatch.form_id == form_id)
        .order_by(AccountBatch.created_at.desc())
        .all()
    )
    result = []
    for batch in batches:
        accounts = db.query(Account).filter(Account.batch_id == batch.id).all()
        result.append(
            AccountBatchResponse(
                id=batch.id,
                form_id=batch.form_id,
                prefix=batch.prefix,
                password_length=batch.password_length,
                created_at=batch.created_at,
                account_count=len(accounts),
                pushed_count=sum(1 for a in accounts if a.status == "pushed"),
                failed_count=sum(1 for a in accounts if a.status == "failed"),
            )
        )
    return result


@router.post("/accounts/generate", response_model=AccountBatchResponse)
def generate_accounts(data: GenerateRequest, db: Session = Depends(get_db)):
    """生成账号批次"""
    # 创建批次
    batch = AccountBatch(
        form_id=data.form_id,
        prefix=data.prefix,
        password_length=data.password_length,
    )
    db.add(batch)
    db.commit()
    db.refresh(batch)

    # 获取未分配的报名记录
    registrations = get_unassigned_registrations(db, data.form_id, batch.id)
    if not registrations:
        return AccountBatchResponse(
            id=batch.id,
            form_id=batch.form_id,
            prefix=batch.prefix,
            password_length=batch.password_length,
            created_at=batch.created_at,
            account_count=0,
            pushed_count=0,
            failed_count=0,
        )

    # 生成账号
    accounts = generate_accounts_for_batch(db, batch, registrations)

    return AccountBatchResponse(
        id=batch.id,
        form_id=batch.form_id,
        prefix=batch.prefix,
        password_length=batch.password_length,
        created_at=batch.created_at,
        account_count=len(accounts),
        pushed_count=0,
        failed_count=0,
    )


@router.get("/accounts/batch/{batch_id}")
def get_batch_detail(batch_id: int, db: Session = Depends(get_db)):
    """获取批次详情 + 账号列表"""
    batch = db.query(AccountBatch).filter(AccountBatch.id == batch_id).first()
    if not batch:
        raise HTTPException(status_code=404, detail="Batch not found")

    accounts = (
        db.query(Account)
        .filter(Account.batch_id == batch_id)
        .order_by(Account.id)
        .all()
    )

    return {
        "batch": AccountBatchResponse(
            id=batch.id,
            form_id=batch.form_id,
            prefix=batch.prefix,
            password_length=batch.password_length,
            created_at=batch.created_at,
            account_count=len(accounts),
            pushed_count=sum(1 for a in accounts if a.status == "pushed"),
            failed_count=sum(1 for a in accounts if a.status == "failed"),
        ),
        "accounts": [AccountResponse.model_validate(a) for a in accounts],
    }


@router.post("/accounts/batch/{batch_id}/push")
def push_batch(batch_id: int, data: PushRequest, db: Session = Depends(get_db)):
    """批量推送账号到 OJ"""
    batch = db.query(AccountBatch).filter(AccountBatch.id == batch_id).first()
    if not batch:
        raise HTTPException(status_code=404, detail="Batch not found")

    oj_config = db.query(OjConfig).filter(OjConfig.id == data.oj_config_id).first()
    if not oj_config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    # 只推送 pending 和 failed 状态的账号
    accounts = (
        db.query(Account)
        .filter(
            Account.batch_id == batch_id,
            Account.status.in_(["pending", "failed"]),
        )
        .order_by(Account.id)
        .all()
    )

    results = {"total": len(accounts), "pushed": 0, "failed": 0, "errors": []}

    for account in accounts:
        result = push_single_account(
            oj_config.base_url, oj_config.username, oj_config.password, account
        )

        if result["ok"]:
            account.status = "pushed"
            account.pushed_at = datetime.utcnow()
            account.push_error = None
            account.oj_config_id = oj_config.id
            results["pushed"] += 1
        else:
            account.status = "failed"
            account.push_error = result["error"]
            account.oj_config_id = oj_config.id
            results["failed"] += 1
            results["errors"].append(
                {"account_id": account.id, "username": account.username, "error": result["error"]}
            )
            # 401/403 中断推送
            if "HTTP 401" in result["error"] or "HTTP 403" in result["error"]:
                db.commit()
                raise HTTPException(
                    status_code=401,
                    detail=f"Authentication failed: {result['error']}. Pushed {results['pushed']} before failure.",
                )

        db.commit()

    return results


@router.post("/accounts/{account_id}/push")
def push_single(account_id: int, data: PushRequest, db: Session = Depends(get_db)):
    """单条推送/重试"""
    account = db.query(Account).filter(Account.id == account_id).first()
    if not account:
        raise HTTPException(status_code=404, detail="Account not found")

    oj_config = db.query(OjConfig).filter(OjConfig.id == data.oj_config_id).first()
    if not oj_config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    result = push_single_account(
        oj_config.base_url, oj_config.username, oj_config.password, account
    )

    if result["ok"]:
        account.status = "pushed"
        account.pushed_at = datetime.utcnow()
        account.push_error = None
        account.oj_config_id = oj_config.id
    else:
        account.status = "failed"
        account.push_error = result["error"]
        account.oj_config_id = oj_config.id

    db.commit()
    db.refresh(account)
    return {"ok": result["ok"], "account": AccountResponse.model_validate(account)}


@router.post("/accounts/{account_id}/abandon")
def abandon_account(account_id: int, db: Session = Depends(get_db)):
    """标记账号为废弃"""
    account = db.query(Account).filter(Account.id == account_id).first()
    if not account:
        raise HTTPException(status_code=404, detail="Account not found")

    account.status = "abandoned"
    account.updated_at = datetime.utcnow()
    db.commit()
    return {"ok": True}


@router.get("/accounts/batch/{batch_id}/export")
def export_batch_csv(batch_id: int, db: Session = Depends(get_db)):
    """导出批次账号为 CSV（含 UTF-8 BOM）"""
    batch = db.query(AccountBatch).filter(AccountBatch.id == batch_id).first()
    if not batch:
        raise HTTPException(status_code=404, detail="Batch not found")

    accounts = (
        db.query(Account)
        .filter(Account.batch_id == batch_id)
        .order_by(Account.id)
        .all()
    )

    def generate_csv():
        # UTF-8 BOM
        yield "\ufeff"
        output = io.StringIO()
        writer = csv.writer(output)
        writer.writerow(["username", "password", "display_name", "status"])
        yield output.getvalue()
        output.seek(0)
        output.truncate(0)

        for account in accounts:
            writer.writerow([
                account.username,
                account.password,
                account.display_name,
                account.status,
            ])
            yield output.getvalue()
            output.seek(0)
            output.truncate(0)

    return StreamingResponse(
        generate_csv(),
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": f"attachment; filename=accounts_batch_{batch_id}.csv"},
    )


# ==================== DOMjudge Proxy API ====================


@router.get("/oj-proxy/{config_id}/users")
def proxy_oj_users(config_id: int, db: Session = Depends(get_db)):
    """获取 DOMjudge 上的用户列表"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(f"{config.base_url}/api/users", auth=(config.username, config.password))
            resp.raise_for_status()
            return resp.json()
    except httpx.HTTPStatusError as e:
        raise HTTPException(status_code=e.response.status_code, detail=e.response.text[:300])
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))


@router.get("/oj-proxy/{config_id}/teams")
def proxy_oj_teams(config_id: int, db: Session = Depends(get_db)):
    """获取 DOMjudge 上的团队列表"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(f"{config.base_url}/api/teams", auth=(config.username, config.password))
            resp.raise_for_status()
            return resp.json()
    except httpx.HTTPStatusError as e:
        raise HTTPException(status_code=e.response.status_code, detail=e.response.text[:300])
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))


@router.delete("/oj-proxy/{config_id}/users/{user_id}")
def proxy_delete_user(config_id: int, user_id: str, db: Session = Depends(get_db)):
    """删除 DOMjudge 上的用户（通过 Web 界面，REST API 不支持）"""
    from app.services.domjudge_web import get_web_client

    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    # Need numeric userid — fetch user first to get it
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(
                f"{config.base_url}/api/users/{user_id}",
                auth=(config.username, config.password),
            )
            if resp.status_code != 200:
                raise HTTPException(status_code=404, detail="User not found on OJ")
            user_data = resp.json()
            userid = user_data.get("userid", user_id)
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))

    web_client = get_web_client(config_id, config.base_url, config.username, config.password)
    result = web_client.delete_user(userid)
    if not result["ok"]:
        raise HTTPException(status_code=500, detail=result.get("error", "Delete failed"))
    return {"ok": True}


@router.delete("/oj-proxy/{config_id}/teams/{team_id}")
def proxy_delete_team(config_id: int, team_id: str, db: Session = Depends(get_db)):
    """删除 DOMjudge 上的团队（通过 Web 界面，REST API 不支持）"""
    from app.services.domjudge_web import get_web_client

    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")

    # Need numeric teamid
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(
                f"{config.base_url}/api/teams/{team_id}",
                auth=(config.username, config.password),
            )
            if resp.status_code != 200:
                raise HTTPException(status_code=404, detail="Team not found on OJ")
            team_data = resp.json()
            teamid = team_data.get("teamid", team_id)
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))

    web_client = get_web_client(config_id, config.base_url, config.username, config.password)
    result = web_client.delete_team(teamid)
    if not result["ok"]:
        raise HTTPException(status_code=500, detail=result.get("error", "Delete failed"))
    return {"ok": True}


@router.post("/oj-proxy/{config_id}/users")
def proxy_create_user(config_id: int, payload: dict, db: Session = Depends(get_db)):
    """在 DOMjudge 上创建用户"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.post(f"{config.base_url}/api/users", data=payload, auth=(config.username, config.password))
            resp.raise_for_status()
            return resp.json()
    except httpx.HTTPStatusError as e:
        raise HTTPException(status_code=e.response.status_code, detail=e.response.text[:300])


@router.post("/oj-proxy/{config_id}/teams")
def proxy_create_team(config_id: int, payload: dict, db: Session = Depends(get_db)):
    """在 DOMjudge 上创建团队"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.post(f"{config.base_url}/api/teams", data=payload, auth=(config.username, config.password))
            resp.raise_for_status()
            return resp.json()
    except httpx.HTTPStatusError as e:
        raise HTTPException(status_code=e.response.status_code, detail=e.response.text[:300])


@router.get("/oj-proxy/{config_id}/contests")
def proxy_oj_contests(config_id: int, db: Session = Depends(get_db)):
    """获取 DOMjudge 上的比赛列表"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(f"{config.base_url}/api/contests", auth=(config.username, config.password))
            resp.raise_for_status()
            return resp.json()
    except httpx.HTTPStatusError as e:
        raise HTTPException(status_code=e.response.status_code, detail=e.response.text[:300])
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))


@router.get("/oj-proxy/{config_id}/categories")
def proxy_oj_categories(config_id: int, contest_id: str | None = None, db: Session = Depends(get_db)):
    """获取 DOMjudge 上的团队分组/分类"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            auth = (config.username, config.password)
            if contest_id:
                resp = client.get(f"{config.base_url}/api/contests/{contest_id}/groups", auth=auth)
                if resp.status_code == 200:
                    return resp.json()
            # Fallback: auto-detect
            contests_resp = client.get(f"{config.base_url}/api/contests", auth=auth)
            if contests_resp.status_code == 200:
                for contest in contests_resp.json():
                    cid = contest.get("id", "")
                    resp = client.get(f"{config.base_url}/api/contests/{cid}/groups", auth=auth)
                    if resp.status_code == 200:
                        return resp.json()
            raise HTTPException(status_code=404, detail="无法获取分组数据")
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))


@router.get("/oj-proxy/{config_id}/organizations")
def proxy_oj_organizations(config_id: int, contest_id: str | None = None, db: Session = Depends(get_db)):
    """获取 DOMjudge 上的机构列表"""
    config = db.query(OjConfig).filter(OjConfig.id == config_id).first()
    if not config:
        raise HTTPException(status_code=404, detail="OJ config not found")
    try:
        with httpx.Client(timeout=30) as client:
            auth = (config.username, config.password)
            if contest_id:
                resp = client.get(f"{config.base_url}/api/contests/{contest_id}/organizations", auth=auth)
                if resp.status_code == 200:
                    return resp.json()
            contests_resp = client.get(f"{config.base_url}/api/contests", auth=auth)
            if contests_resp.status_code == 200:
                for contest in contests_resp.json():
                    cid = contest.get("id", "")
                    resp = client.get(f"{config.base_url}/api/contests/{cid}/organizations", auth=auth)
                    if resp.status_code == 200:
                        return resp.json()
            raise HTTPException(status_code=404, detail="无法获取机构数据")
    except httpx.RequestError as e:
        raise HTTPException(status_code=502, detail=str(e))
