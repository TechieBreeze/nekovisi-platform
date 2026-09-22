"""账号生成服务 — 安全随机用户名/密码生成"""

import secrets

from sqlalchemy.orm import Session

from app.models.account import Account, AccountBatch
from app.models.registration import Registration

# 安全字符集 — 排除易混淆字符 (0O1lI)
SAFE_LOWERCASE = "abcdefghjkmnpqrstuvwxyz"  # 去掉 i, l, o
SAFE_UPPERCASE = "ACDEFGHJKLMNPQRSTUVWXYZ"  # 去掉 B, I, O
SAFE_DIGITS = "23456789"  # 去掉 0, 1
SAFE_CHARSET = SAFE_LOWERCASE + SAFE_UPPERCASE + SAFE_DIGITS


def generate_password(length: int = 10) -> str:
    """生成安全随机密码，确保至少含 1 小写 + 1 大写 + 1 数字"""
    if length < 3:
        length = 3

    # 确保每类至少一个字符
    password_chars = [
        secrets.choice(SAFE_LOWERCASE),
        secrets.choice(SAFE_UPPERCASE),
        secrets.choice(SAFE_DIGITS),
    ]

    # 填充剩余长度
    for _ in range(length - 3):
        password_chars.append(secrets.choice(SAFE_CHARSET))

    # 安全 shuffle（Fisher-Yates）
    for i in range(len(password_chars) - 1, 0, -1):
        j = secrets.randbelow(i + 1)
        password_chars[i], password_chars[j] = password_chars[j], password_chars[i]

    return "".join(password_chars)


def generate_username(prefix: str, index: int, suffix_len: int = 3) -> str:
    """生成用户名: prefix + 序号 + 随机后缀"""
    suffix_charset = SAFE_LOWERCASE + SAFE_DIGITS
    suffix = "".join(secrets.choice(suffix_charset) for _ in range(suffix_len))
    return f"{prefix}{index:03d}{suffix}"


def get_unassigned_registrations(
    db: Session, form_id: int, batch_id: int
) -> list[Registration]:
    """获取未分配账号的报名记录（增量生成用）

    排除已在该 batch 中有非 abandoned 状态 account 的 registration。
    """
    # 已分配的 registration_id 集合
    assigned_ids = (
        db.query(Account.registration_id)
        .filter(
            Account.batch_id == batch_id,
            Account.status != "abandoned",
            Account.registration_id.isnot(None),
        )
        .all()
    )
    assigned_set = {r[0] for r in assigned_ids}

    # 查询该表单下所有报名记录
    registrations = (
        db.query(Registration)
        .filter(Registration.form_id == form_id)
        .order_by(Registration.id)
        .all()
    )

    return [r for r in registrations if r.id not in assigned_set]


def generate_accounts_for_batch(
    db: Session, batch: AccountBatch, registrations: list[Registration]
) -> list[Account]:
    """为每个 registration 生成 username + password，创建 Account 记录"""
    # 获取当前批次已有账号数量（用于序号续接）
    existing_count = (
        db.query(Account).filter(Account.batch_id == batch.id).count()
    )

    accounts = []
    for i, reg in enumerate(registrations, start=existing_count + 1):
        # 从 registration.data 提取第一个字段值作为 display_name
        display_name = ""
        if reg.data and isinstance(reg.data, dict):
            values = list(reg.data.values())
            if values:
                display_name = str(values[0])

        account = Account(
            batch_id=batch.id,
            registration_id=reg.id,
            username=generate_username(batch.prefix, i),
            password=generate_password(batch.password_length),
            display_name=display_name,
            status="pending",
        )
        db.add(account)
        accounts.append(account)

    db.commit()
    for acc in accounts:
        db.refresh(acc)

    return accounts
