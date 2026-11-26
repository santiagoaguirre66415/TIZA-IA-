package com.tizaia.model;

import jakarta.persistence.*;

/**
 * Plan de suscripción (RF-12). Vive en la base de datos y lo edita el administrador: precio en pesos
 * colombianos por 30 días, cupo mensual de consultas y si incluye RAG/generación de documentos.
 */
@Entity
@Table(name = "plans")
public class Plan {

    public static final String NONE = "NINGUNO";

    @Id
    @Column(length = 20)
    private String code;

    @Column(nullable = false, length = 60)
    private String label;

    @Column(nullable = false)
    private long priceCop;

    @Column(nullable = false)
    private boolean rag;

    @Column(name = "monthly_quota", nullable = false)
    private int quota;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private int sortOrder;

    protected Plan() {}

    public boolean isNone() { return NONE.equals(code); }

    public String getCode() { return code; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public long getPriceCop() { return priceCop; }
    public void setPriceCop(long priceCop) { this.priceCop = priceCop; }
    public boolean isRag() { return rag; }
    public void setRag(boolean rag) { this.rag = rag; }
    public int getQuota() { return quota; }
    public void setQuota(int quota) { this.quota = quota; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public int getSortOrder() { return sortOrder; }
}
