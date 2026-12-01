package com.muhend.backend.payment;

import com.muhend.backend.auth.service.KeycloakRoleInitializer;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.invoice.service.InvoicePdfService;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.CollaboratorService;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.ProcessedWebhookEventRepository;
import com.muhend.backend.pricing.model.PricingPlan;
import com.muhend.backend.pricing.repository.PricingPlanRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Test E2E complet contre PostgreSQL 16 réel (Flyway V0..V47 + Hibernate ddl-auto=validate +
 * Spring Security + HTTP réel sur /payments/providers-status, /webhooks/chargily et /webhooks/stripe).
 *
 * Activé uniquement lorsque la variable d'environnement TCI_E2E_PG_URL est renseignée.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "TCI_E2E_PG_URL", matches = ".+")
class OnlinePaymentWebhookE2ETest {

    private static final String TEST_CHARGILY_SECRET = "test_sk_e2e_123";
    private static final String TEST_STRIPE_SECRET = "sk_test_e2e_123";
    private static final String TEST_STRIPE_PUB = "pk_test_e2e_123";
    private static final String TEST_STRIPE_WHSEC = "whsec_e2e_123";

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TCI_E2E_PG_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TCI_E2E_PG_USER", "tci_user"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TCI_E2E_PG_PASS", "tci_pass"));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "false");
        registry.add("chargily.secret-key", () -> TEST_CHARGILY_SECRET);
        registry.add("chargily.webhook-secret", () -> "");
        registry.add("chargily.api-url", () -> "https://pay.chargily.net/test/api/v2");
        registry.add("stripe.secret-key", () -> TEST_STRIPE_SECRET);
        registry.add("stripe.publishable-key", () -> TEST_STRIPE_PUB);
        registry.add("stripe.webhook-secret", () -> TEST_STRIPE_WHSEC);
    }

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private KeycloakRoleInitializer keycloakRoleInitializer;

    @MockitoBean
    private EmailService emailService;

    @MockitoBean
    private CollaboratorService collaboratorService;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private PricingPlanRepository pricingPlanRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private InvoicePdfService invoicePdfService;

    @Autowired
    private ProcessedWebhookEventRepository processedWebhookEventRepository;

    @Autowired
    private PlanChangeService planChangeService;

    @Test
    void fullChargilyAndStripeWebhookLifecycle_withFlywayV47AndIdempotency() throws Exception {
        // 0. Flyway V47 + V48 appliquées + endpoints publics OK
        Boolean v47Success = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '47'", Boolean.class);
        assertThat(v47Success).isTrue();
        Boolean v48Success = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '48'", Boolean.class);
        assertThat(v48Success).isTrue();

        ResponseEntity<Map> statusResp = restTemplate.getForEntity("/payments/providers-status", Map.class);
        assertThat(statusResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(statusResp.getBody()).containsEntry("chargilyConfigured", true);
        assertThat(statusResp.getBody()).containsEntry("stripeConfigured", true);

        ResponseEntity<Map> wireResp = restTemplate.getForEntity("/payments/wire-transfer-info", Map.class);
        assertThat(wireResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Récupérer un plan payant DZD et un plan payant EUR issus des migrations Flyway
        List<PricingPlan> allPlans = pricingPlanRepository.findAll();
        PricingPlan dzPlan = allPlans.stream()
                .filter(p -> "DZD".equalsIgnoreCase(p.getCurrency())
                        && p.getPricePerMonth() != null
                        && p.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Aucun plan payant DZD trouvé après Flyway"));
        PricingPlan euPlan = allPlans.stream()
                .filter(p -> "EUR".equalsIgnoreCase(p.getCurrency())
                        && p.getPricePerMonth() != null
                        && p.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Aucun plan payant EUR trouvé après Flyway"));

        // Nettoyage idempotent en cas de réexécution sur une même base
        jdbcTemplate.update("DELETE FROM processed_webhook_event WHERE event_id LIKE 'evt_%_e2e_%'");
        jdbcTemplate.update("UPDATE invoice SET payment_id = NULL WHERE invoice_number LIKE 'INV-E2E-%' OR organization_email IN ('e2e-dz@example.com', 'e2e-eu@example.com')");
        jdbcTemplate.update("UPDATE payment SET invoice_id = NULL WHERE organization_id IN (SELECT id FROM organization WHERE email IN ('e2e-dz@example.com', 'e2e-eu@example.com'))");
        jdbcTemplate.update("DELETE FROM payment WHERE organization_id IN (SELECT id FROM organization WHERE email IN ('e2e-dz@example.com', 'e2e-eu@example.com'))");
        jdbcTemplate.update("DELETE FROM invoice WHERE invoice_number LIKE 'INV-E2E-%' OR organization_email IN ('e2e-dz@example.com', 'e2e-eu@example.com')");
        jdbcTemplate.update("DELETE FROM organization WHERE email IN ('e2e-dz@example.com', 'e2e-eu@example.com')");

        // Créer 2 organisations de test (DZ & EU) + 2 factures PENDING
        Organization orgDz = new Organization();
        orgDz.setName("E2E Org Algérie");
        orgDz.setEmail("e2e-dz@example.com");
        orgDz.setAddress("Alger");
        orgDz.setCountry("DZ");
        orgDz.setPhone("0550112233");
        orgDz.setMarketVersion("DZ");
        orgDz.setEnabled(true);
        orgDz = organizationRepository.saveAndFlush(orgDz);

        Organization orgEu = new Organization();
        orgEu.setName("E2E Org Europe");
        orgEu.setEmail("e2e-eu@example.com");
        orgEu.setAddress("Paris");
        orgEu.setCountry("FR");
        orgEu.setPhone("0600112233");
        orgEu.setMarketVersion("DEFAULT");
        orgEu.setEnabled(true);
        orgEu = organizationRepository.saveAndFlush(orgEu);

        Invoice pendingDzInvoice = createPendingInvoice(orgDz, "INV-E2E-DZ-001", new BigDecimal("9900.00"));
        Invoice pendingEuInvoice = createPendingInvoice(orgEu, "INV-E2E-EU-001", new BigDecimal("29.00"));

        // =====================================================================
        // PARTIE A : CHARGILY PAY (DZD) — signature, activation ANNUAL, idempotence, facture, échec
        // =====================================================================
        long dzAnnualAmount = dzPlan.getPricePerYear() != null
                ? dzPlan.getPricePerYear().longValue()
                : dzPlan.getPricePerMonth().multiply(BigDecimal.TEN).longValue();

        String chgPlanPayload = """
                {"id":"evt_chg_e2e_plan_1","type":"checkout.paid","data":{"id":"chk_e2e_dz_1","amount":%d,"currency":"dzd","payment_method":"edahabia","metadata":{"organization_id":"%d","pricing_plan_id":"%d","billing_period":"ANNUAL"}}}
                """.formatted(dzAnnualAmount, orgDz.getId(), dzPlan.getId()).trim();

        // A1. Signature invalide -> 400
        ResponseEntity<String> chgBadSig = postWebhook("/webhooks/chargily", chgPlanPayload, "signature", "deadbeef");
        assertThat(chgBadSig.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // A2. Signature HMAC-SHA256 valide (repli sur CHARGILY_SECRET_KEY car webhook-secret vide) -> 200
        String chgPlanSig = hmacSha256Hex(TEST_CHARGILY_SECRET, chgPlanPayload);
        ResponseEntity<String> chgOk = postWebhook("/webhooks/chargily", chgPlanPayload, "signature", chgPlanSig);
        assertThat(chgOk.getStatusCode()).isEqualTo(HttpStatus.OK);

        Organization dzReloaded = organizationRepository.findById(orgDz.getId()).orElseThrow();
        assertThat(dzReloaded.getPricingPlanId()).isEqualTo(dzPlan.getId());
        assertThat(dzReloaded.getBillingPeriod()).isEqualTo(BillingPeriod.ANNUAL);
        assertThat(dzReloaded.getSubscriptionStartDate()).isEqualTo(LocalDate.now());
        assertThat(dzReloaded.getSubscriptionEndDate()).isEqualTo(LocalDate.now().plusYears(1).minusDays(1));
        assertThat(dzReloaded.getMonthlyQuota()).isEqualTo(dzPlan.getMonthlyQuota());
        assertThat(planChangeService.canOrganizationMakeRequests(orgDz.getId())).isTrue();

        List<Payment> dzPayments = paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgDz.getId());
        assertThat(dzPayments).hasSize(1);
        assertThat(dzPayments.get(0).getStatus()).isEqualTo(Payment.PaymentStatus.SUCCEEDED);
        assertThat(dzPayments.get(0).getCurrency()).isEqualTo("DZD");
        assertThat(dzPayments.get(0).getInvoiceId()).isNotNull();

        Invoice autoDzInvoice = invoiceRepository.findById(dzPayments.get(0).getInvoiceId()).orElseThrow();
        assertThat(autoDzInvoice.getStatus()).isEqualTo(Invoice.InvoiceStatus.PAID);
        assertThat(autoDzInvoice.getInvoiceNumber()).contains("-ONLINE");
        assertThat(autoDzInvoice.getCurrency()).isEqualTo("DZD");
        byte[] dzPdf = invoicePdfService.generatePdf(invoiceService.getInvoiceById(autoDzInvoice.getId()));
        assertThat(dzPdf).isNotEmpty();

        assertThat(processedWebhookEventRepository.existsByProviderAndEventId("chargily", "evt_chg_e2e_plan_1")).isTrue();
        verify(emailService, times(1)).sendPlanActivatedEmail(
                eq("e2e-dz@example.com"), eq("E2E Org Algérie"), eq(dzPlan.getName()),
                eq(BillingPeriod.ANNUAL), eq(LocalDate.now()), eq(LocalDate.now().plusYears(1).minusDays(1)),
                eq(dzPlan.getMonthlyQuota()), contains("Chargily chk_e2e_dz_1"));

        // A3. Doublon retry même event_id -> 200, aucun doublon en BDD ni d'email
        ResponseEntity<String> chgDup = postWebhook("/webhooks/chargily", chgPlanPayload, "signature", chgPlanSig);
        assertThat(chgDup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgDz.getId())).hasSize(1);
        verify(emailService, times(1)).sendPlanActivatedEmail(
                eq("e2e-dz@example.com"), any(), any(), any(), any(), any(), any(), any());

        // A4. Paiement Chargily d'une facture locale PENDING -> PAID
        String chgInvPayload = """
                {"id":"evt_chg_e2e_inv_1","type":"checkout.paid","data":{"id":"chk_e2e_dz_inv_1","amount":9900,"currency":"dzd","payment_method":"cib","metadata":{"organization_id":"%d","invoice_id":"%d"}}}
                """.formatted(orgDz.getId(), pendingDzInvoice.getId()).trim();
        ResponseEntity<String> chgInvResp = postWebhook("/webhooks/chargily", chgInvPayload,
                "signature", hmacSha256Hex(TEST_CHARGILY_SECRET, chgInvPayload));
        assertThat(chgInvResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        Invoice dzInvAfter = invoiceRepository.findById(pendingDzInvoice.getId()).orElseThrow();
        assertThat(dzInvAfter.getStatus()).isEqualTo(Invoice.InvoiceStatus.PAID);
        assertThat(dzInvAfter.getPaymentProvider()).isEqualTo("chargily");
        assertThat(dzInvAfter.getPaymentId()).isNotNull();

        // A5. Échec Chargily (checkout.failed) -> tracé FAILED sans altérer l'abonnement
        String chgFailPayload = """
                {"id":"evt_chg_e2e_fail_1","type":"checkout.failed","data":{"id":"chk_e2e_dz_fail_1","amount":9900,"currency":"dzd","metadata":{"organization_id":"%d"}}}
                """.formatted(orgDz.getId()).trim();
        ResponseEntity<String> chgFailResp = postWebhook("/webhooks/chargily", chgFailPayload,
                "signature", hmacSha256Hex(TEST_CHARGILY_SECRET, chgFailPayload));
        assertThat(chgFailResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgDz.getId()))
                .filteredOn(p -> p.getStatus() == Payment.PaymentStatus.FAILED)
                .hasSize(1);

        // =====================================================================
        // PARTIE B : STRIPE (EUR) — signature, activation MONTHLY, anti-doublon PI, prolongation, facture
        // =====================================================================
        long euMonthlyCents = euPlan.getPricePerMonth().multiply(BigDecimal.valueOf(100)).longValue();
        long ts = Instant.now().getEpochSecond();

        String stripePlanPayload = """
                {"id":"evt_str_e2e_plan_1","object":"event","api_version":"2024-06-20","created":%d,"type":"checkout.session.completed","data":{"object":{"id":"cs_test_e2e_1","object":"checkout.session","mode":"payment","payment_status":"paid","payment_intent":"pi_test_e2e_1","amount_total":%d,"currency":"eur","metadata":{"checkout_origin":"tci_checkout","organization_id":"%d","pricing_plan_id":"%d","billing_period":"MONTHLY"}}}}
                """.formatted(ts, euMonthlyCents, orgEu.getId(), euPlan.getId()).trim();

        // B1. Signature invalide -> 400
        ResponseEntity<String> strBadSig = postWebhook("/webhooks/stripe", stripePlanPayload,
                "Stripe-Signature", "t=" + ts + ",v1=deadbeef");
        assertThat(strBadSig.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // B2. checkout.session.completed valide -> 200 + activation + facture PAID
        String strPlanSig = stripeSignatureHeader(ts, stripePlanPayload, TEST_STRIPE_WHSEC);
        ResponseEntity<String> strOk = postWebhook("/webhooks/stripe", stripePlanPayload, "Stripe-Signature", strPlanSig);
        assertThat(strOk.getStatusCode()).isEqualTo(HttpStatus.OK);

        Organization euReloaded = organizationRepository.findById(orgEu.getId()).orElseThrow();
        LocalDate initialEuEnd = LocalDate.now().plusMonths(1).minusDays(1);
        assertThat(euReloaded.getPricingPlanId()).isEqualTo(euPlan.getId());
        assertThat(euReloaded.getBillingPeriod()).isEqualTo(BillingPeriod.MONTHLY);
        assertThat(euReloaded.getSubscriptionStartDate()).isEqualTo(LocalDate.now());
        assertThat(euReloaded.getSubscriptionEndDate()).isEqualTo(initialEuEnd);
        assertThat(planChangeService.canOrganizationMakeRequests(orgEu.getId())).isTrue();

        List<Payment> euPayments = paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgEu.getId());
        assertThat(euPayments).hasSize(1);
        assertThat(euPayments.get(0).getCurrency()).isEqualTo("EUR");
        assertThat(euPayments.get(0).getInvoiceId()).isNotNull();

        Invoice autoEuInvoice = invoiceRepository.findById(euPayments.get(0).getInvoiceId()).orElseThrow();
        assertThat(autoEuInvoice.getStatus()).isEqualTo(Invoice.InvoiceStatus.PAID);
        assertThat(autoEuInvoice.getInvoiceNumber()).contains("-ONLINE");
        assertThat(autoEuInvoice.getCurrency()).isEqualTo("EUR");
        byte[] euPdf = invoicePdfService.generatePdf(invoiceService.getInvoiceById(autoEuInvoice.getId()));
        assertThat(euPdf).isNotEmpty();

        // B3. payment_intent.succeeded portant checkout_origin=tci_checkout -> ignoré (0 doublon)
        String stripePiPayload = """
                {"id":"evt_str_e2e_pi_1","object":"event","api_version":"2024-06-20","created":%d,"type":"payment_intent.succeeded","data":{"object":{"id":"pi_test_e2e_1","object":"payment_intent","amount":%d,"currency":"eur","metadata":{"checkout_origin":"tci_checkout","organization_id":"%d","pricing_plan_id":"%d","billing_period":"MONTHLY"}}}}
                """.formatted(ts, euMonthlyCents, orgEu.getId(), euPlan.getId()).trim();
        ResponseEntity<String> strPiResp = postWebhook("/webhooks/stripe", stripePiPayload,
                "Stripe-Signature", stripeSignatureHeader(ts, stripePiPayload, TEST_STRIPE_WHSEC));
        assertThat(strPiResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgEu.getId())).hasSize(1);

        // B4. Doublon retry checkout.session.completed -> ignoré (0 doublon)
        ResponseEntity<String> strDup = postWebhook("/webhooks/stripe", stripePlanPayload, "Stripe-Signature", strPlanSig);
        assertThat(strDup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paymentRepository.findByOrganizationIdOrderByCreatedAtDesc(orgEu.getId())).hasSize(1);

        // B5. Prolongation anticipée (renouvellement du même plan avant échéance) -> prolonge à la suite + accès maintenu
        String stripeRenewPayload = """
                {"id":"evt_str_e2e_renew_1","object":"event","api_version":"2024-06-20","created":%d,"type":"checkout.session.completed","data":{"object":{"id":"cs_test_e2e_renew_1","object":"checkout.session","mode":"payment","payment_status":"paid","payment_intent":"pi_test_e2e_renew_1","amount_total":%d,"currency":"eur","metadata":{"checkout_origin":"tci_checkout","organization_id":"%d","pricing_plan_id":"%d","billing_period":"MONTHLY"}}}}
                """.formatted(ts, euMonthlyCents, orgEu.getId(), euPlan.getId()).trim();
        ResponseEntity<String> strRenewResp = postWebhook("/webhooks/stripe", stripeRenewPayload,
                "Stripe-Signature", stripeSignatureHeader(ts, stripeRenewPayload, TEST_STRIPE_WHSEC));
        assertThat(strRenewResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        Organization euRenewed = organizationRepository.findById(orgEu.getId()).orElseThrow();
        assertThat(euRenewed.getSubscriptionStartDate()).isEqualTo(initialEuEnd.plusDays(1));
        assertThat(euRenewed.getSubscriptionEndDate()).isEqualTo(initialEuEnd.plusDays(1).plusMonths(1).minusDays(1));
        assertThat(planChangeService.canOrganizationMakeRequests(orgEu.getId())).isTrue();

        // B6. Paiement Stripe d'une facture locale PENDING -> PAID
        String stripeInvPayload = """
                {"id":"evt_str_e2e_inv_1","object":"event","api_version":"2024-06-20","created":%d,"type":"checkout.session.completed","data":{"object":{"id":"cs_test_e2e_inv_1","object":"checkout.session","mode":"payment","payment_status":"paid","payment_intent":"pi_test_e2e_inv_1","amount_total":2900,"currency":"eur","metadata":{"checkout_origin":"tci_checkout","organization_id":"%d","invoice_id":"%d"}}}}
                """.formatted(ts, orgEu.getId(), pendingEuInvoice.getId()).trim();
        ResponseEntity<String> strInvResp = postWebhook("/webhooks/stripe", stripeInvPayload,
                "Stripe-Signature", stripeSignatureHeader(ts, stripeInvPayload, TEST_STRIPE_WHSEC));
        assertThat(strInvResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        Invoice euInvAfter = invoiceRepository.findById(pendingEuInvoice.getId()).orElseThrow();
        assertThat(euInvAfter.getStatus()).isEqualTo(Invoice.InvoiceStatus.PAID);
        assertThat(euInvAfter.getPaymentProvider()).isEqualTo("stripe");
        assertThat(euInvAfter.getPaymentIntentId()).isEqualTo("pi_test_e2e_inv_1");
    }

    private Invoice createPendingInvoice(Organization org, String number, BigDecimal amount) {
        Invoice invoice = new Invoice();
        invoice.setOrganizationId(org.getId());
        invoice.setOrganizationName(org.getName());
        invoice.setOrganizationEmail(org.getEmail());
        invoice.setInvoiceNumber(number);
        invoice.setPeriodStart(LocalDate.now());
        invoice.setPeriodEnd(LocalDate.now().plusMonths(1).minusDays(1));
        invoice.setTotalAmount(amount);
        invoice.setDueDate(LocalDate.now().plusDays(15));
        invoice.setStatus(Invoice.InvoiceStatus.PENDING);
        return invoiceRepository.saveAndFlush(invoice);
    }

    private ResponseEntity<String> postWebhook(String path, String payload, String sigHeaderName, String sigHeaderValue) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(sigHeaderName, sigHeaderValue);
        return restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(payload, headers), String.class);
    }

    private String stripeSignatureHeader(long timestamp, String payload, String secret) throws Exception {
        String sig = hmacSha256Hex(secret, timestamp + "." + payload);
        return "t=" + timestamp + ",v1=" + sig;
    }

    private String hmacSha256Hex(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    }
}
