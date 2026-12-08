package com.eventos.adapters.input.rest;

import com.eventos.application.auth.AuthenticatedSession;
import com.eventos.application.commands.EventUpdate;
import com.eventos.application.ports.input.EventUseCase;
import com.eventos.domain.exceptions.ValidationException;
import com.eventos.domain.model.ActivityType;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.EventModality;
import com.eventos.domain.model.EventStatus;
import com.eventos.domain.model.EventVenue;
import com.eventos.domain.model.Period;
import com.eventos.domain.model.UserRole;
import com.eventos.domain.policies.CertificateEligibilityPolicy;
import com.eventos.domain.policies.CertificatePolicyFactory;
import com.eventos.domain.policies.CertificatePolicySpec;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Eventos: consulta, ciclo de vida e regra de certificado (RF-04, RF-10, RF-11). A visibilidade pública depende
 * do estado do evento (RN-04) e a alteração é restrita ao organizador responsável ou ao administrador (RN-18).
 */
class EventController {
    /** Teto de eventos por página quando `limit` é informado; sem `limit` a lista vem inteira (é o que o desktop usa). */
    private static final int MAX_PAGE_SIZE = 500;

    private final EventUseCase eventUseCase;
    private final ApiSupport support;

    EventController(EventUseCase eventUseCase, ApiSupport support) {
        this.eventUseCase = eventUseCase;
        this.support = support;
    }

    void register(Javalin app) {
        app.get("/api/events", this::listEvents);
        app.get("/api/events/{id}", this::getEvent);
        app.post("/api/events", this::createEvent);
        app.put("/api/events/{id}", this::updateEvent);
        app.put("/api/events/{id}/certificate-policy", this::changeCertificatePolicy);
        app.post("/api/events/{id}/publish", this::publishEvent);
        app.post("/api/events/{id}/cancel", this::cancelEvent);
        app.post("/api/events/{id}/finish", this::finishEvent);
    }

    private void listEvents(Context ctx) {
        ActivityType type = support.parseEnum(ActivityType.class, ctx.queryParam("type"), "type");
        EventStatus status = support.parseEnum(EventStatus.class, ctx.queryParam("status"), "status");
        AuthenticatedSession session = support.authorization().findSession(ctx).orElse(null);
        boolean staff = session != null && session.hasAnyRole(UserRole.ADMIN, UserRole.ORGANIZER);

        boolean mine = session != null && "true".equalsIgnoreCase(ctx.queryParam("mine"));
        // "Meus eventos" do participante são os em que se inscreveu, inclusive os já encerrados.
        boolean attending = mine && !staff;

        List<Event> events = eventUseCase.filterEvents(
                ctx.queryParam("search"), ctx.queryParam("track"), type, status, staff || attending);
        if (attending) {
            Set<Long> registered = support.registeredEventIds(session.userId());
            events = events.stream()
                    .filter(e -> registered.contains(e.getId()) && e.getStatus() != EventStatus.DRAFT)
                    .toList();
        }
        if (session != null && session.role() == UserRole.ORGANIZER) {
            // Rascunhos e eventos encerrados de outros organizadores não são exibidos.
            events = events.stream()
                    .filter(e -> e.isPubliclyVisible() || session.userId().equals(e.getOrganizerId()))
                    .toList();
        }
        if (staff && mine) {
            events = events.stream().filter(e -> session.userId().equals(e.getOrganizerId())).toList();
        }
        // Paginação opcional: o total vai no cabeçalho para a tela dizer "mostrando X de N".
        ctx.header("X-Total-Count", String.valueOf(events.size()));
        int offset = nonNegativeInt(ctx.queryParam("offset"), "offset", 0);
        int limit = ctx.queryParam("limit") == null
                ? Integer.MAX_VALUE
                : Math.min(nonNegativeInt(ctx.queryParam("limit"), "limit", MAX_PAGE_SIZE), MAX_PAGE_SIZE);
        ctx.json(ApiMapper.events(events.stream().skip(offset).limit(limit).toList()));
    }

    private static int nonNegativeInt(String text, String name, int fallback) {
        if (text == null || text.isBlank()) return fallback;
        try {
            int value = Integer.parseInt(text.trim());
            if (value >= 0) return value;
        } catch (NumberFormatException ignored) {
            // cai na mensagem abaixo
        }
        throw new ValidationException("O parâmetro '" + name + "' deve ser um número inteiro maior ou igual a zero.");
    }

    private void getEvent(Context ctx) {
        Event event = eventUseCase.getEvent(support.pathId(ctx, "id"));
        support.requireVisibleOrManager(ctx, event);
        ctx.json(ApiMapper.event(event));
    }

    private void createEvent(Context ctx) {
        AuthenticatedSession session = support.authorization().requireRole(ctx, UserRole.ADMIN, UserRole.ORGANIZER);
        ApiRequests.CreateEvent body = support.body(ctx, ApiRequests.CreateEvent.class);
        LocalDateTime start = support.parseDateTime(body.start());
        LocalDateTime end = support.parseDateTime(body.end());

        Event event = new Event(null, body.title(), body.description(), new Period(start, end), EventStatus.DRAFT,
                session.userId(), new ArrayList<>(), body.maxCapacity() != null ? body.maxCapacity() : 500,
                body.certificatePolicy() != null ? toPolicy(body.certificatePolicy()) : CertificatePolicyFactory.defaultPolicy());
        event.configureRegistration(
                body.activitySelectionEnabled() == null || body.activitySelectionEnabled(),
                body.activitySelectionRequired() != null && body.activitySelectionRequired(),
                body.registrationDeadline() != null && !body.registrationDeadline().isBlank()
                        ? support.parseDateTime(body.registrationDeadline()) : start,
                body.timeZone() != null && !body.timeZone().isBlank() ? body.timeZone() : Event.DEFAULT_TIME_ZONE);
        event.configureVenue(new EventVenue(
                support.parseEnum(EventModality.class, body.modality(), "modality"), body.place()));
        ctx.status(HttpStatus.CREATED).json(ApiMapper.event(eventUseCase.createEvent(event)));
    }

    private void updateEvent(Context ctx) {
        Long id = support.pathId(ctx, "id");
        support.requireEventManager(ctx, id);
        ApiRequests.UpdateEvent body = support.body(ctx, ApiRequests.UpdateEvent.class);

        Period period = null;
        if (body.start() != null || body.end() != null) {
            Period current = eventUseCase.getEvent(id).getPeriod();
            period = new Period(
                    body.start() != null ? support.parseDateTime(body.start()) : current.getStart(),
                    body.end() != null ? support.parseDateTime(body.end()) : current.getEnd());
        }
        EventUpdate update = new EventUpdate(body.title(), body.description(), period, body.maxCapacity(),
                body.activitySelectionEnabled(), body.activitySelectionRequired(),
                body.registrationDeadline() != null && !body.registrationDeadline().isBlank()
                        ? support.parseDateTime(body.registrationDeadline()) : null,
                body.timeZone() != null && !body.timeZone().isBlank() ? body.timeZone() : null,
                support.parseEnum(EventModality.class, body.modality(), "modality"), body.place());
        ctx.json(ApiMapper.event(eventUseCase.updateEvent(id, update)));
    }

    private void changeCertificatePolicy(Context ctx) {
        Long id = support.pathId(ctx, "id");
        support.requireEventManager(ctx, id);
        ApiRequests.CertificatePolicy body = support.body(ctx, ApiRequests.CertificatePolicy.class);
        ctx.json(ApiMapper.event(eventUseCase.changeCertificatePolicy(id, toPolicy(body))));
    }

    private void publishEvent(Context ctx) {
        Long id = support.pathId(ctx, "id");
        support.requireEventManager(ctx, id);
        ctx.json(ApiMapper.event(eventUseCase.publishEvent(id)));
    }

    private void cancelEvent(Context ctx) {
        Long id = support.pathId(ctx, "id");
        support.requireEventManager(ctx, id);
        ctx.json(ApiMapper.event(eventUseCase.cancelEvent(id)));
    }

    private void finishEvent(Context ctx) {
        Long id = support.pathId(ctx, "id");
        support.requireEventManager(ctx, id);
        ctx.json(ApiMapper.event(eventUseCase.finishEvent(id)));
    }

    private CertificateEligibilityPolicy toPolicy(ApiRequests.CertificatePolicy request) {
        return CertificatePolicyFactory.create(new CertificatePolicySpec(request.type(), request.percentage(),
                request.minActivities(), request.activityIds() == null ? null : new HashSet<>(request.activityIds())));
    }
}
