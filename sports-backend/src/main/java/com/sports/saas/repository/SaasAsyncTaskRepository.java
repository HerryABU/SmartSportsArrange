package com.sports.saas.repository;

import com.sports.saas.entity.SaasAsyncTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SaasAsyncTaskRepository extends JpaRepository<SaasAsyncTask, Long> {

    List<SaasAsyncTask> findAllByOrderByCreatedAtDesc();

    List<SaasAsyncTask> findByOrganizationCodeOrderByCreatedAtDesc(String organizationCode);
}
