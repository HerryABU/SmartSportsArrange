package com.sports.saas;

import com.sports.common.web.BusinessException;
import com.sports.dto.request.LoginRequest;
import com.sports.entity.user.User;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import com.sports.saas.service.SaasAccessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/** 双登录入口准入规则：上级 ID、区组织代码、组织审核状态与单机构开关。 */
@ExtendWith(MockitoExtension.class)
class SaasAccessServiceTest {

    @Mock
    private SaasOrganizationRepository orgRepository;

    private final SaasProperties properties = new SaasProperties();

    private SaasAccessService service() {
        return new SaasAccessService(properties, orgRepository);
    }

    @Test
    void singleOrgModeSkipsAllChecks() {
        properties.setEnabled(false);
        User u = User.builder().username("admin").role("ROLE_TEACHER").build();
        assertDoesNotThrow(() -> service().verifyLogin(new LoginRequest(), u));
    }

    @Test
    void adminWithParentRequiresParentId() {
        properties.setEnabled(true);
        SaasOrganization unit = SaasOrganization.builder()
                .id(2L).code("UNIT_A").level(SaasOrganization.LEVEL_UNIT)
                .parentId(1L).status(SaasOrganization.STATUS_ACTIVE).build();
        when(orgRepository.findById(2L)).thenReturn(Optional.of(unit));
        User admin = User.builder().username("ua").role("ROLE_UNIT_ADMIN").orgId(2L).build();
        LoginRequest req = LoginRequest.builder().entry(LoginRequest.ENTRY_ADMIN).build();
        assertThrows(BusinessException.class, () -> service().verifyLogin(req, admin));

        req.setParentId(1L);
        assertDoesNotThrow(() -> service().verifyLogin(req, admin));
    }

    @Test
    void unitEntryRequiresMatchingRegionWhenParentExists() {
        properties.setEnabled(true);
        SaasOrganization region = SaasOrganization.builder()
                .id(1L).code("REGION_X").level(SaasOrganization.LEVEL_REGION)
                .status(SaasOrganization.STATUS_ACTIVE).build();
        SaasOrganization unit = SaasOrganization.builder()
                .id(2L).code("UNIT_A").level(SaasOrganization.LEVEL_UNIT)
                .parentId(1L).parentCode("REGION_X").status(SaasOrganization.STATUS_ACTIVE).build();
        when(orgRepository.findByCode("UNIT_A")).thenReturn(Optional.of(unit));
        when(orgRepository.findById(1L)).thenReturn(Optional.of(region));
        User teacher = User.builder().username("t1").role("ROLE_TEACHER").orgId(2L).orgCode("UNIT_A").build();

        LoginRequest req = LoginRequest.builder()
                .entry(LoginRequest.ENTRY_UNIT).unitCode("UNIT_A").build();
        assertThrows(BusinessException.class, () -> service().verifyLogin(req, teacher));

        req.setRegionCode("REGION_WRONG");
        assertThrows(BusinessException.class, () -> service().verifyLogin(req, teacher));

        req.setRegionCode("REGION_X");
        assertDoesNotThrow(() -> service().verifyLogin(req, teacher));
    }

    @Test
    void standaloneUnitAllowsBlankRegionCode() {
        properties.setEnabled(true);
        SaasOrganization unit = SaasOrganization.builder()
                .id(3L).code("SOLO").level(SaasOrganization.LEVEL_UNIT)
                .status(SaasOrganization.STATUS_ACTIVE).build();
        when(orgRepository.findByCode("SOLO")).thenReturn(Optional.of(unit));
        User teacher = User.builder().username("t2").role("ROLE_TEACHER").orgId(3L).orgCode("SOLO").build();
        LoginRequest req = LoginRequest.builder()
                .entry(LoginRequest.ENTRY_UNIT).unitCode("SOLO").build();
        assertDoesNotThrow(() -> service().verifyLogin(req, teacher));
    }

    @Test
    void pendingOrganizationCannotLogin() {
        properties.setEnabled(true);
        SaasOrganization region = SaasOrganization.builder()
                .id(1L).code("REGION_P").level(SaasOrganization.LEVEL_REGION)
                .status(SaasOrganization.STATUS_PENDING).build();
        when(orgRepository.findById(1L)).thenReturn(Optional.of(region));
        User admin = User.builder().username("ra").role("ROLE_REGION_ADMIN").orgId(1L).build();
        assertThrows(BusinessException.class,
                () -> service().verifyLogin(LoginRequest.builder().entry(LoginRequest.ENTRY_ADMIN).build(), admin));
    }
}
