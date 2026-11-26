package com.tizaia;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Repite todas las pruebas de KnowledgeExportTest contra un PostgreSQL real (migraciones V1..V6 desde cero, validate, bloqueos). */
@SpringBootTest(properties = {"tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres", "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "tiza.admin.password=Admin-de-prueba-123"})
@AutoConfigureMockMvc
class KnowledgeExportPostgresTest extends KnowledgeExportTest {
    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) { PgSupport.useNewDatabase(registry); }
}