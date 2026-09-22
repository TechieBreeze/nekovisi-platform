package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class RoomResponse {
    private Long id;
    private String name;
    private int seatCount = 0;
    private List<SeatResponse> seats = new ArrayList<>();
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static RoomResponse fromSeatSelections(Long id, String name, int seatCount,
                                                  List<SeatResponse> seats,
                                                  LocalDateTime createdAt, LocalDateTime updatedAt) {
        RoomResponse r = new RoomResponse();
        r.id = id;
        r.name = name;
        r.seatCount = seatCount;
        r.seats = seats;
        r.createdAt = createdAt;
        r.updatedAt = updatedAt;
        return r;
    }
}
