package com.sports.saas.service;

import com.sports.saas.entity.SaasAsyncTask;
import com.sports.saas.repository.SaasAsyncTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** SaaS 异步任务提交与查询。 */
@Service
@RequiredArgsConstructor
public class SaasAsyncTaskService {

    private final SaasAsyncTaskRepository repository;
    private final SaasAsyncTaskRunner runner;

    public Map<String, Object> submit(String taskType, Long refId, String organizationCode,
                                      String createdBy, Supplier<Map<String, Object>> action) {
        SaasAsyncTask task = repository.save(SaasAsyncTask.builder()
                .taskType(taskType)
                .refId(refId)
                .organizationCode(organizationCode)
                .createdBy(createdBy)
                .status(SaasAsyncTask.STATUS_PENDING)
                .progress(0)
                .message("排队中")
                .build());
        runner.execute(task.getId(), action);
        return toMap(task);
    }

    public List<Map<String, Object>> list(String organizationCode, boolean serverAdmin) {
        List<SaasAsyncTask> rows = serverAdmin || organizationCode == null
                ? repository.findAllByOrderByCreatedAtDesc()
                : repository.findByOrganizationCodeOrderByCreatedAtDesc(organizationCode);
        return rows.stream().map(this::toMap).toList();
    }

    public Map<String, Object> get(Long id) {
        return toMap(repository.findById(id).orElseThrow(() ->
                new IllegalArgumentException("异步任务不存在: " + id)));
    }

    private Map<String, Object> toMap(SaasAsyncTask t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("taskType", t.getTaskType());
        m.put("refId", t.getRefId());
        m.put("organizationCode", t.getOrganizationCode());
        m.put("status", t.getStatus());
        m.put("progress", t.getProgress());
        m.put("message", t.getMessage());
        m.put("resultPath", t.getResultPath());
        m.put("createdBy", t.getCreatedBy());
        m.put("createdAt", t.getCreatedAt());
        m.put("startedAt", t.getStartedAt());
        m.put("finishedAt", t.getFinishedAt());
        return m;
    }
}
