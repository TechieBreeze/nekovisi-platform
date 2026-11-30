import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'

import RoomAccordion from '@/components/contests/RoomAccordion.vue'
import type { RoomAssignmentGroup } from '@/types/contest'

describe('RoomAccordion 2D irregular seat map', () => {
  it('renders irregular segmented layout with aisles, unnumbered placeholder seats, and assigned group seats', async () => {
    const rooms: RoomAssignmentGroup[] = [
      {
        room_id: 1,
        room_name: '图文 301（分段）',
        total_seats: 2,
        assigned_count: 1,
        seats: [
          { id: 101, x: 1, y: 1, seat_no: 1 },
          // x=2 is an empty aisle!
          { id: 102, x: 3, y: 1, seat_no: 2 },
          { id: 103, x: 1, y: 2, seat_no: null }, // broken placeholder
        ],
        assignments: [
          {
            id: 1,
            seat_id: 101,
            seat_label: '1',
            seat_no: 1,
            room_id: 1,
            room_name: '图文 301（分段）',
            registration_id: 11,
            registration_data: {
              name: '锦绣松江',
              school: '东华大学',
              __source__: '正式组',
            },
          },
        ],
      },
    ]

    const wrapper = mount(RoomAccordion, {
      props: {
        rooms,
        unassignedCount: 1,
        sourceGroups: { 正式组: '正式组' },
      },
    })

    // Expand room accordion
    await wrapper.find('button').trigger('click')
    expect(wrapper.text()).toContain('平面图')
    expect(wrapper.text()).toContain('明细表')
    expect(wrapper.text()).toContain('锦绣松江')
    expect(wrapper.text()).toContain('故障/占位')
    expect(wrapper.text()).toContain('还有 1 名选手未分配座位')

    // Verify 3 rendered seat buttons (skipping empty aisle at x=2,y=1)
    const seatButtons = wrapper.findAll('button[title*="座位"], button[title*="占位座"]')
    expect(seatButtons).toHaveLength(3)
    expect(seatButtons.some((b) => (b.attributes('title') ?? '').includes('东华大学 - 锦绣松江'))).toBe(true)
    expect(seatButtons.some((b) => (b.attributes('title') ?? '').includes('未编号/故障占位座'))).toBe(true)

    wrapper.unmount()
  })
})
