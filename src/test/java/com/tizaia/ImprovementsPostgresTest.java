package com.tizaia;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Repite ImprovementsTest contra PostgreSQL real: avisos sin duplicados entre réplicas, gracia, uso, exportación... */
@SpringBootTest(properties = {"tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres", "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "tiza.admin.password=Admin-de-prueba-123", "tiza.billing.grace-days=3"})
@AutoConfigureMockMvc
class ImprovementsPostgresTest extends ImprovementsTest {
    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) { PgSupport.useNewDatabase(registry); }
}