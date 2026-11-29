package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 比赛打印表导出服务 — 对应 services/contest_export.py。
 * Excel 和 PDF 格式，按机房分组。
 */
@Service
public class ContestExportService {

    // 系统字段映射：用户选择列 label -> 导出数据 key
    private static final Map<String, String> SYSTEM_FIELD_MAP =
            Map.of("座位号", "seat_label", "账号", "username", "密码", "password");
    private static final List<String> DEFAULT_FIELDS = List.of("座位号", "账号", "密码");

    private final ContestRepository contests;
    private final ContestAccountRepository contestAccounts;
    private final SeatAssignmentRepository seatAssignments;
    private final SeatRepository seats;
    private final RoomRepository rooms;
    private final RegistrationRepository registrations;
    private final RegistrationFormRepository forms;
    private final AppProperties props;

    public ContestExportService(ContestRepository contests,
                                ContestAccountRepository contestAccounts,
                                SeatAssignmentRepository seatAssignments,
                                SeatRepository seats,
                                RoomRepository rooms,
                                RegistrationRepository registrations,
                                RegistrationFormRepository forms,
                                AppProperties props) {
        this.contests = contests;
        this.contestAccounts = contestAccounts;
        this.seatAssignments = seatAssignments;
        this.seats = seats;
        this.rooms = rooms;
        this.registrations = registrations;
        this.forms = forms;
        this.props = props;
    }

    // ==================== Helper ====================

    /**
     * 获取按机房分组的导出数据 — 对应 _get_assignments_grouped_by_room。
     *
     * @param roomIds 指定导出的机房 ID 列表，null 则导出所有有人的机房
     * @return [{"room_name": "机房A", "room_id": 1, "assignments": [...]}, ...]
     */
    public List<Map<String, Object>> getAssignmentsGroupedByRoom(Long contestId, List<Long> roomIds) {
        return getAssignmentsGroupedByRoom(contestId, roomIds, "contest");
    }

    public List<Map<String, Object>> getAssignmentsGroupedByRoom(Long contestId, List<Long> roomIds, String accountType) {
        Contest contest = contests.findById(contestId).orElse(null);
        if (contest == null) {
            return List.of();
        }

        // 获取所有账号（含座位和报名信息）
        List<ContestAccount> accounts = contestAccounts.findByContestIdOrderByIdAsc(contestId).stream().filter(a -> accountType.equals(a.getAccountType())).toList();

        RegistrationForm form = forms.findById(contest.getFormId()).orElse(null);
        List<Map<String, Object>> formFields = castFieldList(form == null ? null : form.getFields());

        // R11-B-24 修复：N+1 → 4 次批量加载。
        // 原来每个 account 走 seatAssignments.findById + seats.findById + rooms.findById + registrations.findById
        // 4 次 round trip。100 account = 401 次 SQL。现在：
        // 1 次查 seatAssignments（按 contestId）+ 1 次查 seats + 1 次查 rooms + 1 次查 registrations。
        Map<Long, SeatAssignment> seatAssMap = new HashMap<>();
        for (SeatAssignment sa : seatAssignments.findByContestId(contestId)) {
            seatAssMap.put(sa.getId(), sa);
        }
        // 收集所有 distinct seat_id
        Set<Long> seatIds = new HashSet<>();
        for (SeatAssignment sa : seatAssMap.values()) {
            if (sa.getSeatId() != null) {
                seatIds.add(sa.getSeatId());
            }
        }
        Map<Long, Seat> seatMap = new HashMap<>();
        if (!seatIds.isEmpty()) {
            for (Seat s : seats.findAllById(seatIds)) {
                seatMap.put(s.getId(), s);
            }
        }
        // 收集所有 distinct room_id（从 seats 反查）
        Set<Long> roomIdsSet = new HashSet<>();
        for (Seat s : seatMap.values()) {
            if (s.getRoomId() != null) {
                roomIdsSet.add(s.getRoomId());
            }
        }
        Map<Long, Room> roomMapById = new HashMap<>();
        if (!roomIdsSet.isEmpty()) {
            for (Room r : rooms.findAllById(roomIdsSet)) {
                roomMapById.put(r.getId(), r);
            }
        }
        // 收集所有 distinct registration_id（从 accounts 反查）
        Set<Long> regIds = new HashSet<>();
        for (ContestAccount acc : accounts) {
            if (acc.getRegistrationId() != null) {
                regIds.add(acc.getRegistrationId());
            }
        }
        Map<Long, Registration> regMap = new HashMap<>();
        if (!regIds.isEmpty()) {
            for (Registration r : registrations.findAllByIds(regIds)) {
                regMap.put(r.getId(), r);
            }
        }

        // 按机房分组: room_id -> {"room_name", "assignments"}
        Map<Long, Map<String, Object>> roomMap = new LinkedHashMap<>();

        for (ContestAccount acc : accounts) {
            // 获取座位信息（4 次 findById → 4 次 Map lookup）
            String seatLabel = "";
            Long roomId = null;
            String roomName = "未分配";

            SeatAssignment assignment = acc.getSeatAssignmentId() == null ? null
                    : seatAssMap.get(acc.getSeatAssignmentId());
            if (assignment != null && assignment.getSeatId() != null) {
                Seat seat = seatMap.get(assignment.getSeatId());
                if (seat != null) {
                    seatLabel = seat.getSeatNo() == null ? seat.getLabel() : seat.getSeatNo().toString();
                    Room room = roomMapById.get(seat.getRoomId());
                    if (room != null) {
                        roomId = room.getId();
                        roomName = room.getName();
                    }
                }
            }

            // 获取报名数据（1 次 findById → 1 次 Map lookup）
            Map<String, Object> regData = new HashMap<>();
            Registration reg = acc.getRegistrationId() == null ? null
                    : regMap.get(acc.getRegistrationId());
            if (reg != null && reg.getData() != null) {
                regData = reg.getData();
            }

            // 将 field_key -> value 映射为 field_label -> value
            Map<String, Object> labeledData = new LinkedHashMap<>();
            if (!formFields.isEmpty()) {
                for (Map<String, Object> fieldDef : formFields) {
                    String fieldKey = String.valueOf(fieldDef.getOrDefault("key", ""));
                    String fieldLabel = String.valueOf(fieldDef.getOrDefault("label", fieldKey));
                    labeledData.put(fieldLabel, regData.getOrDefault(fieldKey, ""));
                }
            } else {
                labeledData.putAll(regData);
            }

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("seat_label", seatLabel);
            entry.put("account_type", acc.getAccountType());
            entry.put("username", acc.getUsername());
            entry.put("password", acc.getPassword());
            entry.put("registration_data", labeledData);

            long rid = roomId == null ? -1 : roomId; // 未分配的放一组
            String roomNameFinal = roomName;
            Map<String, Object> group = roomMap.computeIfAbsent(rid, k -> {
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("room_name", roomNameFinal);
                g.put("room_id", rid);
                g.put("assignments", new ArrayList<Map<String, Object>>());
                return g;
            });
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> assignments = (List<Map<String, Object>>) group.get("assignments");
            assignments.add(entry);
        }

        // 过滤指定机房
        if (roomIds != null) {
            roomMap.keySet().retainAll(new HashSet<>(roomIds));
        }

        // 转为列表，按机房名排序（排除未分配组 room_id=-1，除非明确请求）
        List<Map<String, Object>> result = new ArrayList<>(roomMap.values());
        result.sort(Comparator.comparing(g -> String.valueOf(g.get("room_name"))));
        return result;
    }

    // ==================== Excel Export ====================

    /**
     * 导出按机房分组的打印表 Excel — 对应 export_print_table_excel。
     * 每个机房一个 Sheet，包含：座位号 | 账号 | 密码 | 选中的报名字段。
     *
     * @param fields  用户选择的报名表字段 label 列表（顺序即列顺序）
     * @param roomIds 指定导出的机房 ID 列表，null 则导出所有有人的机房
     * @return Excel 文件的 bytes
     */
    public byte[] exportPrintTableExcel(Long contestId, List<String> fields, List<Long> roomIds) {
        return exportPrintTableExcel(contestId, fields, roomIds, "contest");
    }

    public byte[] exportPrintTableExcel(Long contestId, List<String> fields, List<Long> roomIds, String accountType) {
        List<Map<String, Object>> roomGroups = getAssignmentsGroupedByRoom(contestId, roomIds, accountType);

        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            // 注意：POI 5.x 的 XSSFWorkbook() 默认不含 sheet，直接 createSheet 即可

            // 表头样式：加粗 + 居中 + 细边框
            CellStyle headerStyle = wb.createCellStyle();
            org.apache.poi.ss.usermodel.Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            setThinBorder(headerStyle);
            // 数据行样式：细边框
            CellStyle borderStyle = wb.createCellStyle();
            setThinBorder(borderStyle);

            Set<String> usedSheetNames = new HashSet<>();
            for (Map<String, Object> roomGroup : roomGroups) {
                // Sheet 名最长 31 字符且不能含 \ / ? * [ ] :，截断后还要避免重名撞键
                String roomName = String.valueOf(roomGroup.get("room_name"));
                String sheetName = uniqueSafeSheetName(roomName, usedSheetNames);
                Sheet sheet = wb.createSheet(sheetName);

                // 标题行：按 fields 顺序
                List<String> headers = (fields == null || fields.isEmpty()) ? DEFAULT_FIELDS : fields;
                Row headerRow = sheet.createRow(0);
                for (int col = 0; col < headers.size(); col++) {
                    Cell cell = headerRow.createCell(col);
                    cell.setCellValue(headers.get(col));
                    cell.setCellStyle(headerStyle);
                }

                // 数据行（按座位号排序：纯数字按数值，其余按字典序兜底）
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> assignments =
                        (List<Map<String, Object>>) roomGroup.get("assignments");
                assignments.sort(Comparator
                        .comparingLong((Map<String, Object> a) -> numericSeatLabel(a.get("seat_label")))
                        .thenComparing(a -> String.valueOf(a.getOrDefault("seat_label", ""))));

                int rowIdx = 1;
                for (Map<String, Object> assignment : assignments) {
                    Row row = sheet.createRow(rowIdx++);
                    for (int col = 0; col < headers.size(); col++) {
                        String value = fieldValue(assignment, headers.get(col));
                        Cell cell = row.createCell(col);
                        cell.setCellValue(value);
                        cell.setCellStyle(borderStyle);
                    }
                }

                // 自动列宽
                for (int col = 0; col < headers.size(); col++) {
                    int maxLength = 0;
                    for (int r = 0; r < rowIdx; r++) {
                        Row row = sheet.getRow(r);
                        if (row == null) {
                            continue;
                        }
                        Cell cell = row.getCell(col);
                        if (cell != null && cell.getStringCellValue() != null) {
                            int len = cell.getStringCellValue().length();
                            if (len > maxLength) {
                                maxLength = len;
                            }
                        }
                    }
                    int adjustedWidth = Math.min(maxLength + 4, 30);
                    sheet.setColumnWidth(col, adjustedWidth * 256);
                }
            }

            // 如果没有任何数据，创建一个空 sheet
            if (roomGroups.isEmpty()) {
                wb.createSheet("无数据");
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Excel 导出失败: " + e.getMessage(), e);
        }
    }

    private void setThinBorder(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    // ==================== PDF Export ====================

    /** 根据表头数量计算列宽 — 对应 _calculate_col_widths */
    public float[] calculateColWidths(List<String> headers, float totalWidth) {
        int n = headers.size();
        float[] widths = new float[n];
        if (n <= 3) {
            Arrays.fill(widths, totalWidth / n);
            return widths;
        }
        // 前三列（座位号、账号、密码）固定宽度，剩余平分
        float fixedWidth = Math.min(40f, totalWidth * 0.4f / 3);
        float remaining = totalWidth - fixedWidth * 3;
        float dynamicWidth = remaining / (n - 3);
        for (int i = 0; i < n; i++) {
            widths[i] = i < 3 ? fixedWidth : dynamicWidth;
        }
        return widths;
    }

    /**
     * 导出按机房分组的打印表 PDF — 对应 export_print_table_pdf。
     * 每个机房从新页开始，横向 A4 格式。
     *
     * @param fields  用户选择的报名表字段 label 列表（顺序即列顺序）
     * @param roomIds 指定导出的机房 ID 列表，null 则导出所有有人的机房
     * @return PDF 文件的 bytes
     */
    public byte[] exportPrintTablePdf(Long contestId, List<String> fields, List<Long> roomIds) {
        return exportPrintTablePdf(contestId, fields, roomIds, "contest");
    }

    public byte[] exportPrintTablePdf(Long contestId, List<String> fields, List<Long> roomIds, String accountType) {
        Contest contest = contests.findById(contestId).orElse(null);
        String contestName = contest == null ? "比赛" : contest.getName();

        List<Map<String, Object>> roomGroups = getAssignmentsGroupedByRoom(contestId, roomIds, accountType);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), 36, 36, 36, 36); // 横向 A4
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            doc.open();

            BaseFont baseFont = loadBaseFont();
            com.lowagie.text.Font titleFont = new com.lowagie.text.Font(baseFont, 14);
            com.lowagie.text.Font headerFont = new com.lowagie.text.Font(baseFont, 10);
            com.lowagie.text.Font dataFont = new com.lowagie.text.Font(baseFont, 9);

            float pageHeight = doc.getPageSize().getHeight();
            float epw = doc.getPageSize().getWidth() - doc.leftMargin() - doc.rightMargin();

            boolean firstRoom = true;
            for (Map<String, Object> roomGroup : roomGroups) {
                // 每个机房从新页开始
                if (firstRoom) {
                    firstRoom = false;
                } else {
                    doc.newPage();
                }

                // 标题
                Paragraph title = new Paragraph(contestName + " - " + roomGroup.get("room_name"), titleFont);
                title.setAlignment(Element.ALIGN_CENTER);
                doc.add(title);
                doc.add(new Paragraph(" ", headerFont)); // 标题与表头间距

                List<String> headers = (fields == null || fields.isEmpty()) ? DEFAULT_FIELDS : fields;
                float[] colWidths = calculateColWidths(headers, epw);

                // 表头
                doc.add(buildHeaderTable(headers, colWidths, headerFont));

                // 数据行（按座位号排序：纯数字按数值，其余按字典序兜底）
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> assignments =
                        (List<Map<String, Object>>) roomGroup.get("assignments");
                assignments.sort(Comparator
                        .comparingLong((Map<String, Object> a) -> numericSeatLabel(a.get("seat_label")))
                        .thenComparing(a -> String.valueOf(a.getOrDefault("seat_label", ""))));

                for (Map<String, Object> assignment : assignments) {
                    PdfPTable rowTable = new PdfPTable(headers.size());
                    rowTable.setTotalWidth(colWidths);
                    rowTable.setLockedWidth(true);
                    for (String fieldName : headers) {
                        String value = fieldValue(assignment, fieldName);
                        // 截断过长的值
                        if (value.length() > 20) {
                            value = value.substring(0, 20);
                        }
                        rowTable.addCell(makeCell(value, dataFont, 19, false));
                    }
                    doc.add(rowTable);

                    // 检查是否需要换页
                    float y = pageHeight - doc.bottomMargin() - writer.getVerticalPosition(true);
                    if (y > pageHeight - 40) {
                        doc.newPage();
                        // 重新打印表头
                        doc.add(buildHeaderTable(headers, colWidths, headerFont));
                    }
                }
            }

            // 如果没有任何数据，添加一个空页
            if (roomGroups.isEmpty()) {
                doc.newPage();
                Paragraph p = new Paragraph("暂无导出数据", titleFont);
                p.setAlignment(Element.ALIGN_CENTER);
                doc.add(p);
            }

            doc.close();
        } catch (Exception e) {
            throw new RuntimeException("PDF 导出失败: " + e.getMessage(), e);
        }
        return out.toByteArray();
    }

    private PdfPTable buildHeaderTable(List<String> headers, float[] colWidths, com.lowagie.text.Font headerFont) {
        PdfPTable table = new PdfPTable(headers.size());
        table.setTotalWidth(colWidths);
        table.setLockedWidth(true);
        for (String header : headers) {
            table.addCell(makeCell(header, headerFont, 22, true));
        }
        return table;
    }

    private PdfPCell makeCell(String text, com.lowagie.text.Font font, float height, boolean center) {
        PdfPCell cell = new PdfPCell(new Phrase(text == null ? "" : text, font));
        cell.setBorder(PdfPCell.BOX);
        cell.setFixedHeight(height);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPaddingTop(1);
        cell.setPaddingBottom(1);
        cell.setPaddingLeft(2);
        cell.setPaddingRight(2);
        if (center) {
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        }
        return cell;
    }

    /** 尝试加载中文字体，找不到则回退 Helvetica（中文会乱码，但不崩溃） */
    private BaseFont loadBaseFont() {
        try {
            Path fontPath = props.dataDirPath().resolve("fonts").resolve("NotoSansSC-Regular.ttf");
            if (Files.exists(fontPath)) {
                return BaseFont.createFont(fontPath.toAbsolutePath().toString(), BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
            }
        } catch (Exception e) {
            // 字体加载失败，回退 Helvetica
        }
        try {
            return BaseFont.createFont(BaseFont.HELVETICA, BaseFont.CP1252, BaseFont.NOT_EMBEDDED);
        } catch (Exception e) {
            throw new IllegalStateException("无法加载 PDF 基础字体", e);
        }
    }

    /** 取单个字段值：系统字段优先，否则从 registration_data 取 */
    private String fieldValue(Map<String, Object> assignment, String fieldName) {
        if (SYSTEM_FIELD_MAP.containsKey(fieldName)) {
            Object v = assignment.get(SYSTEM_FIELD_MAP.get(fieldName));
            return v == null ? "" : String.valueOf(v);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> rd = (Map<String, Object>) assignment.getOrDefault("registration_data", Map.of());
        Object v = rd.get(fieldName);
        return v == null ? "" : String.valueOf(v);
    }

    /** 将 JSON 存储的字段定义（List<Object> of Map）转为 List<Map<String,Object>> */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castFieldList(List<Object> fields) {
        if (fields == null) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : fields) {
            if (o instanceof Map) {
                out.add((Map<String, Object>) o);
            }
        }
        return out;
    }

    private static long numericSeatLabel(Object value) {
        try { return Long.parseLong(String.valueOf(value)); }
        catch (NumberFormatException e) { return Long.MAX_VALUE; }
    }

    static String uniqueSafeSheetName(String rawName, Set<String> usedNames) {
        String base = WorkbookUtil.createSafeSheetName(rawName == null || rawName.isBlank() ? "Sheet" : rawName, '_').trim();
        if (base.isEmpty()) base = "Sheet";
        String candidate = base;
        int suffix = 2;
        while (usedNames.contains(candidate.toLowerCase(Locale.ROOT))) {
            String tag = "_" + suffix++;
            int maxBase = Math.max(1, 31 - tag.length());
            candidate = (base.length() > maxBase ? base.substring(0, maxBase) : base) + tag;
        }
        usedNames.add(candidate.toLowerCase(Locale.ROOT));
        return candidate;
    }

}
