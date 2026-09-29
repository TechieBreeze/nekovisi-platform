package com.contesthelper.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

/**
 * 批量 upsert 座位请求体。
 *
 * 设计：方案 A——画布上每个座位都立即 DB。
 * 前端只需把所有变更 (创建/编号/清编号) 一次性发到本端点。
 *
 * items 中每个元素：
 * - (x, y) 唯一标识一个座位
 * - seatNo：要设置的座位号；null 或与 clearSeatNo=true 时表示清空
 * - clearSeatNo=true 时强制把 seatNo 设为 null（用于"清编号"操作）
 */
@Data
public class BatchUpsertSeatsRequest {
    @NotEmpty(message = "items 不能为空")
    @Valid
    private List<Item> items = new ArrayList<>();

    @Data
    public static class Item {
        @Min(value = -9999, message = "x 必须 >= -9999")
        private int x;
        @Min(value = -9999, message = "y 必须 >= -9999")
        private int y;
        /** 座位号；与 clearSeatNo 互斥。null 表示使用 seatNo=null（清编号）。*/
        private Integer seatNo;
        /** 显式标记"清编号"。true → 忽略 seatNo，强制清空。*/
        private Boolean clearSeatNo;
    }
}
