package com.eventos.adapters;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.eventos.domain.model.Activity;
import com.eventos.domain.model.Event;
import com.eventos.domain.model.User;
import com.eventos.domain.model.UserRole;
import com.eventos.support.ApiTestClient;
import com.eventos.support.Fixtures;
import com.eventos.support.TestApp;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Controle de acesso entre organizadores e mudança de perfil (RNF-06, RNF-08, RN-18)")
class AccessControlTest {
    private static TestApp app;
    private static ApiTestClient api;
    private static User admin;
    private static User participant;
    private static String adminToken;
    private static String ownerToken;
    private static String otherToken;
    private static Event event;
    private static Activity activity;

    @BeforeAll
    static void start() {
        app = TestApp.start();
        api = new ApiTestClient(app.baseUrl);
        admin = app.createUser("Admin Acesso", UserRole.ADMIN);
        User owner = app.createUser("Dono Acesso", UserRole.ORGANIZER);
        User other = app.createUser("Outro Acesso", UserRole.ORGANIZER);
        participant = app.createUser("Participante Acesso", UserRole.PARTICIPANT);
        adminToken = login(admin);
        ownerToken = login(owner);
        otherToken = login(other);

        event = Fixtures.newEvent(app, owner, 50);
        activity = Fixtures.addActivity(app, event, "Palestra", "Sala Acesso", 9, 2);
        Fixtures.publish(app, event);
        app.registrationUseCase.registerForEvent(event.getId(), participant.getId(), Set.of(activity.getId()));
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    private static String login(User user) {
        return api.login(user.getEmail().getValue(), TestApp.DEFAULT_PASSWORD);
    }

    @Test
    @DisplayName("organizador não renomeia contas alheias, nem a do administrador")
    void organizerCannotRenameOtherAccounts() {
        assertEquals(403, api.put("/api/users/" + admin.getId(), ownerToken, Map.of("name", "Invadido")).status());
        assertEquals(403, api.put("/api/users/" + participant.getId(), ownerToken, Map.of("name", "Invadido")).status());
    }

    @Test
    @DisplayName("agenda e certificado de um participante só para o responsável pelo evento")
    void participantDataIsScopedToTheResponsibleOrganizer() {
        String agenda = "/api/registrations/agenda/" + participant.getId() + "/" + event.getId();
        String eligibility = "/api/certificates/eligibility/" + event.getId() + "/" + participant.getId();
        String canEvaluate = "/api/surveys/activity/" + activity.getId() + "/can-evaluate/" + participant.getId();
        for (String path : new String[]{agenda, eligibility, canEvaluate}) {
            assertEquals(200, api.get(path, ownerToken).status(), path);
            assertEquals(200, api.get(path, adminToken).status(), path);
            assertEquals(403, api.get(path, otherToken).status(), path);
        }
        assertEquals(403, api.post("/api/certificates/issue/" + event.getId() + "/" + participant.getId(), otherToken, null).status());
    }

    @Test
    @DisplayName("a lista de inscrições de alguém mostra ao organizador apenas os eventos dele")
    void registrationListIsFilteredByResponsibility() {
        String path = "/api/registrations/user/" + participant.getId();
        assertEquals(1, api.get(path, ownerToken).json().size());
        assertEquals(0, api.get(path, otherToken).json().size());
        assertEquals(1, api.get(path, adminToken).json().size());
    }

    @Test
    @DisplayName("mudar o perfil encerra as sessões abertas: o poder antigo não continua valendo")
    void roleChangeEndsOpenSessions() {
        User temporary = app.createUser("Admin Temporário", UserRole.ADMIN);
        String token = login(temporary);
        assertEquals(200, api.get("/api/users", token).status());

        String role = "/api/users/" + temporary.getId() + "/role";
        assertEquals(200, api.put(role, adminToken, Map.of("role", "PARTICIPANT")).status());

        assertEquals(401, api.get("/api/users", token).status());
        String renewed = login(temporary);
        assertEquals(403, api.get("/api/users", renewed).status());
        assertEquals(200, api.put(role, adminToken, Map.of("role", "PARTICIPANT")).status());
        assertEquals(200, api.get("/api/auth/me", renewed).status(), "repetir o mesmo perfil não derruba a sessão");
    }
}
