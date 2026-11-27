package com.muhend.backend.email.service;

import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.pricing.dto.QuoteRequestDto;
import jakarta.mail.BodyPart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailServiceTest {

    @Mock
    private JavaMailSender mailSender;

    @Mock
    private TemplateEngine templateEngine;

    @InjectMocks
    private EmailService emailService;

    @BeforeEach
    void setUp() {
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        ReflectionTestUtils.setField(emailService, "fromEmail", "noreply@enclume-numerique.com");
        ReflectionTestUtils.setField(emailService, "fromName", "Enclume Numérique");
        ReflectionTestUtils.setField(emailService, "frontendUrl", "https://tarif.enclume-numerique.com");
        ReflectionTestUtils.setField(emailService, "smtpEnabled", true);
    }

    @Test
    void testSendNewQuoteRequestNotificationEmail_InvoiceActivation_ShouldAvoidSpamTriggers() throws Exception {
        String requestMessage = "Demande d'activation sur facture / virement bancaire :\n"
                + "- Forfait souhaité : Pro (49 EUR/mois)\n"
                + "- Entreprise : ACME (FR)";

        emailService.sendNewQuoteRequestNotificationEmail(
                "notifications@enclume-numerique.com",
                "Entreprise ACME",
                "client@gmail.com",
                42L,
                requestMessage
        );

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());

        MimeMessage sent = captor.getValue();
        sent.saveChanges();

        InternetAddress[] froms = (InternetAddress[]) sent.getFrom();
        InternetAddress[] tos = (InternetAddress[]) sent.getAllRecipients();
        assertNotNull(froms);
        assertEquals("noreply@enclume-numerique.com", froms[0].getAddress());
        assertNotNull(tos);
        assertEquals("notifications@enclume-numerique.com", tos[0].getAddress());
        assertNull(sent.getHeader("Reply-To"));

        assertNotNull(sent.getSentDate());
        assertArrayEquals(new String[]{"auto-generated"}, sent.getHeader("Auto-Submitted"));
        assertArrayEquals(new String[]{"All"}, sent.getHeader("X-Auto-Response-Suppress"));
        assertTrue(sent.getSubject().contains("Demande d'activation de forfait TCI"));

        String messageId = sent.getMessageID();
        assertNotNull(messageId);
        assertTrue(messageId.matches("<.+@enclume-numerique\\.com>"), "Unexpected Message-ID: " + messageId);

        assertTrue(sent.getContentType().toLowerCase().startsWith("multipart/alternative"),
                "Expected multipart/alternative, got: " + sent.getContentType());
        assertInstanceOf(MimeMultipart.class, sent.getContent());
        MimeMultipart multipart = (MimeMultipart) sent.getContent();

        String plainText = extractPartByType(multipart, "text/plain");
        String htmlText = extractPartByType(multipart, "text/html");
        assertNotNull(plainText);
        assertNotNull(htmlText);
        assertTrue(plainText.contains("client@gmail.com"));
        assertTrue(plainText.contains("https://tarif.enclume-numerique.com/admin/quote-requests"));
        assertTrue(htmlText.contains("mailto:client@gmail.com"));
        assertTrue(htmlText.contains("https://tarif.enclume-numerique.com/admin/quote-requests"));
    }

    @Test
    void testSendOtpEmail_ShouldSendMultipartAlternativeWithDomainMessageId() throws Exception {
        emailService.sendOtpEmail("user@example.com", "Alice", "123456");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());

        MimeMessage sent = captor.getValue();
        sent.saveChanges();

        String messageId = sent.getMessageID();
        assertNotNull(messageId);
        assertTrue(messageId.endsWith("@enclume-numerique.com>"));
        assertTrue(sent.getContentType().toLowerCase().startsWith("multipart/alternative"));

        MimeMultipart multipart = (MimeMultipart) sent.getContent();
        String plainText = extractPartByType(multipart, "text/plain");
        String htmlText = extractPartByType(multipart, "text/html");
        assertNotNull(plainText);
        assertNotNull(htmlText);
        assertTrue(plainText.contains("123456"));
        assertTrue(htmlText.contains("123456"));
    }

    @Test
    void testSendWireTransferActivationRequestEmail_ShouldIncludeMachineParseableBlockWithoutWordFacture() throws Exception {
        QuoteRequestDto dto = new QuoteRequestDto();
        dto.setId(42L);
        dto.setOrganizationId(15L);
        dto.setOrganizationName("ACME Export");
        dto.setContactName("Claire Martin");
        dto.setContactEmail("claire@acme.fr");
        dto.setPricingPlanId(4L);
        dto.setPricingPlanName("Pro");
        dto.setBillingPeriod(BillingPeriod.ANNUAL);
        dto.setAmount(BigDecimal.valueOf(490));
        dto.setCurrency("EUR");
        dto.setPaymentReference("TCI-2026-0042");
        dto.setMessage("Activation demandée pour 1 an.");

        emailService.sendWireTransferActivationRequestEmail("notifications@enclume-numerique.com", dto);

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());

        MimeMessage sent = captor.getValue();
        sent.saveChanges();
        assertEquals("notifications@enclume-numerique.com", ((InternetAddress[]) sent.getAllRecipients())[0].getAddress());
        assertNull(sent.getHeader("Reply-To"));
        assertFalse(sent.getSubject().toLowerCase().contains("facture"));
        assertTrue(sent.getSubject().contains("TCI-2026-0042"));

        MimeMultipart multipart = (MimeMultipart) sent.getContent();
        String plainText = extractPartByType(multipart, "text/plain");
        String htmlText = extractPartByType(multipart, "text/html");
        assertNotNull(plainText);
        assertNotNull(htmlText);
        assertFalse(plainText.toLowerCase().contains("facture"));
        assertFalse(htmlText.toLowerCase().contains("facture"));
        assertTrue(plainText.contains("--- TCI_ACTIVATION_DATA_START ---"));
        assertTrue(plainText.contains("PAYMENT_REFERENCE=TCI-2026-0042"));
        assertTrue(plainText.contains("BILLING_PERIOD=ANNUAL"));
        assertTrue(plainText.contains("POST https://tarif.enclume-numerique.com/api/quote-requests/42/activate"));
        assertTrue(plainText.contains("https://tarif.enclume-numerique.com/admin/activation-requests"));
        assertTrue(plainText.contains("JSON={\"requestId\":42"));
    }

    @Test
    void testSendPlanActivatedEmail_ShouldSendConfirmationDatesWithoutWordFacture() throws Exception {
        emailService.sendPlanActivatedEmail(
                "client@acme.fr",
                "ACME Export",
                "Pro",
                BillingPeriod.ANNUAL,
                LocalDate.of(2026, 3, 15),
                LocalDate.of(2027, 3, 14),
                2000,
                "TCI-2026-0042");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());

        MimeMessage sent = captor.getValue();
        sent.saveChanges();
        assertFalse(sent.getSubject().toLowerCase().contains("facture"));
        MimeMultipart multipart = (MimeMultipart) sent.getContent();
        String plainText = extractPartByType(multipart, "text/plain");
        String htmlText = extractPartByType(multipart, "text/html");
        assertNotNull(plainText);
        assertNotNull(htmlText);
        assertTrue(plainText.contains("du 15/03/2026 au 14/03/2027 inclus"));
        assertTrue(plainText.contains("TCI-2026-0042"));
        assertFalse(plainText.toLowerCase().contains("facture"));
        assertFalse(htmlText.toLowerCase().contains("facture"));
    }

    private String extractPartByType(MimeMultipart multipart, String mimeType) throws Exception {
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            if (part.isMimeType(mimeType)) {
                return String.valueOf(part.getContent());
            }
        }
        return null;
    }
}
