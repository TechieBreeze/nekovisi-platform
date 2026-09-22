package com.contesthelper.controller;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RoomsController 座位号生成规则单测（补零逻辑）。
 */
class RoomsControllerTest {

    @Test
    void generateSeatLabelsSingleDigitWidth() {
        List<String> labels = RoomsController.generateSeatLabels("A", 1, 6);
        assertEquals(List.of("A1", "A2", "A3", "A4", "A5", "A6"), labels);
    }

    @Test
    void generateSeatLabelsPadsToEndWidth() {
        List<String> labels = RoomsController.generateSeatLabels("A", 1, 12);
        assertEquals("A01", labels.get(0));
        assertEquals("A12", labels.get(11));
    }

    @Test
    void generateSeatLabelsSingleSeat() {
        List<String> labels = RoomsController.generateSeatLabels("R", 3, 3);
        assertEquals(List.of("R3"), labels);
    }

    @Test
    void generateSeatLabelsStartGreaterThanEndThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> RoomsController.generateSeatLabels("A", 6, 1));
    }

    @Test
    void generateSeatLabelsOver500Throws() {
        assertThrows(IllegalArgumentException.class,
                () -> RoomsController.generateSeatLabels("A", 1, 501));
    }

    @Test
    void generateSeatLabelsExactly500Allowed() {
        List<String> labels = RoomsController.generateSeatLabels("A", 1, 500);
        assertEquals(500, labels.size());
        assertEquals("A001", labels.get(0));
        assertEquals("A500", labels.get(499));
    }
}
