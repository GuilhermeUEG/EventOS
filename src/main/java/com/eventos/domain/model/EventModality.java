package com.eventos.domain.model;

/** Como o público participa do evento (RF-04). */
public enum EventModality {
    IN_PERSON("Presencial"),
    ONLINE("On-line"),
    HYBRID("Híbrido");

    private final String description;

    EventModality(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}
