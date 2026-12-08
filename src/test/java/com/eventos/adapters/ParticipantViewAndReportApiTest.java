package com.eventos.adapters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.eventos.application.commands.EventUpdate;
import com.eventos.domain.model.Activity;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.User;
import com.eventos.domain.model.UserRole;
import com.eventos.support.ApiTestClient;
import com.eventos.support.ApiTestClient.Response;
import com.eventos.support.Fixtures;
import com.eventos.support.TestApp;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Visão do participante, local do evento e relatório por atividade (RF-04, RF-16, RF-29, RN-04, RN-05)")
class ParticipantViewAndReportApiTest {
    private static TestApp app;
    private static ApiTestClient api;
    private static User organizer;
    private static String organizerToken;

    @BeforeAll
    static void start() {
        app = TestApp.start();
        api = new ApiTestClient(app.baseUrl);
        organizer = app.createUser("Organizador Visão", UserRole.ORGANIZER);
        organizerToken = login(organizer);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static String login(User user) {
        return api.login(user.getEmail().getValue(), TestApp.DEFAULT_PASSWORD);
    }

    private static List<Long> ids(com.fasterxml.jackson.databind.JsonNode array) {
        List<Long> ids = new ArrayList<>();
        array.forEach(n -> ids.add(n.isNumber() ? n.asLong() : n.path("id").asLong()));
        return ids;
    }

    @Test
    @DisplayName("sem escolha de atividades, a inscrição informa acesso à programação inteira")
    void wholeEventRegistrationListsEveryActivity() {
        Event event = Fixtures.newEvent(app, organizer, 50);
        Activity talk = Fixtures.addActivity(app, event, "Palestra", "V1", 9, 1);
        Activity workshop = Fixtures.addActivity(app, event, "Oficina", "V2", 11, 1);
        app.eventUseCase.updateEvent(event.getId(),
                new EventUpdate(null, null, null, null, false, false, null, null, null, null));
        Fixtures.publish(app, event);
        User guest = Fixtures.participant(app, "Convidado");
        String token = login(guest);

        Response registered = api.post("/api/registrations", token, Map.of("eventId", event.getId()));

        assertEquals(201, registered.status(), registered.body());
        assertEquals(0, registered.json().path("selectedActivityIds").size());
        assertEquals(List.of(talk.getId(), workshop.getId()), ids(registered.json().path("accessibleActivityIds")));
    }

    @Test
    @DisplayName("quem se inscreveu continua vendo o evento encerrado e o encontra em 'meus eventos'")
    void finishedEventStaysAvailableToAttendees() {
        Event event = Fixtures.newEvent(app, organizer, 50);
        Activity talk = Fixtures.addActivity(app, event, "Encerramento", "V3", 9, 1);
        Fixtures.publish(app, event);
        User attendee = Fixtures.participant(app, "Participante");
        User stranger = Fixtures.participant(app, "Estranho");
        app.registrationUseCase.registerForEvent(event.getId(), attendee.getId(), Set.of(talk.getId()));
        app.eventUseCase.finishEvent(event.getId());
        String token = login(attendee);
        String path = "/api/events/" + event.getId();

        assertEquals(200, api.get(path, token).status());
        assertEquals(200, api.get(path + "/activities", token).status());
        assertEquals(200, api.get("/api/activities/" + talk.getId(), token).status());
        assertEquals(401, api.get(path, null).status());
        assertEquals(403, api.get(path, login(stranger)).status());

        assertEquals(List.of(event.getId()), ids(api.get("/api/events?mine=true", token).json()));
        assertTrue(!ids(api.get("/api/events", token).json()).contains(event.getId()), "fora da listagem pública");
    }

    @Test
    @DisplayName("rascunho continua invisível a participantes")
    void draftStaysHidden() {
        Event draft = Fixtures.newEvent(app, organizer, 10);
        assertEquals(403, api.get("/api/events/" + draft.getId(), login(Fixtures.participant(app, "Curioso"))).status());
    }

    @Test
    @DisplayName("evento guarda modalidade e local; editar um campo preserva o outro")
    void eventVenue() {
        Response created = api.post("/api/events", organizerToken, Map.of("title", "Semana híbrida",
                "start", "2027-05-10T08:00:00", "end", "2027-05-11T18:00:00",
                "modality", "hybrid", "place", "Auditório e transmissão"));
        assertEquals(201, created.status(), created.body());
        assertEquals("HYBRID", created.json().path("modality").asText());
        assertEquals("Híbrido", created.json().path("modalityName").asText());
        String path = "/api/events/" + created.json().path("id").asLong();

        assertEquals(200, api.put(path, organizerToken, Map.of("modality", "ONLINE")).status());

        Response loaded = api.get(path, organizerToken);
        assertEquals("ONLINE", loaded.json().path("modality").asText());
        assertEquals("Auditório e transmissão", loaded.json().path("place").asText());
        assertEquals(400, api.put(path, organizerToken, Map.of("modality", "TELEPATIA")).status());
        assertEquals(400, api.put(path, organizerToken, Map.of("place", "x".repeat(256))).status());
    }

    @Test
    @DisplayName("relatório de inscritos pode ser do evento ou de uma atividade, com totais, CSV e PDF")
    void enrolledReportPerActivity() {
        Event event = Fixtures.newEvent(app, organizer, 50);
        Activity talk = Fixtures.addActivity(app, event, "Palestra concorrida", "V4", 9, 1);
        Activity workshop = Fixtures.addActivity(app, event, "Oficina pequena", "V5", 11, 1);
        Fixtures.publish(app, event);
        User both = Fixtures.participant(app, "Ambas");
        User onlyTalk = Fixtures.participant(app, "Só palestra");
        app.registrationUseCase.registerForEvent(event.getId(), both.getId(), Set.of(talk.getId(), workshop.getId()));
        app.registrationUseCase.registerForEvent(event.getId(), onlyTalk.getId(), Set.of(talk.getId()));
        String path = "/api/reports/enrolled/" + event.getId();
        String filtered = "?activityId=" + workshop.getId();

        Response whole = api.get(path, organizerToken);
        assertEquals(2, whole.json().path("totalEnrolled").asInt());
        assertEquals(2, whole.json().path("activityTotals").size());
        assertEquals(2, whole.json().path("activityTotals").get(0).path("enrolled").asInt());
        assertEquals(1, whole.json().path("activityTotals").get(1).path("enrolled").asInt());

        Response one = api.get(path + filtered, organizerToken);
        assertEquals("Oficina pequena", one.json().path("activityTitle").asText());
        assertEquals(1, one.json().path("totalEnrolled").asInt());
        assertEquals("Ambas", one.json().path("participants").get(0).path("name").asText());

        Response csv = api.get(path + "/csv" + filtered, organizerToken);
        String text = new String(csv.raw().body(), StandardCharsets.UTF_8);
        assertTrue(text.contains("ATIVIDADE") && text.contains("Oficina pequena"), text);
        assertTrue(!text.contains("Só palestra"), text);
        assertEquals(200, api.get(path + "/pdf" + filtered, organizerToken).status());
        assertEquals(404, api.get(path + "?activityId=999999", organizerToken).status());
        assertEquals(400, api.get(path + "?activityId=abc", organizerToken).status());
    }
}
