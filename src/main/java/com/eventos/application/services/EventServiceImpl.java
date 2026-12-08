package com.eventos.application.services;

import com.eventos.application.commands.EventUpdate;
import com.eventos.application.ports.input.EventUseCase;
import com.eventos.application.ports.output.ActivityRepository;
import com.eventos.application.ports.output.AttendanceRepository;
import com.eventos.application.ports.output.EventRepository;
import com.eventos.application.ports.output.RegistrationRepository;
import com.eventos.domain.exceptions.BusinessRuleException;
import com.eventos.domain.exceptions.ConflictException;
import com.eventos.domain.exceptions.EntityNotFoundException;
import com.eventos.domain.model.Activity;
import com.eventos.domain.model.ActivityFilter;
import com.eventos.domain.model.ActivityType;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.EventStatus;
import com.eventos.domain.model.EventVenue;
import com.eventos.domain.model.Registration;
import com.eventos.domain.policies.CertificateEligibilityPolicy;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

public class EventServiceImpl implements EventUseCase {
    private final EventRepository eventRepository;
    private final ActivityRepository activityRepository;
    private final RegistrationRepository registrationRepository;
    private final AttendanceRepository attendanceRepository;

    public EventServiceImpl(EventRepository eventRepository, ActivityRepository activityRepository,
                            RegistrationRepository registrationRepository, AttendanceRepository attendanceRepository) {
        this.eventRepository = eventRepository;
        this.activityRepository = activityRepository;
        this.registrationRepository = registrationRepository;
        this.attendanceRepository = attendanceRepository;
    }

    @Override
    public Event createEvent(Event event) {
        event.assertRequiredActivitiesBelongToEvent(event.getCertificateEligibilityPolicy());
        return eventRepository.save(event);
    }

    @Override
    public Event updateEvent(Long eventId, EventUpdate update) {
        Event event = getEvent(eventId);
        event.updateDetails(update.title(), update.description(), update.period(),
                update.maxCapacity() != null ? update.maxCapacity() : 0);
        boolean registrationChanged = update.activitySelectionEnabled() != null
                || update.activitySelectionRequired() != null
                || update.registrationDeadline() != null
                || update.timeZone() != null;
        if (registrationChanged) {
            if (update.activitySelectionEnabled() != null) {
                event.assertSelectionModeCanBecome(update.activitySelectionEnabled(),
                        registrationRepository.countConfirmedByEventId(eventId));
            }
            event.configureRegistration(
                    update.activitySelectionEnabled() != null ? update.activitySelectionEnabled() : event.isActivitySelectionEnabled(),
                    update.activitySelectionRequired() != null ? update.activitySelectionRequired() : event.isActivitySelectionRequired(),
                    update.registrationDeadline() != null ? update.registrationDeadline() : event.getRegistrationDeadline(),
                    update.timeZone() != null ? update.timeZone() : event.getTimeZone());
        }
        if (update.modality() != null || update.place() != null) {
            event.configureVenue(new EventVenue(
                    update.modality() != null ? update.modality() : event.getVenue().modality(),
                    update.place() != null ? update.place() : event.getVenue().place()));
        }
        return eventRepository.save(event);
    }

    @Override
    public Event changeCertificatePolicy(Long eventId, CertificateEligibilityPolicy policy) {
        Event event = getEvent(eventId);
        event.changeCertificatePolicy(policy);
        return eventRepository.save(event);
    }

    @Override
    public Event publishEvent(Long eventId) {
        Event event = getEvent(eventId);
        event.publish();
        return eventRepository.save(event);
    }

    @Override
    public Event cancelEvent(Long eventId) {
        Event event = getEvent(eventId);
        event.cancel();
        return eventRepository.save(event);
    }

    @Override
    public Event finishEvent(Long eventId) {
        Event event = getEvent(eventId);
        event.finish();
        return eventRepository.save(event);
    }

    @Override
    public Event getEvent(Long id) {
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Evento com ID " + id + " não encontrado."));
        List<Activity> activities = activityRepository.findByEventId(id);
        Event loaded = new Event(event.getId(), event.getTitle(), event.getDescription(),
                event.getPeriod(), event.getStatus(), event.getOrganizerId(),
                activities, event.getMaxCapacity(), event.getCertificateEligibilityPolicy());
        loaded.configureRegistration(event.isActivitySelectionEnabled(), event.isActivitySelectionRequired(),
                event.getRegistrationDeadline(), event.getTimeZone());
        loaded.configureVenue(event.getVenue());
        return loaded;
    }

    @Override
    public List<Event> listEvents() {
        return eventRepository.findAll();
    }

    @Override
    public List<Event> filterEvents(String search, String track, ActivityType type, EventStatus status, boolean staffView) {
        List<Event> events = eventRepository.findByFilter(search, track, type, status);
        if (status == null) {
            // Eventos cancelados não entram na listagem comum; só aparecem a quem pede a situação explicitamente.
            events = events.stream().filter(e -> e.getStatus() != EventStatus.CANCELLED).toList();
        }
        return staffView ? events : events.stream().filter(Event::isPubliclyVisible).toList();
    }

    @Override
    public List<Event> featuredEvents(int limit, LocalDateTime now) {
        List<Event> visible = filterEvents(null, null, null, null, false);
        Comparator<Event> byStart = Comparator.comparing((Event e) -> e.getPeriod().getStart());
        List<Event> upcoming = visible.stream().filter(e -> !e.getPeriod().getEnd().isBefore(now)).sorted(byStart).toList();
        List<Event> past = visible.stream().filter(e -> e.getPeriod().getEnd().isBefore(now)).sorted(byStart.reversed()).toList();
        return Stream.concat(upcoming.stream(), past.stream())
                .limit(Math.max(limit, 0))
                .map(e -> getEvent(e.getId()))
                .toList();
    }

    @Override
    public Activity addActivityToEvent(Long eventId, Activity activity) {
        Event event = getEvent(eventId);
        // O agregado valida período, conflito de sala e estado do evento, e vincula a atividade a ele.
        event.addActivity(activity);
        event.assertCapacityCoversRegistrations(activity, registrationRepository.countConfirmedByEventId(eventId));
        return activityRepository.save(activity);
    }

    @Override
    public Activity updateActivity(Long activityId, Activity revised) {
        Activity current = getActivity(activityId);
        Event event = getEvent(current.getEventId());
        event.replaceActivity(revised);
        event.assertCapacityCoversRegistrations(revised, registrationRepository.countConfirmedByEventId(event.getId()));
        if (!current.getPeriod().equals(revised.getPeriod())) {
            if (!attendanceRepository.findByActivityId(activityId).isEmpty()) {
                throw new BusinessRuleException("Não é possível mudar o horário de uma atividade com presença já registrada.");
            }
            assertNoAgendaConflict(event, revised);
        }
        return activityRepository.save(revised);
    }

    @Override
    public void removeActivity(Long activityId) {
        Activity current = getActivity(activityId);
        Event event = getEvent(current.getEventId());
        event.removeActivity(activityId);
        if (!attendanceRepository.findByActivityId(activityId).isEmpty()) {
            throw new BusinessRuleException("Não é possível remover uma atividade com presença já registrada.");
        }
        if (registrationRepository.countConfirmedByActivityId(activityId) > 0) {
            throw new BusinessRuleException("Não é possível remover uma atividade escolhida por participantes inscritos.");
        }
        activityRepository.delete(activityId);
    }

    /** Mudar o horário não pode deixar ninguém com duas atividades escolhidas ao mesmo tempo (RN-07). */
    private void assertNoAgendaConflict(Event event, Activity revised) {
        for (Registration registration : registrationRepository.findByEventId(event.getId())) {
            Set<Long> chosen = registration.getSelectedActivityIds();
            if (!registration.isConfirmed() || !chosen.contains(revised.getId())) continue;
            for (Activity other : event.getActivities()) {
                if (chosen.contains(other.getId()) && revised.overlapsInTimeWith(other)) {
                    throw new ConflictException("O novo horário colide com '" + other.getTitle()
                            + "' na agenda de participantes já inscritos.");
                }
            }
        }
    }

    @Override
    public Activity getActivity(Long activityId) {
        return activityRepository.findById(activityId)
                .orElseThrow(() -> new EntityNotFoundException("Atividade com ID " + activityId + " não encontrada."));
    }

    @Override
    public List<Activity> getEventActivities(Long eventId) {
        return activityRepository.findByEventId(eventId);
    }

    @Override
    public List<Activity> searchActivities(Long eventId, ActivityFilter filter) {
        eventRepository.findById(eventId)
                .orElseThrow(() -> new EntityNotFoundException("Evento com ID " + eventId + " não encontrado."));
        return (filter != null ? filter : ActivityFilter.none()).apply(activityRepository.findByEventId(eventId));
    }
}
