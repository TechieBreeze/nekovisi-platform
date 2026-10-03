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
    @NotNull(message = "mappings 不能为 null（若要清空所有组别映射，请显式传空数组 []）")
    @Valid
    private List<GroupRoomMappingItem> mappings = new ArrayList<>();
}
