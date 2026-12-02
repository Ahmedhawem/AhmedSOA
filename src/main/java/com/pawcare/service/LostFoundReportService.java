package com.pawcare.service;

import com.pawcare.dao.LostFoundReportDao;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.ValidationException;
import com.pawcare.model.LostFoundReport;
import com.pawcare.model.ModerationStatus;
import com.pawcare.model.ReportStatus;
import com.pawcare.model.ReportType;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** Business operations for lost-and-found reports. */
public final class LostFoundReportService {
    private final LostFoundReportDao reports;

    public LostFoundReportService(LostFoundReportDao reports) {
        this.reports = Objects.requireNonNull(reports, "reports");
    }

    /** Creates a report in its type-derived initial status and awaiting moderation. */
    public LostFoundReport create(LostFoundReport report) {
        Objects.requireNonNull(report, "report");
        if (report.eventDate().isAfter(LocalDate.now())) {
            throw new ValidationException("La date de l'événement ne peut pas être dans le futur.");
        }
        ReportStatus initialStatus = report.reportType() == ReportType.LOST ? ReportStatus.LOST : ReportStatus.FOUND;
        if (report.id() != null || report.status() != initialStatus
                || report.moderationStatus() != ModerationStatus.PENDING_REVIEW
                || report.moderationReason() != null || report.moderatedBy() != null || report.moderatedAt() != null) {
            throw new ValidationException("Un nouveau signalement doit commencer en attente de modération.");
        }
        return reports.create(report);
    }

    /** Returns the report or throws the existing not-found exception. */
    public LostFoundReport getById(long id) {
        return reports.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Signalement introuvable."));
    }

    public List<LostFoundReport> findByReporterId(long reporterId) {
        return reports.findByReporterId(reporterId);
    }

    /** Lists only approved reports as defined by the DAO's public query. */
    public List<LostFoundReport> findApproved() {
        return reports.findApproved();
    }

    /** Lists reports in the documented Admin moderation queue. */
    public List<LostFoundReport> findPendingModeration() {
        return reports.findPendingModeration();
    }

    /** Applies the documented LOST/FOUND -> RECOVERED -> CLOSED progression. */
    public boolean updateStatus(long id, ReportStatus expectedStatus, ReportStatus targetStatus) {
        Objects.requireNonNull(expectedStatus, "expectedStatus");
        Objects.requireNonNull(targetStatus, "targetStatus");
        if (!isAllowedTransition(expectedStatus, targetStatus)) {
            throw new ConflictException("Transition de statut du signalement non autorisée.");
        }
        return reports.updateStatus(id, expectedStatus, targetStatus);
    }

    /** Moderates a pending report; caller is responsible for administrator authorization. */
    public boolean moderate(long id, ModerationStatus decision, String reason, long moderatorId) {
        Objects.requireNonNull(decision, "decision");
        if (decision != ModerationStatus.APPROVED && decision != ModerationStatus.REJECTED) {
            throw new ValidationException("La décision doit être APPROVED ou REJECTED.");
        }
        if (decision == ModerationStatus.REJECTED && (reason == null || reason.isBlank())) {
            throw new ValidationException("Un motif est obligatoire pour un signalement rejeté.");
        }
        return reports.moderate(id, decision, reason, moderatorId);
    }

    private static boolean isAllowedTransition(ReportStatus from, ReportStatus to) {
        return (from == ReportStatus.LOST || from == ReportStatus.FOUND) && to == ReportStatus.RECOVERED
                || from == ReportStatus.RECOVERED && to == ReportStatus.CLOSED;
    }
}
