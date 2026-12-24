package com.hr.agent.infrastructure.persistence;

import com.hr.agent.domain.policy.PolicyDocument;
import com.hr.agent.domain.policy.PolicyDocumentRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class JdbcPolicyDocumentRepository implements PolicyDocumentRepository {

    private final JdbcTemplate jdbc;

    public JdbcPolicyDocumentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PolicyDocument> findAll(boolean enabledOnly) {
        String sql = "SELECT * FROM hr_policy_document" + (enabledOnly ? " WHERE enabled = TRUE" : "") + " ORDER BY id";
        return jdbc.queryForList(sql).stream().map(this::map).toList();
    }

    @Override
    public Optional<PolicyDocument> findById(String id) {
        List<PolicyDocument> docs = jdbc.queryForList("SELECT * FROM hr_policy_document WHERE id = ?", id)
                .stream().map(this::map).toList();
        return docs.isEmpty() ? Optional.empty() : Optional.of(docs.get(0));
    }

    @Override
    public PolicyDocument save(PolicyDocument d) {
        if (d.getCreatedAt() == null) {
            jdbc.update("""
                    INSERT INTO hr_policy_document (id, title, category, content, version, enabled, created_at, updated_at)
                    VALUES (?,?,?,?,?,?,NOW(),NOW())
                    """, d.getId(), d.getTitle(), d.getCategory(), d.getContent(), d.getVersion(), d.isEnabled());
        } else {
            jdbc.update("""
                    UPDATE hr_policy_document SET title=?, category=?, content=?, version=?, enabled=?, updated_at=NOW()
                    WHERE id=?
                    """, d.getTitle(), d.getCategory(), d.getContent(), d.getVersion(), d.isEnabled(), d.getId());
        }
        return d;
    }

    @Override
    public boolean deleteById(String id) {
        return jdbc.update("DELETE FROM hr_policy_document WHERE id = ?", id) > 0;
    }

    private PolicyDocument map(java.util.Map<String, Object> r) {
        PolicyDocument d = new PolicyDocument();
        d.setId(RowSupport.str(r, "id"));
        d.setTitle(RowSupport.str(r, "title"));
        d.setCategory(RowSupport.str(r, "category"));
        d.setContent(RowSupport.str(r, "content"));
        d.setVersion(RowSupport.str(r, "version"));
        d.setEnabled(RowSupport.bool(r, "enabled"));
        d.setCreatedAt(RowSupport.time(r, "created_at"));
        d.setUpdatedAt(RowSupport.time(r, "updated_at"));
        return d;
    }
}
