package com.contesthelper.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class GroupRoomMappingUpdate {
    /**
     * 必须显式 @NotNull + @Valid。
     *
     * <p>@Valid 缺失的后果：即使 GroupRoomMappingItem 标了 @NotBlank / @NotNull，
     * 嵌套 DTO 的约束也**不会被校验**（Spring 只校验到第一层）。这样 groupName 空串
     * 或 roomIds=null 都能穿透到 service 层再炸成 500。
     *
     * <p>允许空列表：空 = 清空所有组别映射，是合法语义。
     */
    // 元素级 @NotNull 不能省：Bean Validation 规范里**级联校验会跳过 null 元素**，
    // 所以 `{"mappings":[null]}` 里的 null 不会触发 GroupRoomMappingItem 上的任何
    // 约束，直接穿透到 service → item.getGroupName() NPE → 500。
    // 列表本身的 @NotNull 元素类型写成 GroupRoomMappingItem[] 才会校验每个元素。
    // 同样**不能有字段初始化器**：`= new ArrayList<>()` 会让「漏传 mappings」变成
    // 空列表而不是 null，@NotNull 不触发，PUT {} 就会把该比赛的所有组别映射
    // 静默清空（返回 200，无任何提示）。清空必须显式写 "mappings": []。
    @NotNull(message = "mappings 不能为 null（若要清空所有组别映射，请显式传空数组 []）")
    @Valid
    private List<@NotNull(message = "mappings 里不能有 null 元素") GroupRoomMappingItem> mappings;
}
