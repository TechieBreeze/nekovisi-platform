package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class GroupRoomMappingItem {
    @NotBlank
    @Size(min = 1, max = 100)
    private String groupName;

    /**
     * roomIds 必须 @NotNull，且**不能有字段初始化器**。
     *
     * <p>原实现是 `private List<Long> roomIds = new ArrayList<>();` + @NotNull。
     * 字段初始化器让「漏传 room_ids」反序列化成**空列表**而不是 null，于是
     * @NotNull 根本不触发；服务层 updateGroupMappings 会把这个空列表当成
     * 「该组别不绑机房」，进而把**整个比赛的组别映射静默清空** —— 无 400、无报错、
     * 数据丢失。实测：`{"mappings":[{"group_name":"B组"}]}` 返回 200 且原映射全没。
     *
     * <p>所以这里既不能给默认值（否则漏传≠null，校验形同虚设），也不能只靠
     * @NotNull（null 元素另说，见下）。去掉初始化器后，漏传 → null → 422，
     * 显式传 [] → 该组别不绑机房（合法）。
     */
    @NotNull(message = "room_ids 不能为 null（若该组别不绑定机房，请显式传空数组 []）")
    private List<Long> roomIds;
}
