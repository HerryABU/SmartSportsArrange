package com.sports.saas.repository;

import com.sports.saas.entity.SaasExportRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SaasExportRequestRepository extends JpaRepository<SaasExportRequest, Long> {

    List<SaasExportRequest> findByOrganizationIdOrderByCreatedAtDesc(Long organizationId);

    List<SaasExportRequest> findAllByOrderByCreatedAtDesc();

    List<SaasExportRequest> findByStatusAndExpiresAtBefore(String status, java.time.LocalDateTime now);
}
