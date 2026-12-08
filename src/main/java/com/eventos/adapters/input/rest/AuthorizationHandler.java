package com.eventos.adapters.input.rest;

import com.eventos.application.auth.AuthenticatedSession;
import com.eventos.application.ports.output.SessionStore;
import com.eventos.domain.exceptions.ForbiddenException;
import com.eventos.domain.exceptions.UnauthorizedException;
import com.eventos.domain.model.UserRole;
import io.javalin.http.Context;
import java.util.Optional;

/**
 * Autoriza operações no servidor (RNF-06): ocultar botões no cliente nunca é considerado autorização.
 * Sem sessão válida responde 401; com sessão mas sem permissão responde 403.
 */
public class AuthorizationHandler {
    private final SessionStore sessionStore;

    public AuthorizationHandler(SessionStore sessionStore) {
        this.sessionStore = sessionStore;
    }

    public AuthenticatedSession requireAuthenticated(Context ctx) {
        return findSession(ctx)
                .orElseThrow(() -> new UnauthorizedException("Autenticação obrigatória ou sessão expirada."));
    }

    public Optional<AuthenticatedSession> findSession(Context ctx) {
        return sessionStore.findValid(extractBearerToken(ctx));
    }

    public AuthenticatedSession requireRole(Context ctx, UserRole... roles) {
        AuthenticatedSession session = requireAuthenticated(ctx);
        if (!session.hasAnyRole(roles)) {
            throw new ForbiddenException("Seu perfil não possui permissão para esta operação.");
        }
        return session;
    }

    /** Dados pessoais da conta: só o titular ou o administrador (RNF-08). */
    public AuthenticatedSession requireSelfOrAdmin(Context ctx, Long requestedUserId) {
        AuthenticatedSession session = requireAuthenticated(ctx);
        if (!session.userId().equals(requestedUserId) && !session.hasAnyRole(UserRole.ADMIN)) {
            throw new ForbiddenException("Não é permitido acessar ou alterar dados de outro participante.");
        }
        return session;
    }

    public String extractBearerToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.startsWith("Bearer ")) return null;
        return header.substring("Bearer ".length()).trim();
    }
}
