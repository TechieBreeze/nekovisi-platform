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
     * 必须显式 @NotNull。
     *
     * <p>之前 roomIds 没有任何校验，缺字段时是 null。服务层 ContestRoomMappingService
     * 的 `allRoomIds.addAll(item.getRoomIds())` 直接 NPE → GlobalExceptionHandler 兜成
     * **HTTP 500**。实测：POST /api/contests 传 camelCase body（反序列化后 room_ids
     * 全为 null）稳定复现 500。
     *
     * <p>这是 plan 第十二章 12.2 明确列为 P0 的「API 返回 200/500 但语义是客户端
     * 传错字段」类问题 —— 缺字段属于客户端错误，应回 400 + 字段级提示，不该 500。
     *
     * <p>允许空列表：空 = 该组别不绑定机房，是合法语义（与"字段缺失"区别开）。
     */
    @NotNull(message = "room_ids 不能为 null（若该组别不绑定机房，请显式传空数组 []）")
    private List<Long> roomIds = new ArrayList<>();
}
