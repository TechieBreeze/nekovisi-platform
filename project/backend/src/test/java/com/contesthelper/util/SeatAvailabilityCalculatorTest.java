package com.contesthelper.util;

import com.contesthelper.model.Seat;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SeatAvailabilityCalculator 单测 — 比赛侧 / 机房侧机房可用性字段计算规则共用。
 *
 * 对应端点：GET /api/contests/{id}/seat-assignments + GET /api/rooms/{id} (RoomResponse.fromSeatSelections)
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

    @Test
    void nullOrEmptySeatsGivesEmpty() {
        assertEquals("empty", SeatAvailabilityCalculator.compute(null).assignableIssue);
        assertFalse(SeatAvailabilityCalculator.compute(null).assignable);
        assertEquals(0, SeatAvailabilityCalculator.compute(null).numberedCount);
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
}