package com.muhend.backend.payment.config;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Coordonnées bancaires optionnelles pour le règlement par virement (DZ / UE),
 * configurées via variables d'environnement (.env).
 */
@Component
@Data
public class BankTransferConfig {

    @Value("${bank.transfer.dz.account-holder:}")
    private String dzAccountHolder;

    @Value("${bank.transfer.dz.bank-name:}")
    private String dzBankName;

    @Value("${bank.transfer.dz.rib:}")
    private String dzRib;

    @Value("${bank.transfer.dz.ccp:}")
    private String dzCcp;

    @Value("${bank.transfer.dz.instructions:}")
    private String dzInstructions;

    @Value("${bank.transfer.eu.account-holder:}")
    private String euAccountHolder;

    @Value("${bank.transfer.eu.bank-name:}")
    private String euBankName;

    @Value("${bank.transfer.eu.iban:}")
    private String euIban;

    @Value("${bank.transfer.eu.bic:}")
    private String euBic;

    @Value("${bank.transfer.eu.instructions:}")
    private String euInstructions;

    public boolean isDzConfigured() {
        return hasText(dzRib) || hasText(dzCcp);
    }

    public boolean isEuConfigured() {
        return hasText(euIban);
    }

    public Map<String, Object> toPublicMap() {
        Map<String, Object> dz = new LinkedHashMap<>();
        dz.put("configured", isDzConfigured());
        dz.put("accountHolder", safe(dzAccountHolder));
        dz.put("bankName", safe(dzBankName));
        dz.put("rib", safe(dzRib));
        dz.put("ccp", safe(dzCcp));
        dz.put("instructions", safe(dzInstructions));

        Map<String, Object> eu = new LinkedHashMap<>();
        eu.put("configured", isEuConfigured());
        eu.put("accountHolder", safe(euAccountHolder));
        eu.put("bankName", safe(euBankName));
        eu.put("iban", safe(euIban));
        eu.put("bic", safe(euBic));
        eu.put("instructions", safe(euInstructions));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dz", dz);
        result.put("eu", eu);
        return result;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String safe(String value) {
        return value != null ? value.trim() : "";
    }
}
