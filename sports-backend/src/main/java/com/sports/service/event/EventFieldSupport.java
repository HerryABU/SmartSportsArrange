package com.sports.service.event;

import com.sports.entity.event.Event;
import com.sports.repository.event.EventRepository;
import org.springframework.beans.BeanUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 项目字段规则与生命周期的共享工具：软删复活、表格2 语义联动、默认值补齐。
 * 供 {@code EventService}、{@code EventImportExportService}、{@code EventPresetService} 复用同一口径。
 */
public final class EventFieldSupport {

    private EventFieldSupport() {
    }

    /**
     * 若同名 code 存在软删行，则复用其原 id 复活并覆写字段，避免撞 code 唯一索引。
     * @return 复活后的项目；没有软删行时返回 null
     */
    public static Event reviveIfDeleted(EventRepository eventRepository, Event fresh) {
        String code = fresh.getCode();
        if (code == null || code.isBlank()) return null;
        List<Event> deleted = eventRepository.findDeletedByCode(code);
        if (deleted.isEmpty()) return null;
        Event old = deleted.get(0);
        if (eventRepository.restore(old.getId()) <= 0) return null;
        Event target = eventRepository.findById(old.getId())
                .orElseThrow(() -> new IllegalStateException("项目恢复失败: " + old.getId()));
        BeanUtils.copyProperties(fresh, target, "id", "createdAt", "deletedAt");
        target.setUpdatedAt(LocalDateTime.now());
        return eventRepository.save(target);
    }

    /**
     * 表格2 语义联动：径赛/田赛 决定 类别、道次、调度模式；团体人数决定是否团体赛。
     * 保证 defaultLanes（历史字段）与 laneCount（表格2 字段）始终一致。
     */
    public static void syncDerivedFields(Event e) {
        boolean isTrack = !Boolean.FALSE.equals(e.getTrack());

        if (e.getTeamMembers() != null && e.getTeamMembers() > 0) {
            e.setTeam(true);
        }
        if (Boolean.FALSE.equals(e.getTeam())) {
            e.setTeamMembers(0);
        }

        if (isTrack) {
            if (e.getCategory() == null || e.getCategory().isBlank()) e.setCategory("径赛");
            int lanes = e.getLaneCount() != null && e.getLaneCount() > 0 ? e.getLaneCount() : 8;
            e.setLaneCount(lanes);
            e.setDefaultLanes(lanes);
            if (e.getMaxPerHeat() == null) e.setMaxPerHeat(lanes);
        } else {
            // 田赛：不占道次，道次固定为 0
            if (e.getCategory() == null || e.getCategory().isBlank()) e.setCategory("田赛");
            e.setLaneCount(0);
            e.setDefaultLanes(1);
            e.setMaxPerHeat(1);
        }
    }

    /** 新建项目时补齐默认值 */
    public static void applyEventDefaults(Event e) {
        if (e.getTrack() == null) {
            // 未显式指定时，按类别推断：田赛→false，其余（含径赛）→true
            e.setTrack(!"田赛".equals(e.getCategory()));
        }
        if (e.getLaneCount() == null) {
            e.setLaneCount(e.getDefaultLanes() != null ? e.getDefaultLanes() : 8);
        }
        if (e.getTeam() == null) e.setTeam(false);
        if (e.getTeamMembers() == null) e.setTeamMembers(0);
        if (e.getAdvanceCount() == null) e.setAdvanceCount(8);
        syncDerivedFields(e);
    }
}
