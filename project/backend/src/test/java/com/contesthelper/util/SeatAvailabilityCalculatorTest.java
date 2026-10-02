package com.contesthelper.util;

import com.contesthelper.dto.SeatResponse;
import com.contesthelper.model.Seat;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SeatAvailabilityCalculator 单测 — 比赛侧 / 机房侧 / 座位分配扫描 共用同一规则。
 *
 * 对应端点：
 * - GET /api/contests/{id}/seat-assignments (ContestsController)
 * - GET /api/rooms/{id} (RoomResponse.fromSeatSelections)
 * - POST /api/contests/{id}/assign-seats (SeatAssignmentService.assignSeatsForContest 扫描)
 */
class SeatAvailabilityCalculatorTest {

    private Seat seatWithNo(Integer no) {
        Seat s = new Seat();
        s.setSeatNo(no);
        return s;
    }

    private Seat seatWithoutNumber() {
        Seat s = new Seat();
        s.setSeatNo(null);
        return s;
    }

    private SeatResponse dtoWithNo(Integer no) {
        SeatResponse r = new SeatResponse();
        r.setSeatNo(no);
        return r;
    }

    @Test
    void nullOrEmptySeatsGivesEmpty() {
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(null);
        assertEquals("empty", r.assignableIssue);
        assertFalse(r.assignable);
        assertEquals(0, r.numberedCount);
        // empty list also empty
        assertEquals("empty", SeatAvailabilityCalculator.compute(new ArrayList<>()).assignableIssue);
    }

    @Test
    void allUnnumberedGivesNoNumbers() {
        List<Seat> seats = Arrays.asList(seatWithoutNumber(), seatWithoutNumber(), seatWithoutNumber());
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(seats);
        assertFalse(r.assignable);
        assertEquals("no_numbers", r.assignableIssue);
        assertEquals(0, r.numberedCount);
        assertFalse(r.hasDuplicateNumbers);
    }

    @Test
    void uniqueNumbersAssignable() {
        List<Seat> seats = Arrays.asList(seatWithNo(1), seatWithNo(2), seatWithNo(3), seatWithoutNumber());
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(seats);
        assertTrue(r.assignable);
        assertNull(r.assignableIssue);
        assertEquals(3, r.numberedCount);
        assertFalse(r.hasDuplicateNumbers);
    }

    @Test
    void duplicateNumbersNotAssignable() {
        // 两个 1 + 一个 2：1 号重复
        List<Seat> seats = Arrays.asList(seatWithNo(1), seatWithNo(1), seatWithNo(2));
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(seats);
        assertFalse(r.assignable);
        assertEquals("duplicate_numbers", r.assignableIssue);
        assertEquals(3, r.numberedCount);
        assertTrue(r.hasDuplicateNumbers);
    }

    @Test
    void duplicateNumbersOutranksUnnumberedIfAnyNumbered() {
        // 有编号（虽然重复）→ duplicate_numbers 优先于 no_numbers
        List<Seat> seats = Arrays.asList(seatWithNo(5), seatWithNo(5), seatWithoutNumber());
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(seats);
        assertEquals("duplicate_numbers", r.assignableIssue);
    }

    @Test
    void manyDuplicatesStillDetected() {
        // 三个 1 + 两个 2 + 三个 3
        List<Seat> seats = Arrays.asList(
            seatWithNo(1), seatWithNo(1), seatWithNo(1),
            seatWithNo(2), seatWithNo(2),
            seatWithNo(3), seatWithNo(3), seatWithNo(3)
        );
        SeatAvailabilityCalculator.AvailabilityResult r = SeatAvailabilityCalculator.compute(seats);
        assertFalse(r.assignable);
        assertEquals(8, r.numberedCount);
        assertEquals("duplicate_numbers", r.assignableIssue);
    }

    // ─────────── computeGeneric (RoomResponse 路径) ───────────

    @Test
    void genericWithEmptyListEmptyResult() {
        // 与 compute(null) 一致
        SeatAvailabilityCalculator.AvailabilityResult r =
            SeatAvailabilityCalculator.computeGeneric(new ArrayList<SeatResponse>(), SeatResponse::getSeatNo, 0);
        assertEquals("empty", r.assignableIssue);
        assertFalse(r.assignable);
    }

    @Test
    void genericWithSizeOverrideWhenItemsNull() {
        // RoomResponse.fromSeatSelections：seats 可能为 null 但 seatCount > 0（已建座位但都被反序列化丢了）
        // 此时 sizeOverride 让工具知道总数；仍按 items.isEmpty() 走 empty 分支
        SeatAvailabilityCalculator.AvailabilityResult r =
            SeatAvailabilityCalculator.computeGeneric(null, SeatResponse::getSeatNo, 5);
        assertEquals("empty", r.assignableIssue);
    }

    @Test
    void genericAssignsViaMethodRef() {
        List<SeatResponse> dtos = Arrays.asList(dtoWithNo(1), dtoWithNo(2), dtoWithNo(3));
        SeatAvailabilityCalculator.AvailabilityResult r =
            SeatAvailabilityCalculator.computeGeneric(dtos, SeatResponse::getSeatNo, 3);
        assertTrue(r.assignable);
        assertEquals(3, r.numberedCount);
        assertFalse(r.hasDuplicateNumbers);
    }

    @Test
    void genericDetectsDuplicates() {
        List<SeatResponse> dtos = Arrays.asList(dtoWithNo(1), dtoWithNo(1), dtoWithNo(2));
        SeatAvailabilityCalculator.AvailabilityResult r =
            SeatAvailabilityCalculator.computeGeneric(dtos, SeatResponse::getSeatNo, 3);
        assertFalse(r.assignable);
        assertEquals("duplicate_numbers", r.assignableIssue);
        assertTrue(r.hasDuplicateNumbers);
    }
}