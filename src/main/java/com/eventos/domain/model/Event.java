package com.eventos.domain.model;

import com.eventos.domain.exceptions.BusinessRuleException;
import com.eventos.domain.exceptions.ValidationException;
import com.eventos.domain.policies.CertificateEligibilityPolicy;
import com.eventos.domain.policies.CertificatePolicyFactory;
import com.eventos.domain.services.ConflictValidator;
import java.io.Serializable;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Agregado raiz do evento: estado, programação e regras de inscrição (ROO-01, ROO-02, RF-04, RF-12 a RF-15, RN-04, RN-05).
 *
 * <p>As datas do evento e de suas atividades são horários locais do fuso do próprio evento (RN-20);
 * o "agora" usado nas regras de prazo vem de {@link #now()}, sempre no fuso do evento.</p>
 */
public class Event implements Serializable {
    public static final String DEFAULT_TIME_ZONE = "America/Sao_Paulo";

    private final Long id;
    private String title;
    private String description;
    private Period period;
    private EventStatus status;
    private final Long organizerId;
    private final List<Activity> activities;
    private int maxCapacity;
    private CertificateEligibilityPolicy certificateEligibilityPolicy;
    private boolean activitySelectionEnabled;
    private boolean activitySelectionRequired;
    private LocalDateTime registrationDeadline;
    private String timeZone;
    private EventVenue venue;

    public Event(Long id, String title, String description, Period period,
                 EventStatus status, Long organizerId, List<Activity> activities,
                 int maxCapacity, CertificateEligibilityPolicy certificateEligibilityPolicy) {
        if (title == null || title.trim().isEmpty()) {
            throw new ValidationException("Título do evento é obrigatório.");
        }
        if (period == null) {
            throw new ValidationException("Período do evento é obrigatório.");
        }
        this.id = id;
        this.title = TextRules.limit(title.trim(), 255, "O título do evento");
        this.description = description != null ? description.trim() : "";
        this.period = period;
        this.status = status != null ? status : EventStatus.DRAFT;
        this.organizerId = organizerId;
        this.activities = activities != null ? new ArrayList<>(activities) : new ArrayList<>();
        this.maxCapacity = maxCapacity > 0 ? maxCapacity : 500;
        this.certificateEligibilityPolicy = certificateEligibilityPolicy != null
                ? certificateEligibilityPolicy
                : CertificatePolicyFactory.defaultPolicy();
        this.activitySelectionEnabled = true;
        this.activitySelectionRequired = false;
        this.registrationDeadline = period.getStart();
        this.timeZone = DEFAULT_TIME_ZONE;
        this.venue = EventVenue.unspecified();
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Period getPeriod() {
        return period;
    }

    public EventStatus getStatus() {
        return status;
    }

    public Long getOrganizerId() {
        return organizerId;
    }

    public List<Activity> getActivities() {
        return Collections.unmodifiableList(activities);
    }

    public int getMaxCapacity() {
        return maxCapacity;
    }

    public CertificateEligibilityPolicy getCertificateEligibilityPolicy() {
        return certificateEligibilityPolicy;
    }

    public boolean isActivitySelectionEnabled() {
        return activitySelectionEnabled;
    }

    public boolean isActivitySelectionRequired() {
        return activitySelectionRequired;
    }

    public LocalDateTime getRegistrationDeadline() {
        return registrationDeadline;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public EventVenue getVenue() {
        return venue;
    }

    public ZoneId zoneId() {
        return ZoneId.of(timeZone);
    }

    /** Horário atual no fuso do evento (RN-20). */
    public LocalDateTime now() {
        return LocalDateTime.now(zoneId());
    }

    /** O mesmo, segundo o relógio informado. */
    public LocalDateTime now(Clock clock) {
        return LocalDateTime.now(clock.withZone(zoneId()));
    }

    // ---------------------------------------------------------------- configuração

    /**
     * Troca a política de certificado. Depois do encerramento ela fica congelada, para que
     * certificados futuros não sigam regra diferente da vigente durante o evento (RN-17).
     */
    public void changeCertificatePolicy(CertificateEligibilityPolicy policy) {
        if (policy == null) {
            throw new ValidationException("Política de certificado é obrigatória.");
        }
        if (status == EventStatus.FINISHED || status == EventStatus.CANCELLED) {
            throw new BusinessRuleException("A política de certificado não pode mudar em evento encerrado ou cancelado.");
        }
        assertRequiredActivitiesBelongToEvent(policy);
        this.certificateEligibilityPolicy = policy;
    }

    /** Uma regra de certificado só pode exigir atividades que estão na programação deste evento. */
    public void assertRequiredActivitiesBelongToEvent(CertificateEligibilityPolicy policy) {
        for (Long required : policy.spec().activityIds()) {
            if (activities.stream().noneMatch(a -> Objects.equals(a.getId(), required))) {
                throw new ValidationException("A atividade " + required + " não pertence a este evento.");
            }
        }
    }

    /** Local e modalidade do evento; a edição de um evento encerrado já é barrada por {@link #updateDetails}. */
    public void configureVenue(EventVenue venue) {
        this.venue = venue != null ? venue : EventVenue.unspecified();
    }

    public void configureRegistration(boolean selectionEnabled, boolean selectionRequired,
                                      LocalDateTime deadline, String timeZone) {
        if (selectionRequired && !selectionEnabled) {
            throw new ValidationException("A seleção não pode ser obrigatória quando a escolha de atividades está desativada.");
        }
        if (deadline != null && deadline.isAfter(period.getEnd())) {
            throw new ValidationException("O prazo de inscrição não pode ser posterior ao encerramento do evento.");
        }
        if (timeZone == null || timeZone.isBlank()) {
            throw new ValidationException("Fuso horário do evento é obrigatório.");
        }
        try {
            ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            throw new ValidationException("Fuso horário inválido: " + timeZone);
        }
        this.activitySelectionEnabled = selectionEnabled;
        this.activitySelectionRequired = selectionRequired;
        this.registrationDeadline = deadline != null ? deadline : period.getStart();
        this.timeZone = timeZone;
    }

    public void updateDetails(String newTitle, String newDescription, Period newPeriod, int newCapacity) {
        if (this.status == EventStatus.FINISHED || this.status == EventStatus.CANCELLED) {
            throw new BusinessRuleException("Não é permitido editar evento encerrado ou cancelado.");
        }
        String revisedTitle = newTitle == null || newTitle.trim().isEmpty()
                ? this.title : TextRules.limit(newTitle.trim(), 255, "O título do evento");
        if (newPeriod != null) {
            for (Activity activity : activities) {
                if (!activity.getPeriod().isWithin(newPeriod)) {
                    throw new BusinessRuleException("O novo período não comporta a atividade '" + activity.getTitle()
                            + "' (" + activity.getPeriod() + ").");
                }
            }
            if (registrationDeadline != null && registrationDeadline.isAfter(newPeriod.getEnd())) {
                throw new BusinessRuleException("O prazo de inscrição atual é posterior ao novo encerramento do evento.");
            }
            this.period = newPeriod;
        }
        this.title = revisedTitle;
        if (newDescription != null) this.description = newDescription.trim();
        if (newCapacity > 0) this.maxCapacity = newCapacity;
    }

    // ---------------------------------------------------------------- ciclo de vida

    public void publish() {
        if (this.status == EventStatus.CANCELLED || this.status == EventStatus.FINISHED) {
            throw new BusinessRuleException("Um evento cancelado ou encerrado não pode ser publicado.");
        }
        if (this.activities.isEmpty()) {
            throw new BusinessRuleException("Para publicar um evento, cadastre ao menos uma atividade na programação.");
        }
        this.status = EventStatus.PUBLISHED;
    }

    public void cancel() {
        if (this.status == EventStatus.FINISHED) {
            throw new BusinessRuleException("Evento já encerrado não pode ser cancelado.");
        }
        this.status = EventStatus.CANCELLED;
    }

    public void finish() {
        if (this.status != EventStatus.PUBLISHED && this.status != EventStatus.IN_PROGRESS) {
            throw new BusinessRuleException("Somente eventos publicados ou em andamento podem ser encerrados.");
        }
        this.status = EventStatus.FINISHED;
    }

    /** O estado controla a visibilidade pública (RN-04). */
    public boolean isPubliclyVisible() {
        return this.status == EventStatus.PUBLISHED || this.status == EventStatus.IN_PROGRESS;
    }

    public boolean isEnrollmentOpen() {
        return isPubliclyVisible();
    }

    public boolean isRegistrationWithinDeadline(LocalDateTime now) {
        return registrationDeadline == null || !now.isAfter(registrationDeadline);
    }

    /** Uma nova inscrição seria aceita agora, considerando o estado e o prazo? */
    public boolean acceptsRegistrations(LocalDateTime now) {
        return isEnrollmentOpen() && isRegistrationWithinDeadline(now);
    }

    // ---------------------------------------------------------------- estado x frequência e certificado

    /** Leitura de QR Code só enquanto o evento está publicado ou em andamento. */
    public void assertAcceptsQrAttendance() {
        if (!isPubliclyVisible()) {
            throw new BusinessRuleException("A frequência por QR Code não está disponível: evento "
                    + status.getDescription() + ".");
        }
    }

    /** O responsável ainda corrige presenças depois do encerramento, mas não em rascunho ou cancelado. */
    public void assertAcceptsManualAttendance() {
        if (status == EventStatus.DRAFT || status == EventStatus.CANCELLED) {
            throw new BusinessRuleException("Não é possível lançar presença: evento " + status.getDescription() + ".");
        }
    }

    public boolean isCancelled() {
        return status == EventStatus.CANCELLED;
    }

    // ---------------------------------------------------------------- regras de inscrição

    /**
     * Verifica se uma nova inscrição pode ser aceita agora (RN-04, RN-05, RF-12 a RF-14).
     *
     * @param confirmedRegistrations inscrições confirmadas atualmente no evento
     * @param selectedActivityIds    atividades escolhidas pelo participante (pode ser vazio)
     */
    public void assertCanRegister(LocalDateTime now, int confirmedRegistrations, Set<Long> selectedActivityIds) {
        if (!isEnrollmentOpen()) {
            throw new BusinessRuleException("As inscrições para este evento estão fechadas (" + status.getDescription() + ").");
        }
        if (!isRegistrationWithinDeadline(now)) {
            throw new BusinessRuleException("O prazo de inscrição deste evento foi encerrado.");
        }
        boolean hasSelection = selectedActivityIds != null && !selectedActivityIds.isEmpty();
        if (activitySelectionRequired && !hasSelection) {
            throw new BusinessRuleException("Selecione ao menos uma atividade para concluir a inscrição.");
        }
        if (!activitySelectionEnabled && hasSelection) {
            throw new BusinessRuleException("Este evento não permite escolha individual de atividades.");
        }
        if (confirmedRegistrations >= maxCapacity) {
            throw new BusinessRuleException("O evento atingiu a capacidade máxima de " + maxCapacity + " participantes.");
        }
    }

    /** Confere as vagas das atividades que a inscrição no evento inclui automaticamente (RN-06, RF-14). */
    public void assertIncludedActivitiesHaveRoom(List<Activity> program, int confirmedRegistrations) {
        for (Activity activity : program) {
            if (limitsRegistrations(activity) && confirmedRegistrations >= activity.getMaxCapacity()) {
                throw new BusinessRuleException("Não há mais vagas: a atividade '" + activity.getTitle() + "' comporta "
                        + activity.getMaxCapacity() + " participantes e a inscrição neste evento inclui todas as atividades.");
            }
        }
    }

    /**
     * Sem escolha de atividades, cada inscrito no evento ocupa um lugar em todas elas; por isso uma atividade com
     * controle de vagas limita as inscrições no evento inteiro (RN-06).
     */
    private boolean limitsRegistrations(Activity activity) {
        return !activitySelectionEnabled && activity.isRequiresRegistration();
    }

    /** Uma atividade nova ou revisada não pode comportar menos gente do que quem já está inscrito nela. */
    public void assertCapacityCoversRegistrations(Activity activity, int confirmedRegistrations) {
        if (limitsRegistrations(activity) && confirmedRegistrations > activity.getMaxCapacity()) {
            throw new BusinessRuleException("A atividade comporta " + activity.getMaxCapacity() + " participantes, mas o evento já tem "
                    + confirmedRegistrations + " inscritos com direito a ela.");
        }
    }

    /** Depois que há inscritos, mudar o modo de escolha reinterpretaria inscrições e presenças (RN-17). */
    public void assertSelectionModeCanBecome(boolean selectionEnabled, int confirmedRegistrations) {
        if (selectionEnabled != activitySelectionEnabled && confirmedRegistrations > 0) {
            throw new BusinessRuleException("O modo de escolha de atividades não pode mudar depois que há inscritos.");
        }
    }

    /**
     * A inscrição dá acesso à atividade? Quando o evento não permite escolher atividades (RN-05), a inscrição
     * confirmada no evento basta para todas elas; caso contrário vale a escolha do participante.
     */
    public boolean admits(Registration registration, Activity activity) {
        if (registration == null || activity == null || !registration.isConfirmed()) return false;
        if (!Objects.equals(id, registration.getEventId()) || !Objects.equals(id, activity.getEventId())) return false;
        return !activitySelectionEnabled || registration.grantsAccessTo(activity);
    }

    public void assertActivitySelectionEnabled() {
        if (!activitySelectionEnabled) {
            throw new BusinessRuleException("Este evento não permite escolha individual de atividades.");
        }
    }

    /** Escolher ou remover atividades segue as mesmas regras de abertura e prazo da inscrição. */
    public void assertCanChangeSelection(LocalDateTime now) {
        if (!isEnrollmentOpen()) {
            throw new BusinessRuleException("As inscrições para este evento estão fechadas (" + status.getDescription() + ").");
        }
        if (!isRegistrationWithinDeadline(now)) {
            throw new BusinessRuleException("O prazo de inscrição deste evento foi encerrado.");
        }
    }

    public void assertCanCancelRegistration(LocalDateTime now) {
        if (status == EventStatus.FINISHED || status == EventStatus.CANCELLED) {
            throw new BusinessRuleException("A inscrição faz parte do histórico e não pode ser cancelada: evento "
                    + status.getDescription() + ".");
        }
        if (!isRegistrationWithinDeadline(now)) {
            throw new BusinessRuleException("O prazo para cancelamento da inscrição foi encerrado.");
        }
    }

    // ---------------------------------------------------------------- programação

    public void addActivity(Activity activity) {
        if (activity == null) throw new ValidationException("Atividade não pode ser nula.");
        assertProgramEditable();
        assertFitsProgram(activity);
        if (this.id != null) {
            activity.assignToEvent(this.id);
        }
        this.activities.add(activity);
    }

    /**
     * Substitui uma atividade pela versão revisada, de mesmo identificador. A regra de frequência e o controle
     * de vagas não mudam depois de criados, para não reinterpretar presenças e inscrições já feitas (RN-17).
     */
    public void replaceActivity(Activity revised) {
        if (revised == null) throw new ValidationException("Atividade não pode ser nula.");
        assertProgramEditable();
        Activity current = requireActivity(revised.getId());
        if (!current.getAttendancePolicy().getPolicyKey().equals(revised.getAttendancePolicy().getPolicyKey())) {
            throw new BusinessRuleException("A regra de frequência não pode mudar depois que a atividade foi criada.");
        }
        if (current.isRequiresRegistration() != revised.isRequiresRegistration()) {
            throw new BusinessRuleException("O controle de inscrição e vagas não pode mudar depois que a atividade foi criada.");
        }
        if (revised.isRequiresRegistration() && revised.getMaxCapacity() < current.getCurrentEnrollments()) {
            throw new BusinessRuleException("A capacidade não pode ficar menor que as " + current.getCurrentEnrollments()
                    + " vagas já ocupadas.");
        }
        assertFitsProgram(revised);
        activities.set(activities.indexOf(current), revised);
    }

    /** Retira uma atividade da programação, preservando a regra de certificado e o evento já publicado. */
    public void removeActivity(Long activityId) {
        assertProgramEditable();
        Activity current = requireActivity(activityId);
        if (certificateEligibilityPolicy.spec().activityIds().contains(activityId)) {
            throw new BusinessRuleException("A atividade '" + current.getTitle()
                    + "' é obrigatória para o certificado; altere o critério antes de removê-la.");
        }
        if (isPubliclyVisible() && activities.size() == 1) {
            throw new BusinessRuleException("Um evento publicado precisa de ao menos uma atividade na programação.");
        }
        activities.remove(current);
    }

    private void assertProgramEditable() {
        if (this.status == EventStatus.FINISHED || this.status == EventStatus.CANCELLED) {
            throw new BusinessRuleException("Não é possível alterar a programação de evento encerrado ou cancelado.");
        }
    }

    private Activity requireActivity(Long activityId) {
        return activities.stream().filter(a -> Objects.equals(a.getId(), activityId)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("A atividade não faz parte da programação deste evento."));
    }

    private void assertFitsProgram(Activity activity) {
        if (this.id != null && activity.getEventId() != null && !activity.getEventId().equals(this.id)) {
            throw new BusinessRuleException("A atividade pertence a outro evento.");
        }
        // Invariante: a atividade deve estar contida no período do evento
        if (!activity.getPeriod().isWithin(this.period)) {
            throw new BusinessRuleException("O horário da atividade (" + activity.getPeriod() + ") deve estar dentro do período do evento (" + this.period + ").");
        }
        // Invariante: nenhuma sala pode ter duas atividades ao mesmo tempo (RF-07, RN-07)
        ConflictValidator.validateActivityRoomConflict(activity, this.activities);
    }

    public double calculateTotalHours() {
        return this.activities.stream()
                .mapToDouble(a -> a.getPeriod().getDurationHours())
                .sum();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Event event = (Event) o;
        return id != null && Objects.equals(id, event.id);
    }

    @Override
    public int hashCode() {
        return id != null ? Objects.hash(id) : System.identityHashCode(this);
    }
}
