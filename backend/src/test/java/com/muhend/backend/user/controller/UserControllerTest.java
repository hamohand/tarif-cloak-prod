package com.muhend.backend.user.controller;

import com.muhend.backend.license.service.LicenseService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.organization.service.QuotaService;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private OrganizationService organizationService;

    @Mock
    private QuotaService quotaService;

    @Mock
    private PlanChangeService planChangeService;

    @Mock
    private UsageLogRepository usageLogRepository;

    @Mock
    private ObjectProvider<LicenseService> licenseServiceProvider;

    @InjectMocks
    private UserController userController;

    private OrganizationDto organization;

    @BeforeEach
    void setUp() {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .claim("sub", "user-123")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        organization = new OrganizationDto();
        organization.setId(1L);
        organization.setName("Test Org");
        organization.setPricingPlanId(5L);
        organization.setMonthlyPlanStartDate(LocalDate.now().minusDays(5));
        organization.setMonthlyPlanEndDate(LocalDate.now().plusDays(25));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void testGetMyQuota_ReturnsOrganizationMonthlyQuotaInsteadOfPlanQuota() {
        organization.setMonthlyQuota(500);
        when(organizationService.getOrganizationIdByUserId("user-123")).thenReturn(1L);
        when(organizationService.getOrganizationById(1L)).thenReturn(organization);
        when(quotaService.computeOrganizationCredits(eq(1L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(100L);
        when(quotaService.computeUserCredits(eq("user-123"), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(40L);

        ResponseEntity<Map<String, Object>> response = userController.getMyQuota();
        Map<String, Object> body = response.getBody();

        assertNotNull(body);
        assertEquals(500, body.get("monthlyQuota"));
        assertEquals(100L, body.get("currentUsage"));
        assertEquals(40L, body.get("personalUsage"));
        assertEquals(400L, body.get("remaining"));
        assertEquals(false, body.get("isUnlimited"));
    }

    @Test
    void testGetMyQuota_WhenOrganizationQuotaIsNull_ReturnsUnlimited() {
        organization.setMonthlyQuota(null);
        when(organizationService.getOrganizationIdByUserId("user-123")).thenReturn(1L);
        when(organizationService.getOrganizationById(1L)).thenReturn(organization);
        when(quotaService.computeOrganizationCredits(eq(1L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(120L);
        when(quotaService.computeUserCredits(eq("user-123"), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(50L);

        ResponseEntity<Map<String, Object>> response = userController.getMyQuota();
        Map<String, Object> body = response.getBody();

        assertNotNull(body);
        assertNull(body.get("monthlyQuota"));
        assertEquals(true, body.get("isUnlimited"));
        assertEquals(-1L, body.get("remaining"));
    }
}
