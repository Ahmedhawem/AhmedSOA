package com.pawcare.soap;

import com.pawcare.model.Appointment;
import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlType;

/** SOAP-safe appointment view without owner or veterinarian account identifiers. */
@XmlAccessorType(XmlAccessType.FIELD)
@XmlType(name = "appointment")
public class AppointmentSoapResponse {
    private long id;
    private long animalId;
    private String scheduledAt;
    private String reason;
    private String status;
    private String rejectionReason;
    private String createdAt;
    private String updatedAt;

    public AppointmentSoapResponse() { }

    public AppointmentSoapResponse(Appointment appointment) {
        this.id = appointment.id();
        this.animalId = appointment.animalId();
        this.scheduledAt = appointment.scheduledAt().toString();
        this.reason = appointment.reason();
        this.status = appointment.status().name();
        this.rejectionReason = appointment.rejectionReason();
        this.createdAt = appointment.createdAt().toString();
        this.updatedAt = appointment.updatedAt().toString();
    }

    public long getId() { return id; }
    public void setId(long id) { this.id = id; }
    public long getAnimalId() { return animalId; }
    public void setAnimalId(long animalId) { this.animalId = animalId; }
    public String getScheduledAt() { return scheduledAt; }
    public void setScheduledAt(String scheduledAt) { this.scheduledAt = scheduledAt; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
