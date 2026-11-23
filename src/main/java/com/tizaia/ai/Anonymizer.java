package com.tizaia.ai;

import java.util.regex.Pattern;

/** Enmascara datos de contacto e identificadores antes de enviar texto al proveedor de IA externo. */
public final class Anonymizer {
    private Anonymizer() {}

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern LONG_NUMBER = Pattern.compile("(?<![\\d.,])\\d[\\d .-]{5,}\\d(?![\\d])");

    public static String mask(String text) {
        String t = EMAIL.matcher(text).replaceAll("[correo]");
        return LONG_NUMBER.matcher(t).replaceAll("[número]");
    }
}
