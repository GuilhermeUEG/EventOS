package com.eventos.domain.model;

/**
 * Value Object do local do evento: a modalidade e, opcionalmente, o endereço ou link de acesso (RF-04).
 * As salas de cada atividade continuam em {@link ActivityLocation}.
 */
public record EventVenue(EventModality modality, String place) {
    public static final int MAX_PLACE_LENGTH = 255;

    public EventVenue {
        modality = modality != null ? modality : EventModality.IN_PERSON;
        place = place != null ? TextRules.limit(place.trim(), MAX_PLACE_LENGTH, "O local do evento") : "";
    }

    public static EventVenue unspecified() {
        return new EventVenue(EventModality.IN_PERSON, "");
    }
}
