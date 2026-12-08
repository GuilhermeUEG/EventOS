package com.eventos.application.dtos;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Relatório de inscritos por evento ou por atividade (RF-29): identificação, situação e totalizações.
 * Os campos de atividade ficam nulos no relatório do evento inteiro.
 */
public class EnrolledReportDto implements Serializable {
    private Long eventId;
    private String eventTitle;
    private int totalEnrolled;
    private int totalCancelled;
    private int eventCapacity;
    private List<EnrolledParticipantDto> participants;
    private Long activityId;
    private String activityTitle;
    private Integer activityCapacity;
    private List<ActivityTotalDto> activityTotals;

    public EnrolledReportDto() {}

    public EnrolledReportDto(Long eventId, String eventTitle, int totalEnrolled, int totalCancelled,
                             int eventCapacity, List<EnrolledParticipantDto> participants,
                             Long activityId, String activityTitle, Integer activityCapacity,
                             List<ActivityTotalDto> activityTotals) {
        this.eventId = eventId;
        this.eventTitle = eventTitle;
        this.totalEnrolled = totalEnrolled;
        this.totalCancelled = totalCancelled;
        this.eventCapacity = eventCapacity;
        this.participants = participants;
        this.activityId = activityId;
        this.activityTitle = activityTitle;
        this.activityCapacity = activityCapacity;
        this.activityTotals = activityTotals;
    }

    public Long getEventId() { return eventId; }
    public String getEventTitle() { return eventTitle; }
    /** Inscrições confirmadas. */
    public int getTotalEnrolled() { return totalEnrolled; }
    public int getTotalCancelled() { return totalCancelled; }
    public int getEventCapacity() { return eventCapacity; }
    public List<EnrolledParticipantDto> getParticipants() { return participants; }
    public Long getActivityId() { return activityId; }
    public String getActivityTitle() { return activityTitle; }
    /** Vagas da atividade; nulo no relatório do evento ou quando a atividade não controla vagas. */
    public Integer getActivityCapacity() { return activityCapacity; }
    /** Confirmados com acesso a cada atividade do relatório. */
    public List<ActivityTotalDto> getActivityTotals() { return activityTotals; }

    public record ActivityTotalDto(Long activityId, String title, int enrolled, Integer capacity) implements Serializable {
    }

    public static class EnrolledParticipantDto implements Serializable {
        private Long userId;
        private String name;
        private String email;
        private String status;
        private LocalDateTime registrationDate;
        private int selectedActivitiesCount;

        public EnrolledParticipantDto() {}

        public EnrolledParticipantDto(Long userId, String name, String email, String status,
                                      LocalDateTime registrationDate, int selectedActivitiesCount) {
            this.userId = userId;
            this.name = name;
            this.email = email;
            this.status = status;
            this.registrationDate = registrationDate;
            this.selectedActivitiesCount = selectedActivitiesCount;
        }

        public Long getUserId() { return userId; }
        public String getName() { return name; }
        public String getEmail() { return email; }
        public String getStatus() { return status; }
        public LocalDateTime getRegistrationDate() { return registrationDate; }
        public int getSelectedActivitiesCount() { return selectedActivitiesCount; }
    }
}
