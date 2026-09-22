"""比赛打印表导出服务 — Excel 和 PDF 格式，按机房分组"""

import os
from io import BytesIO

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, Side
from sqlalchemy.orm import Session

from app.config import get_data_dir
from app.models.contest import (
    Contest,
    ContestAccount,
    Room,
    Seat,
    SeatAssignment,
)
from app.models.registration import Registration, RegistrationForm


# ==================== Helper ====================


def _get_assignments_grouped_by_room(
    db: Session, contest_id: int, room_ids: list[int] | None = None
) -> list[dict]:
    """
    获取按机房分组的导出数据。

    Args:
        room_ids: 指定导出的机房 ID 列表，None 则导出所有有人的机房

    Returns:
        [{"room_name": "机房A", "room_id": 1, "assignments": [...]}, ...]
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return []

    # 获取所有账号（含座位和报名信息）
    accounts = (
        db.query(ContestAccount)
        .filter(ContestAccount.contest_id == contest_id)
        .all()
    )

    # 按机房分组
    room_map: dict[int, dict] = {}  # room_id -> {"room_name", "assignments"}

    for acc in accounts:
        # 获取座位信息
        seat_label = ""
        room_id = None
        room_name = "未分配"

        if acc.seat_assignment_id:
            assignment = (
                db.query(SeatAssignment)
                .filter(SeatAssignment.id == acc.seat_assignment_id)
                .first()
            )
            if assignment and assignment.seat_id:
                seat = db.query(Seat).filter(Seat.id == assignment.seat_id).first()
                if seat:
                    seat_label = seat.label
                    room = db.query(Room).filter(Room.id == seat.room_id).first()
                    if room:
                        room_id = room.id
                        room_name = room.name

        # 获取报名数据
        reg_data: dict = {}
        if acc.registration_id:
            reg = (
                db.query(Registration)
                .filter(Registration.id == acc.registration_id)
                .first()
            )
            if reg:
                reg_data = reg.data or {}

        # 获取报名表字段定义，用 label 作为 key
        form = (
            db.query(RegistrationForm)
            .filter(RegistrationForm.id == contest.form_id)
            .first()
        )
        # 将 field_key -> value 映射为 field_label -> value
        labeled_data: dict = {}
        if form and form.fields:
            for field_def in form.fields:
                field_key = field_def.get("key", "")
                field_label = field_def.get("label", field_key)
                labeled_data[field_label] = reg_data.get(field_key, "")
        else:
            labeled_data = reg_data

        entry = {
            "seat_label": seat_label,
            "username": acc.username,
            "password": acc.password,
            "registration_data": labeled_data,
        }

        if room_id is None:
            room_id = -1  # 未分配的放一组

        if room_id not in room_map:
            room_map[room_id] = {"room_name": room_name, "room_id": room_id, "assignments": []}
        room_map[room_id]["assignments"].append(entry)

    # 过滤指定机房
    if room_ids is not None:
        room_map = {k: v for k, v in room_map.items() if k in room_ids}

    # 转为列表，按机房名排序（排除未分配组 room_id=-1，除非明确请求）
    result = sorted(room_map.values(), key=lambda g: g["room_name"])
    return result


# ==================== Excel Export ====================


def export_print_table_excel(
    db: Session, contest_id: int, fields: list[str], room_ids: list[int] | None = None
) -> bytes:
    """
    导出按机房分组的打印表 Excel。
    每个机房一个 Sheet，包含：座位号 | 账号 | 密码 | 选中的报名字段

    Args:
        fields: 用户选择的报名表字段 label 列表（顺序即列顺序）
        room_ids: 指定导出的机房 ID 列表，None 则导出所有有人的机房
    Returns:
        Excel 文件的 bytes
    """
    room_groups = _get_assignments_grouped_by_room(db, contest_id, room_ids)

    wb = Workbook()
    wb.remove(wb.active)  # 移除默认 sheet

    thin_border = Border(
        left=Side(style="thin"),
        right=Side(style="thin"),
        top=Side(style="thin"),
        bottom=Side(style="thin"),
    )

    # fields 现在包含系统字段和报名字段，按用户指定顺序
    # 系统字段: "座位号" -> seat_label, "账号" -> username, "密码" -> password
    SYSTEM_FIELD_MAP = {"座位号": "seat_label", "账号": "username", "密码": "password"}

    for room_group in room_groups:
        # Sheet 名最长 31 字符
        sheet_name = room_group["room_name"][:31]
        ws = wb.create_sheet(title=sheet_name)

        # 标题行：按 fields 顺序
        headers = fields if fields else ["座位号", "账号", "密码"]
        for col, header in enumerate(headers, 1):
            cell = ws.cell(row=1, column=col, value=header)
            cell.font = Font(bold=True)
            cell.alignment = Alignment(horizontal="center")
            cell.border = thin_border

        # 数据行（按座位号排序）
        sorted_assignments = sorted(
            room_group["assignments"], key=lambda a: a["seat_label"]
        )
        for row_idx, assignment in enumerate(sorted_assignments, 2):
            for col_offset, field_name in enumerate(headers):
                if field_name in SYSTEM_FIELD_MAP:
                    value = assignment.get(SYSTEM_FIELD_MAP[field_name], "")
                else:
                    value = assignment.get("registration_data", {}).get(field_name, "")
                ws.cell(
                    row=row_idx, column=1 + col_offset, value=str(value)
                ).border = thin_border

        # 自动列宽
        for col in ws.columns:
            max_length = 0
            for cell in col:
                try:
                    cell_len = len(str(cell.value or ""))
                    if cell_len > max_length:
                        max_length = cell_len
                except Exception:
                    pass
            adjusted_width = min(max_length + 4, 30)
            ws.column_dimensions[col[0].column_letter].width = adjusted_width

    # 如果没有任何数据，创建一个空 sheet
    if not room_groups:
        wb.create_sheet(title="无数据")

    output = BytesIO()
    wb.save(output)
    return output.getvalue()


# ==================== PDF Export ====================


def _calculate_col_widths(headers: list[str], total_width: float) -> list[float]:
    """根据表头数量计算列宽"""
    n = len(headers)
    if n <= 3:
        return [total_width / n] * n
    # 前三列（座位号、账号、密码）固定宽度，剩余平分
    fixed_width = min(40.0, total_width * 0.4 / 3)
    remaining = total_width - fixed_width * 3
    dynamic_width = remaining / (n - 3)
    return [fixed_width] * 3 + [dynamic_width] * (n - 3)


def export_print_table_pdf(
    db: Session, contest_id: int, fields: list[str], room_ids: list[int] | None = None
) -> bytes:
    """
    导出按机房分组的打印表 PDF。
    每个机房从新页开始，横向 A4 格式。

    Args:
        fields: 用户选择的报名表字段 label 列表（顺序即列顺序）
        room_ids: 指定导出的机房 ID 列表，None 则导出所有有人的机房
    Returns:
        PDF 文件的 bytes
    """
    from fpdf import FPDF

    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    contest_name = contest.name if contest else "比赛"

    room_groups = _get_assignments_grouped_by_room(db, contest_id, room_ids)

    pdf = FPDF(orientation="L", format="A4")  # 横向 A4

    # 尝试加载中文字体
    font_dir = get_data_dir() / "fonts"
    font_path = font_dir / "NotoSansSC-Regular.ttf"
    if font_path.exists():
        pdf.add_font("NotoSansSC", "", str(font_path))
        font_name = "NotoSansSC"
    else:
        font_name = "Helvetica"  # fallback（中文会乱码，但不崩溃）

    # fields 现在包含系统字段和报名字段，按用户指定顺序
    SYSTEM_FIELD_MAP = {"座位号": "seat_label", "账号": "username", "密码": "password"}

    for room_group in room_groups:
        pdf.add_page()

        # 标题
        pdf.set_font(font_name, size=14)
        title = f"{contest_name} - {room_group['room_name']}"
        pdf.cell(0, 10, title, align="C", new_x="LMARGIN", new_y="NEXT")
        pdf.ln(5)

        # 表头
        headers = fields if fields else ["座位号", "账号", "密码"]
        col_widths = _calculate_col_widths(headers, pdf.epw)

        pdf.set_font(font_name, size=10)
        for i, header in enumerate(headers):
            pdf.cell(col_widths[i], 8, header, border=1, align="C")
        pdf.ln()

        # 数据行
        pdf.set_font(font_name, size=9)
        sorted_assignments = sorted(
            room_group["assignments"], key=lambda a: a["seat_label"]
        )

        for assignment in sorted_assignments:
            row_data = []
            for field_name in headers:
                if field_name in SYSTEM_FIELD_MAP:
                    row_data.append(assignment.get(SYSTEM_FIELD_MAP[field_name], ""))
                else:
                    row_data.append(str(assignment.get("registration_data", {}).get(field_name, "")))

            for i, value in enumerate(row_data):
                # 截断过长的值
                display_value = value[:20] if len(value) > 20 else value
                pdf.cell(col_widths[i], 7, display_value, border=1)
            pdf.ln()

            # 检查是否需要换页
            if pdf.get_y() > pdf.h - 20:
                pdf.add_page()
                # 重新打印表头
                pdf.set_font(font_name, size=10)
                for i, header in enumerate(headers):
                    pdf.cell(col_widths[i], 8, header, border=1, align="C")
                pdf.ln()
                pdf.set_font(font_name, size=9)

    # 如果没有任何数据，添加一个空页
    if not room_groups:
        pdf.add_page()
        pdf.set_font(font_name, size=14)
        pdf.cell(0, 10, "暂无导出数据", align="C")

    return pdf.output()
