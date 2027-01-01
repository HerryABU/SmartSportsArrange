package com.sports.saas.service;

import com.sports.saas.entity.SaasAsyncTask;
import com.sports.saas.repository.SaasAsyncTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Supplier;

/** 真正执行异步任务的独立 Bean：避免 Spring @Async 同类自调用失效。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasAsyncTaskRunner {

    private final SaasAsyncTaskRepository repository;

    @Async
    public void execute(Long taskId, Supplier<Map<String, Object>> action) {
        SaasAsyncTask task = repository.findById(taskId).orElse(null);
        if (task == null) return;
        task.setStatus(SaasAsyncTask.STATUS_RUNNING);
        task.setProgress(20);
        task.setStartedAt(LocalDateTime.now());
        repository.save(task);
        try {
            Map<String, Object> result = action.get();
            task = repository.findById(taskId).orElse(task);
            task.setStatus(SaasAsyncTask.STATUS_SUCCESS);
            task.setProgress(100);
            task.setMessage(result == null ? "完成" : String.valueOf(result.getOrDefault("message", "完成")));
            if (result != null && result.get("archiveName") != null) {
                task.setResultPath(String.valueOf(result.get("archiveName")));
            }
            task.setFinishedAt(LocalDateTime.now());
            repository.save(task);
            log.info("[saas-task] 任务 {} 完成 type={} ref={}", taskId, task.getTaskType(), task.getRefId());
        } catch (Exception e) {
            task = repository.findById(taskId).orElse(task);
            task.setStatus(SaasAsyncTask.STATUS_FAILED);
            task.setMessage(e.getMessage() == null ? e.toString() : e.getMessage());
            task.setFinishedAt(LocalDateTime.now());
            repository.save(task);
            log.warn("[saas-task] 任务 {} 失败 type={} ref={}: {}", taskId, task.getTaskType(),
                    task.getRefId(), e.getMessage());
        }
    }
}
