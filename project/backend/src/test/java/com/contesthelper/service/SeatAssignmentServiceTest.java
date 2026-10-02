package com.contesthelper.service;

import com.contesthelper.repository.*;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * SeatAssignmentService 座位配额分配单测（Hamilton 最大余数法）。
 */
class SeatAssignmentServiceTest {

    private final SeatAssignmentService service = new SeatAssignmentService(
            mock(ContestRepository.class), mock(RegistrationRepository.class),
            mock(RegistrationFormRepository.class), mock(GroupRoomMappingRepository.class),
            mock(ContestRoomRepository.class), mock(RoomRepository.class),
            mock(SeatRepository.class),
            mock(SeatAssignmentRepository.class), mock(ContestAccountRepository.class));

    @Test
    void weightedDistributeEqualCapacities() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 5);
        caps.put(2L, 5);
        Map<Long, Integer> out = service.weightedDistribute(10, caps);
        assertEquals(5, out.get(1L));
        assertEquals(5, out.get(2L));
        assertEquals(10, out.values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void weightedDistributeProportionalToCapacity() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 7);
        caps.put(2L, 3);
        Map<Long, Integer> out = service.weightedDistribute(10, caps);
        assertEquals(7, out.get(1L));
        assertEquals(3, out.get(2L));
    }

    @Test
    void weightedDistributeExactQuotas() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 3);
        caps.put(2L, 3);
        caps.put(3L, 4);
        Map<Long, Integer> out = service.weightedDistribute(10, caps);
        assertEquals(3, out.get(1L));
        assertEquals(3, out.get(2L));
        assertEquals(4, out.get(3L));
    }

    @Test
    void weightedDistributeRemainderGoesToLargestFraction() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 1);
        caps.put(2L, 1);
        // 配额 0.5/0.5，floor 后余 1，分配给第一个（同余数时保持顺序）
        Map<Long, Integer> out = service.weightedDistribute(1, caps);
        assertEquals(1, out.get(1L));
        assertEquals(0, out.get(2L));
    }

    @Test
    void weightedDistributeSumAlwaysEqualsTotal() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 6);
        caps.put(2L, 4);
        caps.put(3L, 2);
        Map<Long, Integer> out = service.weightedDistribute(9, caps);
        assertEquals(9, out.values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void weightedDistributeEmptyCapacitiesReturnsEmpty() {
        Map<Long, Integer> out = service.weightedDistribute(10, Map.of());
        assertTrue(out.isEmpty());
    }

    @Test
    void weightedDistributeNonPositiveTotalReturnsZeros() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 5);
        Map<Long, Integer> out = service.weightedDistribute(0, caps);
        assertEquals(0, out.get(1L));
        Map<Long, Integer> outNeg = service.weightedDistribute(-3, caps);
        assertEquals(0, outNeg.get(1L));
    }

    @Test
    void weightedDistributeMorePeopleThanCapacity() {
        Map<Long, Integer> caps = new LinkedHashMap<>();
        caps.put(1L, 2);
        caps.put(2L, 2);
        Map<Long, Integer> out = service.weightedDistribute(10, caps);
        // 不变量：总和必须等于 total（超额分配由调用方负责校验容量）
        assertEquals(10, out.values().stream().mapToInt(Integer::intValue).sum());
    }

    // ==================== filterExcluded（getUnassignedRegistrations 统一实现） ====================

    private com.contesthelper.model.Registration reg(long id) {
        com.contesthelper.model.Registration r = new com.contesthelper.model.Registration();
        r.setId(id);
        return r;
    }

    @Test
    void filterExcludedKeepsOnlyUnassigned() {
        List<com.contesthelper.model.Registration> all = List.of(reg(1L), reg(2L), reg(3L));
        List<com.contesthelper.model.Registration> out =
                SeatAssignmentService.filterExcluded(all, List.of(2L));
        assertEquals(List.of(1L, 3L), out.stream().map(com.contesthelper.model.Registration::getId).toList());
    }

    @Test
    void filterExcludedEmptyExcludedKeepsAll() {
        List<com.contesthelper.model.Registration> all = List.of(reg(1L), reg(2L));
        assertEquals(2, SeatAssignmentService.filterExcluded(all, List.of()).size());
        assertEquals(2, SeatAssignmentService.filterExcluded(all, null).size());
    }

    @Test
    void filterExcludedNullListReturnsEmpty() {
        assertTrue(SeatAssignmentService.filterExcluded(null, List.of(1L)).isEmpty());
    }

    @Test
    void filterExcludedAllExcludedReturnsEmpty() {
        List<com.contesthelper.model.Registration> all = List.of(reg(1L), reg(2L));
        assertTrue(SeatAssignmentService.filterExcluded(all, List.of(1L, 2L)).isEmpty());
    }

    // ==================== 机房可用性（assignSeatsForContest 集成测试） ====================
    // 这里只验证空映射/缺报名表时返回 result 形状；详细校验需要数据库，留在集成测试做
}
