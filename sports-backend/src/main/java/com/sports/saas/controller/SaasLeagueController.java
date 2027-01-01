package com.sports.saas.controller;

import com.sports.common.web.ApiResponse;
import com.sports.saas.service.SaasLeagueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 地区联赛管理：是否举办联赛、开启后建立联赛届并进入编排逻辑。 */
@RestController
@RequestMapping("/api/saas/leagues")
@RequiredArgsConstructor
@Tag(name = "SaaS 地区联赛", description = "地区联赛开关与进入赛程编排")
public class SaasLeagueController {

    private final SaasLeagueService leagueService;

    @GetMapping
    @Operation(summary = "查询可见地区组织的联赛配置")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.success(leagueService.list());
    }

    @PostMapping("/start")
    @Operation(summary = "开启联赛、创建或激活联赛届并返回编排入口")
    public ApiResponse<Map<String, Object>> start(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.success("联赛届已就绪，可进入编排", leagueService.start(body == null ? Map.of() : body));
    }
}
