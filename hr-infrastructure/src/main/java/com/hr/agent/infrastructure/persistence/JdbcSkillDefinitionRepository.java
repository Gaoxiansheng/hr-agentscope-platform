package com.hr.agent.infrastructure.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.domain.skill.SkillDefinition;
import com.hr.agent.domain.skill.SkillDefinitionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcSkillDefinitionRepository implements SkillDefinitionRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public JdbcSkillDefinitionRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    public List<SkillDefinition> findAll(boolean enabledOnly) {
        String sql = "SELECT * FROM hr_skill_definition" + (enabledOnly ? " WHERE enabled = TRUE" : "") + " ORDER BY id";
        return jdbc.queryForList(sql).stream().map(this::map).toList();
    }

    @Override
    public Optional<SkillDefinition> findById(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM hr_skill_definition WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(map(rows.get(0)));
    }

    @Override
    public SkillDefinition save(SkillDefinition d) {
        String steps = "[]";
        try { steps = mapper.writeValueAsString(d.getSteps()); } catch (Exception ignored) {}
        jdbc.update("""
                UPDATE hr_skill_definition SET name=?, description=?, category=?, steps_json=?,
                  permission_required=?, enabled=?, updated_at=NOW() WHERE id=?
                """, d.getName(), d.getDescription(), d.getCategory(), steps,
                d.getPermissionRequired(), d.isEnabled(), d.getId());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM hr_skill_definition WHERE id=?", Integer.class, d.getId()) == 0) {
            jdbc.update("""
                    INSERT INTO hr_skill_definition (id, name, description, category, steps_json,
                      permission_required, enabled, created_at, updated_at)
                    VALUES (?,?,?,?,?,?,?,NOW(),NOW())
                    """, d.getId(), d.getName(), d.getDescription(), d.getCategory(), steps,
                    d.getPermissionRequired(), d.isEnabled());
        }
        return d;
    }

    @Override
    public boolean deleteById(String id) {
        return jdbc.update("DELETE FROM hr_skill_definition WHERE id=?", id) > 0;
    }

    private SkillDefinition map(Map<String, Object> r) {
        SkillDefinition d = new SkillDefinition();
        d.setId(RowSupport.str(r, "id"));
        d.setName(RowSupport.str(r, "name"));
        d.setDescription(RowSupport.str(r, "description"));
        d.setCategory(RowSupport.str(r, "category"));
        d.setPermissionRequired(RowSupport.str(r, "permission_required"));
        d.setEnabled(RowSupport.bool(r, "enabled"));
        d.setCreatedAt(RowSupport.time(r, "created_at"));
        d.setUpdatedAt(RowSupport.time(r, "updated_at"));
        try {
            d.setSteps(mapper.readValue(RowSupport.str(r, "steps_json"), new TypeReference<>() {}));
        } catch (Exception ex) {
            d.setSteps(List.of());
        }
        return d;
    }
}
