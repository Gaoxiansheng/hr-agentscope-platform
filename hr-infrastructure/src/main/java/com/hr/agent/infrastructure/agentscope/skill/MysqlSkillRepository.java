package com.hr.agent.infrastructure.agentscope.skill;

import com.hr.agent.domain.skill.SkillDefinition;
import com.hr.agent.domain.skill.SkillDefinitionRepository;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MySQL 技能仓库：把 hr_skill_definition 表中的编排型 Skill 暴露为 AgentScope AgentSkill，
 * 与 workspace 下的 SKILL.md 四层技能合成并行生效。
 */
public class MysqlSkillRepository implements AgentSkillRepository {

    private final SkillDefinitionRepository repository;
    private boolean writable = true;

    public MysqlSkillRepository(SkillDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public AgentSkill getSkill(String skillId) {
        return repository.findById(skillId)
                .filter(SkillDefinition::isEnabled)
                .map(this::convert)
                .orElse(null);
    }

    @Override
    public List<String> getAllSkillNames() {
        return repository.findAll(true).stream().map(SkillDefinition::getId).toList();
    }

    @Override
    public List<AgentSkill> getAllSkills() {
        return repository.findAll(true).stream().map(this::convert).toList();
    }

    @Override
    public boolean save(List<AgentSkill> skills, boolean overwrite) {
        boolean saved = false;
        for (AgentSkill skill : skills) {
            if (!overwrite && skillExists(skill.getSkillId())) continue;
            SkillDefinition def = new SkillDefinition(skill.getSkillId(), skill.getName(),
                    skill.getDescription(), "mysql", List.of(), "hr:read");
            repository.save(def);
            saved = true;
        }
        return saved;
    }

    @Override
    public boolean delete(String skillId) {
        return repository.deleteById(skillId);
    }

    @Override
    public boolean skillExists(String skillId) {
        return repository.findById(skillId).isPresent();
    }

    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        return new AgentSkillRepositoryInfo("mysql", "hr_skill_definition", writable);
    }

    @Override
    public String getSource() {
        return "mysql:hr_skill_definition";
    }

    @Override
    public void setWriteable(boolean writeable) {
        this.writable = writeable;
    }

    @Override
    public boolean isWriteable() {
        return writable;
    }

    private AgentSkill convert(SkillDefinition def) {
        StringBuilder body = new StringBuilder();
        body.append("# ").append(def.getName()).append("\n\n")
                .append(def.getDescription()).append("\n\n")
                .append("## 所需权限\n").append(def.getPermissionRequired()).append("\n\n")
                .append("## 编排步骤\n");
        List<SkillDefinition.SkillStep> steps = def.getSteps() == null ? List.of() : def.getSteps();
        for (int i = 0; i < steps.size(); i++) {
            SkillDefinition.SkillStep s = steps.get(i);
            body.append(i + 1).append(". **").append(s.name()).append("** (`").append(s.tool())
                    .append("`)：").append(s.description()).append("\n");
        }
        Map<String, String> resources = new LinkedHashMap<>();
        resources.put("SKILL.md", body.toString());
        return new AgentSkill(def.getId(), def.getName(), def.getDescription(), resources, "mysql");
    }
}
