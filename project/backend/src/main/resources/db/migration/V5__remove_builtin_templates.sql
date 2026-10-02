-- 移除预设的报名表模板（2026-10-03）
-- 删除由后端 seedBuiltinTemplates() 历史种入的两条内置模板：
--   ICPC 三人队伍 + 个人赛
-- is_builtin 字段保留（避免大改 schema），前端也不再展示任何内置标签。
DELETE FROM field_templates WHERE is_builtin = TRUE;
