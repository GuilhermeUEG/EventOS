package com.eventos.adapters.input.rest;

import com.eventos.application.ports.input.EventUseCase;
import com.eventos.domain.model.Activity;
import com.eventos.domain.model.ActivityFilter;
import com.eventos.domain.model.ActivityLocation;
import com.eventos.domain.model.ActivityType;
import com.eventos.domain.model.Period;
import com.eventos.domain.model.Speaker;
import com.eventos.domain.policies.AttendancePolicyFactory;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import java.util.List;

/**
 * Atividades e programação de um evento: consulta com filtros, cadastro, edição e remoção (RF-05 a RF-09).
 * Quem altera é o organizador responsável ou o administrador (RN-18).
 */
class ActivityController {
    private final EventUseCase eventUseCase;
    private final ApiSupport support;

    ActivityController(EventUseCase eventUseCase, ApiSupport support) {
        this.eventUseCase = eventUseCase;
        this.support = support;
    }

    void register(Javalin app) {
        app.get("/api/events/{id}/activities", this::listActivities);
        app.post("/api/events/{id}/activities", this::addActivity);
        app.get("/api/activities/{id}", this::getActivity);
        app.put("/api/activities/{id}", this::updateActivity);
        app.delete("/api/activities/{id}", this::removeActivity);
    }

    /** Programação do evento com filtros combináveis: date, from, to, track, type, room e search (RF-09). */
    private void listActivities(Context ctx) {
        Long eventId = support.pathId(ctx, "id");
        support.requireVisibleOrManager(ctx, eventUseCase.getEvent(eventId));
        ActivityFilter filter = new ActivityFilter(
                support.parseDate(ctx.queryParam("date")),
                support.parseTime(ctx.queryParam("from")),
                support.parseTime(ctx.queryParam("to")),
                ctx.queryParam("track"),
                support.parseEnum(ActivityType.class, ctx.queryParam("type"), "type"),
                ctx.queryParam("room"),
                ctx.queryParam("search"));
        ctx.json(ApiMapper.activities(eventUseCase.searchActivities(eventId, filter)));
    }

    private void addActivity(Context ctx) {
        Long eventId = support.pathId(ctx, "id");
        support.requireEventManager(ctx, eventId);
        ApiRequests.CreateActivity body = support.body(ctx, ApiRequests.CreateActivity.class);

        int capacity = body.capacity() != null ? body.capacity() : 50;
        List<Speaker> speakers = body.speakers() != null ? toSpeakers(body.speakers()) : List.of();
        ActivityType type = support.parseEnum(ActivityType.class, body.type(), "type");
        Activity activity = new Activity(null, eventId, body.title(), body.description(),
                new Period(support.parseDateTime(body.start()), support.parseDateTime(body.end())),
                new ActivityLocation(body.room(), body.track(), capacity),
                type != null ? type : ActivityType.LECTURE, capacity, 0, speakers,
                AttendancePolicyFactory.create(body.attendancePolicy()),
                body.requiresRegistration() == null || body.requiresRegistration());
        ctx.status(HttpStatus.CREATED).json(ApiMapper.activity(eventUseCase.addActivityToEvent(eventId, activity)));
    }

    /** Campos ausentes no corpo mantêm o valor atual. */
    private void updateActivity(Context ctx) {
        Activity current = eventUseCase.getActivity(support.pathId(ctx, "id"));
        support.requireEventManager(ctx, current.getEventId());
        ApiRequests.CreateActivity body = support.body(ctx, ApiRequests.CreateActivity.class);

        ActivityType type = support.parseEnum(ActivityType.class, body.type(), "type");
        int capacity = body.capacity() != null ? body.capacity() : current.getMaxCapacity();
        Activity revised = new Activity(current.getId(), current.getEventId(),
                body.title() != null ? body.title() : current.getTitle(),
                body.description() != null ? body.description() : current.getDescription(),
                new Period(body.start() != null ? support.parseDateTime(body.start()) : current.getPeriod().getStart(),
                        body.end() != null ? support.parseDateTime(body.end()) : current.getPeriod().getEnd()),
                new ActivityLocation(body.room() != null ? body.room() : current.getLocation().getRoom(),
                        body.track() != null ? body.track() : current.getLocation().getSpaceOrTrack(), capacity),
                type != null ? type : current.getType(), capacity, current.getCurrentEnrollments(),
                body.speakers() != null ? toSpeakers(body.speakers()) : current.getSpeakers(),
                body.attendancePolicy() != null && !body.attendancePolicy().isBlank()
                        ? AttendancePolicyFactory.create(body.attendancePolicy()) : current.getAttendancePolicy(),
                body.requiresRegistration() != null ? body.requiresRegistration() : current.isRequiresRegistration());
        ctx.json(ApiMapper.activity(eventUseCase.updateActivity(current.getId(), revised)));
    }

    private void removeActivity(Context ctx) {
        Activity current = eventUseCase.getActivity(support.pathId(ctx, "id"));
        support.requireEventManager(ctx, current.getEventId());
        eventUseCase.removeActivity(current.getId());
        ctx.status(HttpStatus.NO_CONTENT);
    }

    private static List<Speaker> toSpeakers(List<ApiRequests.Speaker> requested) {
        return requested.stream().map(s -> new Speaker(null, s.name(), s.role(), s.bio(), s.photoUrl())).toList();
    }

    private void getActivity(Context ctx) {
        Activity activity = eventUseCase.getActivity(support.pathId(ctx, "id"));
        support.requireVisibleOrManager(ctx, eventUseCase.getEvent(activity.getEventId()));
        ctx.json(ApiMapper.activity(activity));
    }
}
