package com.sports.service.arrange;

import com.sports.entity.arrange.Arrangement;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 编排视图拼装工具：道次单元格与组次容器（无状态，供编排门面与池化服务共用）。
 */
public final class ArrangementViews {

    private ArrangementViews() {
    }

    public static Map<String, Object> laneInfo(Arrangement arr) {
        Map<String, Object> laneInfo = new LinkedHashMap<>();
        laneInfo.put("lane", arr.getLane());
        // 田赛（track=false）的出场位次，落库于 position；径赛为 null（以 lane 表达道次）
        laneInfo.put("position", arr.getPosition());
        laneInfo.put("athleteId", arr.getAthlete().getId());
        laneInfo.put("athleteName", arr.getAthlete().getName());
        laneInfo.put("number", arr.getAthlete().getNumber());
        laneInfo.put("className", arr.getAthlete().getClassInfo() != null
                ? arr.getAthlete().getClassInfo().getName() : "未知");
        laneInfo.put("arrangementId", arr.getId());
        laneInfo.put("locked", Boolean.TRUE.equals(arr.getIsManual()));
        laneInfo.put("qualified", Boolean.TRUE.equals(arr.getQualified()));
        laneInfo.put("prelimRank", arr.getPrelimRank());
        laneInfo.put("prelimTime", arr.getPrelimTime());
        return laneInfo;
    }

    public static Map<String, Object> laneBrief(int heat, String grade, List<Map<String, Object>> lanesInHeat) {
        Map<String, Object> heatInfo = new LinkedHashMap<>();
        heatInfo.put("heat", heat);
        heatInfo.put("grade", grade);
        heatInfo.put("lanes", lanesInHeat);
        return heatInfo;
    }
}
