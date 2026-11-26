package com.tizaia;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Repite todas las pruebas de WompiPaymentTest contra un PostgreSQL real (migraciones V1..V3 desde cero, validate, bloqueos). */
@SpringBootTest(properties = {"tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres", "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "tiza.admin.password=Admin-de-prueba-123", "tiza.public-url=https://tiza.example.com", "tiza.wompi.public-key=pub_test_abc", "tiza.wompi.integrity-secret=test_integrity_xyz", "tiza.wompi.events-secret=test_events_123"})
@AutoConfigureMockMvc
class WompiPostgresTest extends WompiPaymentTest {
    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) { PgSupport.useNewDatabase(registry); }
}