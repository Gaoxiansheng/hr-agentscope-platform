package com.hr.agent.domain.policy;

import java.util.List;
import java.util.Optional;

public interface PolicyDocumentRepository {
    List<PolicyDocument> findAll(boolean enabledOnly);
    Optional<PolicyDocument> findById(String id);
    PolicyDocument save(PolicyDocument document);
    boolean deleteById(String id);
}
