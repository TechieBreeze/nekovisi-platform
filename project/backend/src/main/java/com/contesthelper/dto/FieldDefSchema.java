package com.contesthelper.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 报名表字段定义（表单 schema 的一个字段）。
 *
 * <p>key/label/type 曾经**零约束注解**：
 * <ul>
 *   <li>key 为空时，createForm/updateForm 靠 key 做重复校验
 *       （{@code new HashSet<>(keys).size() != keys.size()}）—— 空 key 允许重复时
 *       第一条"重复校验"就误判，而且字段会静默入库成一个无法引用的空 key；</li>
 *   <li>label 为空时导出的表头是空白，运营看不出这一列是什么；</li>
 *   <li>type 为空/非法时前端渲染分支走不到，且导出侧无法推断取值方式。</li>
 * </ul>
 * 前端在提交前已拦空 label（CreateFormDialog / TemplatesView 的 {@code !f.label.trim()} 检查），
 * 加这里的约束是**服务端兜底**（直调 API / E2E 脚本 / 未来的调用方都能拦住）。
 */
@Data
public class FieldDefSchema {
    @NotBlank(message = "字段 key 不能为空")
    @Size(max = 100, message = "字段 key 长度不能超过 100")
    private String key;

    @NotBlank(message = "字段名称(label)不能为空")
    @Size(max = 200, message = "字段名称长度不能超过 200")
    private String label;

    @NotBlank(message = "字段类型(type)不能为空")
    @Pattern(regexp = "^(text|textarea|number|select|multiselect|date)$",
            message = "字段类型(type)必须是 text/textarea/number/select/multiselect/date 之一")
    private String type; // text | textarea | number | select | multiselect | date
    private boolean required = false;
    /** Python 模型字段名为 camelCase maxLength（前端 FieldDef 同），SNAKE_CASE 策略下需显式指定 */
    @JsonProperty("maxLength")
    private Integer maxLength;
    private Double min;
    private Double max;
    private List<String> options;
}
