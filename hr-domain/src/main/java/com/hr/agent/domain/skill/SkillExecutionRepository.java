package com.hr.agent.domain.skill;

import java.util.List;
import java.util.Optional;

public interface SkillExecutionRepository {
    SkillExecution save(SkillExecution execution);
    Optional<SkillExecution> findById(String id);
    List<SkillExecution> findRecent(String userId, int limit);
}
