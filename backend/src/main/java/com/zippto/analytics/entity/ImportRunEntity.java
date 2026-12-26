package com.zippto.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

@Entity
@Table(name = "import_runs")
public class ImportRunEntity {
    @Id
    @Column(name = "run_id", length = 64)
    private String runId;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "raw_row_count")
    private int rawRowCount;

    @Column(name = "utc_raw_row_count")
    private int utcRawRowCount;

    @Column(name = "duplicate_rows_removed")
    private int duplicateRowsRemoved;

    @Column(name = "test_rows_removed")
    private int testRowsRemoved;

    @Column(name = "cancelled_orders_count")
    private int cancelledOrdersCount;

    @Column(name = "refund_rows_loaded")
    private int refundRowsLoaded;

    @Column(name = "cleaned_delivered_count")
    private int cleanedDeliveredCount;

    @Column(name = "city_corrections_count")
    private int cityCorrectionsCount;

    @Column(name = "invalid_records_count")
    private int invalidRecordsCount;

    @Column(name = "message", columnDefinition = "TEXT")
    private String message;

    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
    public int getRawRowCount() { return rawRowCount; }
    public void setRawRowCount(int rawRowCount) { this.rawRowCount = rawRowCount; }
    public int getUtcRawRowCount() { return utcRawRowCount; }
    public void setUtcRawRowCount(int utcRawRowCount) { this.utcRawRowCount = utcRawRowCount; }
    public int getDuplicateRowsRemoved() { return duplicateRowsRemoved; }
    public void setDuplicateRowsRemoved(int duplicateRowsRemoved) { this.duplicateRowsRemoved = duplicateRowsRemoved; }
    public int getTestRowsRemoved() { return testRowsRemoved; }
    public void setTestRowsRemoved(int testRowsRemoved) { this.testRowsRemoved = testRowsRemoved; }
    public int getCancelledOrdersCount() { return cancelledOrdersCount; }
    public void setCancelledOrdersCount(int cancelledOrdersCount) { this.cancelledOrdersCount = cancelledOrdersCount; }
    public int getRefundRowsLoaded() { return refundRowsLoaded; }
    public void setRefundRowsLoaded(int refundRowsLoaded) { this.refundRowsLoaded = refundRowsLoaded; }
    public int getCleanedDeliveredCount() { return cleanedDeliveredCount; }
    public void setCleanedDeliveredCount(int cleanedDeliveredCount) { this.cleanedDeliveredCount = cleanedDeliveredCount; }
    public int getCityCorrectionsCount() { return cityCorrectionsCount; }
    public void setCityCorrectionsCount(int cityCorrectionsCount) { this.cityCorrectionsCount = cityCorrectionsCount; }
    public int getInvalidRecordsCount() { return invalidRecordsCount; }
    public void setInvalidRecordsCount(int invalidRecordsCount) { this.invalidRecordsCount = invalidRecordsCount; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
