package com.tizaia.model;

/** Planes de suscripción (RF-12). Precios en pesos colombianos por mes. */
public enum Plan {
    NINGUNO("Sin plan", 0, false),
    BASICO("Plan Básico", 20_000, false),
    AVANZADO("Plan Avanzado (RAG)", 100_000, true);

    private final String label;
    private final long priceCop;
    private final boolean rag;

    Plan(String label, long priceCop, boolean rag) {
        this.label = label;
        this.priceCop = priceCop;
        this.rag = rag;
    }

    public String label() { return label; }
    public long priceCop() { return priceCop; }
    /** true si incluye base de conocimiento y generación de documentos. */
    public boolean rag() { return rag; }
}
