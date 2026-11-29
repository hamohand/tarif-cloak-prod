package com.muhend.backend.codesearch;

import com.muhend.backend.codesearch.controller.DecodeP10Controller;
import com.muhend.backend.codesearch.controller.DecodeP10Controller.DecodeBatchItem;
import com.muhend.backend.codesearch.controller.DecodeP10Controller.DecodeBatchRequest;
import com.muhend.backend.codesearch.model.DecodeResult;
import com.muhend.backend.codesearch.model.Hs6ComparisonResult;
import com.muhend.backend.codesearch.service.GuestDecodeQuotaService;
import com.muhend.backend.codesearch.service.TariffDecodeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DecodeP10ControllerBatchTest {

    private final TariffDecodeService decodeService = mock(TariffDecodeService.class);
    private final GuestDecodeQuotaService guestService = mock(GuestDecodeQuotaService.class);
    private final DecodeP10Controller controller = new DecodeP10Controller(decodeService, guestService);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate() {
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").claim("sub", "user-123").build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    @Test
    void guestsAreRejected() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.decodeBatch(new DecodeBatchRequest("DZ", List.of("0101")), new MockHttpServletRequest()));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verifyNoInteractions(decodeService);
    }

    @Test
    void rejectsEmptyTooLongOrUnknownRef() {
        authenticate();
        MockHttpServletRequest req = new MockHttpServletRequest();
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.decodeBatch(new DecodeBatchRequest("DZ", List.of(" ", "")), req)).getStatusCode());

        List<String> tooMany = new ArrayList<>(IntStream.rangeClosed(0, DecodeP10Controller.MAX_BATCH_CODES)
                .mapToObj(i -> "0101").toList());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.decodeBatch(new DecodeBatchRequest("DZ", tooMany), req)).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.decodeBatch(new DecodeBatchRequest("XX", List.of("0101")), req)).getStatusCode());
    }

    @Test
    void decodesEachCodeWithZoneRulesAndKeepsErrorsPerItem() {
        authenticate();
        DecodeResult dz = mock(DecodeResult.class);
        DecodeResult eu = mock(DecodeResult.class);
        when(decodeService.decode("0101219100", "DZ", true)).thenReturn(dz);
        when(decodeService.decode("01012100", "EU", true)).thenReturn(eu);
        when(decodeService.decode("9999", "DZ", true))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Code introuvable"));

        List<DecodeBatchItem> items = controller.decodeBatch(
                new DecodeBatchRequest("dz", List.of("0101219100", "01012100", "9999")),
                new MockHttpServletRequest()).getBody();

        assertNotNull(items);
        assertEquals(3, items.size());
        assertSame(dz, items.get(0).result());
        assertSame(eu, items.get(1).result());
        assertNull(items.get(2).result());
        assertEquals("Code introuvable", items.get(2).error());
        verify(decodeService, times(1)).checkRateLimit(anyString());
    }

    @Test
    void hs6AndCompareRefsUseDedicatedServices() {
        authenticate();
        DecodeResult hs = mock(DecodeResult.class);
        Hs6ComparisonResult cmp = mock(Hs6ComparisonResult.class);
        when(decodeService.decode("080410", "DZ", false)).thenReturn(hs);
        when(decodeService.compareHs6("080410")).thenReturn(cmp);

        List<DecodeBatchItem> hsItems = controller.decodeBatch(
                new DecodeBatchRequest("HS6", List.of("080410")), new MockHttpServletRequest()).getBody();
        List<DecodeBatchItem> cmpItems = controller.decodeBatch(
                new DecodeBatchRequest("COMPARE", List.of("080410")), new MockHttpServletRequest()).getBody();

        assertSame(hs, hsItems.get(0).result());
        assertSame(cmp, cmpItems.get(0).comparison());
        assertNull(cmpItems.get(0).error());
    }
}
