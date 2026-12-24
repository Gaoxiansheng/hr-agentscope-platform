package com.hr.agent.application.rag;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.policy.PolicyDocument;
import com.hr.agent.domain.policy.PolicyDocumentRepository;
import com.hr.agent.infrastructure.persistence.Ids;
import com.hr.agent.infrastructure.rag.HrKnowledgeBase;
import io.agentscope.core.rag.model.Document;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RAG 知识库应用服务：制度文档 CRUD + 向量索引同步 + 检索调试。 */
@Service
public class RagApplicationService {

    private final PolicyDocumentRepository repository;
    private final HrKnowledgeBase knowledgeBase;

    public RagApplicationService(PolicyDocumentRepository repository, HrKnowledgeBase knowledgeBase) {
        this.repository = repository;
        this.knowledgeBase = knowledgeBase;
    }

    public Map<String, Object> status() {
        Map<String, Object> status = new LinkedHashMap<>(knowledgeBase.status());
        status.put("policyCount", repository.findAll(false).size());
        return status;
    }

    public List<PolicyDocument> listPolicies() {
        return repository.findAll(false);
    }

    public PolicyDocument savePolicy(HrUserContext user, Map<String, Object> body) {
        if (!user.can("hr:rag:write")) {
            throw BizException.forbidden("当前角色无权维护制度文档");
        }
        String id = body.get("id") == null ? Ids.next("P") : String.valueOf(body.get("id"));
        PolicyDocument doc = repository.findById(id).orElseGet(PolicyDocument::new);
        doc.setId(id);
        doc.setTitle(String.valueOf(body.getOrDefault("title", "未命名制度")));
        doc.setCategory(String.valueOf(body.getOrDefault("category", "通用")));
        doc.setContent(String.valueOf(body.getOrDefault("content", "")));
        doc.setVersion(String.valueOf(body.getOrDefault("version", "1.0")));
        doc.setEnabled(!Boolean.FALSE.equals(body.get("enabled")));
        doc.setUpdatedAt(LocalDateTime.now());
        PolicyDocument saved = repository.save(doc);
        knowledgeBase.reindexAll();
        return saved;
    }

    public boolean deletePolicy(HrUserContext user, String id) {
        if (!user.can("hr:rag:write")) {
            throw BizException.forbidden("当前角色无权删除制度文档");
        }
        boolean deleted = repository.deleteById(id);
        if (deleted) knowledgeBase.reindexAll();
        return deleted;
    }

    public List<Map<String, Object>> retrieve(String query, int limit) {
        List<Document> docs = knowledgeBase.retrieve(query, limit, 0.0);
        List<Map<String, Object>> hits = new ArrayList<>();
        for (Document d : docs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", d.getPayloadValue("title"));
            item.put("category", d.getPayloadValue("category"));
            item.put("version", d.getPayloadValue("version"));
            item.put("score", d.getScore());
            item.put("content", d.getMetadata().getContentText());
            hits.add(item);
        }
        return hits;
    }
}
