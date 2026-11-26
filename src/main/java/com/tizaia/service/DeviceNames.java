package com.tizaia.service;

/** Convierte el User-Agent en un nombre que el usuario reconozca ("Chrome en Windows"). Solo es informativo. */
final class DeviceNames {
    private DeviceNames() {}

    static String describe(String ua) {
        if (ua == null || ua.isBlank()) return "Dispositivo desconocido";
        String browser = ua.contains("Edg/") ? "Edge" : ua.contains("OPR/") || ua.contains("Opera") ? "Opera"
                : ua.contains("Firefox/") ? "Firefox" : ua.contains("Chrome/") || ua.contains("CriOS/") ? "Chrome"
                : ua.contains("Safari/") ? "Safari" : ua.startsWith("PostmanRuntime") ? "Postman" : "Navegador";
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Android") ? "Android"
                : ua.contains("iPhone") || ua.contains("iPad") ? "iOS" : ua.contains("Mac OS") ? "macOS"
                : ua.contains("Linux") ? "Linux" : null;
        return os == null ? browser : browser + " en " + os;
    }
}
