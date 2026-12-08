package com.eventos.domain.model;

import com.eventos.domain.exceptions.ValidationException;

/** Limite de tamanho dos textos curtos, para recusar o excesso com mensagem clara em vez de falhar na gravação. */
final class TextRules {
    private TextRules() {
    }

    static String limit(String value, int max, String label) {
        if (value != null && value.length() > max) {
            throw new ValidationException(label + " deve ter no máximo " + max + " caracteres.");
        }
        return value;
    }
}
