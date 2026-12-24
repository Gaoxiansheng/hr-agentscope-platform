package com.hr.agent.domain.employment;

import java.time.LocalDateTime;
import java.util.Map;

public class EmploymentEvent {

    public enum Type {
        ONBOARDING, REGULARIZATION, TRANSFER, OFFBOARDING, PROFILE_UPDATE, CONTRACT_RENEW, LEAVE, RETURN
    }

    private String id;
    private String employeeId;
    private String employeeNo;
    private Type eventType;
    private Map<String, Object> beforeSnapshot;
    private Map<String, Object> afterSnapshot;
    private String reason;
    private String operatorId;
    private String operatorName;
    private String effectiveDate;
    private LocalDateTime createdAt;

    public EmploymentEvent() {
    }

    public static EmploymentEvent of(String id, String employeeId, String employeeNo, Type type,
                                     Map<String, Object> before, Map<String, Object> after,
                                     String reason, String operatorId, String operatorName, String effectiveDate) {
        EmploymentEvent e = new EmploymentEvent();
        e.id = id;
        e.employeeId = employeeId;
        e.employeeNo = employeeNo;
        e.eventType = type;
        e.beforeSnapshot = before;
        e.afterSnapshot = after;
        e.reason = reason;
        e.operatorId = operatorId;
        e.operatorName = operatorName;
        e.effectiveDate = effectiveDate;
        e.createdAt = LocalDateTime.now();
        return e;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getEmployeeId() { return employeeId; }
    public void setEmployeeId(String employeeId) { this.employeeId = employeeId; }
    public String getEmployeeNo() { return employeeNo; }
    public void setEmployeeNo(String employeeNo) { this.employeeNo = employeeNo; }
    public Type getEventType() { return eventType; }
    public void setEventType(Type eventType) { this.eventType = eventType; }
    public Map<String, Object> getBeforeSnapshot() { return beforeSnapshot; }
    public void setBeforeSnapshot(Map<String, Object> beforeSnapshot) { this.beforeSnapshot = beforeSnapshot; }
    public Map<String, Object> getAfterSnapshot() { return afterSnapshot; }
    public void setAfterSnapshot(Map<String, Object> afterSnapshot) { this.afterSnapshot = afterSnapshot; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getOperatorId() { return operatorId; }
    public void setOperatorId(String operatorId) { this.operatorId = operatorId; }
    public String getOperatorName() { return operatorName; }
    public void setOperatorName(String operatorName) { this.operatorName = operatorName; }
    public String getEffectiveDate() { return effectiveDate; }
    public void setEffectiveDate(String effectiveDate) { this.effectiveDate = effectiveDate; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
