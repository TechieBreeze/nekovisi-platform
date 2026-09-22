"""比赛账号生成服务 — 为报名选手生成带前缀的账号"""

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.contest import Contest, ContestAccount, SeatAssignment
from app.models.registration import Registration, RegistrationForm
from app.services.account_generator import generate_password


def get_max_account_index(db: Session, contest_id: int, prefix: str) -> int:
    """获取已有账号的最大序号（用于续接）。

    从 username 中解析序号，格式为 {prefix}{序号:03d}。
    """
    accounts = (
        db.query(ContestAccount.username)
        .filter(ContestAccount.contest_id == contest_id)
        .all()
    )
    max_index = 0
    prefix_len = len(prefix)
    for (username,) in accounts:
        if username.startswith(prefix):
            try:
                idx = int(username[prefix_len:])
                if idx > max_index:
                    max_index = idx
            except (ValueError, IndexError):
                continue
    return max_index


def get_ungenerated_registrations(db: Session, contest_id: int, form_id: int, account_type: str) -> list[Registration]:
    """获取未生成指定类型账号的报名选手（不依赖座位分配）。"""
    # 已生成该类型账号的 registration_id 集合
    generated_reg_ids_rows = (
        db.query(ContestAccount.registration_id)
        .filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.account_type == account_type,
            ContestAccount.registration_id.isnot(None),
        )
        .all()
    )
    generated_reg_ids = {r[0] for r in generated_reg_ids_rows}

    # 获取该报名表的所有报名记录
    registrations = (
        db.query(Registration)
        .filter(Registration.form_id == form_id)
        .order_by(Registration.id)
        .all()
    )

    return [r for r in registrations if r.id not in generated_reg_ids]


def extract_field(data: dict, form_fields: list, field_name: str) -> str:
    """从报名数据中按字段 key 或 label 提取值。

    form_fields 格式: [{"key": "name", "label": "姓名"}, ...]
    data 格式: {"name": "张三", ...}
    """
    for field in form_fields:
        if field.get("label") == field_name or field.get("key") == field_name:
            return str(data.get(field["key"], ""))
    return ""


def generate_contest_accounts(db: Session, contest_id: int) -> dict:
    """为比赛中已分配座位但未生成账号的选手生成两套账号。

    - 正赛账号：用户名 {prefix}{序号:03d}，密码随机生成
    - 热身赛账号：用户名 {prefix}w{序号:03d}，密码=用户名

    两套独立检测，已有正赛账号但没有热身赛的选手也会补生成热身赛账号。

    返回: {"generated_count": int, "errors": list[str]}
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return {"generated_count": 0, "errors": ["比赛不存在"]}

    # 获取报名表字段定义（用于提取学校和姓名）
    form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
    if not form:
        return {"generated_count": 0, "errors": ["关联的报名表不存在"]}

    form_fields = form.fields or []
    errors = []
    total_generated = 0

    # 预查询座位分配映射（registration_id → SeatAssignment）
    seat_assignments = (
        db.query(SeatAssignment)
        .filter(
            SeatAssignment.contest_id == contest_id,
            SeatAssignment.registration_id.isnot(None),
        )
        .all()
    )
    seat_map = {sa.registration_id: sa for sa in seat_assignments}

    # --- 生成正赛账号 ---
    contest_prefix = contest.prefix
    contest_max = get_max_account_index(db, contest_id, contest_prefix)
    ungenerated_contest = get_ungenerated_registrations(db, contest_id, contest.form_id, "contest")

    counter = contest_max + 1
    for registration in ungenerated_contest:
        display_name = _build_display_name(registration.data or {}, form_fields)
        username = f"{contest_prefix}{counter:03d}"

        # 关联座位分配（如果有）
        seat_assignment = seat_map.get(registration.id)

        acc = ContestAccount(
            contest_id=contest_id,
            registration_id=registration.id,
            seat_assignment_id=seat_assignment.id if seat_assignment else None,
            account_type="contest",
            username=username,
            password=generate_password(contest.password_length),
            display_name=display_name,
            push_status="pending",
        )
        db.add(acc)
        total_generated += 1
        counter += 1

    # --- 生成热身赛账号 ---
    warmup_prefix = f"{contest.prefix}-"
    warmup_max = get_max_account_index(db, contest_id, warmup_prefix)
    ungenerated_warmup = get_ungenerated_registrations(db, contest_id, contest.form_id, "warmup")

    counter = warmup_max + 1
    for registration in ungenerated_warmup:
        display_name = _build_display_name(registration.data or {}, form_fields)
        username = f"{warmup_prefix}{counter:03d}"

        seat_assignment = seat_map.get(registration.id)

        acc = ContestAccount(
            contest_id=contest_id,
            registration_id=registration.id,
            seat_assignment_id=seat_assignment.id if seat_assignment else None,
            account_type="warmup",
            username=username,
            password=username,
            display_name=display_name,
            push_status="pending",
        )
        db.add(acc)
        total_generated += 1
        counter += 1

    db.commit()
    return {"generated_count": total_generated, "errors": errors}


def _build_display_name(reg_data: dict, form_fields: list) -> str:
    """从报名数据构建 display_name。"""
    school = extract_field(reg_data, form_fields, "学校")
    name = extract_field(reg_data, form_fields, "姓名")

    if school and name:
        return f"{school}-{name}"
    elif name:
        return name
    elif school:
        return school
    else:
        values = list(reg_data.values())
        return str(values[0]) if values else ""
