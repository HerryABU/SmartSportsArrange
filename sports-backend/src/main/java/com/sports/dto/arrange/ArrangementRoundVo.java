package com.sports.dto.arrange;

import java.util.List;
import java.util.Map;

/**
 * 编排结果中的单个赛次（预赛/决赛）视图。
 *
 * <p>{@code heats} 内部的道次单元格与裁判/预留空位字段由各业务服务动态拼装，
 * 因此保留为 Map 列表，避免把展示层的动态扩展字段固化进领域契约。</p>
 */
public record ArrangementRoundVo(
        String round,
        List<Map<String, Object>> heats,
        Integer version,
        Map<String, Object> statistics
) {
}
