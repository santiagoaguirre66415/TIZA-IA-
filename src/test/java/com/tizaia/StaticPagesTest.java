package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Revisa las páginas estáticas sin necesidad de un navegador: cada identificador es único (un duplicado hace que el
 * JavaScript actúe sobre el elemento equivocado), cada archivo que se enlaza existe, no hay texto con la codificación
 * dañada, y cada página tiene idioma, título, un solo <main> y un solo <h1>. Nació de un error real al editar cuenta.html.
 */
class StaticPagesTest {

    private static final Path ROOT = Path.of("src", "main", "resources", "static");

    private static List<Path> pages() throws IOException {
        try (Stream<Path> s = Files.walk(ROOT)) { return s.filter(p -> p.toString().endsWith(".html")).sorted().toList(); }
    }

    private static String read(Path p) throws IOException { return Files.readString(p, StandardCharsets.UTF_8); }

    @Test
    void hayPaginasQueRevisar() throws IOException {
        assertThat(pages().size()).isGreaterThanOrEqualTo(13);
    }

    @Test
    void ningunIdentificadorSeRepiteEnUnaPagina() throws IOException {
        for (Path p : pages()) {
            Set<String> seen = new HashSet<>();
            List<String> dups = new ArrayList<>();
            Matcher m = Pattern.compile("\\sid=\"([^\"]+)\"").matcher(read(p));
            while (m.find()) if (!seen.add(m.group(1))) dups.add(m.group(1));
            assertThat(dups).as("ids duplicados en " + p.getFileName()).isEmpty();
        }
    }

    @Test
    void cadaScriptYHojaDeEstilosLocalExiste() throws IOException {
        Pattern ref = Pattern.compile("(?:src|href)=\"(/[^\"#?]+\\.(?:js|css|png|svg|woff2))\"");
        for (Path p : pages()) {
            Matcher m = ref.matcher(read(p));
            while (m.find()) {
                assertThat(Files.exists(ROOT.resolve(m.group(1).substring(1)))).as(p.getFileName() + " enlaza " + m.group(1)).isTrue();
            }
        }
    }

    @Test
    void ningunaPaginaCargaRecursosDeOtrosDominios() throws IOException {
        for (Path p : pages()) {
            // La política de seguridad solo permite el propio sitio: un recurso externo simplemente no cargaría
            assertThat(read(p)).as(p.getFileName() + " no debe cargar recursos externos")
                    .doesNotContainPattern("(?:src|href)=\"https?://(?!localhost)[^\"]+\\.(?:js|css|woff2?|png|jpe?g|svg)");
        }
    }

    @Test
    void ningunArchivoDelFrontendTieneTextoConLaCodificacionDanada() throws IOException {
        try (Stream<Path> files = Files.walk(ROOT)) {
            for (Path p : files.filter(f -> f.toString().matches(".*\\.(html|js|css)$")).toList()) {
                assertThat(read(p)).as("mojibake en " + p).doesNotContain("Ã¡", "Ã©", "Ã±", "Ã³", "Ãº", "Â¿", "Â¡", "�");
            }
        }
    }

    @Test
    void cadaPaginaTieneIdiomaTituloYSuEstructuraBasica() throws IOException {
        for (Path p : pages()) {
            String html = read(p);
            String name = p.getFileName().toString();
            assertThat(html).as(name).contains("<html lang=\"es\">").containsPattern("<title>[^<]+</title>");
            assertThat(html.split("<main", -1).length - 1).as(name + ": un solo <main>").isEqualTo(1);
            assertThat(html.split("</main>", -1).length - 1).as(name + ": <main> bien cerrado").isEqualTo(1);
            // Las etiquetas no pueden estar pegadas a una 't' (así se veía un reemplazo de texto mal hecho)
            assertThat(html).as(name).doesNotContainPattern("\\n\\s*t(?:div|table|tbody|section|form|ul|li|span|p|button)\\b");
        }
    }

    @Test
    void laAplicacionTieneUnSoloH1YLasPaginasPublicasTambien() throws IOException {
        for (String page : new String[] {"app.html", "index.html", "acceso.html", "cuenta.html", "admin.html", "terminos.html", "privacidad.html"}) {
            String html = read(ROOT.resolve(page));
            // En app.html el título de bienvenida se dibuja por JavaScript: no debe volver a ser un segundo <h1>
            assertThat(html.split("<h1", -1).length - 1).as(page + ": un solo <h1>").isEqualTo(1);
        }
        assertThat(read(ROOT.resolve("js/app.js"))).as("el título de bienvenida es h2").doesNotContain("<h1>");
    }
}
