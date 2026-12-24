package com.hr.agent.infrastructure.persistence;

import com.hr.agent.domain.skill.SkillExecution;
import com.hr.agent.domain.skill.SkillExecutionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcSkillExecutionRepository implements SkillExecutionRepository {

    private final JdbcTemplate jdbc;

    public JdbcSkillExecutionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SkillExecution save(SkillExecution e) {
        jdbc.update("""
                UPDATE hr_skill_execution SET status=?, current_step=?, result_json=?, updated_at=NOW() WHERE id=?
                """, e.getStatus(), e.getCurrentStep(), e.getResultJson(), e.getId());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM hr_skill_execution WHERE id=?", Integer.class, e.getId()) == 0) {
            jdbc.update("""
                    INSERT INTO hr_skill_execution (id, skill_id, session_id, user_id, status, current_step, result_json, created_at, updated_at)
                    VALUES (?,?,?,?,?,?,?,NOW(),NOW())
                    """, e.getId(), e.getSkillId(), e.getSessionId(), e.getUserId(),
                    e.getStatus(), e.getCurrentStep(), e.getResultJson());
        }
        return e;
    }

    @Override
    public Optional<SkillExecution> findById(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM hr_skill_execution WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(map(rows.get(0)));
    }

    @Override
    public List<SkillExecution> findRecent(String userId, int limit) {
        String sql = "SELECT * FROM hr_skill_execution" + (userId == null || userId.isBlank() ? "" : " WHERE user_id=?")
                + " ORDER BY created_at DESC LIMIT ?";
        List<Map<String, Object>> rows = userId == null || userId.isBlank()
                ? jdbc.queryForList(sql, Math.min(limit, 100)) : jdbc.queryForList(sql, userId, Math.min(limit, 100));
        return rows.stream().map(this::map).toList();
    }

    private SkillExecution map(Map<String, Object> r) {
        SkillExecution e = new SkillExecution();
        e.setId(RowSupport.str(r, "id"));
        e.setSkillId(RowSupport.str(r, "skill_id"));
        e.setSessionId(RowSupport.str(r, "session_id"));
        e.setUserId(RowSupport.str(r, "user_id"));
        e.setStatus(RowSupport.str(r, "status"));
        e.setCurrentStep(RowSupport.str(r, "current_step"));
        e.setResultJson(RowSupport.str(r, "result_json"));
        e.setCreatedAt(RowSupport.time(r, "created_at"));
        e.setUpdatedAt(RowSupport.time(r, "updated_at"));
        return e;
    }
}
