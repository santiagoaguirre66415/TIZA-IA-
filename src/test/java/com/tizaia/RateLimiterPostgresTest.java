package com.tizaia;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** El limitador compartido contra un PostgreSQL real: aquí sí hay concurrencia de verdad entre conexiones. */
@SpringBootTest(properties = {"tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres", "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "tiza.admin.password=Admin-de-prueba-123"})
class RateLimiterPostgresTest extends RateLimiterDbTest {
    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) { PgSupport.useNewDatabase(registry); }
}