package com.eventos.adapters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.eventos.domain.model.Activity;
import com.eventos.domain.model.AttendanceType;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.User;
import com.eventos.domain.model.UserRole;
import com.eventos.domain.policies.RequiredActivitiesPolicy;
import com.eventos.support.ApiTestClient;
import com.eventos.support.ApiTestClient.Response;
import com.eventos.support.Fixtures;
import com.eventos.support.TestApp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Edição e remoção de atividades; recusa de dados inválidos (RF-05, RF-07, RN-07, RN-17, RNF-07)")
class ActivityMaintenanceTest {
    private static TestApp app;
    private static ApiTestClient api;
    private static User organizer;
    private static String token;
    private static String strangerToken;

    private Event event;
    private Activity talk;
    private Activity workshop;

    @BeforeAll
    static void start() {
        app = TestApp.start();
        api = new ApiTestClient(app.baseUrl);
        organizer = app.createUser("Organizador Atividades", UserRole.ORGANIZER);
        User stranger = app.createUser("Estranho Atividades", UserRole.ORGANIZER);
        token = api.login(organizer.getEmail().getValue(), TestApp.DEFAULT_PASSWORD);
        strangerToken = api.login(stranger.getEmail().getValue(), TestApp.DEFAULT_PASSWORD);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void program() {
        event = Fixtures.newEvent(app, organizer, 50);
        talk = Fixtures.addActivity(app, event, "Palestra", "Auditório", 9, 2);
        workshop = Fixtures.addActivity(app, event, "Oficina", "Laboratório", 14, 2);
        Fixtures.publish(app, event);
    }

    private String path(Activity activity) {
        return "/api/activities/" + activity.getId();
    }

    private String at(int hour) {
        return Fixtures.firstDay().withHour(hour).toString();
    }

    private User enroll(Activity... chosen) {
        User user = Fixtures.participant(app, "Inscrito");
        app.registrationUseCase.registerForEvent(event.getId(), user.getId(),
                java.util.Arrays.stream(chosen).map(Activity::getId).collect(java.util.stream.Collectors.toSet()));
        return user;
    }

    @Test
    @DisplayName("edita o que foi enviado, mantém o resto e preserva as vagas ocupadas")
    void partialUpdate() {
        enroll(talk);
        Response r = api.put(path(talk), token, Map.of("title", "Palestra de abertura", "room", "Sala 7",
                "speakers", List.of(Map.of("name", "Ana", "role", "Moderadora"))));
        assertEquals(200, r.status(), r.body());
        assertEquals("Palestra de abertura", r.json().path("title").asText());
        assertEquals("Sala 7", r.json().path("location").path("room").asText());
        assertEquals("Ana", r.json().path("speakers").get(0).path("name").asText());
        assertEquals(1, r.json().path("currentEnrollments").asInt());
        assertEquals(50, r.json().path("maxCapacity").asInt());
    }

    @Test
    @DisplayName("só o responsável pelo evento edita ou remove")
    void onlyTheResponsibleOrganizer() {
        assertEquals(403, api.put(path(talk), strangerToken, Map.of("title", "x")).status());
        assertEquals(403, api.delete(path(talk), strangerToken).status());
        assertEquals(401, api.delete(path(talk), null).status());
    }

    @Test
    @DisplayName("edição respeita sala, período do evento, capacidade ocupada e agenda dos inscritos")
    void updateRespectsTheRules() {
        Response room = api.put(path(talk), token, Map.of("room", "Laboratório", "start", at(14), "end", at(15)));
        assertEquals(409, room.status(), room.body());

        assertEquals(400, api.put(path(talk), token, Map.of("start", "2001-01-01T08:00:00", "end", "2001-01-01T09:00:00")).status());

        enroll(talk, workshop);
        enroll(talk);
        assertEquals(400, api.put(path(talk), token, Map.of("capacity", 1)).status());
        Response agenda = api.put(path(talk), token, Map.of("start", at(15), "end", at(16)));
        assertEquals(409, agenda.status(), agenda.body());
        assertEquals(200, api.put(path(talk), token, Map.of("start", at(10), "end", at(12))).status());
    }

    @Test
    @DisplayName("regra de frequência e controle de vagas não mudam; presença registrada trava o horário")
    void historyIsNotRewritten() {
        assertEquals(400, api.put(path(talk), token, Map.of("attendancePolicy", "MANUAL_ONLY")).status());
        assertEquals(400, api.put(path(talk), token, Map.of("requiresRegistration", false)).status());

        User present = enroll(talk);
        app.attendanceUseCase.recordManualAttendance(talk.getId(), present.getId(), organizer.getId(),
                AttendanceType.MANUAL_ENTRY, "conferido em sala");
        assertEquals(400, api.put(path(talk), token, Map.of("start", at(10), "end", at(12))).status());
        assertEquals(400, api.delete(path(talk), token).status());
        assertEquals(200, api.put(path(talk), token, Map.of("title", "Novo nome")).status());
    }

    @Test
    @DisplayName("remove atividade livre e recusa a escolhida, a obrigatória no certificado e a última publicada")
    void removalRules() {
        app.eventUseCase.changeCertificatePolicy(event.getId(), new RequiredActivitiesPolicy(Set.of(workshop.getId())));
        assertEquals(400, api.delete(path(workshop), token).status(), "obrigatória no certificado");

        enroll(talk);
        assertEquals(400, api.delete(path(talk), token).status(), "escolhida por inscrito");

        Activity free = Fixtures.addActivity(app, event, "Livre", "Sala Livre", 17, 1);
        assertEquals(204, api.delete(path(free), token).status());
        assertEquals(404, api.get(path(free), token).status());

        Event single = Fixtures.newEvent(app, organizer, 10);
        Activity only = Fixtures.addActivity(app, single, "Única", "Sala U", 9, 1);
        Fixtures.publish(app, single);
        assertEquals(400, api.delete(path(only), token).status(), "última atividade publicada");
    }

    @Test
    @DisplayName("texto longo demais é recusado com 400 e nada fica gravado pela metade")
    void longTextIsRejectedBeforeSaving() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "Com palestrante inválido");
        body.put("start", at(17));
        body.put("end", at(18));
        body.put("room", "Sala Nova");
        body.put("speakers", List.of(Map.of("name", "Ana", "role", "x".repeat(101))));
        int before = app.eventUseCase.getEventActivities(event.getId()).size();

        Response r = api.post("/api/events/" + event.getId() + "/activities", token, body);

        assertEquals(400, r.status(), r.body());
        assertTrue(r.error().contains("100 caracteres"), r.error());
        assertEquals(before, app.eventUseCase.getEventActivities(event.getId()).size());
        assertEquals(400, api.put("/api/events/" + event.getId(), token, Map.of("title", "t".repeat(256))).status());
        assertEquals(400, api.put(path(talk), token, Map.of("room", "s".repeat(101))).status());
        assertEquals(400, api.post("/api/auth/register", null,
                Map.of("name", "n".repeat(256), "email", TestApp.uniqueEmail("longo"), "password", "senha123")).status());
    }

    @Test
    @DisplayName("política de frequência desconhecida e certificado com atividade inexistente são recusados")
    void unknownRulesAreRejected() {
        Response policy = api.post("/api/events/" + event.getId() + "/activities", token, Map.of("title", "x",
                "start", at(17), "end", at(18), "room", "Sala X", "attendancePolicy", "BIOMETRIA"));
        assertEquals(400, policy.status(), policy.body());

        Response certificate = api.post("/api/events", token, Map.of("title", "Regra órfã",
                "start", at(8), "end", at(18),
                "certificatePolicy", Map.of("type", "REQUIRED_ACTIVITIES", "activityIds", List.of(999999))));
        assertEquals(400, certificate.status(), certificate.body());
    }
}
