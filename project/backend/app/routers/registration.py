"""报名管理 API 路由 — 报名表 CRUD + 记录 CRUD + 模板管理 + 导入导出"""

import io
from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import StreamingResponse
from openpyxl import Workbook
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.database import get_db
from app.models.contest import Contest, ContestAccount, GroupRoomMapping, SeatAssignment
from app.models.registration import FieldTemplate, Registration, RegistrationForm
from app.schemas.registration import (
    BulkDeleteRequest,
    BulkImportRequest,
    BulkImportResponse,
    FieldDefSchema,
    FormCreate,
    FormResponse,
    FormUpdate,
    RegistrationCreate,
    RegistrationResponse,
    RegistrationUpdate,
    TemplateCreate,
    TemplateResponse,
)

router = APIRouter(prefix="/registrations", tags=["registrations"])


# ============ 级联清理工具 ============


def _cascade_cleanup_registrations(db: Session, form_id: int, registration_ids: list[int]) -> dict:
    """删除报名记录前，清理关联比赛中的座位分配和账号。

    返回影响摘要: {"contests_affected": int, "seats_cleared": int, "accounts_cleared": int}
    """
    if not registration_ids:
        return {"contests_affected": 0, "seats_cleared": 0, "accounts_cleared": 0}

    # 找到关联该 form 的所有比赛
    contests = db.query(Contest).filter(Contest.form_id == form_id).all()
    if not contests:
        return {"contests_affected": 0, "seats_cleared": 0, "accounts_cleared": 0}

    contest_ids = [c.id for c in contests]
    seats_cleared = 0
    accounts_cleared = 0

    # 清理 SeatAssignment（直接删除，因为报名人已不存在）
    seats_cleared = (
        db.query(SeatAssignment)
        .filter(
            SeatAssignment.contest_id.in_(contest_ids),
            SeatAssignment.registration_id.in_(registration_ids),
        )
        .delete(synchronize_session=False)
    )

    # 清理 ContestAccount（全部删除，推送时 diff 会从 DOMjudge 上清理对应 team/user）
    accounts_cleared = (
        db.query(ContestAccount)
        .filter(
            ContestAccount.contest_id.in_(contest_ids),
            ContestAccount.registration_id.in_(registration_ids),
        )
        .delete(synchronize_session=False)
    )

    return {
        "contests_affected": len(contests),
        "seats_cleared": seats_cleared,
        "accounts_cleared": accounts_cleared,
    }


def _cleanup_empty_group_mappings(db: Session, form_id: int):
    """清理不再有报名人的 GroupRoomMapping 条目。"""
    contests = db.query(Contest).filter(Contest.form_id == form_id).all()
    if not contests:
        return

    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        return

    source_groups = form.source_groups or {}
    # 当前有效的 group 名称集合
    active_groups = set(source_groups.values())
    if not active_groups:
        active_groups = {"__default__"}

    for contest in contests:
        # 删除不在 active_groups 中的 mapping
        db.query(GroupRoomMapping).filter(
            GroupRoomMapping.contest_id == contest.id,
            ~GroupRoomMapping.group_name.in_(active_groups),
        ).delete(synchronize_session=False)


# ============ 内置模板种子数据 ============

BUILTIN_TEMPLATES = [
    {
        "name": "ICPC 三人队伍",
        "fields": [
            {"key": "team_name", "label": "队名", "type": "text", "required": True},
            {"key": "member1_name", "label": "队员1姓名", "type": "text", "required": True},
            {"key": "member1_id", "label": "队员1学号", "type": "text", "required": True},
            {"key": "member1_school", "label": "队员1学校", "type": "text", "required": True},
            {"key": "member2_name", "label": "队员2姓名", "type": "text", "required": True},
            {"key": "member2_id", "label": "队员2学号", "type": "text", "required": True},
            {"key": "member2_school", "label": "队员2学校", "type": "text", "required": True},
            {"key": "member3_name", "label": "队员3姓名", "type": "text", "required": True},
            {"key": "member3_id", "label": "队员3学号", "type": "text", "required": True},
            {"key": "member3_school", "label": "队员3学校", "type": "text", "required": True},
        ],
    },
    {
        "name": "个人赛",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "student_id", "label": "学号", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": True},
            {"key": "grade", "label": "年级", "type": "number", "required": False},
            {"key": "contact", "label": "联系方式", "type": "text", "required": False},
        ],
    },
]


def seed_builtin_templates(db: Session):
    """确保内置模板存在"""
    existing = db.query(FieldTemplate).filter(FieldTemplate.is_builtin == True).count()  # noqa: E712
    if existing == 0:
        for tpl in BUILTIN_TEMPLATES:
            db.add(FieldTemplate(name=tpl["name"], fields=tpl["fields"], is_builtin=True))
        db.commit()


# ============ 辅助函数 ============


def _form_to_response(form: RegistrationForm, record_count: int, sources: list[str] | None = None, source_counts: dict | None = None) -> dict:
    return {
        "id": form.id,
        "name": form.name,
        "fields": form.fields,
        "source_groups": form.source_groups or {},
        "source_counts": source_counts or {},
        "created_at": form.created_at,
        "updated_at": form.updated_at,
        "record_count": record_count,
        "sources": sources or [],
    }


def _record_to_response(record: Registration) -> dict:
    return {
        "id": record.id,
        "form_id": record.form_id,
        "source": record.source or "",
        "data": record.data,
        "created_at": record.created_at,
        "updated_at": record.updated_at,
    }


def _validate_record_data(fields: list[dict], data: dict) -> list[str]:
    """验证记录数据是否符合字段定义"""
    errors = []
    for field in fields:
        key = field["key"]
        required = field.get("required", False)
        value = data.get(key)
        if required and (value is None or value == ""):
            errors.append(f"字段 '{field['label']}' 为必填项")
    return errors


# ============ 报名表 CRUD ============


@router.post("/forms", response_model=FormResponse, status_code=201)
def create_form(payload: FormCreate, db: Session = Depends(get_db)):
    """创建报名表"""
    keys = [f.key for f in payload.fields]
    if len(keys) != len(set(keys)):
        raise HTTPException(status_code=400, detail="字段 key 不能重复")
    form = RegistrationForm(
        name=payload.name,
        fields=[f.model_dump() for f in payload.fields],
    )
    db.add(form)
    db.commit()
    db.refresh(form)
    return _form_to_response(form, 0)


@router.get("/forms", response_model=list[FormResponse])
def list_forms(db: Session = Depends(get_db)):
    """列出所有报名表（含记录数和来源列表）"""
    forms = db.query(RegistrationForm).order_by(RegistrationForm.id.desc()).all()
    result = []
    for form in forms:
        count = (
            db.query(func.count(Registration.id))
            .filter(Registration.form_id == form.id)
            .scalar()
        )
        sources = (
            db.query(Registration.source)
            .filter(Registration.form_id == form.id, Registration.source != "")
            .distinct()
            .all()
        )
        source_list = [s[0] for s in sources]
        result.append(_form_to_response(form, count or 0, source_list))
    return result


@router.get("/forms/{form_id}", response_model=FormResponse)
def get_form(form_id: int, db: Session = Depends(get_db)):
    """获取单个报名表"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    count = (
        db.query(func.count(Registration.id))
        .filter(Registration.form_id == form.id)
        .scalar()
    )
    sources = (
        db.query(Registration.source)
        .filter(Registration.form_id == form.id, Registration.source != "")
        .distinct()
        .all()
    )
    source_list = [s[0] for s in sources]
    # 每个 source 的记录数
    source_count_rows = (
        db.query(Registration.source, func.count(Registration.id))
        .filter(Registration.form_id == form.id, Registration.source != "")
        .group_by(Registration.source)
        .all()
    )
    source_counts = {row[0]: row[1] for row in source_count_rows}
    return _form_to_response(form, count or 0, source_list, source_counts)


@router.put("/forms/{form_id}", response_model=FormResponse)
def update_form(form_id: int, payload: FormUpdate, db: Session = Depends(get_db)):
    """更新报名表"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    if payload.name is not None:
        form.name = payload.name
    if payload.fields is not None:
        keys = [f.key for f in payload.fields]
        if len(keys) != len(set(keys)):
            raise HTTPException(status_code=400, detail="字段 key 不能重复")
        form.fields = [f.model_dump() for f in payload.fields]
    form.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(form)
    count = (
        db.query(func.count(Registration.id))
        .filter(Registration.form_id == form.id)
        .scalar()
    )
    return _form_to_response(form, count or 0)


@router.delete("/forms/{form_id}", status_code=204)
def delete_form(form_id: int, db: Session = Depends(get_db)):
    """删除报名表（级联删除记录）"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    db.query(Registration).filter(Registration.form_id == form_id).delete()
    db.delete(form)
    db.commit()
    return None


# ============ 报名记录 CRUD ============


@router.get("/forms/{form_id}/records", response_model=list[RegistrationResponse])
def list_records(form_id: int, db: Session = Depends(get_db)):
    """获取报名表全部记录"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    records = (
        db.query(Registration)
        .filter(Registration.form_id == form_id)
        .order_by(Registration.id)
        .all()
    )
    return [_record_to_response(r) for r in records]


@router.post("/forms/{form_id}/records", response_model=RegistrationResponse, status_code=201)
def create_record(form_id: int, payload: RegistrationCreate, db: Session = Depends(get_db)):
    """新增单条记录"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    errors = _validate_record_data(form.fields, payload.data)
    if errors:
        raise HTTPException(status_code=400, detail="; ".join(errors))
    record = Registration(form_id=form_id, data=payload.data, source=payload.source or "")
    db.add(record)
    db.commit()
    db.refresh(record)
    return _record_to_response(record)


@router.patch("/forms/{form_id}/records/{record_id}", response_model=RegistrationResponse)
def update_record(form_id: int, record_id: int, payload: RegistrationUpdate, db: Session = Depends(get_db)):
    """更新单条记录（行内编辑，合并传入字段）"""
    record = (
        db.query(Registration)
        .filter(Registration.form_id == form_id, Registration.id == record_id)
        .first()
    )
    if not record:
        raise HTTPException(status_code=404, detail="记录不存在")
    merged = {**record.data, **payload.data}
    record.data = merged
    record.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(record)
    return _record_to_response(record)


@router.delete("/forms/{form_id}/records")
def delete_records(form_id: int, payload: BulkDeleteRequest, db: Session = Depends(get_db)):
    """批量删除记录，并级联清理关联比赛数据。"""
    # 级联清理
    cleanup = _cascade_cleanup_registrations(db, form_id, payload.ids)

    deleted = db.query(Registration).filter(
        Registration.form_id == form_id, Registration.id.in_(payload.ids)
    ).delete(synchronize_session=False)
    db.commit()
    return {"deleted_records": deleted, **cleanup}


@router.delete("/forms/{form_id}/source/{source}")
def delete_by_source(form_id: int, source: str, db: Session = Depends(get_db)):
    """删除指定来源的所有记录，并级联清理关联比赛数据。"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")

    # 获取将被删除的 registration ids
    reg_ids = [
        r[0] for r in db.query(Registration.id).filter(
            Registration.form_id == form_id, Registration.source == source
        ).all()
    ]

    # 级联清理比赛关联数据
    cleanup = _cascade_cleanup_registrations(db, form_id, reg_ids)

    # 删除报名记录
    db.query(Registration).filter(
        Registration.form_id == form_id, Registration.source == source
    ).delete(synchronize_session=False)

    # 清理 source_groups 中的条目
    if form.source_groups and source in form.source_groups:
        new_groups = {k: v for k, v in form.source_groups.items() if k != source}
        form.source_groups = new_groups

    # 清理空的 GroupRoomMapping
    _cleanup_empty_group_mappings(db, form_id)

    db.commit()
    return {
        "deleted_records": len(reg_ids),
        **cleanup,
    }


@router.put("/forms/{form_id}/source-group")
def set_source_group(form_id: int, payload: dict, db: Session = Depends(get_db)):
    """设置来源的组别 — payload: {"source": "XX大学", "group": "本科组"}"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    source = payload.get("source", "")
    group = payload.get("group", "")
    if not source:
        raise HTTPException(status_code=400, detail="source 不能为空")
    groups = dict(form.source_groups or {})
    old_group = groups.get(source)
    if group:
        groups[source] = group
    else:
        groups.pop(source, None)
    form.source_groups = groups
    form.updated_at = datetime.utcnow()

    # 清理不再有效的 GroupRoomMapping
    _cleanup_empty_group_mappings(db, form_id)

    db.commit()
    db.refresh(form)
    count = db.query(func.count(Registration.id)).filter(Registration.form_id == form.id).scalar()
    sources = [s[0] for s in db.query(Registration.source).filter(
        Registration.form_id == form.id, Registration.source != ""
    ).distinct().all()]
    return _form_to_response(form, count or 0, sources)


@router.post("/forms/{form_id}/import", response_model=BulkImportResponse)
def import_records(form_id: int, payload: BulkImportRequest, db: Session = Depends(get_db)):
    """按来源导入记录 — 同一来源重新导入时替换旧数据，并级联清理关联比赛数据。"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")

    # 删除该来源的旧数据（含级联清理）
    old_reg_ids = [
        r[0] for r in db.query(Registration.id).filter(
            Registration.form_id == form_id, Registration.source == payload.source
        ).all()
    ]
    old_count = len(old_reg_ids)
    if old_count > 0:
        _cascade_cleanup_registrations(db, form_id, old_reg_ids)
        db.query(Registration).filter(
            Registration.form_id == form_id, Registration.source == payload.source
        ).delete(synchronize_session=False)

    # 插入新数据
    success_count = 0
    error_count = 0
    errors = []
    for idx, record_data in enumerate(payload.records, start=1):
        validation_errors = _validate_record_data(form.fields, record_data)
        if validation_errors:
            error_count += 1
            errors.append({"row": idx, "message": "; ".join(validation_errors)})
        else:
            db.add(Registration(form_id=form_id, source=payload.source, data=record_data))
            success_count += 1
    db.commit()
    return BulkImportResponse(
        success_count=success_count,
        error_count=error_count,
        replaced=old_count > 0,
        old_count=old_count,
        errors=errors,
    )


@router.get("/forms/{form_id}/export")
def export_records(form_id: int, source: str | None = None, db: Session = Depends(get_db)):
    """导出报名表记录为 Excel，可选按来源筛选"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    query = db.query(Registration).filter(Registration.form_id == form_id)
    if source:
        query = query.filter(Registration.source == source)
    records = query.order_by(Registration.id).all()
    wb = Workbook()
    ws = wb.active
    ws.title = (source or form.name)[:31]
    headers = [f["label"] for f in form.fields]
    ws.append(headers)
    for record in records:
        row = [str(record.data.get(f["key"], "")) for f in form.fields]
        ws.append(row)
    output = io.BytesIO()
    wb.save(output)
    output.seek(0)
    filename = f"{source or form.name}.xlsx"
    from urllib.parse import quote
    encoded_filename = quote(filename)
    return StreamingResponse(
        output,
        media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded_filename}"},
    )


@router.get("/forms/{form_id}/records/by-source/{source}", response_model=list[RegistrationResponse])
def list_records_by_source(form_id: int, source: str, db: Session = Depends(get_db)):
    """获取指定来源的记录"""
    form = db.query(RegistrationForm).filter(RegistrationForm.id == form_id).first()
    if not form:
        raise HTTPException(status_code=404, detail="报名表不存在")
    records = (
        db.query(Registration)
        .filter(Registration.form_id == form_id, Registration.source == source)
        .order_by(Registration.id)
        .all()
    )
    return [_record_to_response(r) for r in records]


# ============ 模板 CRUD ============


@router.get("/templates", response_model=list[TemplateResponse])
def list_templates(db: Session = Depends(get_db)):
    """列出所有模板"""
    seed_builtin_templates(db)
    templates = db.query(FieldTemplate).order_by(FieldTemplate.is_builtin.desc(), FieldTemplate.id).all()
    return [
        {
            "id": t.id,
            "name": t.name,
            "fields": t.fields,
            "is_builtin": t.is_builtin,
            "created_at": t.created_at,
        }
        for t in templates
    ]


@router.post("/templates", response_model=TemplateResponse, status_code=201)
def create_template(payload: TemplateCreate, db: Session = Depends(get_db)):
    """保存新模板"""
    template = FieldTemplate(
        name=payload.name,
        fields=[f.model_dump() for f in payload.fields],
        is_builtin=False,
    )
    db.add(template)
    db.commit()
    db.refresh(template)
    return {
        "id": template.id,
        "name": template.name,
        "fields": template.fields,
        "is_builtin": template.is_builtin,
        "created_at": template.created_at,
    }


@router.put("/templates/{template_id}", response_model=TemplateResponse)
def update_template(template_id: int, payload: TemplateCreate, db: Session = Depends(get_db)):
    """更新模板"""
    template = db.query(FieldTemplate).filter(FieldTemplate.id == template_id).first()
    if not template:
        raise HTTPException(status_code=404, detail="模板不存在")
    template.name = payload.name
    template.fields = [f.model_dump() for f in payload.fields]
    db.commit()
    db.refresh(template)
    return {
        "id": template.id,
        "name": template.name,
        "fields": template.fields,
        "is_builtin": template.is_builtin,
        "created_at": template.created_at,
    }


@router.delete("/templates/{template_id}", status_code=204)
def delete_template(template_id: int, db: Session = Depends(get_db)):
    """删除模板"""
    template = db.query(FieldTemplate).filter(FieldTemplate.id == template_id).first()
    if not template:
        raise HTTPException(status_code=404, detail="模板不存在")
    db.delete(template)
    db.commit()
    return None
