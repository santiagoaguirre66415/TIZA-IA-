package com.tizaia.config;

import com.tizaia.model.AppUser;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Periodo de gracia tras vencer un plan: el usuario conserva el acceso unos días mientras renueva. */
@Component
public class BillingConfig {
    public BillingConfig(@Value("${tiza.billing.grace-days:3}") int graceDays) {
        AppUser.setGrace(Duration.ofDays(Math.max(0, graceDays)));
    }
}