package com.hr.agent.infrastructure.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.domain.employment.EmploymentEvent;
import com.hr.agent.domain.employment.EmploymentEventRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcEmploymentEventRepository implements EmploymentEventRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public JdbcEmploymentEventRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    public EmploymentEvent save(EmploymentEvent e) {
        jdbc.update("""
                INSERT INTO hr_employment_event (id, employee_id, employee_no, event_type, before_snapshot,
                  after_snapshot, reason, operator_id, operator_name, effective_date, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,
                e.getId(), e.getEmployeeId(), e.getEmployeeNo(),
                e.getEventType() == null ? "PROFILE_UPDATE" : e.getEventType().name(),
                json(e.getBeforeSnapshot()), json(e.getAfterSnapshot()), e.getReason(),
                e.getOperatorId(), e.getOperatorName(), e.getEffectiveDate(), e.getCreatedAt());
        return e;
    }

    @Override
    public List<EmploymentEvent> findByEmployeeId(String employeeId) {
        return jdbc.queryForList("SELECT * FROM hr_employment_event WHERE employee_id = ? ORDER BY created_at DESC", employeeId)
                .stream().map(this::map).toList();
    }

    @Override
    public List<EmploymentEvent> findRecent(int limit) {
        return jdbc.queryForList("SELECT * FROM hr_employment_event ORDER BY created_at DESC LIMIT ?", Math.min(limit, 100))
                .stream().map(this::map).toList();
    }

    private String json(Map<String, Object> value) {
        if (value == null) return "{}";
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private Map<String, Object> parse(String text) {
        if (text == null || text.isBlank()) return Map.of();
        try {
            return mapper.readValue(text, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of("raw", text);
        }
    }

    private EmploymentEvent map(Map<String, Object> row) {
        EmploymentEvent e = new EmploymentEvent();
        e.setId(RowSupport.str(row, "id"));
        e.setEmployeeId(RowSupport.str(row, "employee_id"));
        e.setEmployeeNo(RowSupport.str(row, "employee_no"));
        String type = RowSupport.str(row, "event_type");
        try {
            e.setEventType(type == null ? null : EmploymentEvent.Type.valueOf(type));
        } catch (IllegalArgumentException ex) {
            e.setEventType(EmploymentEvent.Type.PROFILE_UPDATE);
        }
        e.setBeforeSnapshot(parse(RowSupport.str(row, "before_snapshot")));
        e.setAfterSnapshot(parse(RowSupport.str(row, "after_snapshot")));
        e.setReason(RowSupport.str(row, "reason"));
        e.setOperatorId(RowSupport.str(row, "operator_id"));
        e.setOperatorName(RowSupport.str(row, "operator_name"));
        e.setEffectiveDate(RowSupport.str(row, "effective_date"));
        e.setCreatedAt(RowSupport.time(row, "created_at"));
        return e;
    }
}
