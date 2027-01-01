package com.sports.dto.result;

import com.sports.entity.athlete.Athlete;
import com.sports.entity.result.Result;

import java.time.LocalDateTime;

/**
 * 成绩列表查询的扁平视图对象（替代 {@code List<Map<String, Object>>}）。
 *
 * <p>在 {@code open-in-view=false} 下先把实体关联字段摊平，避免懒加载序列化异常；
 * 字段名与旧 Map 输出逐项一致，前端与导出链路无需改动。</p>
 */
public record ResultVo(
        Long id,
        Long eventId,
        Long athleteId,
        String athleteName,
        String number,
        String className,
        String grade,
        String round,
        Integer heat,
        Integer lane,
        Integer laneNumber,
        String rawTime,
        Double timeSeconds,
        Integer heatRank,
        Integer rank,
        Integer totalRank,
        Double score,
        Double points,
        String status,
        String remark,
        LocalDateTime enteredAt
) {
    public static ResultVo from(Result r) {
        Athlete a = r.getAthlete();
        return new ResultVo(
                r.getId(),
                r.getEvent() != null ? r.getEvent().getId() : null,
                a != null ? a.getId() : null,
                a != null ? a.getName() : null,
                a != null ? a.getNumber() : null,
                a != null && a.getClassInfo() != null ? a.getClassInfo().getName() : null,
                a != null ? a.getGrade() : null,
                r.getRound(),
                r.getHeat(),
                r.getLane(),
                r.getLane(),
                r.getRawTime(),
                r.getTimeSeconds(),
                r.getHeatRank(),
                r.getTotalRank(),
                r.getTotalRank(),
                r.getScore(),
                r.getScore(),
                r.getStatus(),
                r.getRemark(),
                r.getEnteredAt()
        );
    }
}
