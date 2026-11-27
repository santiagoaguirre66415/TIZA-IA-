package com.tizaia.web;

import com.tizaia.service.Dto.UsageView;
import com.tizaia.service.UsageService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Resumen de uso del sistema (solo administradores: la ruta está bajo /api/admin). */
@RestController
@RequestMapping("/api/admin")
public class UsoController {
    private final UsageService usage;
    public UsoController(UsageService usage) { this.usage = usage; }

    @GetMapping("/uso")
    public UsageView usage() { return usage.summary(); }
}