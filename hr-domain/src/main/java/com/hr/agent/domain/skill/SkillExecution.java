package com.hr.agent.domain.skill;

import java.time.LocalDateTime;

public class SkillExecution {
    private String id;
    private String skillId;
    private String sessionId;
    private String userId;
    private String status;
    private String currentStep;
    private String resultJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public SkillExecution() {}

    public static SkillExecution start(String id, String skillId, String sessionId, String userId) {
        SkillExecution e = new SkillExecution();
        e.id = id;
        e.skillId = skillId;
        e.sessionId = sessionId;
        e.userId = userId;
        e.status = "RUNNING";
        e.createdAt = LocalDateTime.now();
        e.updatedAt = e.createdAt;
        return e;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getSkillId() { return skillId; }
    public void setSkillId(String skillId) { this.skillId = skillId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCurrentStep() { return currentStep; }
    public void setCurrentStep(String currentStep) { this.currentStep = currentStep; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
