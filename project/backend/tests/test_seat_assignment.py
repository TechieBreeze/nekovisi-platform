"""座位分配服务单元测试 — weighted_distribute + assign_seats_for_contest"""

import pytest

from app.services.seat_assignment import weighted_distribute


class TestWeightedDistribute:
    """Hamilton 最大余数法加权分配测试"""

    def test_exact_proportional(self):
        """容量恰好整除时精确按比例分配"""
        result = weighted_distribute(100, {1: 60, 2: 40})
        assert result == {1: 60, 2: 40}
        assert sum(result.values()) == 100

    def test_remainder_distribution(self):
        """余数分配给小数部分最大的机房"""
        result = weighted_distribute(10, {1: 3, 2: 3, 3: 4})
        assert sum(result.values()) == 10
        # 精确配额: {1: 3.0, 2: 3.0, 3: 4.0} → 无余数
        assert result == {1: 3, 2: 3, 3: 4}

    def test_remainder_with_fractions(self):
        """有余数时按最大余数法分配"""
        # 7 人分配到 {1: 3, 2: 3} → 配额 3.5, 3.5 → 各取3，余1
        # 余数相同时按排序顺序分配
        result = weighted_distribute(7, {1: 3, 2: 3})
        assert sum(result.values()) == 7
        assert result[1] + result[2] == 7
        # 两个机房容量相同，各分3.5，取整各3，余1给第一个
        assert result[1] in (3, 4)
        assert result[2] in (3, 4)

    def test_single_room(self):
        """单机房时全部分配到该机房"""
        result = weighted_distribute(50, {1: 100})
        assert result == {1: 50}

    def test_zero_total(self):
        """总人数为0时返回全0"""
        result = weighted_distribute(0, {1: 60, 2: 40})
        assert result == {1: 0, 2: 0}

    def test_empty_rooms(self):
        """无机房时返回空"""
        result = weighted_distribute(10, {})
        assert result == {}

    def test_zero_capacity(self):
        """所有机房容量为0时返回全0"""
        result = weighted_distribute(10, {1: 0, 2: 0})
        assert result == {1: 0, 2: 0}

    def test_uneven_distribution(self):
        """不均匀容量的分配"""
        # 10 人分配到 {1: 1, 2: 9} → 配额 1.0, 9.0
        result = weighted_distribute(10, {1: 1, 2: 9})
        assert result == {1: 1, 2: 9}
        assert sum(result.values()) == 10

    def test_large_numbers(self):
        """大数量分配保持精确"""
        result = weighted_distribute(1000, {1: 300, 2: 300, 3: 400})
        assert sum(result.values()) == 1000
        assert result == {1: 300, 2: 300, 3: 400}

    def test_sum_always_equals_total(self):
        """各种情况下总和始终等于 total"""
        test_cases = [
            (13, {1: 5, 2: 5, 3: 5}),
            (17, {1: 10, 2: 7, 3: 3}),
            (99, {1: 33, 2: 33, 3: 34}),
            (1, {1: 50, 2: 50}),
        ]
        for total, caps in test_cases:
            result = weighted_distribute(total, caps)
            assert sum(result.values()) == total, f"Failed for total={total}, caps={caps}"

    def test_allocation_respects_capacity(self):
        """分配不超过机房容量"""
        result = weighted_distribute(5, {1: 3, 2: 3, 3: 4})
        for room_id, count in result.items():
            assert count <= {1: 3, 2: 3, 3: 4}[room_id]
