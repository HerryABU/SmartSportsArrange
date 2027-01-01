package com.sports.service.schedule.result;

import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.schedule.core.primitive.Unit;
import com.sports.service.system.SystemService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 报名批量预取回归：N 个 (项目×年级) 单元只触发 1 次批量查询，不再逐单元查库。 */
@ExtendWith(MockitoExtension.class)
@DisplayName("报名批量预取（消除 N+1）")
class ScheduleBuildBatchQueryTest {

    @Mock private EventRepository eventRepository;
    @Mock private RegistrationRepository registrationRepository;
    @Mock private SystemService systemService;

    private Event event(long id, String name) {
        return Event.builder().id(id).name(name).track(true).build();
    }

    private Registration reg(long athleteId, String grade, Event e) {
        Athlete a = Athlete.builder().id(athleteId).name("A" + athleteId).grade(grade).build();
        return Registration.builder().id(athleteId).athlete(a).event(e).status("approved").build();
    }

    @Test
    @DisplayName("同一项目拆成 3 个年级单元 → 只查 1 次批量，按年级正确分组")
    void oneBatchQueryForMultipleGradesOfOneEvent() {
        Event e = event(10L, "100米");
        List<Unit> units = List.of(
                new Unit(e, "高一"), new Unit(e, "高二"), new Unit(e, "高三"));
        when(registrationRepository.findApprovedByEventIds(any()))
                .thenReturn(List.of(
                        reg(1L, "高一", e), reg(2L, "高一", e),
                        reg(3L, "高二", e),
                        reg(4L, "高三", e), reg(5L, "高三", e), reg(6L, "高三", e)));

        ScheduleBuildComponent c = new ScheduleBuildComponent(
                eventRepository, registrationRepository, systemService);
        c.estimateDurations(units, 15, 10, 30);

        verify(registrationRepository, times(1)).findApprovedByEventIds(any());
        verify(registrationRepository, never()).findApprovedByEventId(any());
        assertEquals(2, units.get(0).participants);
        assertEquals(1, units.get(1).participants);
        assertEquals(3, units.get(2).participants);
        // 组数 = ceil(人数 / 每组人数)，默认 maxPerHeat=8，故各 1 组；athleteIds 必须带上
        assertEquals(java.util.Set.of(1L, 2L), units.get(0).athleteIds);
        assertEquals(java.util.Set.of(4L, 5L, 6L), units.get(2).athleteIds);
    }

    @Test
    @DisplayName("批量查询抛异常 → 回落逐项目查询，编排不中断且人数正确")
    void fallbackToPerEventWhenBatchFails() {
        Event e1 = event(10L, "100米");
        Event e2 = event(20L, "跳高");
        List<Unit> units = List.of(new Unit(e1, null), new Unit(e2, null));
        when(registrationRepository.findApprovedByEventIds(any()))
                .thenThrow(new RuntimeException("batch unsupported"));
        when(registrationRepository.findApprovedByEventId(10L)).thenReturn(List.of(reg(1L, "高一", e1)));
        when(registrationRepository.findApprovedByEventId(20L))
                .thenReturn(List.of(reg(2L, "高一", e2), reg(3L, "高一", e2)));

        ScheduleBuildComponent c = new ScheduleBuildComponent(
                eventRepository, registrationRepository, systemService);
        c.estimateDurations(units, 15, 10, 30);

        verify(registrationRepository, times(1)).findApprovedByEventId(10L);
        verify(registrationRepository, times(1)).findApprovedByEventId(20L);
        assertEquals(1, units.get(0).participants);
        assertEquals(2, units.get(1).participants);
    }
}
