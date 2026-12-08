package com.eventos.domain.policies;

import com.eventos.domain.exceptions.ValidationException;
import java.util.Locale;

/**
 * Factory das políticas de frequência: traduz a chave configurada na atividade (e persistida)
 * para a estratégia correspondente. É o único ponto que conhece as classes concretas.
 */
public class AttendancePolicyFactory {
    /** Sem chave vale o check-in único; chave desconhecida é recusada em vez de virar outra regra sem aviso. */
    public static AttendancePolicy create(String key) {
        if (key == null || key.isBlank()) return new SingleCheckInPolicy();
        return switch (key.toUpperCase(Locale.ROOT).trim()) {
            case SingleCheckInPolicy.KEY -> new SingleCheckInPolicy();
            case CheckInCheckOutPolicy.KEY, "ENTRADA_SAIDA" -> new CheckInCheckOutPolicy();
            case ManualOnlyPolicy.KEY, "MANUAL" -> new ManualOnlyPolicy();
            default -> throw new ValidationException("Política de frequência desconhecida: " + key + ". Valores aceitos: "
                    + String.join(", ", SingleCheckInPolicy.KEY, CheckInCheckOutPolicy.KEY, ManualOnlyPolicy.KEY) + ".");
        };
    }
}
