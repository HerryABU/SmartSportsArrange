package com.sports.saas.repository;

import com.sports.saas.entity.SaasOrganization;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SaasOrganizationRepository extends JpaRepository<SaasOrganization, Long> {

    Optional<SaasOrganization> findByCode(String code);

    List<SaasOrganization> findByParentId(Long parentId);

    List<SaasOrganization> findByLevel(String level);

    boolean existsByCode(String code);
}
