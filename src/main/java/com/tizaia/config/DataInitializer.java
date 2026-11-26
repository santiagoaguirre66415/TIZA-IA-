package com.tizaia.config;

import com.tizaia.model.AppUser;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.model.Role;
import com.tizaia.repository.Repositories.KnowledgeRepository;
import com.tizaia.repository.Repositories.UserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Crea el administrador inicial y una base de conocimiento de ejemplo si la BD está vacía. */
@Component
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final UserRepository users;
    private final KnowledgeRepository knowledge;
    private final PasswordEncoder encoder;
    private final String adminEmail;
    private final String adminPassword;
    private final boolean prod;

    private final com.tizaia.repository.Repositories.PlanRepository plans;

    public DataInitializer(com.tizaia.repository.Repositories.PlanRepository plans,
                           UserRepository users, KnowledgeRepository knowledge, PasswordEncoder encoder,
                           @Value("${tiza.admin.email}") String adminEmail,
                           @Value("${tiza.admin.password:}") String adminPassword,
                           org.springframework.core.env.Environment env) {
        this.prod = env.acceptsProfiles(org.springframework.core.env.Profiles.of("prod"));
        this.plans = plans;
        this.users = users;
        this.knowledge = knowledge;
        this.encoder = encoder;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(String... args) {
        if (!users.existsByRole(Role.ADMIN)) {
            String pwd = adminPassword;
            boolean generated = pwd.isBlank();
            if (generated && prod) {
                throw new IllegalStateException("En producción define TIZA_ADMIN_PASSWORD (no se genera ni se imprime en el log)");
            }
            if (generated) {
                byte[] b = new byte[12];
                new SecureRandom().nextBytes(b);
                pwd = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
            }
            AppUser admin = new AppUser();
            admin.setName("Administrador");
            admin.setInstitution("Tiza.ia");
            admin.setEmail(adminEmail.toLowerCase());
            admin.setPasswordHash(encoder.encode(pwd));
            admin.setRole(Role.ADMIN);
            admin.setEmailVerified(true);
            admin.setPlan(plans.findById(com.tizaia.model.Plan.NONE).orElseThrow());
            users.save(admin);
            if (generated) {
                log.warn("Administrador creado: {} / contraseña temporal: {}  (cámbiala o define TIZA_ADMIN_PASSWORD)", adminEmail, pwd);
            } else {
                log.info("Administrador creado: {}", adminEmail);
            }
        }
        // El contenido de ejemplo solo se siembra en desarrollo: en producción la base empieza vacía y el administrador
        // carga normativa real y revisada (panel de administración > Base de conocimiento).
        if (!prod && knowledge.count() == 0) {
            // Base de ejemplo con descripciones generales; el contenido debe ser validado por un abogado antes de producción.
            knowledge.saveAll(List.of(
                new KnowledgeEntry("Ley 115 de 1994 – Ley General de Educación",
                    "Norma marco del servicio educativo en Colombia: fines de la educación, organización del sistema, "
                    + "gobierno escolar, funciones del rector y de los establecimientos educativos.",
                    "ley 115,ley general de educacion,rector,gobierno escolar,educacion,institucion educativa"),
                new KnowledgeEntry("Ley 1620 de 2013 y Decreto 1965 de 2013 – Convivencia escolar",
                    "Crean el Sistema Nacional de Convivencia Escolar y establecen el Comité Escolar de Convivencia, "
                    + "la ruta de atención integral y los protocolos frente al acoso escolar y la violencia escolar.",
                    "convivencia,acoso,bullying,comite de convivencia,ruta de atencion,violencia escolar,1620"),
                new KnowledgeEntry("Decreto 1075 de 2015 – Decreto Único Reglamentario del Sector Educación",
                    "Compila la reglamentación del sector educativo, incluyendo el manual de convivencia, el "
                    + "sistema de evaluación de estudiantes, la matrícula y el debido proceso en el ámbito escolar.",
                    "decreto 1075,manual de convivencia,evaluacion,matricula,debido proceso,reglamento"),
                new KnowledgeEntry("Ley 1098 de 2006 – Código de la Infancia y la Adolescencia",
                    "Establece los derechos de niños, niñas y adolescentes, el interés superior del menor y las "
                    + "obligaciones de las instituciones educativas en su protección y en el deber de denunciar.",
                    "menor,menores,nino,nina,adolescente,infancia,proteccion,denuncia,1098"),
                new KnowledgeEntry("Ley 1581 de 2012 – Protección de datos personales",
                    "Regula el tratamiento de datos personales (habeas data): autorización del titular, finalidades, "
                    + "y reglas reforzadas para datos de menores de edad y datos sensibles.",
                    "datos personales,habeas data,privacidad,autorizacion,1581,datos sensibles"),
                new KnowledgeEntry("Estructura general de una resolución rectoral",
                    "Una resolución rectoral suele incluir: encabezado con número y fecha, identificación de quien "
                    + "decide, 'CONSIDERANDO' con los fundamentos de hecho y de derecho, 'RESUELVE' con artículos "
                    + "numerados, mención de los recursos procedentes y la fórmula 'Comuníquese y cúmplase' con firma.",
                    "resolucion,rectoral,rector,considerando,resuelve,articulo,sancion,medida,documento")
            ));
        }
    }
}
