package com.muhend.backend.email.service;

import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.pricing.dto.QuoteRequestDto;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

/**
 * Service pour l'envoi d'emails.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmailService {

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;

    @Value("${spring.mail.from}")
    private String fromEmail;

    @Value("${spring.mail.from-name:Enclume Numérique}")
    private String fromName;

    @Value("${FRONTEND_URL:https://hscode.enclume-numerique.com}")
    private String frontendUrl;

    @Value("${spring.profiles.active:prod}")
    private String activeProfile;

    private String resolveFromEmail() {
        return (fromEmail != null && !fromEmail.isBlank()) ? fromEmail.trim() : "noreply@enclume-numerique.com";
    }

    private String resolveFromName() {
        return (fromName != null && !fromName.isBlank()) ? fromName.trim() : "Enclume Numérique";
    }

    private String extractDomain(String email) {
        if (email != null) {
            int atIndex = email.indexOf('@');
            if (atIndex >= 0 && atIndex < email.length() - 1) {
                String domain = email.substring(atIndex + 1).trim();
                if (!domain.isEmpty()) {
                    return domain;
                }
            }
        }
        return "enclume-numerique.com";
    }

    private MimeMessage createMimeMessage(String fromAddress) {
        MimeMessage base = mailSender.createMimeMessage();
        Session session = base != null ? base.getSession() : null;
        if (session == null) {
            session = Session.getInstance(new Properties());
        }
        String domain = extractDomain(fromAddress);
        return new MimeMessage(session) {
            @Override
            protected void updateMessageID() throws MessagingException {
                setHeader("Message-ID", "<" + UUID.randomUUID() + "@" + domain + ">");
            }
        };
    }

    private String htmlToPlainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String withoutBlocks = html
                .replaceAll("(?is)<style[^>]*>.*?</style>", "")
                .replaceAll("(?is)<script[^>]*>.*?</script>", "")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(?:p|div|tr|li|h[1-6])>", "\n");
        String stripped = withoutBlocks.replaceAll("<[^>]+>", " ");
        String unescaped = HtmlUtils.htmlUnescape(stripped);
        String[] lines = unescaped.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        StringBuilder result = new StringBuilder();
        boolean previousBlank = true;
        for (String line : lines) {
            String normalized = line.replaceAll("[ \\t\\x0B\\f\\u00A0]+", " ").trim();
            if (normalized.isEmpty()) {
                if (!previousBlank) {
                    result.append('\n');
                    previousBlank = true;
                }
            } else {
                result.append(normalized).append('\n');
                previousBlank = false;
            }
        }
        return result.toString().trim();
    }

    private MimeMessage createPreparedMessage(
            String to,
            String subject,
            String plainText,
            String htmlContent,
            boolean autoSubmitted) throws MessagingException, UnsupportedEncodingException {
        String from = resolveFromEmail();
        String fromNameValue = resolveFromName();
        MimeMessage message = createMimeMessage(from);
        MimeMessageHelper helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_NO, "UTF-8");

        helper.setFrom(from, fromNameValue);
        helper.setTo(to != null ? to : "");
        helper.setSubject(subject != null ? subject : "");
        helper.setSentDate(new Date());

        String safePlainText = (plainText != null && !plainText.isBlank())
                ? plainText
                : htmlToPlainText(htmlContent);
        if (safePlainText.isBlank()) {
            safePlainText = subject != null ? subject : "";
        }

        MimeMultipart alternative = new MimeMultipart("alternative");
        MimeBodyPart textPart = new MimeBodyPart();
        textPart.setText(safePlainText, "UTF-8", "plain");
        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setText(htmlContent != null ? htmlContent : "", "UTF-8", "html");
        alternative.addBodyPart(textPart);
        alternative.addBodyPart(htmlPart);
        message.setContent(alternative);

        if (autoSubmitted) {
            message.setHeader("Auto-Submitted", "auto-generated");
            message.setHeader("X-Auto-Response-Suppress", "All");
        }
        return message;
    }

    /**
     * Envoie un email de notification pour une nouvelle facture.
     *
     * @param toEmail Email du destinataire
     * @param organizationName Nom de l'organisation
     * @param invoiceNumber Numéro de la facture
     * @param periodStart Date de début de période
     * @param periodEnd Date de fin de période
     * @param totalAmount Montant total de la facture
     * @param invoiceId ID de la facture (pour le lien)
     */
    public void sendInvoiceNotificationEmail(
            String toEmail,
            String organizationName,
            String invoiceNumber,
            String periodStart,
            String periodEnd,
            String totalAmount,
            Long invoiceId) {
        try {
            Context context = new Context();
            context.setVariable("organizationName", organizationName);
            context.setVariable("invoiceNumber", invoiceNumber);
            context.setVariable("periodStart", periodStart);
            context.setVariable("periodEnd", periodEnd);
            context.setVariable("totalAmount", totalAmount);
            context.setVariable("invoiceId", invoiceId);
            context.setVariable("frontendUrl", getFrontendUrl());

            String htmlContent = templateEngine.process("invoice-notification", context);
            if (htmlContent == null || htmlContent.trim().isEmpty()) {
                throw new RuntimeException("Le template d'email a généré un contenu vide");
            }

            String subject = "Nouvelle facture disponible - " + (invoiceNumber != null ? invoiceNumber : "");
            MimeMessage message = createPreparedMessage(
                    toEmail != null ? toEmail : "",
                    subject,
                    htmlToPlainText(htmlContent),
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Email de notification de facture envoyé à {} pour la facture {}", toEmail, invoiceNumber);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de l'email de notification de facture à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de l'email à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        }
    }

    /**
     * Envoie un email de notification pour une nouvelle facture à plusieurs destinataires.
     */
    public void sendInvoiceNotificationEmailToMultiple(
            List<String> toEmails,
            String organizationName,
            String invoiceNumber,
            String periodStart,
            String periodEnd,
            String totalAmount,
            Long invoiceId) {
        for (String email : toEmails) {
            if (email != null && !email.trim().isEmpty()) {
                try {
                    sendInvoiceNotificationEmail(email, organizationName, invoiceNumber, periodStart, periodEnd, totalAmount, invoiceId);
                } catch (Exception e) {
                    log.error("Erreur lors de l'envoi de l'email à {}: {}", email, e.getMessage());
                    // Continuer avec les autres emails même si un échoue
                }
            }
        }
    }

    /**
     * Envoie un email de rappel pour une facture en retard.
     *
     * @param toEmail Email du destinataire
     * @param organizationName Nom de l'organisation
     * @param invoiceNumber Numéro de la facture
     * @param periodStart Date de début de période
     * @param periodEnd Date de fin de période
     * @param dueDate Date d'échéance
     * @param totalAmount Montant total de la facture
     * @param daysOverdue Nombre de jours de retard
     * @param invoiceId ID de la facture (pour le lien)
     */
    public void sendOverdueInvoiceReminderEmail(
            String toEmail,
            String organizationName,
            String invoiceNumber,
            String periodStart,
            String periodEnd,
            String dueDate,
            String totalAmount,
            long daysOverdue,
            Long invoiceId) {
        try {
            Context context = new Context();
            context.setVariable("organizationName", organizationName);
            context.setVariable("invoiceNumber", invoiceNumber);
            context.setVariable("periodStart", periodStart);
            context.setVariable("periodEnd", periodEnd);
            context.setVariable("dueDate", dueDate);
            context.setVariable("totalAmount", totalAmount);
            context.setVariable("daysOverdue", daysOverdue);
            context.setVariable("invoiceId", invoiceId);
            context.setVariable("frontendUrl", getFrontendUrl());

            String htmlContent = templateEngine.process("invoice-overdue-reminder", context);
            if (htmlContent == null || htmlContent.trim().isEmpty()) {
                throw new RuntimeException("Le template d'email a généré un contenu vide");
            }

            String subject = "Facture en retard - " + (invoiceNumber != null ? invoiceNumber : "") + " (" + daysOverdue + " jour(s) de retard)";
            MimeMessage message = createPreparedMessage(
                    toEmail != null ? toEmail : "",
                    subject,
                    htmlToPlainText(htmlContent),
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Email de rappel de facture en retard envoyé à {} pour la facture {} ({} jours de retard)", 
                    toEmail, invoiceNumber, daysOverdue);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de l'email de rappel de facture en retard à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de l'email de rappel à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        }
    }

    /**
     * Envoie un email de rappel pour une facture en retard à plusieurs destinataires.
     */
    public void sendOverdueInvoiceReminderEmailToMultiple(
            List<String> toEmails,
            String organizationName,
            String invoiceNumber,
            String periodStart,
            String periodEnd,
            String dueDate,
            String totalAmount,
            long daysOverdue,
            Long invoiceId) {
        for (String email : toEmails) {
            if (email != null && !email.trim().isEmpty()) {
                try {
                    sendOverdueInvoiceReminderEmail(email, organizationName, invoiceNumber, periodStart, 
                            periodEnd, dueDate, totalAmount, daysOverdue, invoiceId);
                } catch (Exception e) {
                    log.error("Erreur lors de l'envoi de l'email de rappel à {}: {}", email, e.getMessage());
                    // Continuer avec les autres emails même si un échoue
                }
            }
        }
    }

    /**
     * Envoie un email de confirmation d'inscription.
     *
     * @param organizationEmail Email de l'organisation (destinataire)
     * @param userEmail Email de l'utilisateur qui s'inscrit
     * @param organizationName Nom de l'organisation
     * @param confirmationUrl URL de confirmation
     * @param isExistingOrganization true si l'organisation existe déjà, false si c'est une nouvelle organisation
     */
    public void sendRegistrationConfirmationEmail(
            String organizationEmail,
            String userEmail,
            String organizationName,
            String confirmationUrl,
            boolean isExistingOrganization) {
        // Vérifier que la configuration SMTP est valide
        String smtpUsername = System.getenv("SMTP_USERNAME");
        String smtpPassword = System.getenv("SMTP_PASSWORD");
        if (smtpUsername == null || smtpUsername.trim().isEmpty() ||
            smtpPassword == null || smtpPassword.trim().isEmpty()) {
            if ("dev".equals(activeProfile)) {
                log.warn("SMTP non configuré (mode dev) - Email non envoyé à {}. URL de confirmation : {}",
                        organizationEmail, confirmationUrl);
                return;
            }
            log.error("Configuration SMTP incomplète : SMTP_USERNAME et/ou SMTP_PASSWORD ne sont pas définis. " +
                     "Veuillez configurer ces variables d'environnement dans votre fichier .env");
            throw new IllegalStateException(
                "Configuration SMTP manquante. Les variables SMTP_USERNAME et SMTP_PASSWORD doivent être définies. " +
                "Consultez ENV_VARIABLES.md pour plus d'informations."
            );
        }
        
        try {
            Context context = new Context();
            context.setVariable("organizationEmail", organizationEmail != null ? organizationEmail : "");
            context.setVariable("userEmail", userEmail != null ? userEmail : "");
            context.setVariable("organizationName", organizationName != null ? organizationName : "");
            context.setVariable("confirmationUrl", confirmationUrl != null ? confirmationUrl : "");
            context.setVariable("isExistingOrganization", isExistingOrganization);
            context.setVariable("frontendUrl", getFrontendUrl());

            String htmlContent = templateEngine.process("registration-confirmation", context);
            if (htmlContent == null || htmlContent.trim().isEmpty()) {
                throw new RuntimeException("Le template d'email a généré un contenu vide");
            }

            String subject = isExistingOrganization
                ? "Nouvelle demande d'inscription - " + (organizationName != null ? organizationName : "")
                : "Confirmation de création d'organisation - " + (organizationName != null ? organizationName : "");
            MimeMessage message = createPreparedMessage(
                    organizationEmail != null ? organizationEmail : "",
                    subject,
                    htmlToPlainText(htmlContent),
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Email de confirmation d'inscription envoyé à {} pour l'organisation {}", 
                organizationEmail, organizationName);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de l'email de confirmation d'inscription à {}: {}", 
                organizationEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de l'email de confirmation à {}: {}", 
                organizationEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        }
    }

    public void sendCollaboratorInvitationEmail(
            String collaboratorEmail,
            String collaboratorFirstName,
            String collaboratorLastName,
            String collaboratorUsername,
            String organizationName,
            String organizationEmail,
            String confirmationUrl,
            String temporaryPassword) {
        String smtpUsername = System.getenv("SMTP_USERNAME");
        String smtpPassword = System.getenv("SMTP_PASSWORD");
        if (smtpUsername == null || smtpUsername.trim().isEmpty() ||
            smtpPassword == null || smtpPassword.trim().isEmpty()) {
            log.error("Configuration SMTP incomplète : SMTP_USERNAME et/ou SMTP_PASSWORD ne sont pas définis.");
            throw new IllegalStateException(
                    "Configuration SMTP manquante. Les variables SMTP_USERNAME et SMTP_PASSWORD doivent être définies.");
        }
        if (collaboratorEmail == null || collaboratorEmail.trim().isEmpty()) {
            throw new IllegalArgumentException("L'email du collaborateur est obligatoire pour envoyer une invitation.");
        }

        try {
            Context context = new Context();
            context.setVariable("collaboratorFirstName", collaboratorFirstName != null ? collaboratorFirstName : "");
            context.setVariable("collaboratorLastName", collaboratorLastName != null ? collaboratorLastName : "");
            context.setVariable("collaboratorUsername", collaboratorUsername != null ? collaboratorUsername : "");
            context.setVariable("organizationName", organizationName != null ? organizationName : "");
            context.setVariable("organizationEmail", organizationEmail != null ? organizationEmail : "");
            context.setVariable("confirmationUrl", confirmationUrl != null ? confirmationUrl : "");
            context.setVariable("frontendUrl", getFrontendUrl());
            context.setVariable("temporaryPassword", temporaryPassword != null ? temporaryPassword : "");

            String htmlContent = templateEngine.process("collaborator-invitation", context);
            if (htmlContent == null || htmlContent.trim().isEmpty()) {
                throw new RuntimeException("Le template d'invitation collaborateur a généré un contenu vide");
            }

            String subject = "Invitation à rejoindre " + (organizationName != null ? organizationName : "votre organisation");
            MimeMessage message = createPreparedMessage(
                    collaboratorEmail,
                    subject,
                    htmlToPlainText(htmlContent),
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Invitation collaborateur envoyée à {} pour l'organisation {}", collaboratorEmail, organizationName);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de l'invitation collaborateur à {}: {}", collaboratorEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'invitation collaborateur", e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de l'invitation collaborateur à {}: {}", collaboratorEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'invitation collaborateur", e);
        }
    }

    /**
     * Invitation d'un compte existant (rôle DESACTIVE) à rejoindre une organisation.
     * Le compte est réactivé à la confirmation ; l'utilisateur garde son mot de passe habituel.
     */
    public void sendAccountReactivationInvitationEmail(
            String toEmail,
            String firstName,
            String organizationName,
            String confirmationUrl) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            String from = fromEmail != null ? fromEmail : "noreply@enclume-numerique.com";
            String fromNameValue = fromName != null ? fromName : "Enclume Numérique";
            String orgName = organizationName != null ? organizationName : "une organisation";

            helper.setFrom(from, fromNameValue);
            helper.setTo(toEmail);
            helper.setSubject("Invitation à rejoindre " + orgName);

            String name = (firstName != null && !firstName.isBlank()) ? firstName : "";
            String html = "<div style='font-family:sans-serif;max-width:520px;margin:auto;padding:2rem;'>"
                + "<h2 style='color:#0f172a;'>Invitation à rejoindre " + HtmlUtils.htmlEscape(orgName) + "</h2>"
                + "<p>Bonjour <strong>" + HtmlUtils.htmlEscape(name) + "</strong>,</p>"
                + "<p>L'organisation <strong>" + HtmlUtils.htmlEscape(orgName) + "</strong> vous invite à rejoindre son espace.</p>"
                + "<p>Votre compte existant sera réactivé : vous vous connecterez avec <strong>votre adresse email "
                + "et votre mot de passe habituel</strong>.</p>"
                + "<p style='text-align:center;margin:2rem 0;'><a href='" + HtmlUtils.htmlEscape(confirmationUrl) + "' "
                + "style='background:#f59e0b;color:#0f172a;padding:.8rem 1.6rem;border-radius:6px;text-decoration:none;font-weight:bold;'>"
                + "Accepter l'invitation</a></p>"
                + "<p style='color:#64748b;font-size:.9rem;'>Mot de passe oublié ? Utilisez « Mot de passe oublié » sur la page de connexion.</p>"
                + "<p style='color:#64748b;font-size:.9rem;'>Si vous n'attendiez pas cette invitation, ignorez cet email.</p>"
                + "</div>";

            helper.setText(html, true);
            mailSender.send(message);
            log.info("Invitation de réactivation envoyée à {} pour l'organisation {}", toEmail, orgName);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de l'invitation de réactivation à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'invitation", e);
        }
    }

    /**
     * Envoie un email contenant le code OTP de vérification au collaborateur.
     * Cet email est envoyé au moment où le collaborateur clique sur son lien de confirmation.
     */
    public void sendOtpEmail(String toEmail, String firstName, String otpCode) {
        try {
            String name = (firstName != null && !firstName.isBlank()) ? firstName : "Collaborateur";
            String safeOtp = otpCode != null ? otpCode : "";
            String html = "<!DOCTYPE html><html lang='fr'><head><meta charset='UTF-8'></head><body>"
                + "<div style='font-family:sans-serif;max-width:480px;margin:auto;padding:2rem;'>"
                + "<h2 style='color:#0f172a;'>Code de vérification</h2>"
                + "<p>Bonjour <strong>" + HtmlUtils.htmlEscape(name) + "</strong>,</p>"
                + "<p>Voici votre code de vérification pour confirmer votre compte :</p>"
                + "<div style='font-size:2.5rem;font-weight:bold;letter-spacing:.5rem;color:#f59e0b;"
                + "background:#1e293b;padding:1rem 2rem;border-radius:8px;text-align:center;margin:1.5rem 0;'>"
                + HtmlUtils.htmlEscape(safeOtp) + "</div>"
                + "<p style='color:#64748b;font-size:.9rem;'>Ce code est valable <strong>10 minutes</strong>.</p>"
                + "<p style='color:#64748b;font-size:.9rem;'>Si vous n'avez pas demandé ce code, ignorez cet email.</p>"
                + "</div></body></html>";

            MimeMessage message = createPreparedMessage(
                    toEmail,
                    "Votre code de vérification – Enclume Numérique",
                    htmlToPlainText(html),
                    html,
                    true);
            mailSender.send(message);
            log.info("OTP envoyé à {}", toEmail);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de l'OTP à {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi du code de vérification", e);
        }
    }

    /**
     * Envoie un email de notification de changement de plan tarifaire.
     *
     * @param toEmail Email du destinataire
     * @param organizationName Nom de l'organisation
     * @param oldPlanName Nom de l'ancien plan (peut être null)
     * @param oldPlanPricePerMonth Prix mensuel de l'ancien plan (peut être null)
     * @param oldPlanPricePerRequest Prix par requête de l'ancien plan (peut être null)
     * @param oldPlanQuota Quota mensuel de l'ancien plan (peut être null)
     * @param newPlanName Nom du nouveau plan (peut être null si le plan est retiré)
     * @param newPlanDescription Description du nouveau plan (peut être null)
     * @param newPlanPricePerMonth Prix mensuel du nouveau plan (peut être null)
     * @param newPlanPricePerRequest Prix par requête du nouveau plan (peut être null)
     * @param newPlanQuota Quota mensuel du nouveau plan (peut être null)
     * @param trialPeriodDays Nombre de jours de période d'essai (peut être null)
     * @param trialExpiresAt Date d'expiration de la période d'essai (peut être null)
     */
    public void sendPricingPlanChangedEmail(
            String toEmail,
            String organizationName,
            String oldPlanName,
            java.math.BigDecimal oldPlanPricePerMonth,
            java.math.BigDecimal oldPlanPricePerRequest,
            Integer oldPlanQuota,
            String newPlanName,
            String newPlanDescription,
            java.math.BigDecimal newPlanPricePerMonth,
            java.math.BigDecimal newPlanPricePerRequest,
            Integer newPlanQuota,
            Integer trialPeriodDays,
            String trialExpiresAt) {
        try {
            Context context = new Context();
            context.setVariable("organizationName", organizationName != null ? organizationName : "");
            context.setVariable("oldPlanName", oldPlanName);
            context.setVariable("oldPlanPricePerMonth", oldPlanPricePerMonth);
            context.setVariable("oldPlanPricePerRequest", oldPlanPricePerRequest);
            context.setVariable("oldPlanQuota", oldPlanQuota);
            context.setVariable("newPlanName", newPlanName);
            context.setVariable("newPlanDescription", newPlanDescription);
            context.setVariable("newPlanPricePerMonth", newPlanPricePerMonth);
            context.setVariable("newPlanPricePerRequest", newPlanPricePerRequest);
            context.setVariable("newPlanQuota", newPlanQuota);
            context.setVariable("trialPeriodDays", trialPeriodDays);
            context.setVariable("trialExpiresAt", trialExpiresAt);
            context.setVariable("frontendUrl", getFrontendUrl());

            String htmlContent = templateEngine.process("pricing-plan-changed", context);
            if (htmlContent == null || htmlContent.trim().isEmpty()) {
                throw new RuntimeException("Le template d'email a généré un contenu vide");
            }

            String subject = "Changement de plan tarifaire - " + (organizationName != null ? organizationName : "");
            MimeMessage message = createPreparedMessage(
                    toEmail != null ? toEmail : "",
                    subject,
                    htmlToPlainText(htmlContent),
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Email de notification de changement de plan envoyé à {} pour l'organisation {}", 
                    toEmail, organizationName);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de l'email de notification de changement de plan à {}: {}", 
                    toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de l'email de notification de changement de plan à {}: {}", 
                    toEmail, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de l'envoi de l'email", e);
        }
    }

    /**
     * Envoie un email de notification de changement de plan tarifaire à plusieurs destinataires.
     */
    public void sendPricingPlanChangedEmailToMultiple(
            List<String> toEmails,
            String organizationName,
            String oldPlanName,
            java.math.BigDecimal oldPlanPricePerMonth,
            java.math.BigDecimal oldPlanPricePerRequest,
            Integer oldPlanQuota,
            String newPlanName,
            String newPlanDescription,
            java.math.BigDecimal newPlanPricePerMonth,
            java.math.BigDecimal newPlanPricePerRequest,
            Integer newPlanQuota,
            Integer trialPeriodDays,
            String trialExpiresAt) {
        for (String email : toEmails) {
            if (email != null && !email.trim().isEmpty()) {
                try {
                    sendPricingPlanChangedEmail(email, organizationName, oldPlanName, 
                            oldPlanPricePerMonth, oldPlanPricePerRequest, oldPlanQuota,
                            newPlanName, newPlanDescription, newPlanPricePerMonth, 
                            newPlanPricePerRequest, newPlanQuota, trialPeriodDays, trialExpiresAt);
                } catch (Exception e) {
                    log.error("Erreur lors de l'envoi de l'email de notification de changement de plan à {}: {}", 
                            email, e.getMessage());
                    // Continuer avec les autres emails même si un échoue
                }
            }
        }
    }

    /**
     * Envoie une notification à l'administrateur lors de la création d'un nouveau compte organisation.
     *
     * @param adminEmail Email de l'administrateur
     * @param organizationName Nom de l'organisation
     * @param organizationAddress Adresse de l'organisation
     */
    public void sendNewOrganizationNotificationEmail(
            String adminEmail,
            String organizationName,
            String organizationAddress) {
        if (adminEmail == null || adminEmail.trim().isEmpty()) {
            log.warn("EMAIL_ADMIN_HSCODE n'est pas configuré, notification admin non envoyée");
            return;
        }
        
        try {
            String subject = "Nouvelle création de compte - " + (organizationName != null ? organizationName : "Organisation");
            String htmlContent = buildNewOrganizationNotificationHtml(organizationName, organizationAddress);
            String plainText = String.format(
                    "Une nouvelle organisation a été créée sur la plateforme Enclume Numérique.\n\n" +
                    "Nom de l'entreprise : %s\n" +
                    "Adresse : %s",
                    organizationName != null ? organizationName : "Non renseigné",
                    organizationAddress != null ? organizationAddress : "Non renseignée"
            );

            MimeMessage message = createPreparedMessage(
                    adminEmail.trim(),
                    subject,
                    plainText,
                    htmlContent,
                    true);

            mailSender.send(message);
            log.info("Notification admin envoyée à {} pour la nouvelle organisation {}", adminEmail, organizationName);
        } catch (MessagingException e) {
            log.error("Erreur lors de l'envoi de la notification admin à {}: {}", adminEmail, e.getMessage(), e);
            // Ne pas faire échouer la création d'organisation si l'email admin échoue
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'envoi de la notification admin à {}: {}", adminEmail, e.getMessage(), e);
            // Ne pas faire échouer la création d'organisation si l'email admin échoue
        }
    }
    
    /**
     * Construit le contenu HTML de la notification admin pour une nouvelle organisation.
     */
    private String buildNewOrganizationNotificationHtml(String organizationName, String organizationAddress) {
        String safeName = HtmlUtils.htmlEscape(organizationName != null ? organizationName : "Non renseigné");
        String safeAddress = HtmlUtils.htmlEscape(organizationAddress != null ? organizationAddress : "Non renseignée");
        
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>");
        html.append("<html lang=\"fr\">");
        html.append("<head>");
        html.append("<meta charset=\"UTF-8\">");
        html.append("<style>");
        html.append("body { font-family: Arial, sans-serif; line-height: 1.6; color: #333; }");
        html.append(".container { max-width: 600px; margin: 0 auto; padding: 20px; }");
        html.append(".header { background-color: #1e3c72; color: white; padding: 20px; text-align: center; }");
        html.append(".content { background-color: #f9f9f9; padding: 20px; margin-top: 20px; }");
        html.append(".info { background-color: white; padding: 15px; margin: 10px 0; border-left: 4px solid #1e3c72; }");
        html.append(".label { font-weight: bold; color: #1e3c72; }");
        html.append("</style>");
        html.append("</head>");
        html.append("<body>");
        html.append("<div class=\"container\">");
        html.append("<div class=\"header\">");
        html.append("<h1>Nouvelle création de compte</h1>");
        html.append("</div>");
        html.append("<div class=\"content\">");
        html.append("<p>Une nouvelle organisation a été créée sur la plateforme Enclume Numérique.</p>");
        html.append("<div class=\"info\">");
        html.append("<p><span class=\"label\">Nom de l'entreprise :</span> ").append(safeName).append("</p>");
        html.append("<p><span class=\"label\">Adresse :</span> ").append(safeAddress).append("</p>");
        html.append("</div>");
        html.append("</div>");
        html.append("</div>");
        html.append("</body>");
        html.append("</html>");
        return html.toString();
    }

    /**
     * Envoie une notification à l'administrateur lors d'une nouvelle demande de devis B2B ou d'activation par virement.
     */
    public void sendNewQuoteRequestNotificationEmail(
            String adminEmail,
            String contactName,
            String contactEmail,
            Long organizationId,
            String messageText) {
        String targetEmail = (adminEmail != null && !adminEmail.trim().isEmpty())
                ? adminEmail.trim()
                : "notifications@enclume-numerique.com";

        try {
            String displayName = (contactName != null && !contactName.isBlank()) ? contactName.trim() : "Prospect";
            String lowerMsg = messageText != null ? messageText.toLowerCase(Locale.ROOT) : "";
            boolean isPlanActivation = lowerMsg.contains("demande d'activation")
                    || lowerMsg.contains("virement bancaire");
            String headerTitle = isPlanActivation
                    ? "Demande d'activation de forfait"
                    : "Nouvelle demande de devis";
            String subject = (isPlanActivation
                    ? "Demande d'activation de forfait TCI - "
                    : "Nouvelle demande de devis TCI - ") + displayName;

            String rawContactEmail = (contactEmail != null && !contactEmail.isBlank()) ? contactEmail.trim() : "-";
            String originText = organizationId != null
                    ? "Organisation #" + organizationId
                    : "Prospect public (sans compte)";
            String rawMessage = (messageText != null && !messageText.isBlank())
                    ? messageText.trim()
                    : "(Aucun message)";
            String adminQuoteUrl = buildFrontendPath("/admin/quote-requests");

            String plainText = headerTitle + "\n\n"
                    + "Contact : " + displayName + " (" + rawContactEmail + ")\n"
                    + "Origine : " + originText + "\n\n"
                    + "Message :\n"
                    + rawMessage + "\n\n"
                    + "Traiter la demande dans l'espace d'administration :\n"
                    + adminQuoteUrl;

            String safeName = HtmlUtils.htmlEscape(displayName);
            String safeEmail = HtmlUtils.htmlEscape(rawContactEmail);
            String emailHtml = !"-".equals(rawContactEmail)
                    ? "<a href=\"mailto:" + safeEmail + "\">" + safeEmail + "</a>"
                    : "-";
            String safeOrg = HtmlUtils.htmlEscape(originText);
            String safeMessage = HtmlUtils.htmlEscape(rawMessage).replace("\n", "<br/>");
            String safeAdminUrl = HtmlUtils.htmlEscape(adminQuoteUrl);

            String html = "<!DOCTYPE html><html lang=\"fr\"><head><meta charset=\"UTF-8\"></head>"
                    + "<body style=\"font-family:Arial,sans-serif;color:#333;line-height:1.5;\">"
                    + "<div style=\"max-width:600px;margin:0 auto;padding:20px;\">"
                    + "<div style=\"background:#1e3c72;color:#fff;padding:18px;border-radius:6px 6px 0 0;\">"
                    + "<h2 style=\"margin:0;font-size:18px;\">" + HtmlUtils.htmlEscape(headerTitle) + "</h2></div>"
                    + "<div style=\"background:#f9f9f9;padding:20px;border:1px solid #e5e7eb;border-radius:0 0 6px 6px;\">"
                    + "<p style=\"margin:0 0 10px;\"><strong>Contact :</strong> " + safeName + " (" + emailHtml + ")</p>"
                    + "<p style=\"margin:0 0 12px;\"><strong>Origine :</strong> " + safeOrg + "</p>"
                    + "<p style=\"margin:0 0 6px;\"><strong>Détails de la demande :</strong></p>"
                    + "<div style=\"background:#fff;padding:12px;border-left:4px solid #1e3c72;margin-bottom:16px;\">" + safeMessage + "</div>"
                    + "<p style=\"margin:0;\"><a href=\"" + safeAdminUrl + "\" style=\"color:#1e3c72;font-weight:bold;\">"
                    + "Consulter et traiter la demande dans l'interface d'administration</a></p>"
                    + "</div></div></body></html>";

            // Ne pas forcer Reply-To vers un domaine externe sur une notification interne afin d'éviter les filtres anti-phishing
            MimeMessage message = createPreparedMessage(targetEmail, subject, plainText, html, true);
            mailSender.send(message);
            log.info("Notification admin de demande de devis envoyée à {} (contact={})", targetEmail, contactEmail);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de la notification admin de devis à {}: {}", targetEmail, e.getMessage(), e);
        }
    }

    /**
     * Envoie à notifications@enclume-numerique.com un email structuré (lisible + bloc automatisable)
     * lors d'une demande d'activation de plan par virement bancaire (1 mois ou 1 an).
     */
    public void sendWireTransferActivationRequestEmail(String recipientEmail, QuoteRequestDto req) {
        if (req == null) {
            return;
        }
        String targetEmail = (recipientEmail != null && !recipientEmail.trim().isEmpty())
                ? recipientEmail.trim()
                : "notifications@enclume-numerique.com";

        try {
            String ref = notBlankOr(req.getPaymentReference(), "QR-" + (req.getId() != null ? req.getId() : "0"));
            String orgName = notBlankOr(req.getOrganizationName(), notBlankOr(req.getContactName(), "Organisation"));
            String contactName = notBlankOr(req.getContactName(), orgName);
            String contactEmail = notBlankOr(req.getContactEmail(), "-");
            String planName = notBlankOr(req.getPricingPlanName(),
                    req.getPricingPlanId() != null ? "Plan #" + req.getPricingPlanId() : "Plan TCI");
            BillingPeriod period = req.getBillingPeriod() != null ? req.getBillingPeriod() : BillingPeriod.MONTHLY;
            String durationLabel = period.getFrenchLabel();
            String amountStr = formatAmount(req.getAmount());
            String currencyStr = notBlankOr(req.getCurrency(), "EUR");
            String amountWithCurrency = amountStr + " " + currencyStr;
            String messageText = notBlankOr(req.getMessage(), "(Aucun message complémentaire)");

            String baseUrl = trimTrailingSlash(getFrontendUrl());
            String adminQuoteUrl = baseUrl + "/admin/activation-requests";
            String apiActivateQuoteEndpoint = "POST " + baseUrl + "/api/quote-requests/" + nullToEmpty(req.getId()) + "/activate";
            String apiActivateOrgEndpoint = req.getOrganizationId() != null
                    ? "POST " + baseUrl + "/api/admin/organizations/" + req.getOrganizationId() + "/activate-plan"
                    : "";

            String jsonPayload = "{"
                    + "\"requestId\":" + (req.getId() != null ? req.getId() : "null") + ","
                    + "\"paymentReference\":\"" + escapeJson(ref) + "\","
                    + "\"organizationId\":" + (req.getOrganizationId() != null ? req.getOrganizationId() : "null") + ","
                    + "\"organizationName\":\"" + escapeJson(orgName) + "\","
                    + "\"contactEmail\":\"" + escapeJson(contactEmail) + "\","
                    + "\"pricingPlanId\":" + (req.getPricingPlanId() != null ? req.getPricingPlanId() : "null") + ","
                    + "\"pricingPlanName\":\"" + escapeJson(planName) + "\","
                    + "\"billingPeriod\":\"" + period.name() + "\","
                    + "\"durationLabel\":\"" + durationLabel + "\","
                    + "\"amount\":" + (req.getAmount() != null ? req.getAmount().toPlainString() : "null") + ","
                    + "\"currency\":\"" + escapeJson(currencyStr) + "\","
                    + "\"activateQuoteEndpoint\":\"" + escapeJson(apiActivateQuoteEndpoint) + "\""
                    + "}";

            String automationBlock = "--- TCI_ACTIVATION_DATA_START ---\n"
                    + "REQUEST_ID=" + nullToEmpty(req.getId()) + "\n"
                    + "PAYMENT_REFERENCE=" + ref + "\n"
                    + "ORGANIZATION_ID=" + nullToEmpty(req.getOrganizationId()) + "\n"
                    + "ORGANIZATION_NAME=" + orgName + "\n"
                    + "CONTACT_NAME=" + contactName + "\n"
                    + "CONTACT_EMAIL=" + contactEmail + "\n"
                    + "PRICING_PLAN_ID=" + nullToEmpty(req.getPricingPlanId()) + "\n"
                    + "PRICING_PLAN_NAME=" + planName + "\n"
                    + "BILLING_PERIOD=" + period.name() + "\n"
                    + "DURATION_LABEL=" + durationLabel + "\n"
                    + "AMOUNT=" + amountStr + "\n"
                    + "CURRENCY=" + currencyStr + "\n"
                    + "API_ACTIVATE_QUOTE_ENDPOINT=" + apiActivateQuoteEndpoint + "\n"
                    + "API_ACTIVATE_ORG_ENDPOINT=" + apiActivateOrgEndpoint + "\n"
                    + "ADMIN_URL=" + adminQuoteUrl + "\n"
                    + "JSON=" + jsonPayload + "\n"
                    + "--- TCI_ACTIVATION_DATA_END ---";

            String subject = "Demande d'activation par virement TCI [" + ref + "] - "
                    + planName + " (" + durationLabel + ") - " + orgName;

            String plainText = "Demande d'activation de plan par virement bancaire\n\n"
                    + "Reference virement : " + ref + "\n"
                    + "Demande ID         : #" + nullToEmpty(req.getId()) + "\n"
                    + "Organisation       : " + orgName
                    + (req.getOrganizationId() != null ? " (ID: " + req.getOrganizationId() + ")" : " (Prospect sans compte)") + "\n"
                    + "Contact            : " + contactName + " (" + contactEmail + ")\n"
                    + "Plan demande       : " + planName + " (ID: " + nullToEmpty(req.getPricingPlanId()) + ")\n"
                    + "Duree              : " + durationLabel + " (" + period.name() + ")\n"
                    + "Montant            : " + amountWithCurrency + "\n\n"
                    + "Message client :\n" + messageText + "\n\n"
                    + "Activer en 1 clic dans l'administration :\n" + adminQuoteUrl + "\n\n"
                    + "Donnees structurees pour automatisation :\n"
                    + automationBlock;

            String html = "<!DOCTYPE html><html lang=\"fr\"><head><meta charset=\"UTF-8\"></head>"
                    + "<body style=\"font-family:Arial,sans-serif;color:#1f2937;line-height:1.5;background:#f4f6f9;margin:0;padding:20px;\">"
                    + "<div style=\"max-width:680px;margin:0 auto;background:#ffffff;border-radius:8px;overflow:hidden;border:1px solid #e5e7eb;\">"
                    + "<div style=\"background:#1e3c72;color:#ffffff;padding:18px 24px;\">"
                    + "<h2 style=\"margin:0;font-size:18px;\">Demande d'activation par virement — " + HtmlUtils.htmlEscape(ref) + "</h2>"
                    + "<p style=\"margin:4px 0 0;font-size:13px;opacity:0.9;\">Plan " + HtmlUtils.htmlEscape(planName)
                    + " (" + HtmlUtils.htmlEscape(durationLabel) + ") · " + HtmlUtils.htmlEscape(amountWithCurrency) + "</p>"
                    + "</div>"
                    + "<div style=\"padding:22px 24px;\">"
                    + "<table style=\"width:100%;border-collapse:collapse;font-size:14px;margin-bottom:18px;\">"
                    + rowHtml("Référence virement", "<strong>" + HtmlUtils.htmlEscape(ref) + "</strong>")
                    + rowHtml("Demande", "#" + HtmlUtils.htmlEscape(nullToEmpty(req.getId())))
                    + rowHtml("Organisation", HtmlUtils.htmlEscape(orgName)
                            + (req.getOrganizationId() != null ? " (ID: " + req.getOrganizationId() + ")" : " (Prospect)"))
                    + rowHtml("Contact", HtmlUtils.htmlEscape(contactName)
                            + (!"-".equals(contactEmail) ? " (<a href=\"mailto:" + HtmlUtils.htmlEscape(contactEmail) + "\">" + HtmlUtils.htmlEscape(contactEmail) + "</a>)" : ""))
                    + rowHtml("Plan tarifaire", HtmlUtils.htmlEscape(planName) + " (ID: " + HtmlUtils.htmlEscape(nullToEmpty(req.getPricingPlanId())) + ")")
                    + rowHtml("Durée demandée", "<strong>" + HtmlUtils.htmlEscape(durationLabel) + "</strong> (" + period.name() + ")")
                    + rowHtml("Montant", "<strong>" + HtmlUtils.htmlEscape(amountWithCurrency) + "</strong>")
                    + "</table>"
                    + "<div style=\"background:#f9fafb;border-left:4px solid #1e3c72;padding:12px 14px;margin-bottom:18px;font-size:13px;\">"
                    + "<strong>Message client :</strong><br/>"
                    + HtmlUtils.htmlEscape(messageText).replace("\n", "<br/>")
                    + "</div>"
                    + "<p style=\"margin:0 0 20px;\">"
                    + "<a href=\"" + HtmlUtils.htmlEscape(adminQuoteUrl)
                    + "\" style=\"display:inline-block;background:#4f46e5;color:#ffffff;text-decoration:none;padding:10px 18px;border-radius:6px;font-weight:bold;font-size:14px;\">"
                    + "Ouvrir l'administration et activer ce plan</a></p>"
                    + "<div style=\"border-top:1px solid #e5e7eb;padding-top:14px;\">"
                    + "<p style=\"margin:0 0 6px;font-size:12px;font-weight:bold;color:#4b5563;text-transform:uppercase;\">"
                    + "Bloc structuré pour automatisation (n8n / script / API)</p>"
                    + "<pre style=\"background:#111827;color:#e5e7eb;padding:12px;border-radius:6px;font-size:12px;overflow-x:auto;margin:0;white-space:pre-wrap;\">"
                    + HtmlUtils.htmlEscape(automationBlock)
                    + "</pre></div>"
                    + "</div></div></body></html>";

            MimeMessage message = createPreparedMessage(targetEmail, subject, plainText, html, true);
            mailSender.send(message);
            log.info("Notification activation par virement envoyée à {} (ref={}, orgId={}, planId={}, period={})",
                    targetEmail, ref, req.getOrganizationId(), req.getPricingPlanId(), period);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de la notification activation virement à {}: {}",
                    targetEmail, e.getMessage(), e);
        }
    }

    /**
     * Envoie au client un email de confirmation dès que l'administrateur active son plan (1 mois ou 1 an).
     */
    public void sendPlanActivatedEmail(
            String toEmail,
            String organizationName,
            String planName,
            BillingPeriod billingPeriod,
            LocalDate startDate,
            LocalDate endDate,
            Integer monthlyQuota,
            String paymentReference) {
        if (toEmail == null || toEmail.isBlank()) {
            return;
        }
        try {
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy");
            String safeOrg = notBlankOr(organizationName, "Votre organisation");
            String safePlan = notBlankOr(planName, "Plan tarifaire TCI");
            BillingPeriod period = billingPeriod != null ? billingPeriod : BillingPeriod.MONTHLY;
            String durationLabel = period.getFrenchLabel();
            String startStr = startDate != null ? startDate.format(fmt) : "-";
            String endStr = endDate != null ? endDate.format(fmt) : "-";
            String quotaStr = monthlyQuota != null ? monthlyQuota + " crédits / mois" : "Illimité";
            String statsUrl = buildFrontendPath("/organization/stats");

            String subject = "Votre plan TCI est activé (" + safePlan + " - " + durationLabel + ")";
            String annualNote = period == BillingPeriod.ANNUAL
                    ? "Votre quota mensuel sera réinitialisé automatiquement chaque mois pendant la durée de votre abonnement annuel, sans reconduction automatique à l'échéance."
                    : "Votre abonnement est valable pour la période indiquée ci-dessus, sans reconduction automatique à l'échéance.";

            String plainText = "Bonjour " + safeOrg + ",\n\n"
                    + "Votre plan tarifaire TCI a été activé avec succès.\n\n"
                    + "Plan activé             : " + safePlan + "\n"
                    + "Durée                   : " + durationLabel + "\n"
                    + "Période active          : du " + startStr + " au " + endStr + " inclus\n"
                    + "Quota mensuel IA        : " + quotaStr + "\n"
                    + (paymentReference != null && !paymentReference.isBlank()
                            ? "Référence de paiement   : " + paymentReference + "\n" : "")
                    + "\n" + annualNote + "\n\n"
                    + "Accéder à votre espace organisation :\n" + statsUrl;

            String html = "<!DOCTYPE html><html lang=\"fr\"><head><meta charset=\"UTF-8\"></head>"
                    + "<body style=\"font-family:Arial,sans-serif;color:#1f2937;line-height:1.5;background:#f4f6f9;margin:0;padding:20px;\">"
                    + "<div style=\"max-width:600px;margin:0 auto;background:#ffffff;border-radius:8px;overflow:hidden;border:1px solid #e5e7eb;\">"
                    + "<div style=\"background:#0f766e;color:#ffffff;padding:18px 24px;\">"
                    + "<h2 style=\"margin:0;font-size:18px;\">Votre plan TCI est activé</h2></div>"
                    + "<div style=\"padding:22px 24px;\">"
                    + "<p>Bonjour <strong>" + HtmlUtils.htmlEscape(safeOrg) + "</strong>,</p>"
                    + "<p>Nous confirmons l'activation de votre abonnement TCI :</p>"
                    + "<table style=\"width:100%;border-collapse:collapse;font-size:14px;margin-bottom:16px;\">"
                    + rowHtml("Plan activé", "<strong>" + HtmlUtils.htmlEscape(safePlan) + "</strong>")
                    + rowHtml("Durée", HtmlUtils.htmlEscape(durationLabel))
                    + rowHtml("Période active", "<strong>du " + HtmlUtils.htmlEscape(startStr) + " au " + HtmlUtils.htmlEscape(endStr) + " inclus</strong>")
                    + rowHtml("Quota mensuel IA", HtmlUtils.htmlEscape(quotaStr))
                    + (paymentReference != null && !paymentReference.isBlank()
                            ? rowHtml("Référence de paiement", HtmlUtils.htmlEscape(paymentReference)) : "")
                    + "</table>"
                    + "<p style=\"font-size:13px;color:#4b5563;\">" + HtmlUtils.htmlEscape(annualNote) + "</p>"
                    + "<p style=\"margin:18px 0 0;\">"
                    + "<a href=\"" + HtmlUtils.htmlEscape(statsUrl)
                    + "\" style=\"display:inline-block;background:#0f766e;color:#ffffff;text-decoration:none;padding:10px 18px;border-radius:6px;font-weight:bold;font-size:14px;\">"
                    + "Accéder à mon espace organisation</a></p>"
                    + "</div></div></body></html>";

            MimeMessage message = createPreparedMessage(toEmail.trim(), subject, plainText, html, true);
            mailSender.send(message);
            log.info("Email confirmation activation envoyé à {} (plan={}, period={}, {}->{})",
                    toEmail, safePlan, period, startStr, endStr);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de l'email de confirmation d'activation à {}: {}",
                    toEmail, e.getMessage(), e);
        }
    }

    /**
     * Envoie un email de rappel avant l'expiration d'un abonnement payant (J-7 ou J-2).
     */
    public void sendSubscriptionExpirationReminderEmail(
            String toEmail,
            String organizationName,
            String planName,
            BillingPeriod billingPeriod,
            LocalDate endDate,
            int daysRemaining) {
        if (toEmail == null || toEmail.isBlank() || endDate == null) {
            return;
        }
        try {
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy");
            String safeOrg = notBlankOr(organizationName, "Votre organisation");
            String safePlan = notBlankOr(planName, "Plan tarifaire TCI");
            BillingPeriod period = billingPeriod != null ? billingPeriod : BillingPeriod.MONTHLY;
            String durationLabel = period.getFrenchLabel();
            String endStr = endDate.format(fmt);
            String renewUrl = buildFrontendPath("/choose-plan");
            String urgencyPrefix = daysRemaining <= 2
                    ? "Expiration dans " + daysRemaining + " jours"
                    : "Rappel d'échéance dans " + daysRemaining + " jours";

            String subject = "[TCI] " + urgencyPrefix + " — Renouvellement de votre forfait " + safePlan;

            String plainText = "Bonjour " + safeOrg + ",\n\n"
                    + "Votre forfait TCI \"" + safePlan + "\" (" + durationLabel + ") arrive à échéance le "
                    + endStr + " (dans " + daysRemaining + " jour(s)).\n\n"
                    + "Conformément à votre formule sans reconduction automatique, les recherches assistées par IA "
                    + "seront suspendues après cette date si vous ne renouvelez pas votre forfait.\n"
                    + "Les outils de décodage par code et de comparaison DZ <-> UE restent gratuits et illimités.\n\n"
                    + "Renouveler votre forfait pour 1 mois ou 1 an (CIB / Edahabia, Carte bancaire ou virement) :\n"
                    + renewUrl;

            String headerBg = daysRemaining <= 2 ? "#b45309" : "#1e3c72";
            String html = "<!DOCTYPE html><html lang=\"fr\"><head><meta charset=\"UTF-8\"></head>"
                    + "<body style=\"font-family:Arial,sans-serif;color:#1f2937;line-height:1.5;background:#f4f6f9;margin:0;padding:20px;\">"
                    + "<div style=\"max-width:600px;margin:0 auto;background:#ffffff;border-radius:8px;overflow:hidden;border:1px solid #e5e7eb;\">"
                    + "<div style=\"background:" + headerBg + ";color:#ffffff;padding:18px 24px;\">"
                    + "<h2 style=\"margin:0;font-size:18px;\">" + HtmlUtils.htmlEscape(urgencyPrefix) + "</h2></div>"
                    + "<div style=\"padding:22px 24px;\">"
                    + "<p>Bonjour <strong>" + HtmlUtils.htmlEscape(safeOrg) + "</strong>,</p>"
                    + "<p>Votre forfait TCI arrive bientôt à échéance :</p>"
                    + "<table style=\"width:100%;border-collapse:collapse;font-size:14px;margin-bottom:16px;\">"
                    + rowHtml("Forfait actif", "<strong>" + HtmlUtils.htmlEscape(safePlan) + "</strong>")
                    + rowHtml("Formule", HtmlUtils.htmlEscape(durationLabel))
                    + rowHtml("Date d'échéance", "<strong>" + HtmlUtils.htmlEscape(endStr) + "</strong> (dans " + daysRemaining + " jours)")
                    + "</table>"
                    + "<p style=\"font-size:13px;color:#4b5563;\">"
                    + "Il n'y a <strong>aucune reconduction automatique</strong>. Après le " + HtmlUtils.htmlEscape(endStr)
                    + ", les recherches assistées par IA seront suspendues jusqu'à votre renouvellement. "
                    + "Le décodage officiel et le comparateur DZ ↔ UE restent accessibles gratuitement."
                    + "</p>"
                    + "<p style=\"margin:20px 0 0;\">"
                    + "<a href=\"" + HtmlUtils.htmlEscape(renewUrl)
                    + "\" style=\"display:inline-block;background:" + headerBg + ";color:#ffffff;text-decoration:none;padding:11px 20px;border-radius:6px;font-weight:bold;font-size:14px;\">"
                    + "Renouveler mon forfait (1 mois ou 1 an)</a></p>"
                    + "</div></div></body></html>";

            MimeMessage message = createPreparedMessage(toEmail.trim(), subject, plainText, html, true);
            mailSender.send(message);
            log.info("Email rappel expiration J-{} envoyé à {} (plan={}, endDate={})",
                    daysRemaining, toEmail, safePlan, endStr);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi du rappel d'expiration J-{} à {}: {}",
                    daysRemaining, toEmail, e.getMessage(), e);
        }
    }

    private String rowHtml(String label, String valueHtml) {
        return "<tr>"
                + "<td style=\"padding:7px 10px;border-bottom:1px solid #e5e7eb;color:#4b5563;width:38%;\">"
                + HtmlUtils.htmlEscape(label) + "</td>"
                + "<td style=\"padding:7px 10px;border-bottom:1px solid #e5e7eb;color:#111827;\">"
                + valueHtml + "</td>"
                + "</tr>";
    }

    private String buildFrontendPath(String path) {
        String base = trimTrailingSlash(getFrontendUrl());
        return base + path;
    }

    private String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://hscode.enclume-numerique.com";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String notBlankOr(String value, String fallback) {
        return (value != null && !value.isBlank()) ? value.trim() : fallback;
    }

    private String nullToEmpty(Object value) {
        return value != null ? String.valueOf(value) : "";
    }

    private String formatAmount(BigDecimal amount) {
        if (amount == null) {
            return "-";
        }
        BigDecimal normalized = amount.stripTrailingZeros();
        return normalized.scale() < 0 ? normalized.setScale(0).toPlainString() : normalized.toPlainString();
    }

    private String escapeJson(String input) {
        if (input == null) {
            return "";
        }
        return input
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /**
     * Récupère l'URL du frontend depuis les variables d'environnement ou utilise une valeur par défaut.
     */
    private String getFrontendUrl() {
        return frontendUrl != null ? frontendUrl : "https://hscode.enclume-numerique.com";
    }
}

