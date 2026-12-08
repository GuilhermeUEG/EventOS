package com.eventos.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.eventos.adapters.output.qr.ZxingQrCodeAdapter;
import com.eventos.application.commands.EventUpdate;
import com.eventos.application.services.AttendanceServiceImpl;
import com.eventos.domain.exceptions.BusinessRuleException;
import com.eventos.domain.model.Activity;
import com.eventos.domain.model.AttendanceType;
import com.eventos.domain.model.Email;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.User;
import com.eventos.domain.model.UserRole;
import com.eventos.domain.policies.ManualOnlyPolicy;
import com.eventos.domain.policies.SingleCheckInPolicy;
import com.eventos.support.Fixtures;
import com.eventos.support.TestApp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Coerência do histórico, do estado do evento, das vagas e dos lançamentos (RN-04, RN-06, RN-17)")
class ConsistencyRulesTest {
    private static TestApp app;
    private User organizer;
    private User participant;
    private Event event;
    private Activity talk;
    private Activity workshop;

    @BeforeAll
    static void start() {
        app = TestApp.start();
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void setUp() {
        organizer = app.createUser("Organizadora", UserRole.ORGANIZER);
        participant = Fixtures.participant(app, "Participante");
        event = Fixtures.newEvent(app, organizer, 100);
        talk = Fixtures.addActivity(app, event, "Palestra", "Sala 1", 9, 1);
        workshop = Fixtures.addActivity(app, event, "Oficina", "Sala 2", 11, 1);
        Fixtures.publish(app, event);
        app.registrationUseCase.registerForEvent(event.getId(), participant.getId(), Set.of(talk.getId(), workshop.getId()));
    }

    private String token(Activity activity) {
        return app.attendanceUseCase.generateQrCode(activity.getId()).token();
    }

    private void attend(Activity activity) {
        app.attendanceUseCase.recordQrAttendance(token(activity), participant.getId());
    }

    private int reportRows(Event of) {
        return app.reportUseCase.getAttendanceReport(of.getId()).getRows().size();
    }

    @Test
    @DisplayName("quem tem presença não retira a atividade da agenda nem cancela a inscrição, e o relatório não muda")
    void attendanceKeepsTheRegistrationInPlace() {
        attend(talk);
        int before = reportRows(event);
        assertThrows(BusinessRuleException.class, () -> app.registrationUseCase
                .removeActivityFromRegistration(event.getId(), participant.getId(), talk.getId()));
        assertThrows(BusinessRuleException.class, () -> app.registrationUseCase
                .cancelRegistration(event.getId(), participant.getId()));
        assertEquals(before, reportRows(event));

        app.registrationUseCase.removeActivityFromRegistration(event.getId(), participant.getId(), workshop.getId());
        app.attendanceUseCase.revokeAttendance(talk.getId(), participant.getId(), organizer.getId(), "Lido por engano");
        app.registrationUseCase.cancelRegistration(event.getId(), participant.getId());
    }

    @Test
    @DisplayName("depois do encerramento a inscrição não é cancelada")
    void finishedEventKeepsItsRegistrations() {
        app.eventUseCase.finishEvent(event.getId());
        assertThrows(BusinessRuleException.class, () -> app.registrationUseCase
                .cancelRegistration(event.getId(), participant.getId()));
    }

    @Test
    @DisplayName("o modo de escolha de atividades não muda depois que há inscritos")
    void selectionModeIsFrozenByRegistrations() {
        EventUpdate toWholeEvent = new EventUpdate(null, null, null, null, false, false, null, null, null, null);
        assertThrows(BusinessRuleException.class, () -> app.eventUseCase.updateEvent(event.getId(), toWholeEvent));
        app.eventUseCase.updateEvent(event.getId(),
                new EventUpdate("Novo título", null, null, null, true, false, null, null, null, null));
        assertTrue(app.eventUseCase.getEvent(event.getId()).isActivitySelectionEnabled());
    }

    @Test
    @DisplayName("evento cancelado não aceita presença nem gera certificado")
    void cancelledEventStopsAttendanceAndCertificates() {
        String valid = token(talk);
        attend(workshop);
        app.eventUseCase.cancelEvent(event.getId());

        assertThrows(BusinessRuleException.class, () -> app.attendanceUseCase.recordQrAttendance(valid, participant.getId()));
        assertThrows(BusinessRuleException.class, () -> app.attendanceUseCase.generateQrCode(talk.getId()));
        assertThrows(BusinessRuleException.class, () -> app.attendanceUseCase.recordManualAttendance(
                talk.getId(), participant.getId(), organizer.getId(), null, "Tentativa"));
        assertFalse(app.certificateUseCase.checkEligibility(event.getId(), participant.getId()).eligible());
        assertThrows(BusinessRuleException.class,
                () -> app.certificateUseCase.issueCertificateIfEligible(event.getId(), participant.getId()));
    }

    @Test
    @DisplayName("presença não é registrada antes de a atividade começar")
    void attendanceOpensNearTheActivity() {
        var realTime = new AttendanceServiceImpl(app.attendance, app.activities, app.events, app.registrations,
                app.users, app.security, new ZxingQrCodeAdapter(), Clock.systemUTC());
        BusinessRuleException early = assertThrows(BusinessRuleException.class,
                () -> realTime.recordQrAttendance(token(talk), participant.getId()));
        assertTrue(early.getMessage().contains("a partir de"), early.getMessage());
        assertThrows(BusinessRuleException.class, () -> realTime.recordManualAttendance(
                talk.getId(), participant.getId(), organizer.getId(), null, "Adiantado"));

        LocalDateTime start = talk.getPeriod().getStart();
        talk.assertAttendanceOpen(start.minus(Activity.ATTENDANCE_OPENS_BEFORE));
        assertThrows(BusinessRuleException.class,
                () -> talk.assertAttendanceOpen(start.minus(Activity.ATTENDANCE_OPENS_BEFORE).minusSeconds(1)));
    }

    @Test
    @DisplayName("sem escolha de atividades, a atividade com vagas limita as inscrições no evento")
    void smallActivityLimitsWholeEventRegistrations() {
        Event open = Fixtures.newEvent(app, organizer, 100);
        Fixtures.addActivity(app, open, "Laboratório", "Sala 7", 9, 1, 1, new SingleCheckInPolicy(), true);
        app.eventUseCase.updateEvent(open.getId(),
                new EventUpdate(null, null, null, null, false, false, null, null, null, null));
        Fixtures.publish(app, open);

        app.registrationUseCase.registerForEvent(open.getId(), participant.getId(), Set.of());
        User second = Fixtures.participant(app, "Segunda pessoa");
        BusinessRuleException full = assertThrows(BusinessRuleException.class,
                () -> app.registrationUseCase.registerForEvent(open.getId(), second.getId(), Set.of()));
        assertTrue(full.getMessage().contains("Laboratório"), full.getMessage());
    }

    @Test
    @DisplayName("repetir o lançamento manual não duplica; marcação sem efeito na regra é recusada")
    void manualMarksAreIdempotentAndMeaningful() {
        for (int i = 0; i < 3; i++) {
            app.attendanceUseCase.recordManualAttendance(talk.getId(), participant.getId(), organizer.getId(), null, "Lista");
        }
        assertEquals(1, app.attendanceUseCase.getActivityRecords(talk.getId()).size());

        Activity oral = Fixtures.addActivity(app, event, "Banca", "Sala 9", 14, 1, 5, new ManualOnlyPolicy(), false);
        app.registrationUseCase.addActivityToRegistration(event.getId(), participant.getId(), oral.getId());
        assertThrows(BusinessRuleException.class, () -> app.attendanceUseCase.recordManualAttendance(
                oral.getId(), participant.getId(), organizer.getId(), AttendanceType.CHECK_IN, "Entrada"));
        assertEquals(0, app.attendanceUseCase.getActivityRecords(oral.getId()).size());
    }

    @Test
    @DisplayName("usuários com e-mails diferentes são diferentes, mesmo antes de salvos")
    void userEqualityFollowsTheEmail() {
        User a = new User(null, "Ana", new Email("ana@teste.com"), "h", UserRole.PARTICIPANT, LocalDateTime.now());
        User b = new User(null, "Bia", new Email("bia@teste.com"), "h", UserRole.PARTICIPANT, LocalDateTime.now());
        User sameAccount = new User(7L, "Ana Maria", new Email("ana@teste.com"), "h", UserRole.PARTICIPANT, LocalDateTime.now());
        assertNotEquals(a, b);
        assertEquals(a, sameAccount);
        assertEquals(a.hashCode(), sameAccount.hashCode());
    }

    @Test
    @DisplayName("com o prazo vencido o evento deixa de aceitar inscrições")
    void registrationsCloseWithTheDeadline() {
        Event loaded = app.eventUseCase.getEvent(event.getId());
        assertTrue(loaded.acceptsRegistrations(loaded.getRegistrationDeadline()));
        assertFalse(loaded.acceptsRegistrations(loaded.getRegistrationDeadline().plusSeconds(1)));
    }
}
