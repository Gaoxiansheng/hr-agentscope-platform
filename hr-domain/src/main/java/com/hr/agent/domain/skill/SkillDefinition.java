package com.hr.agent.domain.skill;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Skill 编排定义：可组合多个工具/子 Agent 步骤，形成可复用的业务流程。
 */
public class SkillDefinition {

    public record SkillStep(String id, String name, String tool, String description, boolean required) {}

    private String id;
    private String name;
    private String description;
    private String category;
    private List<SkillStep> steps;
    private String permissionRequired;
    private boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public SkillDefinition() {}

    public SkillDefinition(String id, String name, String description, String category,
                           List<SkillStep> steps, String permissionRequired) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.category = category;
        this.steps = steps == null ? List.of() : steps;
        this.permissionRequired = permissionRequired == null ? "hr:read" : permissionRequired;
        this.enabled = true;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public List<SkillStep> getSteps() { return steps; }
    public void setSteps(List<SkillStep> steps) { this.steps = steps; }
    public String getPermissionRequired() { return permissionRequired; }
    public void setPermissionRequired(String permissionRequired) { this.permissionRequired = permissionRequired; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
