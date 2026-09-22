package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class GroupRoomMappingItem {
    @NotBlank
    @Size(min = 1, max = 100)
    private String groupName;
    private List<Long> roomIds;
}
