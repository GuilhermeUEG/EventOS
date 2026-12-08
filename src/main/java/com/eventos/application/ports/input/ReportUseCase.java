package com.eventos.application.ports.input;

import com.eventos.application.dtos.AttendanceReportDto;
import com.eventos.application.dtos.EnrolledReportDto;

public interface ReportUseCase {
    default EnrolledReportDto getEnrolledReport(Long eventId) {
        return getEnrolledReport(eventId, null);
    }

    /** Inscritos do evento ou, com {@code activityId}, apenas de uma atividade dele (RF-29). */
    EnrolledReportDto getEnrolledReport(Long eventId, Long activityId);

    AttendanceReportDto getAttendanceReport(Long eventId);

    default byte[] exportEnrolledCsv(Long eventId) {
        return exportEnrolledCsv(eventId, null);
    }

    byte[] exportEnrolledCsv(Long eventId, Long activityId);

    byte[] exportAttendanceCsv(Long eventId);

    default byte[] exportEnrolledPdf(Long eventId) {
        return exportEnrolledPdf(eventId, null);
    }

    byte[] exportEnrolledPdf(Long eventId, Long activityId);

    byte[] exportAttendancePdf(Long eventId);
}
