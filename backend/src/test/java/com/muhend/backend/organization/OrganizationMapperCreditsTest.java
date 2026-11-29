package com.muhend.backend.organization;

import com.muhend.backend.auth.service.KeycloakAdminService;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.pricing.repository.PricingPlanRepository;
import com.muhend.backend.usage.model.UsageLog;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

@DisplayName("OrganizationMapper — calcul des crédits par endpoint (dont /recherche/comparer)")
class OrganizationMapperCreditsTest {

    @Test
    void computeCredits_compte5CreditsPourComparer() {
        OrganizationMapper mapper = new OrganizationMapper(
                mock(OrganizationUserRepository.class),
                mock(KeycloakAdminService.class),
                mock(UsageLogRepository.class),
                mock(PricingPlanRepository.class));
        ReflectionTestUtils.setField(mapper, "creditsPositions10", 15);
        ReflectionTestUtils.setField(mapper, "creditsPositions6", 10);
        ReflectionTestUtils.setField(mapper, "creditsCompare", 5);
        ReflectionTestUtils.setField(mapper, "creditsDecodep10", 5);
        ReflectionTestUtils.setField(mapper, "creditsDecode", 2);
        ReflectionTestUtils.setField(mapper, "creditsDefault", 1);

        UsageLog compareLog = new UsageLog();
        compareLog.setEndpoint("/recherche/comparer");

        UsageLog p10Log = new UsageLog();
        p10Log.setEndpoint("/recherche/positions10");

        UsageLog p6Log = new UsageLog();
        p6Log.setEndpoint("/recherche/positions6");

        assertEquals(5L, mapper.computeCredits(List.of(compareLog)));
        assertEquals(30L, mapper.computeCredits(List.of(p10Log, p6Log, compareLog)));
    }
}
