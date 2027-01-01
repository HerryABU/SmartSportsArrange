package com.sports.saas.repository;

import com.sports.saas.entity.SaasOnboardingRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SaasOnboardingRequestRepository extends JpaRepository<SaasOnboardingRequest, Long> {

    List<SaasOnboardingRequest> findAllByOrderByCreatedAtDesc();

    List<SaasOnboardingRequest> findByOrganizationCodeOrderByCreatedAtDesc(String organizationCode);
}
