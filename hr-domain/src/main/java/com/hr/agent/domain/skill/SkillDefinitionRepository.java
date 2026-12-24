package com.hr.agent.domain.skill;

import java.util.List;
import java.util.Optional;

public interface SkillDefinitionRepository {
    List<SkillDefinition> findAll(boolean enabledOnly);
    Optional<SkillDefinition> findById(String id);
    SkillDefinition save(SkillDefinition definition);
    boolean deleteById(String id);
}
